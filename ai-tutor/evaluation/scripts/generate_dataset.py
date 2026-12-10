"""M4.4.7 offline generation CLI. Mock only; no gold export or approval."""
from __future__ import annotations

import argparse
import json
from pathlib import Path
import sys
from dataclasses import dataclass

PROJECT_ROOT = Path(__file__).resolve().parents[2]
if str(PROJECT_ROOT) not in sys.path:
    sys.path.insert(0, str(PROJECT_ROOT))

from evaluation.generation import mock_provider
from evaluation.generation.candidate_builder import CandidateBuilder, AbsenceCheck
from evaluation.generation.llm_client import GroqClient
from evaluation.generation.deepseek_client import DeepSeekClient
from evaluation.generation.prompt_builder import PromptBuilder
from evaluation.generation.quota_planner import load_config
from evaluation.generation.rate_limiter import RateLimiter
from evaluation.generation.retry import RetryCoordinator
from evaluation.generation.run_state import RunState, StateError, RUN_ID, UNRESOLVED
from evaluation.generation.schemas import PROFILES
from evaluation.generation.selector import Selector, SelectionDeferred
from evaluation.scripts import prepare_evidence, inspect_generation_prompt
from evaluation.scripts.validate_dataset import parse_json


@dataclass
class Inputs:
    builder: CandidateBuilder
    artifacts: dict[str, Path]
    state_dir: Path


class CLIError(ValueError):
    """Safe, fixed CLI diagnostic; never includes private content."""


def require(ok, message):
    if not ok:
        raise CLIError(message)


def inside(root, path):
    p = (root / path).resolve()
    require(p.is_relative_to(root), 'Configured path outside project')
    return p


def load_inputs(config_path: Path, root=PROJECT_ROOT) -> Inputs:
    """Recompute M4.2 outputs (including original source checks) before any state action."""
    root = root.resolve()
    config_path = inside(root, config_path)
    cfg = load_config(config_path)
    require(cfg['privacy']['live_generation_enabled'] is False and
            cfg['privacy']['external_processing_approved'] is False, 'Mock CLI requires live and external processing disabled')
    # Existing prepare() verifies pilot SHA, manifest, fixture files, schema,
    # source checksums, validation, and byte equality of all four artifacts.
    prepare_evidence.prepare(config_path, root=root, check_only=True)
    config, slots, pool, registry = inspect_generation_prompt.load_prepared(config_path, root)
    require(config == cfg, 'Configuration changed during verification')
    paths = {name: inside(root, config['inputs'][name]) for name in ('manifest','schema','pilot','registry','validator')}
    pool_path = inside(root, config['evidence']['pool_path'])
    paths.update(config=config_path, pool=pool_path,
        plan=pool_path.parent/'generation-plan.json', skipped=pool_path.parent/'evidence-skipped.jsonl',
        report=pool_path.parent/'evidence-preparation-report.json',
        cli=Path(__file__).resolve(), mock_provider=Path(mock_provider.__file__).resolve(),
        prepare=Path(prepare_evidence.__file__).resolve(), inspector=Path(inspect_generation_prompt.__file__).resolve())
    pb = PromptBuilder(inside(root, config['paths']['prompts']), config)
    builder = CandidateBuilder(config=config, slots=slots, pool=pool, registry=registry,
                               prompt_builder=pb, schema_path=paths['schema'])
    # Dedicated mock namespace: do not mix with eventual real candidate runs.
    namespace = 'mock-deepseek' if config['provider']['name']=='deepseek' else 'mock-4.4.7'
    state_dir = inside(root, Path(config['paths']['run_state'])/namespace)
    require(state_dir.is_relative_to(inside(root, 'evaluation/results/generation')), 'Mock state must be under private results/generation')
    return Inputs(builder, paths, state_dir)


def open_state(inputs, *, create=False, clock=None):
    cfg = inputs.builder.config
    directory = inputs.state_dir
    db, ledger_path = directory/'checkpoint.mock.sqlite3', directory/'rate-usage.mock.json'
    kw = {'use_reference_limits': cfg['provider']['name'] == 'groq'}
    if clock is not None:
        kw['clock'] = clock
    if create:
        require(not db.exists() and not ledger_path.exists(), 'Mock state already exists or is incomplete; inspect, do not reset')
        # Atomic mkdir reserves the namespace; interrupted creation requires inspection.
        directory.mkdir(parents=True, exist_ok=False)
        limiter = RateLimiter.create(cfg, ledger_path, **kw)
        return RunState.create(db, builder=inputs.builder, limiter=limiter, artifacts=inputs.artifacts,
                               **({'clock': clock} if clock else {}))
    require(db.is_file() and ledger_path.is_file(), 'Missing/incomplete mock state; do not recreate existing state')
    limiter = RateLimiter.open(cfg, ledger_path, **kw)
    return RunState.open(db, builder=inputs.builder, limiter=limiter, artifacts=inputs.artifacts,
                         **({'clock': clock} if clock else {}))


def coordinator(state, scenario='success', **kwargs):
    cfg = state.builder.config
    client = (DeepSeekClient.for_mock(cfg, mock_provider.make_deepseek_mock_transport(scenario))
              if cfg['provider']['name']=='deepseek' else
              GroqClient.for_mock(cfg, mock_provider.make_mock_sdk(scenario)))
    return RetryCoordinator(cfg, client, state.limiter, **kwargs)


def active_run(state, run_id):
    summary = state.summary()
    run = summary['runs'].get(run_id)
    require(run is not None and run['status'] == 'active', 'Expected active run')
    return run, summary


def finish(state, operation_id, coord):
    op = state.operation_summary(operation_id)
    if op['status'] in {'ready','paused'}:
        op = state.execute(operation_id, coord)
    if op['status'] == 'dto_ready':
        op = state.assemble(operation_id)
    return op


def generate_batch(state, coord, *, run_id, count=1, slot_id=None, **selection_options):
    """Stop on first non-pending outcome; no implicit regeneration or approval."""
    run, summary = active_run(state, run_id)
    require(type(count) is int and 1 <= count <= state.batch_size, 'Count must fit one review batch')
    require(slot_id is None or count == 1, 'Explicit slot requires count=1')
    require(slot_id is not None or not any(v for v in selection_options.values()), 'Selection overrides require explicit slot')
    require(not any(o['status'] in UNRESOLVED | {'fatal'} for o in summary['operations']), 'Resolve current operation before generating')
    require(summary['pending_review'] + count <= state.batch_size, 'Requested count exceeds remaining review batch capacity')
    builder = state.builder
    output = []
    for _ in range(count):
        blocked = set(state.unavailable_slots(split=run['split']))
        selector = Selector(config=builder.config, slots=builder.slots, pool=builder.pool,
                            registry=builder.registry, builder=builder.prompt_builder,
                            history=state.selection_history(split=run['split']))
        sid = slot_id or next((sid for sid, s in builder.slots.items()
                               if s['split']==run['split'] and s['status']=='unfilled' and sid not in blocked), None)
        if sid is None:
            return {'status':'no_available_slots','operations':output}
        require(sid in builder.slots and builder.slots[sid]['split']==run['split'] and sid not in blocked, 'Unknown, unavailable or wrong-split slot')
        if slot_id is None and any(o['slot_id'] == sid for o in state.summary()['operations']):
            return {'status':'regeneration_required','slot_id':sid,'operations':output}
        try:
            selection = selector.select(sid, **selection_options)
        except SelectionDeferred:
            return {'status':'selection_deferred','slot_id':sid,'operations':output}
        oid = state.prepare(run_id, selection)
        op = finish(state, oid, coord)
        output.append(op)
        if op['status'] != 'pending_review':
            return {'status':op['status'],'operations':output}
    return {'status':'batch_full' if state.summary()['pending_review']==state.batch_size else 'completed', 'operations':output}


def recover(state, oid, *, confirmed, notes):
    require(confirmed is True and bool(notes.strip()), 'Confirm stopped worker and record notes')
    op = state.operation_summary(oid)
    require(op['status']=='in_flight', 'Only interrupted in-flight operation may be recovered')
    pending = [row for row in state.limiter.attempt_index() if row['status']=='pending']
    require(not pending or (len(pending)==1 and pending[0]['operation_id']==oid and
            pending[0]['run_id']==op['run_id'] and pending[0]['request_sha256']==op['request_sha256']), 'Pending reservation does not belong to operation')
    if pending:
        state.limiter.recover_pending(confirm_no_request_in_flight=True)
    state.recover_unknown(oid, confirm_no_request_in_flight=True, notes=notes)
    return state.operation_summary(oid)


def private_export(state, oid):
    """Export only for local mock inspection, not canonical dataset or review import."""
    proposal = state.absence_proposal(oid)
    directory = state.path.parent/'absence'
    directory.mkdir(exist_ok=True)
    path = directory/f'{oid}.proposal.json'
    require(path.resolve().is_relative_to(state.path.parent), 'Export path escaped mock directory')
    payload = {'mode':'mock', 'warning':'Synthetic proposal; not gold; do not approve as real data.', **proposal}
    with path.open('x', encoding='utf-8', newline='\n') as f:
        json.dump(payload, f, ensure_ascii=False, indent=2)
        f.write('\n')
    return {'status':'mock_proposal_exported','path':str(path),'operation_id':oid}


def absence_review(state, oid, path):
    data = parse_json(path.read_text(encoding='utf-8-sig'))
    require(isinstance(data,dict) and data.get('mode')=='mock' and data.get('operation_id')==oid, 'Expected matching mock absence review')
    decision = data.get('decision')
    proposal = state.absence_proposal(oid)
    require(data.get('dto_sha256')==proposal['dto_sha256'] and data.get('request_sha256')==proposal['request_sha256'], 'Stale absence review')
    require(isinstance(data.get('reviewer_id'),str) and bool(data['reviewer_id'].strip()) and isinstance(data.get('notes'),str) and bool(data['notes'].strip()), 'Reviewer and notes required')
    if decision == 'reject':
        state.reject_absence(oid, reviewer_id=data['reviewer_id'], notes=data['notes'])
        return state.operation_summary(oid)
    require(decision=='confirm_mock' and isinstance(data.get('checked_document_ids'),list), 'Expected reject or confirm_mock and checked IDs')
    # Only a mock workflow attestation, never a real owner approval.
    check = AbsenceCheck(data['dto_sha256'], data['request_sha256'], tuple(data['checked_document_ids']),
                         data['reviewer_id'], data['notes'])
    return state.assemble(oid, absence_check=check)


def parser():
    p = argparse.ArgumentParser(description=__doc__)
    p.add_argument('--config',type=Path,default=PROJECT_ROOT/'evaluation/configs/generation-deepseek.yaml')
    sub = p.add_subparsers(dest='command',required=True)
    for name in ('init','start-run'):
        q=sub.add_parser(name); q.add_argument('--run-id',required=True); q.add_argument('--split',choices=['development','test'],default='development')
    q=sub.add_parser('run'); q.add_argument('--run-id',required=True); q.add_argument('--count',type=int,default=1); q.add_argument('--slot-id')
    q.add_argument('--language',choices=['vi','en']); q.add_argument('--difficulty',choices=['easy','medium','hard']); q.add_argument('--profile',choices=PROFILES)
    q.add_argument('--fixture-id'); q.add_argument('--target-document-id'); q.add_argument('--topic-hint',default=''); q.add_argument('--topic-reviewed',action='store_true')
    q.add_argument('--mock-scenario',choices=mock_provider.SCENARIOS,default='success')
    q=sub.add_parser('resume'); q.add_argument('--operation-id',required=True); q.add_argument('--mock-scenario',choices=mock_provider.SCENARIOS,default='success')
    q=sub.add_parser('status'); q.add_argument('--run-id')
    q=sub.add_parser('close-run'); q.add_argument('--run-id',required=True)
    q=sub.add_parser('absence-export'); q.add_argument('--operation-id',required=True)
    q=sub.add_parser('absence-review'); q.add_argument('--operation-id',required=True); q.add_argument('--review-file',required=True,type=Path)
    q=sub.add_parser('recover'); q.add_argument('--operation-id',required=True); q.add_argument('--confirm-no-request-in-flight',action='store_true'); q.add_argument('--notes',required=True)
    return p


def main(argv=None):
    args=parser().parse_args(argv)
    try:
        inputs=load_inputs(args.config)
        if args.command in {'init','start-run'}:
            require(RUN_ID.fullmatch(args.run_id) is not None, 'Invalid run ID')
        state=open_state(inputs, create=args.command=='init')
        command=args.command
        if command in {'init','start-run'}:
            state.start_run(args.run_id,split=args.split); result={'status':'run_started','run_id':args.run_id,'split':args.split}
        elif command=='run':
            result=generate_batch(state,coordinator(state,args.mock_scenario),run_id=args.run_id,count=args.count,slot_id=args.slot_id,
                **{k:getattr(args,k) for k in ('language','difficulty','profile','fixture_id','target_document_id','topic_hint','topic_reviewed')})
        elif command=='resume':
            op=state.operation_summary(args.operation_id)
            require(op['status'] in {'ready','paused','dto_ready','pending_review'}, 'Operation not resumable; inspect status')
            result=finish(state,args.operation_id,coordinator(state,args.mock_scenario))
        elif command=='status':
            result=state.summary()
            if args.run_id:
                require(args.run_id in result['runs'], 'Unknown run')
                result['usage']=state.limiter.summary(args.run_id)
        elif command=='close-run':
            state.close_run(args.run_id); result={'status':'run_closed','run_id':args.run_id}
        elif command=='absence-export':
            result=private_export(state,args.operation_id)
        elif command=='absence-review':
            path=inside(inputs.state_dir,args.review_file.resolve())
            result=absence_review(state,args.operation_id,path)
        elif command=='recover':
            result=recover(state,args.operation_id,confirmed=args.confirm_no_request_in_flight,notes=args.notes)
        print(json.dumps({**result,'mode':'mock','live_api_calls':0,'approved_slots':0},ensure_ascii=False,indent=2))
        # Controlled stops are distinguishable from successful completion.
        if result.get('status') in {'paused','selection_deferred','awaiting_absence_review','run_exhausted','retry_exhausted','impossible','candidate_rejected','no_available_slots','regeneration_required'}:
            return 2
        if result.get('status')=='fatal': return 1
        return 0
    except CLIError as exc:
        print(f'ERROR: {exc}',file=sys.stderr)
        return 1
    except Exception as exc:
        # Do not expose source text, provider body, private DTO or review notes.
        print(f'ERROR: {type(exc).__name__}; inspect private artifacts locally. No automatic reset.',file=sys.stderr)
        return 1


if __name__=='__main__':
    raise SystemExit(main())

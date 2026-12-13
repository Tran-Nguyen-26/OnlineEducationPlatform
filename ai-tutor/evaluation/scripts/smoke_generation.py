"""M4.7 controlled live smoke CLI; explicit plan, owner authorization, no gold export."""
from __future__ import annotations
import argparse
import importlib.util
import json
import os
from pathlib import Path
import sys

PROJECT_ROOT=Path(__file__).resolve().parents[2]
if str(PROJECT_ROOT) not in sys.path: sys.path.insert(0,str(PROJECT_ROOT))
from evaluation.generation import live_smoke as smoke, approval, review, candidate_quality, deduplication
from evaluation.generation.candidate_builder import AbsenceCheck
from evaluation.generation.rate_limiter import RateLimiter, RatePolicy
from evaluation.generation.retry import RetryCoordinator
from evaluation.generation.run_state import RunState, file_hash, input_fingerprint, _restore
from evaluation.scripts import generate_dataset as base
from evaluation.scripts.inspect_evidence import load_corpus
from evaluation.scripts.validate_dataset import parse_json

require=smoke.require


def read(path):
    return parse_json(path.read_text(encoding='utf-8-sig'))


def load(config, root=PROJECT_ROOT):
    root=root.resolve(); inputs=base.load_inputs(config,root=root)
    namespace = 'live-smoke-deepseek' if inputs.builder.config['provider']['name']=='deepseek' else 'live-smoke-4.7'
    inputs.state_dir=base.inside(root,Path(inputs.builder.config['paths']['run_state'])/namespace)
    require(inputs.state_dir.is_relative_to(root/'evaluation/results/generation'),'Private live smoke directory required')
    _,docs=load_corpus(inputs.artifacts['manifest'])
    inputs.artifacts.update({f'original_{did}':doc.path for did,doc in docs.items()})
    for d in inputs.builder.registry.get('documents',[]):
        did=d['document_id']
        # Core sources already tracked; fixture paths are local only.
        if did.startswith('FIX-'):
            inputs.artifacts['fixture_'+did]=(inputs.artifacts['registry'].parent/d['relative_path']).resolve()
    inputs.artifacts.update({m.__name__.rsplit('.',1)[-1]:Path(m.__file__).resolve() for m in (smoke,approval,review,candidate_quality,deduplication)})
    inputs.artifacts['smoke_cli']=Path(__file__).resolve()
    return inputs


def private(directory,path):
    p=(directory/path).resolve()
    require(p.is_relative_to(directory) and p!=directory,'File must remain inside private live-smoke directory')
    return p


def plan_files(inputs):
    d=inputs.state_dir
    return private(d,Path('plan.json')),private(d,Path('authorization.json'))


def load_authorized(inputs, *, fresh=True):
    pp,ap=plan_files(inputs); plan,auth=read(pp),read(ap)
    builder=smoke.authorize(inputs.builder,inputs.artifacts,plan,auth,fresh=fresh)
    artifacts={**inputs.artifacts,'smoke_plan':pp,'smoke_authorization':ap}
    initial={k:file_hash(p) for k,p in artifacts.items()}
    def verify_current():
        require(all(smoke._recent(auth.get(k),smoke._today()) for k in ('reviewed_at','pricing_verified_at','account_limits_verified_at')),'Live authorization expired; stop dispatch')
        require(initial=={k:file_hash(p) for k,p in artifacts.items()},'Live input or authorization changed; stop dispatch')
        require(plan['base_fingerprint']==input_fingerprint(inputs.builder,inputs.artifacts),'Live base fingerprint changed')
    return builder,artifacts,plan,auth,verify_current


def session(inputs, *, create=False, fresh=False):
    builder,artifacts,plan,auth,verify=load_authorized(inputs,fresh=fresh or create)
    d=inputs.state_dir; db=private(d,Path('checkpoint.live.sqlite3')); ledger=private(d,Path('rate-usage.live.json'))
    if create:
        require(not db.exists() and not ledger.exists(),'Live state exists or is incomplete; inspect, never recreate')
        limiter=RateLimiter.create(builder.config,ledger,mode='live')
        state=RunState.create(db,builder=builder,limiter=limiter,artifacts=artifacts,mode='live')
        state.start_run(smoke.RUN_ID,split='development')
    else:
        require(db.is_file() and ledger.is_file(),'Missing live state; no automatic reset')
        limiter=RateLimiter.open(builder.config,ledger,mode='live')
        state=RunState.open(db,builder=builder,limiter=limiter,artifacts=artifacts,mode='live')
    return smoke.SmokeSession(state,plan,auth),verify


def dispatch(session,verify,confirm):
    require(confirm is True,'Explicit --confirm-live required for every dispatch command')
    verify()
    provider=session.state.builder.config['provider']['name']
    if provider=='deepseek':
        require(bool(os.environ.get('DEEPSEEK_API_KEY','').strip()),'DEEPSEEK_API_KEY missing')
        c=smoke.AuthorizedDeepSeekClient(session.state,session.plan,session.auth,verify_current=verify)
    else:
        require(bool(os.environ.get('GROQ_API_KEY','').strip()),'GROQ_API_KEY missing')
        require(not os.environ.get('GROQ_LOG'),'Disable GROQ_LOG before live smoke')
        require(importlib.util.find_spec('groq') is not None,'Install Groq SDK first')
        c=smoke.AuthorizedGroqClient(session.state,session.plan,session.auth,verify_current=verify)
    return c,RetryCoordinator(session.state.builder.config,c,session.state.limiter)


def parser():
    p=argparse.ArgumentParser(description=__doc__)
    p.add_argument('--config',type=Path,default=PROJECT_ROOT/'evaluation/configs/generation.yaml')
    sub=p.add_subparsers(dest='command',required=True)
    q=sub.add_parser('plan');q.add_argument('--spec',type=Path)
    sub.add_parser('preflight');sub.add_parser('init');sub.add_parser('status')
    q=sub.add_parser('run');q.add_argument('--count',type=int,default=1);q.add_argument('--confirm-live',action='store_true')
    q=sub.add_parser('resume');q.add_argument('--operation-id',required=True);q.add_argument('--confirm-live',action='store_true')
    q=sub.add_parser('absence-export');q.add_argument('--operation-id',required=True);q.add_argument('--out',required=True,type=Path)
    q=sub.add_parser('absence-review');q.add_argument('--operation-id',required=True);q.add_argument('--file',required=True,type=Path);q.add_argument('--confirm-owner',action='store_true')
    q=sub.add_parser('review-export');q.add_argument('--out',required=True,type=Path);q.add_argument('--audit',required=True,type=Path)
    q=sub.add_parser('review-import');q.add_argument('--file',required=True,type=Path);q.add_argument('--adjudications',type=Path);q.add_argument('--confirm-owner',action='store_true')
    q=sub.add_parser('recover');q.add_argument('--operation-id',required=True);q.add_argument('--confirm-no-request-in-flight',action='store_true');q.add_argument('--notes',required=True)
    q=sub.add_parser('report');q.add_argument('--out',required=True,type=Path)
    return p


def main(argv=None):
    a=parser().parse_args(argv)
    try:
        inputs=load(a.config); d=inputs.state_dir; command=a.command
        if command=='plan':
            plan=smoke.make_plan(inputs.builder,inputs.artifacts,read(a.spec) if a.spec else None)
            d.mkdir(parents=True,mode=0o700,exist_ok=False)
            pp,ap=plan_files(inputs);smoke._write(pp,plan);smoke._write(ap,smoke.authorization_template(plan))
            result={'status':'plan_created','candidate_cap':plan['candidate_cap'],'documents':list(plan['documents']),'plan_sha256':smoke.content_hash(plan),'live_api_calls':0}
        elif command=='preflight':
            builder,_,plan,auth,_=load_authorized(inputs)
            policy=RatePolicy.from_config(builder.config,mode='live')
            estimates=smoke.budget_preflight(builder,plan,policy)
            result={'status':'owner_attested_preflight_pass','effective_limits':policy.limits,'candidate_cap':plan['candidate_cap'],'budget':estimates,'provider':builder.config['provider']['name'],'live_api_calls':0}
        else:
            s,verify=session(inputs,create=command=='init'); state=s.state
            if command=='init': result={'status':'live_checkpoint_initialized','live_api_calls':0}
            elif command in {'run','resume'}:
                if command=='resume':
                    op=state.operation_summary(a.operation_id)
                    if op['status']=='dto_ready': result=state.assemble(a.operation_id);print(json.dumps(result,ensure_ascii=False,indent=2));return 0
                    if op['status'] not in {'ready','paused'}: result=op;print(json.dumps(result,ensure_ascii=False,indent=2));return 0
                c,coord=dispatch(s,verify,a.confirm_live)
                try:
                    result={'operations':s.advance(coord,count=a.count)} if command=='run' else s.finish(a.operation_id,coord)
                finally: c.close()
            elif command=='status': result={'state':state.summary(),'smoke':s.report()}
            elif command=='report': result=s.report();smoke._write(private(d,a.out),result)
            elif command=='review-export': result=s.export_review(private(d,a.out),private(d,a.audit))
            elif command=='review-import': result=s.import_review(private(d,a.file),confirm_owner=a.confirm_owner,adjudications=read(private(d,a.adjudications)) if a.adjudications else None)
            elif command=='absence-export':
                proposal=state.absence_proposal(a.operation_id);smoke._write(private(d,a.out),proposal);result={'status':'absence_exported','operation_id':a.operation_id}
            elif command=='absence-review':
                r=read(private(d,a.file)); proposal=state.absence_proposal(a.operation_id)
                require(a.confirm_owner and r.get('reviewer_id')==s.auth['owner_id'] and r.get('operation_id')==a.operation_id and r.get('dto_sha256')==proposal['dto_sha256'] and r.get('request_sha256')==proposal['request_sha256'] and smoke._text(r.get('notes')),'Stale or missing owner absence review')
                if r.get('decision')=='rejected': state.reject_absence(a.operation_id,reviewer_id=r['reviewer_id'],notes=r['notes']);result=state.operation_summary(a.operation_id)
                else:
                    require(r.get('decision')=='confirmed' and isinstance(r.get('checked_document_ids'),list),'Expected full scope confirmation')
                    result=state.assemble(a.operation_id,absence_check=AbsenceCheck(r['dto_sha256'],r['request_sha256'],tuple(r['checked_document_ids']),r['reviewer_id'],r['notes']))
            elif command=='recover': result=base.recover(state,a.operation_id,confirmed=a.confirm_no_request_in_flight,notes=a.notes)
        print(json.dumps(result,ensure_ascii=False,indent=2))
        if command in {'run','resume'}:
            statuses=[o['status'] for o in result.get('operations',[])] if command=='run' else [result['status']]
            if any(x=='fatal' for x in statuses): return 1
            if any(x!='pending_review' for x in statuses): return 2
        return 0
    except smoke.SmokeError as exc:
        print('ERROR: '+str(exc),file=sys.stderr);return 1
    except Exception as exc:
        print(f'ERROR: {type(exc).__name__}; inspect private state, never reset quota.',file=sys.stderr);return 1


if __name__=='__main__': raise SystemExit(main())

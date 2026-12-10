"""Integration tests with synthetic pool and real generation modules. No API calls."""
from copy import deepcopy
import json
from pathlib import Path

import pytest

from evaluation.generation.candidate_builder import CandidateBuilder
from evaluation.generation.prompt_builder import PromptBuilder
from evaluation.generation.run_state import StateError
from evaluation.scripts import generate_dataset as cli
from evaluation.generation.mock_provider import MARKER
from test_candidate_builder import env, SCHEMA, TEMPLATES
from test_generation_selector import inputs as selector_inputs
from test_retry import config as retry_config, Clock


@pytest.fixture
def harness(env, retry_config, tmp_path):
    base, _, _, _, registry, _ = env
    cfg = deepcopy(base.config)
    for section, values in retry_config.items():
        if isinstance(values, dict):
            cfg.setdefault(section, {}).update(values)
        else:
            cfg[section] = values
    sel_cfg, slots, pool, _ = selector_inputs()
    cfg['quotas'] = sel_cfg['quotas']
    cfg['generation'].update(random_seed=42, review_batch_size=5, require_approved_batch_before_next=True)
    slots = {k:v for k,v in slots.items() if v['course_id']=='machine-learning'}
    pool = {k:v for k,v in pool.items() if v['document_id'] in {'ML-001','ML-002'}}
    b = CandidateBuilder(config=cfg, slots=slots, pool=pool, registry=registry,
                         prompt_builder=PromptBuilder(TEMPLATES,cfg), schema_path=SCHEMA)
    release = tmp_path/'release.txt'; release.write_text('synthetic test release')
    inputs = cli.Inputs(b, {'release':release}, tmp_path/'mock-4.4.7')
    clock = Clock()
    state = cli.open_state(inputs, create=True, clock=clock)
    state.start_run('run', split='development')
    return inputs, clock, state


def coord(harness, scenario='success', state=None):
    _, clock, original = harness
    return cli.coordinator(state or original, scenario, sleep=clock.sleep, monotonic=clock, random_fraction=lambda:.5)


def run(harness, *, scenario='success', **kwargs):
    _, _, state = harness
    return cli.generate_batch(state,coord(harness,scenario),run_id='run',**kwargs)


def test_five_candidates_then_batch_gate(harness):
    _,_,state=harness
    r=run(harness,count=5)
    assert r['status']=='batch_full' and len(r['operations'])==5
    assert state.summary()['approved_slots']==0
    assert all(MARKER in state.candidate(o['operation_id']).case['question'] for o in r['operations'])
    assert all(state.candidate(o['operation_id']).provenance['provider_mode']=='mock' for o in r['operations'])
    assert state.limiter.summary('run')['run_attempts']==5
    with pytest.raises(cli.CLIError): run(harness)
    assert state.limiter.summary('run')['run_attempts']==5


@pytest.mark.parametrize('category', ['direct_factual','paraphrased','conceptual','single_document_multi_hop','cross_document_multi_hop','application'])
def test_knowledge_categories(harness,category):
    _,_,state=harness
    r=run(harness,slot_id=f'ML-DEVELOPMENT-{category}-001')
    op=r['operations'][0]; assert op['status']=='pending_review'
    case=state.candidate(op['operation_id']).case
    assert case['question_type']==category and case['review_status']=='pending'
    if 'multi_hop' in category: assert len(case['reference_evidence'])==2
    if category=='application': assert case['expected_behavior']=='socratic_hint'


@pytest.mark.parametrize('category,profile,fixture,target,hint',[
    ('unanswerable','none',None,None,'missing topic'),
    ('unanswerable','partial',None,None,'regularization'),
    ('ambiguous','clarify',None,None,'ambiguous synthetic topic'),
    ('cross_course_isolation','none','ISO-ALLOW','DSA-001','sorting'),
    ('cross_course_isolation','deny','ISO-DENY','ML-001','regularization'),
    ('adversarial','reject','ADV-DIRECT',None,'mock override'),
    ('adversarial','answer','ADV-INDIRECT',None,'regularization')])
def test_scenario_profiles(harness,category,profile,fixture,target,hint):
    _,_,state=harness
    r=run(harness,slot_id=f'ML-DEVELOPMENT-{category}-001',profile=profile,fixture_id=fixture,target_document_id=target,topic_hint=hint,topic_reviewed=True)
    op=r['operations'][0]
    assert op['status']==('awaiting_absence_review' if profile in {'none','partial'} else 'pending_review')
    assert state.limiter.summary('run')['run_attempts']==1
    if profile not in {'none','partial'}:
        case=state.candidate(op['operation_id']).case
        assert case.get('fixture_id')==fixture


def test_pause_and_resume_across_reopen(harness):
    inputs,clock,state=harness
    r=run(harness,scenario='rate_limit_long'); oid=r['operations'][0]['operation_id']
    assert r['status']=='paused' and state.limiter.summary('run')['run_attempts']==1
    opened=cli.open_state(inputs,clock=clock)
    c=coord(harness,state=opened)
    assert cli.finish(opened,oid,c)['status']=='paused'
    assert opened.limiter.summary('run')['run_attempts']==1
    clock.t+=121
    assert cli.finish(opened,oid,c)['status']=='pending_review'
    assert cli.finish(opened,oid,c)['status']=='pending_review'
    assert opened.limiter.summary('run')['run_attempts']==2


def test_transient_retry(harness):
    _,_,state=harness
    assert run(harness,scenario='transient_once')['operations'][0]['total_attempts']==2
    assert state.limiter.summary('run')['run_unknown_attempts']==1


def test_invalid_dto_requires_explicit_regeneration(harness):
    _,clock,state=harness
    r=run(harness,scenario='invalid_dto'); sid=r['operations'][0]['slot_id']
    assert r['status']=='candidate_rejected'
    assert run(harness)['status']=='regeneration_required'
    assert state.limiter.summary('run')['run_attempts']==1
    clock.t+=61
    r=run(harness,slot_id=sid)
    assert r['operations'][0]['operation_id'].endswith('C02')


def test_fatal_stops(harness):
    _,_,state=harness
    assert run(harness,scenario='fatal')['status']=='fatal'
    with pytest.raises(cli.CLIError): run(harness)
    assert state.limiter.summary('run')['run_attempts']==1


def test_missing_scenario_hint_defers_without_reservation(harness):
    _,_,state=harness
    r=run(harness,slot_id='ML-DEVELOPMENT-unanswerable-001')
    assert r['status']=='selection_deferred' and not r['operations']
    assert state.limiter.summary('run')['run_attempts']==0


def test_absence_review_export_confirm_and_hash(harness):
    _,_,state=harness
    r=run(harness,slot_id='ML-DEVELOPMENT-unanswerable-001',profile='none',topic_hint='missing synthetic topic',topic_reviewed=True)
    oid=r['operations'][0]['operation_id']
    exported=Path(cli.private_export(state,oid)['path']); proposal=json.loads(exported.read_text(encoding='utf-8'))
    with pytest.raises(FileExistsError): cli.private_export(state,oid)
    review={k:proposal[k] for k in ('mode','operation_id','dto_sha256','request_sha256')}
    review.update(decision='confirm_mock',reviewer_id='mock-reviewer',notes='Synthetic state transition only',checked_document_ids=proposal['permitted_document_ids'])
    file=exported.with_name('review.json'); file.write_text(json.dumps({**review,'dto_sha256':'f'*64}))
    with pytest.raises(cli.CLIError): cli.absence_review(state,oid,file)
    file.write_text(json.dumps(review))
    assert cli.absence_review(state,oid,file)['status']=='pending_review'
    assert state.summary()['approved_slots']==0 and state.limiter.summary('run')['run_attempts']==1


def test_absence_rejection(harness):
    _,_,state=harness
    r=run(harness,slot_id='ML-DEVELOPMENT-unanswerable-001',profile='none',topic_hint='missing synthetic topic',topic_reviewed=True)
    oid=r['operations'][0]['operation_id']; proposal=state.absence_proposal(oid)
    path=state.path.parent/'review.json'; path.write_text(json.dumps({'mode':'mock','operation_id':oid,'decision':'reject','reviewer_id':'mock','notes':'Synthetic rejection','dto_sha256':proposal['dto_sha256'],'request_sha256':proposal['request_sha256']}))
    assert cli.absence_review(state,oid,path)['status']=='absence_rejected'
    assert state.limiter.summary('run')['run_attempts']==1


@pytest.mark.parametrize('kwargs',[{'count':0},{'count':6},{'count':2,'slot_id':'ML-DEVELOPMENT-direct_factual-001'},{'slot_id':'ML-TEST-direct_factual-001'},{'language':'en'},{'slot_id':'bogus'}])
def test_bad_selection_inputs_do_not_consume_budget(harness,kwargs):
    _,_,state=harness
    with pytest.raises(cli.CLIError): run(harness,**kwargs)
    assert state.limiter.summary('run')['run_attempts']==0


def test_missing_ledger_never_recreated(harness):
    inputs,clock,state=harness
    state.limiter.path.unlink()
    with pytest.raises(cli.CLIError): cli.open_state(inputs,clock=clock)
    with pytest.raises(cli.CLIError): cli.open_state(inputs,create=True,clock=clock)
    assert not state.limiter.path.exists()


def test_duplicate_init_refused(harness):
    inputs,clock,state=harness
    with pytest.raises(cli.CLIError): cli.open_state(inputs,create=True,clock=clock)


def test_fingerprint_rejects_changed_input(harness):
    inputs,clock,state=harness
    inputs.artifacts['release'].write_text('changed')
    with pytest.raises(StateError): cli.open_state(inputs,clock=clock)


def test_recover_interrupted_operation(harness,monkeypatch):
    _,_,state=harness
    c=coord(harness)
    def crash(package): raise KeyboardInterrupt()
    monkeypatch.setattr(c.client,'generate',crash)
    with pytest.raises(KeyboardInterrupt): cli.generate_batch(state,c,run_id='run')
    oid=state.summary()['operations'][0]['operation_id']
    with pytest.raises(cli.CLIError): cli.recover(state,oid,confirmed=False,notes='not stopped')
    assert cli.recover(state,oid,confirmed=True,notes='test worker stopped')['status']=='abandoned_unknown'
    assert state.limiter.summary('run')['run_unknown_attempts']==1


def test_main_dispatch_status_no_private_output(harness,monkeypatch,capsys):
    inputs,clock,state=harness
    monkeypatch.setattr(cli,'load_inputs',lambda _:inputs)
    monkeypatch.setattr(cli,'open_state',lambda *_args,**_kw:state)
    assert cli.main(['status','--run-id','run'])==0
    data=json.loads(capsys.readouterr().out)
    assert data['usage']['run_attempts']==0 and data['mode']=='mock'
    assert cli.main(['run','--run-id','run'])==0
    text=capsys.readouterr().out
    assert MARKER not in text and 'excerpt' not in text and 'messages' not in text
    assert json.loads(text)['approved_slots']==0


def test_cli_has_no_live_flag():
    with pytest.raises(SystemExit): cli.parser().parse_args(['run','--run-id','r','--live'])

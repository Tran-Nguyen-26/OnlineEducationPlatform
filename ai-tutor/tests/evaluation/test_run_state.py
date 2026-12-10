"""M4.4.6: synthetic fixtures + real offline modules, no network."""
from copy import deepcopy
from dataclasses import replace
import json
import sqlite3

import pytest

from evaluation.generation.run_state import RunState, StateError
from evaluation.generation.candidate_builder import AbsenceCheck, content_hash
from evaluation.generation.rate_limiter import RateLimiter
from evaluation.generation.selector import Selection
from test_candidate_builder import env, prepare, check_absence
from test_retry import config as retry_config, setup, completion, http_error, Clock


@pytest.fixture
def world(env, retry_config, tmp_path):
    cb, pb, slots, pool, registry, docs = env
    for section, values in retry_config.items():
        if isinstance(values, dict):
            cb.config.setdefault(section, {}).update(values)
        else:
            cb.config[section] = values
    cb.config['generation'].update(review_batch_size=5, require_approved_batch_before_next=True)
    clock = Clock()
    ledger = RateLimiter.create(cb.config, tmp_path/'usage.json', use_reference_limits=True, clock=clock)
    source = tmp_path/'release.txt'; source.write_text('synthetic release')
    kw = dict(builder=cb, limiter=ledger, artifacts={'release':source}, clock=clock)
    db = tmp_path/'state.sqlite3'
    state = RunState.create(db, **kw)
    state.start_run('run')
    return env, cb.config, ledger, clock, state, db, kw


def launch(world, selection=None, effects=None, *, run='run'):
    env, cfg, ledger, clock, state, db, kw = world
    s, _ = prepare(env) if selection is None else (selection, None)
    c, _, _, call = setup(cfg, db.parent, effects or [completion(s.package)], clock=clock, ledger=ledger)
    return state.prepare(run,s), c, call


def selection_with_hint(env, hint, *, cat='direct_factual', profile='answer', indices=(0,), split='development'):
    s, _ = prepare(env,cat,profile,indices=indices,split=split)
    cb,pb,slots,pool,registry,_=env; p=s.package
    new=pb.build(slot=slots[p.slot_id],evidence=[pool[x[0]] for x in p.selected_evidence], registry=registry,
        language=p.language,difficulty=p.target_difficulty,profile=p.profile,fixture_id=p.fixture_id,topic_hint=hint)
    return replace(s,package=new)


def test_success_checkpoint_and_assemble_after_restart(world):
    env,cfg,ledger,clock,state,db,kw=world
    oid,c,call=launch(world)
    assert state.execute(oid,c)['status']=='dto_ready'
    assert call.call_count==1
    reopened=RunState.open(db,**kw)
    assert reopened.assemble(oid)['status']=='pending_review'
    candidate=reopened.candidate(oid)
    assert candidate.case['id']==oid and candidate.case['review_status']=='pending'
    assert candidate.provenance['candidate_sha256']==content_hash(candidate.case)
    assert reopened.assemble(oid)['candidate_sha256']==candidate.provenance['candidate_sha256']
    with pytest.raises(StateError): reopened.execute(oid,c)
    assert call.call_count==1 and ledger.summary('run')['run_attempts']==1
    assert reopened.summary()['approved_slots']==0


def test_pause_resume_retains_identity_and_retry_count(world):
    env,cfg,ledger,clock,state,db,kw=world
    s,_=prepare(env); oid,c,call=launch(world,s,[http_error(429,{'retry-after':'120'}),completion(s.package)])
    out=state.execute(oid,c)
    assert out['status']=='paused' and out['total_attempts']==1
    reopened=RunState.open(db,**kw)
    assert reopened.execute(oid,c)['status']=='paused' and call.call_count==1
    clock.t+=121
    assert reopened.execute(oid,c)['status']=='dto_ready' and call.call_count==2
    assert reopened.assemble(oid)['total_attempts']==2
    assert reopened.candidate(oid).case['id'].endswith('C01')


def test_absence_saved_dto_review_after_restart(world):
    env,cfg,ledger,clock,state,db,kw=world
    s,_=prepare(env,'unanswerable','none',indices=())
    # completion helper assumes evidence; build raw from a grounded synthetic response then replace content.
    ground,_=prepare(env)
    raw=completion(ground.package,content=json.dumps({'question':'Unknown synthetic topic?', 'answerability_notes':'Proposed absence.'}))
    oid,c,call=launch(world,s,[raw]); assert state.execute(oid,c)['status']=='dto_ready'
    assert state.assemble(oid)['status']=='awaiting_absence_review'
    opened=RunState.open(db,**kw); proposal=opened.absence_proposal(oid)
    check=AbsenceCheck(proposal['dto_sha256'],proposal['request_sha256'],tuple(proposal['permitted_document_ids']),'reviewer','All synthetic permitted docs inspected.')
    with pytest.raises(ValueError): opened.assemble(oid,absence_check=replace(check,dto_sha256='f'*64))
    assert opened.operation_summary(oid)['status']=='awaiting_absence_review'
    assert opened.assemble(oid,absence_check=check)['status']=='pending_review'
    assert opened.candidate(oid).case['checked_document_ids']==proposal['permitted_document_ids']
    assert call.call_count==1


def test_absence_rejected_and_new_candidate(world):
    env,cfg,ledger,clock,state,db,kw=world
    s,_=prepare(env,'unanswerable','none',indices=()); g,_=prepare(env)
    raw=completion(g.package,content=json.dumps({'question':'Unknown?', 'answerability_notes':'Not covered.'}))
    oid,c,call=launch(world,s,[raw]); state.execute(oid,c); state.assemble(oid)
    state.reject_absence(oid,reviewer_id='owner',notes='Answer exists.')
    assert state.operation_summary(oid)['status']=='absence_rejected'
    s2=selection_with_hint(env,'Different reviewed topic',cat='unanswerable',profile='none',indices=())
    assert state.prepare('run',s2).endswith('C02')


@pytest.mark.parametrize('status,expected',[(400,'fatal'),(401,'fatal'),(403,'fatal'),(404,'fatal')])
def test_fatal_not_replayed(world,status,expected):
    env,cfg,ledger,clock,state,db,kw=world
    oid,c,call=launch(world,effects=[http_error(status)])
    assert state.execute(oid,c)['status']==expected
    with pytest.raises(StateError): state.execute(oid,c)
    with pytest.raises(StateError): state.prepare('run',selection_with_hint(env,'different'))
    assert call.call_count==1


def test_candidate_reject_regenerate_cap_and_identity(world):
    env,cfg,ledger,clock,state,db,kw=world
    for n in range(1,4):
        s=selection_with_hint(env,f'topic {n}')
        oid,c,call=launch(world,s,[completion(s.package,content='{')])
        assert oid.endswith(f'C{n:02}') and state.execute(oid,c)['status']=='candidate_rejected'
    with pytest.raises(StateError,match='cap'): state.prepare('run',selection_with_hint(env,'topic 4'))
    state.close_run('run'); state.start_run('run2')
    with pytest.raises(StateError,match='cap'): state.prepare('run2',selection_with_hint(env,'topic 4'))


def test_identical_prompt_regeneration_has_independent_retry_cap(world):
    env,cfg,ledger,clock,state,db,kw=world
    s,_=prepare(env)
    oid,c,call=launch(world,s,[completion(s.package,content='{')]); state.execute(oid,c)
    oid2,c2,call2=launch(world,s,[completion(s.package)]); assert oid2.endswith('C02')
    assert state.execute(oid2,c2)['status']=='dto_ready'
    assert ledger.request_attempt_count('run',s.package.request_sha256,operation_id=oid)==1
    assert ledger.request_attempt_count('run',s.package.request_sha256,operation_id=oid2)==1
    assert ledger.request_attempt_count('run',s.package.request_sha256)==2
    assert ledger.summary('run')['run_attempts']==2


def test_crash_after_reserve_requires_manual_recovery(world,monkeypatch):
    env,cfg,ledger,clock,state,db,kw=world
    oid,c,call=launch(world)
    def crash(package): raise KeyboardInterrupt()
    monkeypatch.setattr(c.client,'generate',crash)
    with pytest.raises(KeyboardInterrupt): state.execute(oid,c)
    assert ledger.summary('run')['pending']==1
    opened=RunState.open(db,**kw)
    assert opened.operation_summary(oid)['status']=='in_flight'
    with pytest.raises(StateError): opened.execute(oid,c)
    with pytest.raises(StateError): opened.recover_unknown(oid,confirm_no_request_in_flight=True,notes='old worker stopped')
    ledger.recover_pending(confirm_no_request_in_flight=True)
    with pytest.raises(StateError): opened.recover_unknown(oid,confirm_no_request_in_flight=False,notes='no')
    opened.recover_unknown(oid,confirm_no_request_in_flight=True,notes='old worker verified stopped')
    assert opened.operation_summary(oid)['status']=='abandoned_unknown'
    assert ledger.summary('run')['run_unknown_attempts']==1 and call.call_count==0


def test_crash_after_settled_response_does_not_replay(world,monkeypatch):
    env,cfg,ledger,clock,state,db,kw=world
    oid,c,call=launch(world)
    original=c.execute
    def crash(rid,package,**kwargs):
        original(rid,package,**kwargs)
        raise KeyboardInterrupt()
    monkeypatch.setattr(c,'execute',crash)
    with pytest.raises(KeyboardInterrupt): state.execute(oid,c)
    assert call.call_count==1 and ledger.summary('run')['pending']==0
    opened=RunState.open(db,**kw)
    with pytest.raises(StateError): opened.execute(oid,c)
    opened.recover_unknown(oid,confirm_no_request_in_flight=True,notes='result not durably stored')
    assert opened.operation_summary(oid)['total_attempts']==1
    assert call.call_count==1


def test_build_failure_preserves_dto(world,monkeypatch):
    env,cfg,ledger,clock,state,db,kw=world
    oid,c,call=launch(world); state.execute(oid,c)
    cb=env[0]; orig=cb.build
    def fail(*args,**kwargs): raise ValueError('synthetic assembly failure')
    monkeypatch.setattr(cb,'build',fail)
    with pytest.raises(ValueError): state.assemble(oid)
    assert state.operation_summary(oid)['status']=='dto_ready'
    monkeypatch.setattr(cb,'build',orig)
    assert state.assemble(oid)['status']=='pending_review' and call.call_count==1


def test_private_summary_and_no_raw_prompt_persistence(world):
    env,cfg,ledger,clock,state,db,kw=world
    oid,c,call=launch(world); state.execute(oid,c); state.assemble(oid)
    assert 'PRIVATE_' not in json.dumps(state.summary())
    with sqlite3.connect(db) as conn: raw=conn.execute('select payload from checkpoint').fetchone()[0]
    assert 'PRIVATE_QUESTION' in raw and 'PRIVATE_ANSWER' in raw
    assert 'AUTHORING INPUT (JSON' not in raw and 'CATEGORY INSTRUCTIONS' not in raw
    assert 'messages' not in json.loads(raw)['operations'][oid]['recipe']
    x=state.candidate(oid); x.case['question']='mutated'
    assert state.candidate(oid).case['question']!='mutated'


def test_batch_gate_and_split(world):
    env,cfg,ledger,clock,state,db,kw=world
    s,_=prepare(env,split='test')
    with pytest.raises(StateError): state.prepare('run',s)
    for cat in ('direct_factual','paraphrased','conceptual','application','single_document_multi_hop'):
        s,_=prepare(env,cat,indices=(0,1) if cat=='single_document_multi_hop' else (0,))
        data={'question':'Synthetic?', 'reference_answer':'Synthetic.', 'key_points':[{'text':'Point','pool_ids':[pid for pid,_ in s.package.selected_evidence],'alternative_pool_sets':[]}]}
        oid,c,call=launch(world,s,[completion(s.package,content=json.dumps(data))]); state.execute(oid,c); state.assemble(oid)
    assert state.summary()['pending_review']==5
    s,_=prepare(env,'cross_document_multi_hop',indices=(0,2))
    with pytest.raises(StateError,match='batch full'): state.prepare('run',s)
    state.close_run('run')
    with pytest.raises(StateError,match='Unresolved batch'): state.start_run('another')


@pytest.mark.parametrize('mutation',['config','pool','registry','slots','artifact'])
def test_fingerprint_changes_block_resume(world,mutation):
    env,cfg,ledger,clock,state,db,kw=world
    cb=env[0]
    if mutation=='artifact': kw['artifacts']['release'].write_text('changed')
    elif mutation=='config': cfg['generation']['max_candidate_attempts_per_slot']=4
    elif mutation=='pool': next(iter(cb.pool.values()))['excerpt']='changed'
    elif mutation=='registry': cb.registry['version']='changed'
    elif mutation=='slots': next(iter(cb.slots.values()))['status']='changed'
    with pytest.raises(StateError): state.summary()
    with pytest.raises(StateError): RunState.open(db,**kw)


def test_missing_database_and_duplicate_create(world):
    env,cfg,ledger,clock,state,db,kw=world
    with pytest.raises(StateError): RunState.create(db,**kw)
    with pytest.raises(StateError): RunState.open(db.parent/'missing.sqlite3',**kw)
    assert not (db.parent/'missing.sqlite3').exists()


def test_corrupt_checkpoint(world):
    env,cfg,ledger,clock,state,db,kw=world
    with sqlite3.connect(db) as conn: conn.execute("update checkpoint set payload='{}'")
    with pytest.raises(StateError): RunState.open(db,**kw)


def test_rate_ledger_mismatch(world):
    env,cfg,ledger,clock,state,db,kw=world
    oid,c,call=launch(world); state.execute(oid,c)
    ledger.path.unlink()
    RateLimiter.create(cfg,ledger.path,use_reference_limits=True,clock=clock)
    with pytest.raises(StateError,match='mismatch'): RunState.open(db,**kw)


def test_out_of_band_attempt_detected(world):
    env,cfg,ledger,clock,state,db,kw=world
    ledger.reserve('run',request_sha256='f'*64,estimated_prompt_tokens=1000)
    with pytest.raises(StateError,match='Untracked'): RunState.open(db,**kw)


def test_wrong_ledger_path(world):
    env,cfg,ledger,clock,state,db,kw=world
    other=RateLimiter.create(cfg,db.parent/'other.json',use_reference_limits=True,clock=clock)
    with pytest.raises(StateError): RunState.open(db,**{**kw,'limiter':other})


def test_pending_slot_cannot_be_allocated_again(world):
    env,cfg,ledger,clock,state,db,kw=world
    oid,c,call=launch(world); state.execute(oid,c); state.assemble(oid)
    with pytest.raises(StateError): state.prepare('run',selection_with_hint(env,'different'))
    assert state.summary()['pending_review']==1


def test_only_one_unresolved_operation_and_close_guard(world):
    env,cfg,ledger,clock,state,db,kw=world
    oid,c,call=launch(world); s,_=prepare(env,'conceptual')
    with pytest.raises(StateError): state.prepare('run',s)
    with pytest.raises(StateError): state.close_run('run')
    with pytest.raises(StateError): state.start_run('another')


def test_two_handles_cannot_claim_same_operation(world,monkeypatch):
    env,cfg,ledger,clock,state,db,kw=world
    oid,c,call=launch(world); other=RunState.open(db,**kw)
    original=c.execute
    def try_second(rid,package,**kwargs):
        with pytest.raises(StateError): other.execute(oid,c)
        return original(rid,package,**kwargs)
    monkeypatch.setattr(c,'execute',try_second)
    assert state.execute(oid,c)['status']=='dto_ready' and call.call_count==1


def test_operation_id_cannot_change_request_hash(world):
    from evaluation.generation.rate_limiter import LedgerError
    env,cfg,ledger,clock,state,db,kw=world
    oid,c,call=launch(world);state.execute(oid,c)
    with pytest.raises(LedgerError,match='different request'):
        ledger.reserve('run',request_sha256='f'*64,estimated_prompt_tokens=1000,operation_id=oid)


def test_retry_exhaustion_then_identical_prompt_regeneration(world):
    env,cfg,ledger,clock,state,db,kw=world
    s,_=prepare(env)
    oid,c,call=launch(world,s,[http_error(503)]*4)
    # Each invocation has its own inline wait budget. Advance fake time if paused.
    out=state.execute(oid,c)
    for _ in range(4):
        if out['status']!='paused': break
        clock.t+=61
        out=state.execute(oid,c)
    assert out['status']=='retry_exhausted' and out['total_attempts']==4
    oid2,c2,call2=launch(world,s,[completion(s.package)])
    clock.t+=61
    assert state.execute(oid2,c2)['status']=='dto_ready' and call2.call_count==1
    assert ledger.summary('run')['run_attempts']==5


def test_history_and_unavailable_are_split_specific(world):
    env,cfg,ledger,clock,state,db,kw=world
    oid,c,call=launch(world)
    history=state.selection_history(split='development')
    assert len(history)==1 and history[0]['slot_id']==oid.rsplit('-C',1)[0]
    assert 'messages' not in history[0] and state.selection_history(split='test')==[]
    assert state.unavailable_slots(split='development')==(history[0]['slot_id'],)
    assert state.unavailable_slots(split='test')==()


def test_run_exhaustion_blocks_new_operations(tmp_path,env,retry_config):
    cb=env[0]
    for section,values in retry_config.items():
        if isinstance(values,dict): cb.config.setdefault(section,{}).update(values)
        else: cb.config[section]=values
    cb.config['generation'].update(review_batch_size=5,require_approved_batch_before_next=True,max_provider_attempts_per_run=1)
    clock=Clock(); ledger=RateLimiter.create(cb.config,tmp_path/'usage.json',use_reference_limits=True,clock=clock)
    state=RunState.create(tmp_path/'state.sqlite3',builder=cb,limiter=ledger,clock=clock)
    state.start_run('run');s,_=prepare(env)
    c,_,_,call=setup(cb.config,tmp_path,[http_error(503)],clock=clock,ledger=ledger)
    oid=state.prepare('run',s);assert state.execute(oid,c)['status']=='run_exhausted'
    assert state.summary()['runs']['run']['status']=='exhausted'
    with pytest.raises(StateError): state.prepare('run',s)
    state.close_run('run');state.start_run('run2')
    assert state.prepare('run2',s).endswith('C02')


def test_wrong_coordinator_configuration(world):
    env,cfg,ledger,clock,state,db,kw=world
    oid,c,call=launch(world); c.client._config['provider']['temperature']=0.7
    with pytest.raises(StateError,match='configuration'): state.execute(oid,c)
    assert state.operation_summary(oid)['status']=='ready' and call.call_count==0


def test_legacy_reservation_missing_operation_id_can_settle(world):
    from dataclasses import asdict
    from evaluation.generation.rate_limiter import _digest
    from evaluation.generation.llm_client import AttemptMetadata, TokenUsage, MODEL
    env,cfg,ledger,clock,state,db,kw=world
    r=ledger.reserve('legacy',request_sha256='a'*64,estimated_prompt_tokens=1000)
    envelope=json.loads(ledger.path.read_text());payload=envelope['payload']
    payload['attempts'][0]['reservation'].pop('operation_id')
    envelope['sha256']=_digest(payload);ledger.path.write_text(json.dumps(envelope))
    metadata=AttemptMetadata('synthetic','a'*64,'b'*64,MODEL,1000,1800,.1,200,'req','comp','stop',{},TokenUsage(100,50,150))
    ledger.settle(r,metadata)
    assert ledger.request_attempt_count('legacy','a'*64)==1
    assert ledger.attempt_index()[0]['operation_id'] is None

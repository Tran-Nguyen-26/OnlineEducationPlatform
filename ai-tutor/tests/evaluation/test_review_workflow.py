"""Offline review workflow tests against the real frozen-schema validator."""
from copy import deepcopy
import csv
import json
from pathlib import Path
from types import SimpleNamespace

import pytest
from evaluation.generation.review import ReviewWorkflow, ReviewError, FIELDS, CHECKS, display, read_csv
from evaluation.generation.approval import finalize_live_batch
from evaluation.generation.candidate_builder import BuiltCandidate, content_hash
from evaluation.generation.candidate_quality import audit_candidates
from evaluation.generation.rate_limiter import RateLimiter
from evaluation.generation.run_state import RunState
from evaluation.scripts import review_dataset as review_cli
from test_candidate_builder import env, prepare
from test_candidate_quality import quality
from test_retry import config as retry_config, Clock, setup, completion


@pytest.fixture
def review_world(env,quality,retry_config,tmp_path):
    _,_,_,b,artifacts=quality
    for section,values in retry_config.items():
        if isinstance(values,dict): b.config.setdefault(section,{}).update(values)
        else: b.config[section]=values
    b.config['generation'].update(review_batch_size=5,require_approved_batch_before_next=True)
    clock=Clock(); ledger=RateLimiter.create(b.config,tmp_path/'rate.json',use_reference_limits=True,clock=clock)
    state=RunState.create(tmp_path/'checkpoint.sqlite3',builder=b,limiter=ledger,artifacts=artifacts,clock=clock)
    state.start_run('run')
    review=ReviewWorkflow(state,artifacts=artifacts,private_dir=tmp_path)
    return env,review,state,clock,tmp_path


def generate(w,*,cat='direct_factual',question='[MOCK ONLY] Explain alpha principle.',indices=(0,)):
    env,r,s,clock,root=w
    selection,_=prepare(env,cat=cat,indices=indices)
    data={'question':question,'reference_answer':'Alpha principle.','key_points':[{'text':'Alpha principle.','pool_ids':[selection.package.selected_evidence[0][0]],'alternative_pool_sets':[]}]}
    coord,_,_,call=setup(s.builder.config,root,[completion(selection.package,content=json.dumps(data))],clock=clock,ledger=s.limiter)
    oid=s.prepare('run',selection); s.execute(oid,coord); s.assemble(oid)
    assert call.call_count==1
    return oid


def csv_rows(w,name='review.csv'):
    _,r,_,_,root=w; path=root/name; r.export(path)
    return path,read_csv(path)


def write(path,rows):
    with path.open('w',encoding='utf-8-sig',newline='') as f:
        writer=csv.DictWriter(f,fieldnames=FIELDS);writer.writeheader();writer.writerows(rows)


def decide(row,choice='approved'):
    row.update(decision=choice,reviewer_id='owner',notes='Reviewed synthetic case.')
    if choice=='approved': row.update(dict.fromkeys(CHECKS,'yes'))
    return row


def apply(r,path,**kwargs):
    return r.import_decisions(path,owner_id='owner',confirm_owner=True,**kwargs)


def test_review_export_import_no_gold_no_api(review_world):
    w=review_world; _,r,s,clock,root=w; oid=generate(w)
    path,rows=csv_rows(w); assert path.read_bytes().startswith(b'\xef\xbb\xbf')
    assert rows[0]['case_id']==oid and rows[0]['question'].startswith('[MOCK ONLY]')
    assert 'Alpha principle.' in rows[0]['reference_evidence']
    write(path,[decide(rows[0])]); result=apply(r,path)
    assert result['mock_reviewed']==1 and result['approved_slots']==0 and result['pending_review']==0
    with s._transaction() as checkpoint:
        op=checkpoint['operations'][oid];assert op['status']=='mock_reviewed' and op['candidate']['review_status']=='pending'
        assert op['candidate']['reviewer_id'] is None and op['review_events'][-1]['reviewer_id']=='owner'
    assert s.limiter.summary('run')['run_attempts']==1
    assert s.summary()['approved_slots']==0
    assert oid.removesuffix('-C01') in s.unavailable_slots(split='development')
    assert r.audit()['validation']['errors']==0
    reopened=RunState.open(s.path,builder=s.builder,limiter=s.limiter,artifacts=s.artifacts,clock=clock)
    assert ReviewWorkflow(reopened,artifacts=s.artifacts,private_dir=root).summary()==result
    with pytest.raises(ReviewError):apply(r,path)


@pytest.mark.parametrize('value',["=SUM(1,2)",'+1','-2','@cmd','  =bad','\ttext','\rtext','＝bad'])
def test_formula_display(value):
    assert display(value)=="'"+value


@pytest.mark.parametrize('field,value',[('candidate_sha256','bad'),('provenance_sha256','bad'),('audit_sha256','bad'),('snapshot_sha256','bad'),('mode','live'),('case_id','unknown'),('question','edited displayed content'),('reviewer_id','other'),('content_checked','no'),('notes',''),('decision','approve')])
def test_import_rejects_stale_or_unapproved_metadata(review_world,field,value):
    w=review_world; _,r,s,_,_=w; oid=generate(w);path,rows=csv_rows(w)
    decide(rows[0]);rows[0][field]=value;write(path,rows)
    with pytest.raises(ValueError):apply(r,path)
    assert s.operation_summary(oid)['status']=='pending_review'


def test_no_owner_confirmation(review_world):
    w=review_world; _,r,s,_,_=w;generate(w);path,rows=csv_rows(w);write(path,[decide(rows[0])])
    with pytest.raises(ReviewError):r.import_decisions(path,owner_id='owner')


def test_missing_or_repeated_rows(review_world):
    w=review_world; _,r,s,_,_=w;generate(w);path,rows=csv_rows(w);write(path,[])
    with pytest.raises(ReviewError):apply(r,path)
    write(path,[decide(rows[0]),rows[0]])
    with pytest.raises(ReviewError):apply(r,path)


def test_revise_and_re_review(review_world):
    w=review_world; _,r,s,_,_=w;oid=generate(w);path,rows=csv_rows(w);write(path,[decide(rows[0],'revise')]);apply(r,path)
    assert r.summary()['pending_review']==1
    with pytest.raises(ReviewError):r.generation_guard(slot_id=None,count=1)
    p2,rows2=csv_rows(w,'next.csv');write(p2,[decide(rows2[0])])
    with pytest.raises(ReviewError):apply(r,p2)
    patch={k:rows2[0][k] for k in ('candidate_sha256','provenance_sha256')};patch['changes']={'question':'[MOCK ONLY] Explain revised alpha principle.'}
    r.revise(oid,patch,owner_id='owner',confirm_owner=True,notes='Improve phrasing')
    assert s.candidate(oid).case['question']==patch['changes']['question']
    with pytest.raises(ReviewError):apply(r,p2)
    p3,rows3=csv_rows(w,'new.csv');write(p3,[decide(rows3[0])]);assert apply(r,p3)['mock_reviewed']==1


@pytest.mark.parametrize('changes',[{'id':'other'},{'reference_evidence':[]},{'question':'No mock marker'},{'difficulty':'invalid'}])
def test_revision_rejects_metadata_or_invalid_content(review_world,changes):
    w=review_world;_,r,s,_,_=w;oid=generate(w);path,rows=csv_rows(w);write(path,[decide(rows[0],'revise')]);apply(r,path)
    b=s.candidate(oid);patch={'candidate_sha256':content_hash(b.case),'provenance_sha256':content_hash(b.provenance),'changes':changes}
    with pytest.raises(ValueError):r.revise(oid,patch,owner_id='owner',confirm_owner=True,notes='reason')
    assert s.candidate(oid)==b


def test_reject_replacement_and_deferral(review_world):
    w=review_world;_,r,s,_,_=w;oid=generate(w);path,rows=csv_rows(w);write(path,[decide(rows[0],'rejected')]);out=apply(r,path)
    sid=oid.removesuffix('-C01');assert out['replacement_or_review_slots']==[sid] and s.operation_summary(oid)['status']=='candidate_rejected'
    with pytest.raises(ReviewError):r.generation_guard(slot_id=None,count=1)
    r.generation_guard(slot_id=sid,count=1)
    r.defer(sid,owner_id='owner',confirm_owner=True,notes='Defer synthetic slot')
    assert r.summary()['replacement_or_review_slots']==[]; r.generation_guard(slot_id=None,count=1)
    assert r.summary()['approved_slots']==0


def test_second_review_disagreement(review_world):
    w=review_world;_,r,_,_,_=w;generate(w);path,rows=csv_rows(w)
    row=decide(rows[0]);row.update(second_reviewer_id='reviewer2',second_decision='rejected',second_notes='Different verdict.');write(path,[row])
    with pytest.raises(ReviewError):apply(r,path)
    row['adjudication_notes']='Reviewed the disagreement and resolved it.';write(path,[row]);assert apply(r,path)['independent_mock_reviews']==1


def test_duplicate_gate_and_adjudication(review_world):
    w=review_world;_,r,s,_,_=w;generate(w,question='[MOCK ONLY] What is gamma now?',indices=(2,));path,rows=csv_rows(w)
    report=r.audit(); assert report['status']=='needs_duplicate_review',report
    write(path,[decide(rows[0])]);
    with pytest.raises(ValueError):apply(r,path)
    pairs=[{'left_id':m['left_id'],'right_id':m['right_id'],'decision':'distinct','notes':'Synthetic review simulation.'} for m in report['pairs'] if m['severity']=='review']
    assert apply(r,path,adjudications={'audit_sha256':content_hash(report),'reviewer_id':'owner','pairs':pairs})['mock_reviewed']==1


def test_private_paths_and_no_overwrite(review_world):
    w=review_world;_,r,_,_,root=w;generate(w);p,_=csv_rows(w)
    with pytest.raises(FileExistsError):r.export(p)
    with pytest.raises(ReviewError):r.export(root.parent/'public.csv')


def test_live_approval_contract_mock_rejection(quality,tmp_path):
    _,b,_,builder,files=quality
    builder.config['privacy']['external_processing_approved']=True
    builder.config['generation']['review_batch_size']=5
    with pytest.raises(ReviewError):finalize_live_batch(pending=[b],decisions=[],owner_id='owner',confirm_owner=True,builder=builder,artifacts=files,private_dir=tmp_path)


def test_live_approval_contract_synthetic_live_envelope(quality,tmp_path):
    _,b,_,builder,files=quality
    builder.config['privacy']['external_processing_approved']=True
    builder.config['generation']['review_batch_size']=5
    # Synthetic mode tag only to exercise pure function; not evidence of live calls.
    b=BuiltCandidate(deepcopy(b.case),{**b.provenance,'provider_mode':'live','provider_request_id':'test-live-request','provider_completion_id':'test-live-completion'})
    report=audit_candidates([b],builder=builder,artifacts=files,private_dir=tmp_path)
    row={'case_id':b.case['id'],'candidate_sha256':content_hash(b.case),'provenance_sha256':content_hash(b.provenance),'audit_sha256':content_hash(report),'decision':'approved','reviewer_id':'owner','notes':'Synthetic approval contract test.',**dict.fromkeys(CHECKS,True)}
    new=finalize_live_batch(pending=[b],decisions=[row],owner_id='owner',confirm_owner=True,builder=builder,artifacts=files,private_dir=tmp_path)
    assert new[0].approved_case['review_status']=='approved' and b.case['review_status']=='pending'
    assert new[0].approval['approved_sha256']==content_hash(new[0].approved_case)
    with pytest.raises(ValueError):finalize_live_batch(pending=[b],decisions=[{**row,'candidate_sha256':'bad'}],owner_id='owner',confirm_owner=True,builder=builder,artifacts=files,private_dir=tmp_path)


@pytest.mark.parametrize('status,exit_code',[
    ('completed',0),('paused',2),('candidate_rejected',2),('fatal',1)])
def test_review_cli_run_exit_status(review_world,monkeypatch,capsys,status,exit_code):
    _,_,state,_,root=review_world
    inputs=SimpleNamespace(builder=state.builder,artifacts=state.artifacts,state_dir=root)
    monkeypatch.setattr(review_cli.generation,'load_inputs',lambda _:inputs)
    monkeypatch.setattr(review_cli.generation,'open_state',lambda _:state)
    monkeypatch.setattr(review_cli.generation,'coordinator',lambda *_:None)
    monkeypatch.setattr(review_cli.generation,'generate_batch',lambda *_args,**_kwargs:{'status':status,'operations':[]})
    assert review_cli.main(['run','--run-id','run'])==exit_code
    assert json.loads(capsys.readouterr().out)['status']==status

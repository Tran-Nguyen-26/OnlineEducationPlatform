"""M5.2 provider-neutral offline tests. No SDK credentials or requests."""
from copy import deepcopy
from datetime import date, timedelta
from contextlib import contextmanager
from pathlib import Path
from types import SimpleNamespace
import csv
import pytest
from evaluation.generation.bulk_scenarios import (digest, propose_expansion, merge_expansion, scenario_inventory, check_scenario_spec, iso_day)
from evaluation.generation.bulk_authorization import authorization_template, validate_authorization, AttemptGate, VERSION
from evaluation.generation.bulk_session import BulkSession, promotion_candidate
from evaluation.generation.candidate_builder import BuiltCandidate


@pytest.fixture
def registry():
    scopes={}
    for course,prefix in [('machine-learning','ML'),('data-structures-algorithms','DSA'),('mathematics','MATH')]:
        scopes[course]={'current_course_id':course,'readable_document_ids':[prefix+'-001'],
                        'readable_lesson_ids':[prefix+'-L01'],'expected_access_decision':'allow','permitted_course_ids':[course]}
    return {'default_scopes':scopes,'fixtures':{'ISO-ML':dict(scopes['machine-learning'],forbidden_source_ids=['DSA-001','MATH-001'])}}


def slot(category='cross_course_isolation',course='mathematics'):
    return {'slot_id':'slot1','course_id':course,'question_type':category,'split':'development','strategy':'scenario_based'}


def test_expansion_preserves_frozen_registry(registry):
    original=deepcopy(registry); proposal=propose_expansion(registry)
    att={'owner_id':'owner','approved':True,'proposal_sha256':digest(proposal),'reviewed_at':date.today().isoformat(),'notes':'Reviewed synthetic scopes'}
    merged=merge_expansion(registry,proposal,att,owner_id='owner')
    assert registry==original and len(merged['fixtures'])==3
    assert merged['fixtures']['ISO-MATH-OTHER-COURSE-M5']['forbidden_source_ids']==['DSA-001','ML-001']
    assert scenario_inventory({'slot1':slot()},registry)['counts']=={'missing_fixture':1}
    assert scenario_inventory({'slot1':slot()},merged)['counts']=={'needs_reviewed_topic':1}


def test_smoke_promotion_requires_explicit_additive_registry_migration(registry):
    expanded=deepcopy(registry)
    expanded['fixtures']['ISO-MATH-OTHER-COURSE-M5']=deepcopy(registry['default_scopes']['mathematics'])
    case={'id':'smoke-case','fixture_id':None,'review_status':'pending'}
    original=BuiltCandidate(case,{'registry_sha256':digest(registry),'candidate_sha256':digest(case)})
    with pytest.raises(ValueError):
        promotion_candidate(original,smoke_registry=registry,bulk_registry=expanded,owner_id='owner')
    migrated=promotion_candidate(original,smoke_registry=registry,bulk_registry=expanded,
        owner_id='owner',allow_additive_registry_migration=True,migration_notes='Reviewed fixture-only overlay')
    assert migrated.case==case and migrated.provenance['candidate_sha256']==digest(case)
    assert migrated.provenance['registry_sha256']==digest(expanded)
    assert migrated.provenance['registry_migrations'][0]['original_provenance_sha256']==digest(original.provenance)
    assert original.provenance['registry_sha256']==digest(registry)
    changed=deepcopy(expanded)
    changed['default_scopes']['mathematics']['expected_access_decision']='deny'
    with pytest.raises(ValueError):
        promotion_candidate(original,smoke_registry=registry,bulk_registry=changed,
            owner_id='owner',allow_additive_registry_migration=True,migration_notes='Invalid scope edit')


@pytest.mark.parametrize('field,value',[('owner_id','other'),('approved',False),('proposal_sha256','wrong'),('reviewed_at','20261209'),('notes','')])
def test_expansion_requires_review(registry,field,value):
    p=propose_expansion(registry); a={'owner_id':'owner','approved':True,'proposal_sha256':digest(p),'reviewed_at':date.today().isoformat(),'notes':'Reviewed'};a[field]=value
    with pytest.raises(ValueError):merge_expansion(registry,p,a,owner_id='owner')


def test_scenario_review_bound_to_topic(registry):
    s=slot('unanswerable'); spec={'slot_id':'slot1','profile':'partial','topic_hint':'synthetic topic'}
    spec['review']={'owner_id':'owner','approved':True,'spec_sha256':digest(spec),'reviewed_at':date.today().isoformat(),'notes':'Reviewed'}
    check_scenario_spec(s,spec,registry,owner_id='owner')
    spec['topic_hint']='changed'
    with pytest.raises(ValueError):check_scenario_spec(s,spec,registry,owner_id='owner')


def test_incompatible_fixture(registry):
    with pytest.raises(ValueError):check_scenario_spec(slot(),{'slot_id':'slot1','profile':'none','fixture_id':'ISO-ML','target_document_id':'ML-001','topic_hint':'topic'},registry,owner_id='owner')


@pytest.fixture
def authorized():
    p={'version':VERSION,'provider':'deepseek','model':'synthetic-model','owner_id':'owner','documents':{'ML-001':'a'*64},'recipes':[{'slot_id':'s1','request_sha256':'b'*64}]}
    report={'status':'smoke_passed','mode':'live_smoke','target':10,'smoke_approved':10,'usage':{'mode':'live','pending':0,'halt_reason':None,'run_attempts':10}}
    a=authorization_template(p,smoke_report_sha256=digest(report),organization_label='synthetic account',ledger_path='synthetic ledger')
    a.update(approved=True,reviewed_at=date.today().isoformat(),account_limits_verified_at=date.today().isoformat(),pricing_verified_at=date.today().isoformat(),provider_data_controls_reviewed=True,provider_data_controls_notes='test',exclusive_account_usage_confirmed=True,optional_limits_confirmed=True,scenario_smoke_gap_acknowledged=True,scenario_smoke_gap_notes='test',account_limits_source='verified_account',account_limits_notes='Synthetic verified limits',account_limits={'rpm':10,'rpd':100,'tpm':10000,'tpd':100000,'itpm':None,'otpm':None},prices_usd_per_million={'input':1,'output':2},reviewed_requests=['b'*64])
    a['document_clearance']['ML-001'].update(approved=True,permission_basis='synthetic only')
    return p,a,report


def test_valid_authorization_never_dispatches(authorized):
    result=validate_authorization(*authorized)
    assert result=={'status':'attestations_validated','dispatch_authorized':False,'live_api_calls':0}


def test_unpublished_deepseek_limits_keep_core_unknown(authorized):
    plan,auth,report=authorized
    auth['account_limits_source']='provider_unpublished'
    auth['account_limits_notes']='Account page checked; no numeric per-account token or request limits published.'
    auth['account_limits']={key:None for key in auth['account_limits']}
    assert validate_authorization(plan,auth,report)['status']=='attestations_validated'


@pytest.mark.parametrize('change',['approval','plan','document','reviewed','date','expired','limits','limit_source','limit_notes','prices','scenario','smoke','pending','provider'])
def test_authorization_fail_closed(authorized,change):
    p,a,r=authorized
    if change=='approval':a['approved']=False
    elif change=='plan':p['owner_id']='other'
    elif change=='document':a['document_clearance']['ML-001']['source_sha256']='wrong'
    elif change=='reviewed':a['reviewed_requests']=[]
    elif change=='date':a['reviewed_at']='20261209'
    elif change=='expired':a['pricing_verified_at']=(date.today()-timedelta(days=8)).isoformat()
    elif change=='limits':a['account_limits']['tpm']=None
    elif change=='limit_source':a['account_limits_source']=None
    elif change=='limit_notes':a['account_limits_notes']=''
    elif change=='prices':a['prices_usd_per_million']['output']=float('nan')
    elif change=='scenario':a['scenario_smoke_gap_acknowledged']=False
    elif change=='smoke':r['smoke_approved']=9;a['smoke_report_sha256']=digest(r)
    elif change=='pending':r['usage']['pending']=1;a['smoke_report_sha256']=digest(r)
    elif change=='provider':p['provider']='groq';a['plan_sha256']=digest(p)
    with pytest.raises(ValueError):validate_authorization(p,a,r)


class State:
    """Minimal transactional stand-in; actual RunState integration is separate."""
    mode='live'
    def __init__(self,root):
        self.path=root/'checkpoint.sqlite3';self.limiter=SimpleNamespace(mode='live',attempt_index=lambda:[])
        self.builder=SimpleNamespace(slots={'s1':{'split':'development','course_id':'ml','question_type':'direct_factual'},'s2':{'split':'development','course_id':'ml','question_type':'conceptual'}})
        self.data={'operations':{},'runs':{}};self.artifacts={}
    @contextmanager
    def _transaction(self):
        previous=deepcopy(self.data)
        try:yield self.data
        except BaseException:self.data=previous;raise
    def _check_ledger(self,*args,**kwargs):pass
    def _candidate(self,o):return o['built']


def test_status_unfilled_and_mock_rejected(tmp_path):
    state=State(tmp_path);session=BulkSession(state,owner_id='owner')
    assert session.status()['remaining_slots']==2
    assert session.status()['approved_slots']==0
    state.mode='mock'
    with pytest.raises(ValueError):BulkSession(state,owner_id='owner')


def test_attempt_gate_reservation_and_duplicate(tmp_path,monkeypatch):
    from evaluation.generation import run_state
    state=State(tmp_path); package=SimpleNamespace(request_sha256='hash',slot_id='s1');plan={'recipes':[{'request_sha256':'hash'}]}
    monkeypatch.setattr(run_state,'_restore',lambda *args:SimpleNamespace(package=package))
    gate=AttemptGate(state,plan,'run',lambda:None)
    with pytest.raises(ValueError):gate.check(package)
    row={'attempt_id':'a','run_id':'run','operation_id':'op','request_sha256':'hash','status':'pending'}
    state.limiter.attempt_index=lambda:[row]
    state.data['bulk']={'batch':{'run_id':'run','plan_sha256':digest(plan)}}
    state.data['operations']['op']={'status':'in_flight','run_id':'run','recipe':{'slot_id':'s1','request_sha256':'hash'}}
    assert gate.check(package)=='a'
    with pytest.raises(ValueError):gate.check(package)


def test_attempt_gate_rechecks_auth(tmp_path):
    def revoked():raise ValueError('revoked')
    gate=AttemptGate(State(tmp_path),{},'run',revoked)
    with pytest.raises(ValueError,match='revoked'):gate.check(None)


def test_mixed_decisions_and_stale_preview(tmp_path,monkeypatch):
    from evaluation.generation import approval
    from evaluation.generation.candidate_builder import BuiltCandidate
    from evaluation.generation.review import FIELDS,CHECKS,write_csv,read_csv
    state=State(tmp_path); session=BulkSession(state,owner_id='owner')
    def make(sid):
        c={'id':sid+'-C01','review_status':'pending','question':'synthetic '+sid};p={'slot_id':sid,'candidate_sha256':digest(c)};return BuiltCandidate(c,p)
    a,b=make('s1'),make('s2')
    for c in (a,b):state.data['operations'][c.case['id']]={'status':'pending_review','built':c}
    state.data['bulk']={'version':'0.1.0','owner_id':'owner','batch':{'slot_ids':['s1','s2']},'events':[],'promotions':{}}
    audit={'status':'ready_for_human_review'};subset={'status':'ready_for_human_review','subset':['s1']}
    monkeypatch.setattr(session,'_review_snapshot',lambda s:([a,b],[],audit))
    monkeypatch.setattr(session,'_rows',lambda s,p,r:[{'case_id':c.case['id'],'question':c.case['question'],'audit_sha256':digest(r),'candidate_sha256':digest(c.case),'provenance_sha256':digest(c.provenance)} for c in p])
    monkeypatch.setattr(session,'_subset',lambda *args:([a],subset))
    def approve(**kw):
        c=kw['pending'][0]; new=dict(c.case,review_status='approved'); row=kw['decisions'][0]
        assert row['audit_sha256']==digest(subset)
        return [approval.ApprovedRecord(c,new,{'review':row,'approved_sha256':digest(new),'pending_sha256':digest(c.case),'pending_provenance_sha256':digest(c.provenance)})]
    monkeypatch.setattr(approval,'finalize_live_batch',approve)
    path=tmp_path/'review.csv';session.export_review(path); rows=read_csv(path)
    rows[0].update(decision='approved',reviewer_id='owner',notes='checked',**dict.fromkeys(CHECKS,'yes'))
    rows[1].update(decision='revise',reviewer_id='owner',notes='regenerate')
    with path.open('w',encoding='utf-8-sig',newline='') as f:
        w=csv.DictWriter(f,fieldnames=FIELDS);w.writeheader();w.writerows(rows)
    preview=session.preview_import(path)
    with pytest.raises(ValueError):session.import_review(path,confirm_owner=True,review_sha256='stale',approval_audit_sha256=preview['approval_audit_sha256'])
    result=session.import_review(path,confirm_owner=True,review_sha256=preview['review_sha256'],approval_audit_sha256=preview['approval_audit_sha256'])
    assert result['approved_slots']==1 and result['remaining_slots']==1
    assert state.data['bulk']['replacement_slots']==['s2'] and state.data['operations']['s2-C01']['revision_requested']

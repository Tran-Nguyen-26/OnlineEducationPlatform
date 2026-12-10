from copy import deepcopy
from contextlib import contextmanager
from types import SimpleNamespace as NS
from datetime import date
import json
import pytest
from evaluation.generation.heldout import (heldout_plan, verify_development_snapshot, from_session, stage_test, file_hash)
from evaluation.generation.bulk_scenarios import digest


@pytest.fixture
def data():
    courses=['machine-learning','data-structures-algorithms','mathematics']; slots={}; table={}
    for course in courses:
        table[course]={}
        for category,strategy,nd,nt in [('direct_factual','evidence_based',22,28),('single_document_multi_hop','multi_evidence_based',8,10),('unanswerable','scenario_based',10,12)]:
            table[course][category]={'development':nd,'test':nt}
            for split,n in [('development',nd),('test',nt)]:
                for i in range(n):
                    sid=f'{course}-{category}-{split}-{i:02d}'
                    slots[sid]=dict(slot_id=sid,course_id=course,question_type=category,split=split,strategy=strategy,status='unfilled')
    cfg={'quotas':{'course_category':table,'language':{'vi':{'remaining':189},'en':{'remaining':81}},'difficulty':{'easy':{'remaining':78},'medium':{'remaining':135},'hard':{'remaining':57}},'coverage_targets':{'additional_txt_evidence_cases_min':8,'additional_docx_evidence_cases_min':12,'additional_alternative_evidence_cases_min':6,'additional_socratic_cases_min':9}},'generation':{'review_batch_size':5,'max_candidate_attempts_per_slot':3}}
    b=NS(slots=slots,config=cfg,pool={'p':{'document_id':'ML-001','source_format':'md'}},registry={'fixtures':{}})
    pilot=[dict(id=f'P{i}',case_family_id=f'PF{i}',question=f'Pilot question {i}',split='pilot',review_status='approved',course_id=courses[i//10],question_type='direct_factual',question_language='vi',difficulty='easy',reference_evidence=[],source_formats=[],expected_key_points=[],expected_behavior='answer_with_citations',answerability='full') for i in range(30)]
    dev_records=[record(b,sid) for sid,s in slots.items() if s['split']=='development']
    return b,pilot,dev_records


def record(b,sid):
    s=b.slots[sid]; case=dict(id=sid+'-C01',case_family_id=sid+'-F',question=f'Question {sid}',split=s['split'],course_id=s['course_id'],question_type=s['question_type'],review_status='pending',reviewer_id=None,review_notes=None,generation_method='llm_assisted',question_language='vi',difficulty='easy',reference_evidence=[],source_formats=[],expected_key_points=[],expected_behavior='answer_with_citations',answerability='full')
    p=dict(slot_id=sid,provider_mode='live',profile='answer',pool_mapping=[]); approved=dict(case,review_status='approved',reviewer_id='owner',review_notes='checked')
    a=dict(review={'reviewer_id':'owner','decision':'approved'},approved_sha256=digest(approved),pending_sha256=digest(case),pending_provenance_sha256=digest(p))
    return NS(original=NS(case=case,provenance=p),approved_case=approved,approval=a)


def plan(data,**kw):
    b,p,d=data; return heldout_plan(b,p,[r.approved_case for r in d],owner_id='owner',**kw)


def test_ids(b):
    return [sid for sid,s in b.slots.items() if s['split']=='test']
test_ids.__test__=False


def test_baseline(data):
    r=plan(data); assert (r['approved'],r['remaining'])==(0,150); assert len(r['next_specs'])==5; assert sum(x['remaining'] for x in r['quota'])==150
    assert all(data[0].slots[x['slot_id']]['split']=='test' for x in r['next_specs']); assert not r['dispatch_authorized']; assert len(r['scenario_worklist'])==36
    assert len({data[0].slots[x['slot_id']]['course_id'] for x in r['next_specs']})==3


def test_requires_complete_dev(data):
    with pytest.raises(ValueError):plan((data[0],data[1],data[2][:-1]))


def test_approved_not_reselected(data):
    sid=plan(data)['next_specs'][0]['slot_id']; r=plan(data,approved=[record(data[0],sid)])
    assert r['remaining']==149 and sid not in {x['slot_id'] for x in r['next_specs']}; assert len(r['selector_history'])==1


@pytest.mark.parametrize('mutation',['mock','hash','owner','dev','duplicate','modified','family','question'])
def test_invalid_approval(data,mutation):
    b,p,d=data; r=record(b,test_ids(b)[0]); rows=[r]
    if mutation=='mock':r.original.provenance['provider_mode']='mock';r.approval['pending_provenance_sha256']=digest(r.original.provenance)
    elif mutation=='hash':r.approval['approved_sha256']='wrong'
    elif mutation=='owner':r.approval['review']['reviewer_id']='other'
    elif mutation=='dev':rows=[d[0]]
    elif mutation=='duplicate':rows.append(r)
    elif mutation=='modified':r.approved_case['difficulty']='hard';r.approval['approved_sha256']=digest(r.approved_case)
    elif mutation in {'family','question'}:
        key='case_family_id' if mutation=='family' else 'question'; value=p[0][key] if mutation=='family' else '  '+p[0][key].upper()+'  '
        r.original.case[key]=value;r.approved_case[key]=value;r.approval['pending_sha256']=digest(r.original.case);r.approval['approved_sha256']=digest(r.approved_case)
    with pytest.raises(ValueError):plan(data,approved=rows)


def test_replacement_priority(data):
    sid=test_ids(data[0])[0]; assert plan(data,replacements=[sid])['next_specs']==[{'slot_id':sid}]


def test_attempt_cap(data):
    sid=test_ids(data[0])[0]; r=plan(data,operations=[{'recipe':{'slot_id':sid},'status':'candidate_rejected'}]*3);assert r['status']=='attempt_cap_requires_resolution' and not r['next_specs']


@pytest.mark.parametrize('status',['in_flight','paused','pending_review','awaiting_absence_review','fatal'])
def test_unresolved(data,status):
    r=plan(data,operations=[{'recipe':{'slot_id':test_ids(data[0])[0]},'status':status}]);assert r['status']=='resolve_active_batch' and not r['next_specs']


def test_batch_active(data):assert not plan(data,batch_active=True)['next_specs']


def test_scenario_review(data):
    sid=next(sid for sid,s in data[0].slots.items() if s['split']=='test' and s['strategy']=='scenario_based'); spec={'slot_id':sid,'profile':'none','topic_hint':'synthetic missing topic'}
    with pytest.raises(ValueError):plan(data,specs=[spec])
    spec['review']={'owner_id':'owner','approved':True,'spec_sha256':digest(spec),'reviewed_at':date.today().isoformat(),'notes':'synthetic review'}
    assert plan(data,specs=[spec],replacements=[sid])['next_specs']==[spec]


def test_complete(data):
    r=plan(data,approved=[record(data[0],sid) for sid in test_ids(data[0])]);assert r['status']=='complete_pending_final_audit' and r['approved']==150 and not r['gold_exported']


def test_immutable(data):
    before=deepcopy(data);plan(data);assert data==before


@pytest.fixture
def snapshot(data,tmp_path):
    b,p,d=data; artifacts={k:tmp_path/f'{k}.json' for k in ('pilot','schema','manifest','registry')}
    for k,path in artifacts.items():path.write_text('\n'.join(map(json.dumps,p))+'\n' if k=='pilot' else '{}',encoding='utf-8')
    root=tmp_path/'dev';root.mkdir(); (root/'dev.jsonl').write_text('\n'.join(json.dumps(r.approved_case) for r in d)+'\n',encoding='utf-8')
    inputs={k:file_hash(v) for k,v in artifacts.items()}; audit=dict(status='ready_for_human_review',contains_mock_candidates=False,release_hashes=inputs)
    (root/'quality-audit.json').write_text(json.dumps(audit)); m=dict(status='development_staged_not_released',count=120,pilot_count=30,owner_id='owner',input_hashes=inputs,dev_sha256=file_hash(root/'dev.jsonl'),audit_sha256=digest(audit),approval_inventory_sha256=digest(sorted((r.original.provenance['slot_id'],digest(r.approved_case)) for r in d)))
    (root/'manifest.json').write_text(json.dumps(m));return artifacts,root,file_hash(root/'manifest.json')


def verify(data,snapshot,**kw):
    a,r,h=snapshot;return verify_development_snapshot(data[0],a,r,owner_id='owner',expected_manifest_sha256=h,**kw)


def test_snapshot(data,snapshot):assert len(verify(data,snapshot,records=data[2])[2])==120


@pytest.mark.parametrize('target',['manifest','dev','audit','inputs','inventory'])
def test_snapshot_tamper(data,snapshot,target):
    a,r,h=snapshot; rows=data[2]
    if target=='inventory':rows=rows[:-1]
    else:
        path={'manifest':r/'manifest.json','dev':r/'dev.jsonl','audit':r/'quality-audit.json','inputs':a['schema']}[target];path.write_text('{"changed":true}')
    with pytest.raises(ValueError):verify(data,snapshot,records=rows)


def test_session(data,snapshot):
    a,r,h=snapshot; s={'bulk':{'owner_id':'owner','batch':None},'runs':{'dev':{'split':'development','status':'closed'}},'operations':{}}
    @contextmanager
    def transaction():yield s
    state=NS(mode='live',limiter=NS(mode='live'),builder=data[0],artifacts=a,path=r.parent/'checkpoint.sqlite3',_transaction=transaction,_check_ledger=lambda s:None)
    session=NS(state=state,owner_id='owner',_records=lambda s:data[2])
    assert from_session(session,r,expected_manifest_sha256=h)['remaining']==150
    s['runs']['dev']['status']='active'
    with pytest.raises(ValueError):from_session(session,r,expected_manifest_sha256=h)


def test_stage_requires_confirmation(tmp_path):
    with pytest.raises(ValueError):stage_test(None,tmp_path/'dev',tmp_path/'test',expected_manifest_sha256='x')


@pytest.mark.parametrize('valid',[True,False])
def test_stage_transaction(data,snapshot,monkeypatch,valid):
    """Test staging orchestration; audit/validator are doubles, not source validation."""
    import sys
    from types import ModuleType
    a,r,h=snapshot; b,_,d=data
    records=d+[record(b,sid) for sid in test_ids(b)]
    s={'bulk':{'owner_id':'owner','batch':None},'runs':{'dev':{'split':'development','status':'closed'},'test':{'split':'test','status':'closed'}},'operations':{}}
    @contextmanager
    def transaction():yield s
    state=NS(mode='live',limiter=NS(mode='live'),builder=b,artifacts=a,path=r.parent/'checkpoint.sqlite3',_transaction=transaction,_check_ledger=lambda s:None)
    session=NS(state=state,owner_id='owner',_records=lambda s:records)
    qa=ModuleType('evaluation.generation.candidate_quality')
    def audit(originals,**kwargs):
        assert len(originals)==270
        return {'release_hashes':{k:file_hash(v) for k,v in a.items()},'status':'ready_for_human_review'}
    qa.audit_candidates=audit;qa.adjudicate_pairs=lambda report,decisions:report;qa.require_review_ready=lambda report:None
    monkeypatch.setitem(sys.modules,qa.__name__,qa)
    v=ModuleType('evaluation.scripts.validate_dataset')
    def validate(paths,*args,**kwargs):
        assert kwargs['mode']=='golden' and kwargs['fixtures_path']==a['registry']
        assert [len(p.read_text().splitlines()) for p in paths]==[30,120,150]
        return NS(cases=300,valid_cases=300 if valid else 299,errors=0 if valid else 1,issues=[])
    v.validate_dataset=validate;monkeypatch.setitem(sys.modules,v.__name__,v)
    dest=r.parent/'test-staged'
    if valid:
        manifest=stage_test(session,r,dest,expected_manifest_sha256=h,confirm_owner=True)
        assert manifest['count']==150 and manifest['test_sha256']==file_hash(dest/'test.jsonl') and not manifest['gold_exported']
        assert file_hash(r/'manifest.json')==h
        with pytest.raises(ValueError):stage_test(session,r,dest,expected_manifest_sha256=h,confirm_owner=True)
    else:
        with pytest.raises(ValueError):stage_test(session,r,dest,expected_manifest_sha256=h,confirm_owner=True)
        assert not dest.exists()

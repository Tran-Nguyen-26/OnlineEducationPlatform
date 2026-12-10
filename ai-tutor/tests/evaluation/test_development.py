from copy import deepcopy
from types import SimpleNamespace as NS
from datetime import date
import pytest
from evaluation.generation.development import development_plan, from_session, stage_development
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
    pilot=[dict(id=f'P{i}',split='pilot',review_status='approved',course_id=courses[i//10],question_type='direct_factual',question_language='vi',difficulty='easy',reference_evidence=[],source_formats=[],expected_key_points=[],expected_behavior='answer_with_citations',answerability='full') for i in range(30)]
    return b,pilot


def ids(b,split='development',category='direct_factual'):
    return [sid for sid,s in b.slots.items() if s['split']==split and s['question_type']==category]


def record(b,sid):
    s=b.slots[sid]; case=dict(id=sid+'-C01',split=s['split'],course_id=s['course_id'],question_type=s['question_type'],review_status='pending',reviewer_id=None,review_notes=None,generation_method='llm_assisted',question_language='vi',difficulty='easy',reference_evidence=[],source_formats=[],expected_key_points=[],expected_behavior='answer_with_citations',answerability='full')
    p=dict(slot_id=sid,provider_mode='live',profile='answer',pool_mapping=[]); approved=dict(case,review_status='approved',reviewer_id='owner',review_notes='checked')
    a=dict(review={'reviewer_id':'owner','decision':'approved'},approved_sha256=digest(approved),pending_sha256=digest(case),pending_provenance_sha256=digest(p))
    return NS(original=NS(case=case,provenance=p),approved_case=approved,approval=a)


def plan(data,**kw):return development_plan(*data,owner_id='owner',**kw)


def test_baseline(data):
    r=plan(data); assert (r['approved'],r['remaining'])==(0,120); assert len(r['next_specs'])==5; assert sum(x['remaining'] for x in r['quota'])==120
    assert all(data[0].slots[x['slot_id']]['split']=='development' for x in r['next_specs']); assert not r['dispatch_authorized']
    assert len(r['scenario_worklist'])==30


def test_course_balance(data):
    assert len({data[0].slots[x['slot_id']]['course_id'] for x in plan(data)['next_specs']})==3


def test_approved_not_reselected(data):
    b,_=data; sid=plan(data)['next_specs'][0]['slot_id']; r=plan(data,approved=[record(b,sid)])
    assert r['approved']==1 and r['remaining']==119 and sid not in {x['slot_id'] for x in r['next_specs']}; assert len(r['selector_history'])==1


@pytest.mark.parametrize('mutation',['mock','hash','owner','heldout','duplicate','modified'])
def test_invalid_approval(data,mutation):
    b,_=data; sid=ids(b,'test' if mutation=='heldout' else 'development')[0]; r=record(b,sid); rows=[r]
    if mutation=='mock':r.original.provenance['provider_mode']='mock';r.approval['pending_provenance_sha256']=digest(r.original.provenance)
    elif mutation=='hash':r.approval['approved_sha256']='wrong'
    elif mutation=='owner':r.approval['review']['reviewer_id']='other'
    elif mutation=='duplicate':rows.append(r)
    elif mutation=='modified':r.approved_case['difficulty']='hard';r.approval['approved_sha256']=digest(r.approved_case)
    with pytest.raises(ValueError):plan(data,approved=rows)


def test_replacement_priority(data):
    sid=ids(data[0])[0]; r=plan(data,replacements=[sid],operations=[{'recipe':{'slot_id':sid},'status':'candidate_rejected'}]); assert r['next_specs']==[{'slot_id':sid}]


def test_cap_blocks(data):
    sid=ids(data[0])[0]; r=plan(data,operations=[{'recipe':{'slot_id':sid},'status':'candidate_rejected'}]*3); assert r['status']=='attempt_cap_requires_resolution' and not r['next_specs']


@pytest.mark.parametrize('status',['in_flight','paused','pending_review','awaiting_absence_review','fatal'])
def test_unresolved_blocks(data,status):
    r=plan(data,operations=[{'recipe':{'slot_id':ids(data[0])[0]},'status':status}]); assert r['status']=='resolve_active_batch' and not r['next_specs']


def test_bound_batch_blocks(data):assert not plan(data,batch_active=True)['next_specs']


def test_heldout_operation_blocks(data):
    with pytest.raises(ValueError):plan(data,operations=[{'recipe':{'slot_id':ids(data[0],'test')[0]},'status':'candidate_rejected'}])


def test_scenario_requires_review(data):
    sid=ids(data[0],category='unanswerable')[0]; spec={'slot_id':sid,'profile':'none','topic_hint':'synthetic missing topic'}
    with pytest.raises(ValueError):plan(data,specs=[spec])
    spec['review']={'owner_id':'owner','approved':True,'spec_sha256':digest(spec),'reviewed_at':date.today().isoformat(),'notes':'synthetic review'}
    assert plan(data,specs=[spec],replacements=[sid])['next_specs']==[spec]


def test_immutable(data):
    before=deepcopy(data); plan(data); assert data==before


def test_stage_rejects_mock(tmp_path):
    session=NS(state=NS(mode='mock',limiter=NS(mode='mock')))
    with pytest.raises(ValueError):stage_development(session,tmp_path/'dev',confirm_owner=True)


def test_complete_inventory(data):
    b,_=data; rows=[record(b,sid) for sid,s in b.slots.items() if s['split']=='development']; r=plan(data,approved=rows)
    assert r['approved']==120 and r['remaining']==0 and r['status']=='complete_pending_final_audit' and not r['gold_exported']

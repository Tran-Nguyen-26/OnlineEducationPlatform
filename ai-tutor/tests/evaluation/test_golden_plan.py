from copy import deepcopy
import pytest
from evaluation.generation.golden_plan import inventory


@pytest.fixture
def inputs():
    # Synthetic allocation: production input loading verifies the actual ten categories.
    slots={}; table={}
    for course in ('ml','dsa','math'):
        table[course]={}
        for category,strategy,dev,test in [('fact','evidence_based',22,28),('hop','multi_evidence_based',8,10),('scenario','scenario_based',10,12)]:
            table[course][category]={'development':dev,'test':test}
            for split,n in [('development',dev),('test',test)]:
                for i in range(n):
                    sid=f'{course}-{category}-{split}-{i}'
                    slots[sid]=dict(slot_id=sid,course_id=course,question_type=category,split=split,strategy=strategy,status='unfilled')
    cfg={'quotas':{'course_category':table,'language':{'vi':{'remaining':189},'en':{'remaining':81}},'difficulty':{'easy':{'remaining':78},'medium':{'remaining':135},'hard':{'remaining':57}},'coverage_targets':{}}}
    pool={'p':{'source_format':'md'}}
    ids=[k for k,s in slots.items() if s['split']=='development' and s['strategy']=='evidence_based'][:10]
    plan={'candidate_cap':10,'recipes':[{'slot_id':k,'pool_ids':['p']} for k in ids]}
    return slots,pool,cfg,plan


def test_inventory(inputs):
    report=inventory(*inputs)
    assert report['remaining_target_before_promotion']==270
    assert report['smoke_plan']['promoted_slots']==0
    assert report['smoke_plan']['missing_strategies']==['multi_evidence_based','scenario_based']
    assert report['live_api_calls']==0 and not report['bulk_dispatch_authorized']


def test_no_plan(inputs):
    assert inventory(*inputs[:3])['smoke_plan'] is None


def test_inputs_unchanged(inputs):
    old=deepcopy(inputs); inventory(*inputs); assert inputs==old


@pytest.mark.parametrize('mutation', ['duplicate','test_slot','unknown_pool','wrong_count','quota','filled'])
def test_invalid_input(inputs,mutation):
    slots,pool,cfg,plan=inputs
    if mutation=='duplicate': plan['recipes'][1]=plan['recipes'][0]
    elif mutation=='test_slot': plan['recipes'][0]['slot_id']=next(k for k,s in slots.items() if s['split']=='test')
    elif mutation=='unknown_pool': plan['recipes'][0]['pool_ids']=['missing']
    elif mutation=='wrong_count': plan['recipes'].pop()
    elif mutation=='quota': cfg['quotas']['course_category']['ml']['fact']['development']+=1
    else: next(iter(slots.values()))['status']='approved'
    with pytest.raises(ValueError): inventory(*inputs)

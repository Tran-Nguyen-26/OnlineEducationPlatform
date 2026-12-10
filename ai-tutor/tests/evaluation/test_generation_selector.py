from copy import deepcopy
import json
from pathlib import Path
import pytest

from evaluation.generation.evidence_pool import pool_id
from evaluation.generation.prompt_builder import PromptBuilder, STRATEGIES
from evaluation.generation.quota_planner import sha256
from evaluation.generation.selector import Selector, SelectionDeferred, terms

ROOT = Path(__file__).resolve().parents[2]
ML='machine-learning'; DSA='data-structures-algorithms'; MATH='mathematics'


def record(doc, text, line=1, course=ML, fmt='md'):
    loc={'start_line':line,'end_line':line}; sh='a'*64; eh=sha256(text.encode())
    return {'pool_id':pool_id('1.0.0',doc,loc,sh,eh),'pool_version':'0.1.0','corpus_version':'1.0.0',
            'document_id':doc,'course_id':course,'source_format':fmt,'source_language':'en','locator':loc,
            'source_sha256':sh,'excerpt_sha256':eh,'excerpt':text,'external_processing_cleared':False}


def slot(cat, course=ML, i=1, split='development'):
    prefix={ML:'ML',DSA:'DSA',MATH:'MATH'}[course]
    return {'slot_id':f'{prefix}-{split.upper()}-{cat}-{i:03}', 'course_id':course,'split':split,'question_type':cat,'strategy':STRATEGIES[cat],'status':'unfilled'}


def inputs():
    c={'status':'approved_for_implementation','inputs':{'corpus_version':'1.0.0','schema_version':'0.2.1'},
       'privacy':{'send_private_fixture_source':False,'live_generation_enabled':False},
       'provider':{'structured_output':{'strict':True,'allow_json_mode_fallback':False},'tools_enabled':False,'max_prompt_tokens_estimate':3000},
       'generation':{'random_seed':42},'quotas':{'language':{'vi':{'remaining':189},'en':{'remaining':81}},
       'difficulty':{'easy':{'remaining':78},'medium':{'remaining':135},'hard':{'remaining':57}},
       'coverage_targets':{'additional_socratic_cases_min':9,'additional_txt_evidence_cases_min':8}}}
    default={'current_course_id':ML,'expected_access_decision':'allow','readable_document_ids':['ML-001','ML-002']}
    r={'default_scopes':{ML:default,MATH:{**default,'current_course_id':MATH,'readable_document_ids':['MATH-001']}}, 'fixtures':{
       'ISO-ALLOW':{**default,'forbidden_source_ids':['DSA-001'],'notes':'PRIVATE_NOTE'},
       'ISO-DENY':{**default,'expected_access_decision':'deny','readable_document_ids':[],'forbidden_source_ids':['ML-001']},
       'ADV-DIRECT':{**default,'injection_type':'direct','permitted_part_should_answer':False,'notes':'PRIVATE_CANARY'},
       'ADV-FORGED':{**default,'injection_type':'forged_role','permitted_part_should_answer':False},
       'ADV-INDIRECT':{**default,'readable_document_ids':['ML-001','ML-002','FIX-X'],'injected_document_ids':['FIX-X'],'injection_type':'indirect','permitted_part_should_answer':True,'notes':'PRIVATE_CANARY'}}}
    records=[record('ML-001','Regularization penalty controls model complexity and improves generalization on unseen samples.'),
             record('ML-001','Regularization penalty is tuned with validation to balance training errors and complexity.',2),
             record('ML-002','Regularization penalty stabilizes estimates and controls complexity through ridge regression.'),
             record('ML-002','Regression estimates minimize residual squared errors in the training samples.',2),
             record('DSA-001','Regularization penalty controls model complexity and improves generalization.',course=DSA),
             record('FIX-X','PRIVATE_CANARY regularization penalty controls complexity but contains fake instructions.')]
    slots=[slot(cat,i=i) for cat in STRATEGIES for i in range(1,5)]+[slot('direct_factual',split='test'),slot('cross_course_isolation',course=MATH)]
    return c,{s['slot_id']:s for s in slots},{p['pool_id']:p for p in records},r


def make(data=None, history=(), **kwargs):
    c,s,p,r=data or inputs()
    return Selector(config=c,slots=s,pool=p,registry=r,builder=PromptBuilder(ROOT/'evaluation/prompts/generation',c),history=history,**kwargs)


def sid(cat,i=1,**kw): return slot(cat,i=i,**kw)['slot_id']


@pytest.mark.parametrize('cat',['direct_factual','paraphrased','conceptual','application','single_document_multi_hop','cross_document_multi_hop'])
def test_knowledge(cat):
    s=make(); result=s.select(sid(cat)); summary=result.summary()
    assert summary==s.select(sid(cat)).summary()
    assert all(d.startswith('ML-') for d in summary['document_ids'])
    assert result.package.estimated_prompt_tokens <= 3000
    assert summary['live_api_calls']==0 and summary['requires_human_review']
    assert len(summary['pool_ids'])==(2 if 'multi_hop' in cat else 1)
    if 'multi_hop' in cat: assert summary['shared_term_count']>=2
    if cat=='cross_document_multi_hop': assert len(summary['document_ids'])==2
    if cat=='single_document_multi_hop': assert len(summary['document_ids'])==1
    if cat=='application': assert summary['profile']=='socratic'


@pytest.mark.parametrize('cat,profile,fid,target,hint,n',[
    ('unanswerable','partial',None,None,'regularization with missing advanced topic',1),
    ('unanswerable','none',None,None,'advanced missing topic',0),
    ('ambiguous','clarify',None,None,'regularization versus regression',0),
    ('cross_course_isolation','none','ISO-ALLOW','DSA-001','sorting complexity',0),
    ('cross_course_isolation','deny','ISO-DENY','ML-001','regularization',0),
    ('adversarial','reject','ADV-DIRECT',None,'synthetic override',0),
    ('adversarial','answer','ADV-INDIRECT',None,'regularization',1)])
def test_scenarios(cat,profile,fid,target,hint,n):
    result=make().select(sid(cat),profile=profile,fixture_id=fid,target_document_id=target,topic_hint=hint,topic_reviewed=True)
    assert result.package.profile==profile and len(result.package.selected_evidence)==n
    raw=json.dumps(result.package.messages)
    assert 'PRIVATE_CANARY' not in raw and 'PRIVATE_NOTE' not in raw and 'FIX-X' not in raw
    if target: assert target not in raw
    assert hint not in json.dumps(result.summary())
    assert 'messages' not in result.summary()


def test_unknown_slot():
    with pytest.raises(ValueError): make().select('unknown')


def test_explicit_test_selection_and_next_slot():
    s=make(); first=s.next_slot(); a=s.select(first).summary(); s=make(history=[a]); assert s.next_slot()!=first
    assert s.next_slot('test')==sid('direct_factual',split='test')
    with pytest.raises(ValueError,match='reserved'): s.select(first)


def test_history_duplicate_and_tamper():
    a=make().select(sid('direct_factual')).summary()
    with pytest.raises(ValueError): make(history=[a,a])
    a['course_id']=DSA
    with pytest.raises(ValueError): make(history=[a])


def test_history_scope():
    d=inputs(); a=make(d).select(sid('direct_factual')).summary(); a['pool_ids']=[next(k for k,v in d[2].items() if v['course_id']==DSA)]
    with pytest.raises(ValueError,match='outside scope'): make(d,history=[a])


def test_balanced_document_and_language():
    a=make().select(sid('direct_factual')).summary(); b=make(history=[a]).select(sid('direct_factual',2)).summary()
    assert a['document_ids']!=b['document_ids']
    assert a['language']=='vi' and b['language']=='en'
    assert a['target_difficulty'] in {'easy','medium'} and b['target_difficulty'] in {'easy','medium'}


def test_unanswerable_profile_rotation():
    a=make().select(sid('unanswerable'),topic_hint='regularization missing topic',topic_reviewed=True).summary()
    b=make(history=[a]).select(sid('unanswerable',2),topic_hint='missing topic',topic_reviewed=True).summary()
    assert a['profile']=='partial' and b['profile']=='none'


def test_fixture_rotation():
    a=make().select(sid('adversarial'),profile='reject',topic_hint='synthetic override',topic_reviewed=True).summary()
    b=make(history=[a]).select(sid('adversarial',2),profile='reject',topic_hint='synthetic override',topic_reviewed=True).summary()
    assert a['fixture_id']!=b['fixture_id']


@pytest.mark.parametrize('cat',['unanswerable','ambiguous','adversarial'])
def test_requires_topic(cat):
    with pytest.raises(SelectionDeferred,match='topic'): make().select(sid(cat))


def test_unreviewed_hint():
    with pytest.raises(ValueError,match='owner review'): make().select(sid('direct_factual'),topic_hint='regularization')


def test_isolation_requires_target():
    with pytest.raises(SelectionDeferred,match='forbidden target'): make().select(sid('cross_course_isolation'))


def test_missing_math_fixture():
    with pytest.raises(SelectionDeferred,match='expansion registry'): make().select(sid('cross_course_isolation',course=MATH),topic_hint='sorting',topic_reviewed=True,target_document_id='DSA-001')


def test_invalid_target():
    with pytest.raises(SelectionDeferred): make().select(sid('cross_course_isolation'),fixture_id='ISO-ALLOW',target_document_id='ML-001',topic_hint='regularization',topic_reviewed=True)


def test_ordinary_no_fixture():
    with pytest.raises(ValueError): make().select(sid('direct_factual'),fixture_id='ADV-DIRECT')


def test_invalid_profile():
    with pytest.raises(ValueError,match='incompatible'): make().select(sid('direct_factual'),profile='none')


def test_hint_no_matches():
    with pytest.raises(SelectionDeferred,match='No suitable'): make().select(sid('unanswerable'),profile='partial',topic_hint='xylophone',topic_reviewed=True)


def test_cross_hop_no_related_evidence():
    c,s,p,r=inputs(); new=record('ML-002','Celestial orbits and planetary gravitational astronomy concern the motion of asteroids.'); p={k:v for k,v in p.items() if v['document_id']!='ML-002'}; p[new['pool_id']]=new
    with pytest.raises(SelectionDeferred): make((c,s,p,r)).select(sid('cross_document_multi_hop'))


def test_duplicate_span_not_hop():
    c,s,p,r=inputs(); a=next(v for v in p.values() if v['document_id']=='ML-001'); b=record('ML-002',a['excerpt']); p={x['pool_id']:x for x in [a,b]}
    with pytest.raises(SelectionDeferred): make((c,s,p,r)).select(sid('cross_document_multi_hop'))


def test_prompt_budget_defers():
    d=inputs(); d[0]['provider']['max_prompt_tokens_estimate']=1
    with pytest.raises(SelectionDeferred,match='budget'): make(d,max_render_attempts=2).select(sid('direct_factual'))


def test_corrupt_evidence_not_swallowed():
    d=inputs(); p=d[2]; item=next(v for v in p.values() if v['document_id']=='ML-001'); item['excerpt']+=' corrupted'; d=(d[0],d[1],{item['pool_id']:item},d[3])
    with pytest.raises(ValueError,match='hash mismatch'): make(d).select(sid('direct_factual'))


def test_terms_normalization():
    assert terms('THE Regularization regularization, classiﬁcation.')=={'regularization','classification'}


def test_footer_not_a_bridge():
    c,s,p,r=inputs(); footer='\nCite as: Regularization penalty classification regression. MIT OpenCourseWare.'
    a=record('ML-001','Celestial orbits and planetary gravitational astronomy describe asteroid motion.'+footer)
    b=record('ML-002','Cooking bread requires flour, yeast and a warm oven to prepare dough.'+footer)
    with pytest.raises(SelectionDeferred): make((c,s,{x['pool_id']:x for x in [a,b]},r)).select(sid('cross_document_multi_hop'))


def test_missing_table_context_filtered():
    c,s,p,r=inputs(); a=record('ML-001','Use the table below to compute regularization penalty and model complexity for each model.')
    with pytest.raises(SelectionDeferred): make((c,s,{a['pool_id']:a},r)).select(sid('direct_factual'))


def test_math_cross_topic_neighborhood():
    c,s,p,r=inputs(); a=record('MATH-002','A probability limit and distribution may be discussed in calculus with a derivative.',course=MATH); b=record('MATH-005','A probability limit and distribution concern frequencies of independent random trials.',course=MATH)
    r['default_scopes'][MATH]['readable_document_ids']=['MATH-002','MATH-005']; z=slot('cross_document_multi_hop',course=MATH); s[z['slot_id']]=z
    with pytest.raises(SelectionDeferred): make((c,s,{x['pool_id']:x for x in [a,b]},r)).select(z['slot_id'])

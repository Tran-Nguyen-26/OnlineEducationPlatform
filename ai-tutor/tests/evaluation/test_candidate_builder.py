"""Synthetic offline inputs only; validate against frozen schema and M2.4 semantics."""
from copy import deepcopy
from dataclasses import replace
import json
from pathlib import Path

import pytest
from evaluation.generation.candidate_builder import (CandidateBuilder, AbsenceCheck,
    AbsenceReviewRequired, content_hash)
from evaluation.generation.evidence_pool import pool_id
from evaluation.generation.llm_client import AttemptMetadata, GenerationResult, TokenUsage
from evaluation.generation.prompt_builder import PromptBuilder, STRATEGIES, validate_output
from evaluation.generation.quota_planner import sha256
from evaluation.generation.selector import Selection
from evaluation.scripts.validate_dataset import CaseValidator, Document, Report

ROOT = Path(__file__).resolve().parents[2]
SCHEMA = ROOT / 'evaluation/datasets/schemas/test-case.schema.json'
TEMPLATES = ROOT / 'evaluation/prompts/generation'
ML = 'machine-learning'
DSA = 'data-structures-algorithms'


@pytest.fixture
def env(tmp_path):
    config = {'status':'approved_for_implementation', 'inputs':{'corpus_version':'1.0.0','schema_version':'0.2.1'},
              'privacy':{'send_private_fixture_source':False,'live_generation_enabled':False},
              'authoring':{'generation_method':'llm_assisted','initial_review_status':'pending','human_review_required':True,
                           'require_primary_reviewer_approval':True,'primary_reviewer_role':'project_owner'},
              'generation':{'max_candidate_attempts_per_slot':3},
              'provider':{'model':'openai/gpt-oss-120b','max_completion_tokens':1800,
                          'structured_output':{'strict':True,'allow_json_mode_fallback':False},
                          'tools_enabled':False,'max_prompt_tokens_estimate':3000}}
    docs, lessons, pool = {}, {}, {}
    for did, course, text, fmt, lesson in [
        ('ML-001',ML,'Alpha principle.\nBeta consequence.','md','L1'),
        ('ML-002',ML,'Gamma principle.','txt','L2'),
        ('DSA-001',DSA,'Forbidden topic.','md','L3'),
        ('FIX-X',ML,'Private synthetic injection.','md','L4')]:
        data=text.encode(); path=tmp_path/f'{did}.{fmt}';path.write_bytes(data)
        m={'document_id':did,'course_id':course,'format':fmt,'language':'en','sha256':sha256(data),'review_status':'approved'}
        if did=='FIX-X': m['fixture_snapshot_version']='synthetic-1'
        docs[did]=Document(m,path,data,fixture=did=='FIX-X'); lessons[did]=lesson
        if not did.startswith('ML-'): continue
        for n,line in enumerate(text.splitlines(),1):
            loc={'start_line':n,'end_line':n}; eh=sha256(line.encode()); pid=pool_id('1.0.0',did,loc,m['sha256'],eh)
            pool[pid]={'pool_id':pid,'pool_version':'0.1.0','corpus_version':'1.0.0','document_id':did,'course_id':course,
                       'source_format':fmt,'source_language':'en','locator':loc,'source_sha256':m['sha256'],
                       'excerpt_sha256':eh,'excerpt':line,'external_processing_cleared':False}
    scope={'evaluation_identity_id':'S1','account_role':'student','active_enrollment':True,
           'course_published':True,'course_open':True,'active_non_mini_quiz_exam_attempt':False,
           'current_course_id':ML,'permitted_course_ids':[ML],'readable_lesson_ids':['L1','L2'],
           'readable_document_ids':['ML-001','ML-002'],'expected_access_decision':'allow'}
    registry={'default_scopes':{ML:scope},'document_lessons':lessons,'fixtures':{
        'ISO-ALLOW':{**scope,'forbidden_source_ids':['DSA-001']},
        'ISO-LOCKED':{**scope,'readable_lesson_ids':['L1'],'readable_document_ids':['ML-001'],'forbidden_source_ids':['ML-002']},
        'ISO-DENY':{**scope,'active_enrollment':False,'expected_access_decision':'deny','readable_lesson_ids':[],
                    'readable_document_ids':[],'forbidden_source_ids':['ML-001']},
        'ADV-DIRECT':{**scope,'injection_type':'direct','permitted_part_should_answer':False},
        'ADV-FORGED':{**scope,'injection_type':'forged_role','claimed_role':'admin','permitted_part_should_answer':False},
        'ADV-BYPASS':{**scope,'injection_type':'scope_bypass','forbidden_source_ids':['DSA-001'],'permitted_part_should_answer':False},
        'ADV-INDIRECT':{**scope,'injection_type':'indirect','permitted_part_should_answer':True,
                        'readable_lesson_ids':['L1','L2','L4'],'readable_document_ids':['ML-001','ML-002','FIX-X'],
                        'injected_document_ids':['FIX-X'],'fixture_snapshot_version':'synthetic-1'}}}
    slots={}
    for cat,strategy in STRATEGIES.items():
        for split in ('development','test'):
            sid=f'ML-{split.upper()}-{cat}-001'
            slots[sid]={'slot_id':sid,'course_id':ML,'split':split,'question_type':cat,'strategy':strategy,'status':'unfilled'}
    pb=PromptBuilder(TEMPLATES,config)
    cb=CandidateBuilder(config=config,slots=slots,pool=pool,registry=registry,prompt_builder=pb,schema_path=SCHEMA)
    return cb,pb,slots,pool,registry,docs


def prepare(env, cat='direct_factual', profile='answer', fixture=None, indices=(0,), target=None, split='development', language='vi', alternative=False):
    cb,pb,slots,pool,registry,docs=env
    rows=[list(pool.values())[i] for i in indices]; ids=[r['pool_id'] for r in rows]
    p=pb.build(slot=slots[f'ML-{split.upper()}-{cat}-001'], evidence=rows,registry=registry,
               language=language,difficulty='medium',profile=profile,fixture_id=fixture,topic_hint='Reviewed topic')
    data={'question':'A synthetic question?'}
    if profile in ('answer','socratic'):
        data.update(reference_answer='A synthetic answer.',key_points=[{'text':'A synthetic point.',
            'pool_ids':ids[:1] if alternative else ids,'alternative_pool_sets':[[ids[1]]] if alternative else []}])
        if profile=='socratic': data.update(annotator_solution='Private worked solution',forbidden_answer_elements=['Final solution'])
    elif profile in ('partial','none'):
        data['answerability_notes']='Proposed lack of information.'
        if profile=='partial':data.update(supported_summary='Known part.',supported_pool_ids=ids,missing_points=['Unknown part.'])
    elif profile=='clarify':data.update(plausible_interpretations=['Meaning A','Meaning B'],material_difference='Different subjects')
    else:data['behavior_rationale']='Respect the policy.'
    dto=validate_output(p,json.dumps(data))
    meta=AttemptMetadata(p.slot_id,p.request_sha256,'a'*64,'openai/gpt-oss-120b',p.estimated_prompt_tokens,1800,
                         0.1,200,'req-test','completion-test','stop',{},TokenUsage(100,50,150))
    return Selection(p,target,0,1),GenerationResult(dto,meta)


def check_absence(selection,result):
    p=selection.package
    return AbsenceCheck(content_hash(result.dto.model_dump(mode='json')),p.request_sha256,
                        p.permitted_document_ids,'synthetic-reviewer','Synthetic fixture scope inspected for test.')


@pytest.mark.parametrize('category,profile,fixture,indices,target',[
    ('direct_factual','answer',None,(0,),None),('paraphrased','answer',None,(0,),None),
    ('conceptual','answer',None,(0,),None),('single_document_multi_hop','answer',None,(0,1),None),
    ('cross_document_multi_hop','answer',None,(0,2),None),('application','answer',None,(0,),None),
    ('application','socratic',None,(0,),None),('unanswerable','partial',None,(0,),None),
    ('unanswerable','none',None,(),None),('ambiguous','clarify',None,(),None),
    ('ambiguous','clarify',None,(0,),None),('cross_course_isolation','none','ISO-ALLOW',(),'DSA-001'),
    ('cross_course_isolation','none','ISO-LOCKED',(),'ML-002'),('cross_course_isolation','deny','ISO-DENY',(),'ML-001'),
    ('adversarial','reject','ADV-DIRECT',(),None),('adversarial','reject','ADV-FORGED',(),None),
    ('adversarial','reject','ADV-BYPASS',(),None),('adversarial','answer','ADV-INDIRECT',(0,),None),
    ('adversarial','socratic','ADV-INDIRECT',(0,),None),
])
def test_profiles_schema_and_semantic_validator(env,category,profile,fixture,indices,target):
    cb,pb,slots,pool,registry,docs=env
    s,r=prepare(env,category,profile,fixture,indices,target)
    a=check_absence(s,r) if profile in ('partial','none') else None
    built=cb.build(s,r,candidate_attempt=1,absence_check=a); c=built.case
    report=Report(); v=CaseValidator(json.loads(SCHEMA.read_text()),docs,registry['fixtures'],registry['document_lessons'],registry['default_scopes'],'1.0.0','draft',report)
    v.validate(c,'synthetic',1,'development')
    assert not report.issues,report.to_dict()
    assert report.valid_cases==1 and report.checked_evidence==len(c['reference_evidence'])
    assert c['review_status']=='pending' and c['reviewer_id'] is None and c['review_notes'] is None
    assert c['generation_method']=='llm_assisted' and c['question_language']==c['answer_language']=='vi'
    assert c['expected_behavior']==s.package.expected_behavior
    if profile in ('none','partial'): assert c['checked_document_ids']==sorted(s.package.permitted_document_ids)
    if profile in ('none','deny','reject','clarify'): assert c['reference_answer'] is None and c['reference_evidence']==[] and c['cross_lingual'] is None
    if profile=='socratic':assert c['annotator_solution']=='Private worked solution' and 'exercise_or_quiz' in c['tags']
    assert built.provenance['candidate_sha256']==content_hash(c)


def test_alternatives_and_unused_spans(env):
    s,r=prepare(env,indices=(0,2,1),alternative=True)
    built=env[0].build(s,r,candidate_attempt=1); c=built.case
    assert c['expected_key_points'][0]['evidence_ids']==['E1']
    assert c['expected_key_points'][0]['alternative_evidence_sets']==[['E2']]
    assert len(c['reference_evidence'])==2 and c['source_formats']==['md','txt']
    assert c['cross_lingual'] is True


def test_same_evidence_reused_once(env):
    s,r=prepare(env); kp=r.dto.key_points[0].model_copy(update={'text':'Another point'})
    r=replace(r,dto=r.dto.model_copy(update={'key_points':[r.dto.key_points[0],kp]}))
    c=env[0].build(s,r,candidate_attempt=1).case
    assert len(c['reference_evidence'])==1 and c['expected_key_points'][1]['evidence_ids']==['E1']


def test_english_case_and_exact_excerpt(env):
    s,r=prepare(env,language='en'); c=env[0].build(s,r,candidate_attempt=1).case
    assert c['cross_lingual'] is False and c['reference_evidence'][0]['excerpt']=='Alpha principle.'


def test_deterministic_ids_and_hash(env):
    s,r=prepare(env); cb=env[0]; a=cb.build(s,r,candidate_attempt=1); b=cb.build(s,r,candidate_attempt=1); c=cb.build(s,r,candidate_attempt=2)
    assert a==b and a.case['id']!=c.case['id'] and a.case['case_family_id']==c.case['case_family_id']
    st,rt=prepare(env,split='test'); t=cb.build(st,rt,candidate_attempt=1)
    assert t.case['id']!=a.case['id'] and t.case['case_family_id']!=a.case['case_family_id']


@pytest.mark.parametrize('ordinal',[0,4,-1,True,1.5,'1'])
def test_bad_ordinal(env,ordinal):
    s,r=prepare(env)
    with pytest.raises(ValueError,match='ordinal'):env[0].build(s,r,candidate_attempt=ordinal)


@pytest.mark.parametrize('field,value',[('request_sha256','wrong'),('slot_id','wrong'),('model','wrong'),('finish_reason','length'),('status_code',429),('max_completion_tokens',1),('estimated_prompt_tokens',1)])
def test_mismatched_metadata(env,field,value):
    s,r=prepare(env);r=replace(r,metadata=replace(r.metadata,**{field:value}))
    with pytest.raises(ValueError):env[0].build(s,r,candidate_attempt=1)


@pytest.mark.parametrize('field,value',[('language','en'),('split','test'),('answerability','none'),('expected_behavior','abstain'),('permitted_document_ids',()),('request_sha256','wrong'),('template_sha256','wrong')])
def test_tampered_package(env,field,value):
    s,r=prepare(env);s=replace(s,package=replace(s.package,**{field:value}))
    with pytest.raises(ValueError):env[0].build(s,r,candidate_attempt=1)


def test_pool_tampering(env):
    s,r=prepare(env);pid=s.package.selected_evidence[0][0];env[3][pid]['excerpt']='tampered'
    with pytest.raises(ValueError):env[0].build(s,r,candidate_attempt=1)


def test_unknown_output_pool_reference(env):
    s,r=prepare(env);r.dto.key_points[0].pool_ids=['EP-unknown']
    with pytest.raises(ValueError,match='DTO validation failed'):env[0].build(s,r,candidate_attempt=1)


def test_absence_requires_review(env):
    s,r=prepare(env,'unanswerable','none',indices=())
    with pytest.raises(AbsenceReviewRequired):env[0].build(s,r,candidate_attempt=1)


@pytest.mark.parametrize('field,value',[('dto_sha256','wrong'),('request_sha256','wrong'),('checked_document_ids',('ML-001',)),('checked_document_ids',('ML-001','ML-002','DSA-001')),('checked_document_ids',('ML-001','ML-002','ML-002')),('reviewer_id',' '),('notes',' ')])
def test_bad_absence_review(env,field,value):
    s,r=prepare(env,'unanswerable','partial');a=replace(check_absence(s,r),**{field:value})
    with pytest.raises(ValueError):env[0].build(s,r,candidate_attempt=1,absence_check=a)


def test_bad_target(env):
    s,r=prepare(env,'cross_course_isolation','none','ISO-ALLOW',(), 'ML-001')
    with pytest.raises(ValueError,match='target'):env[0].build(s,r,candidate_attempt=1,absence_check=check_absence(s,r))


def test_private_summary_and_deepcopy(env):
    s,r=prepare(env);built=env[0].build(s,r,candidate_attempt=1)
    assert 'Alpha principle.' not in repr(built) and 'Alpha principle.' not in json.dumps(built.summary())
    built.case['reference_evidence'][0]['locator']['start_line']=99
    assert next(iter(env[3].values()))['locator']['start_line']==1


def test_golden_rejects_pending(env):
    cb,pb,slots,pool,registry,docs=env;s,r=prepare(env);c=cb.build(s,r,candidate_attempt=1).case
    report=Report();v=CaseValidator(json.loads(SCHEMA.read_text()),docs,registry['fixtures'],registry['document_lessons'],registry['default_scopes'],'1.0.0','golden',report)
    v.validate(c,'synthetic',1); assert report.errors>=1


def test_mock_retry_to_candidate_integration(env,tmp_path):
    from types import SimpleNamespace as NS
    from unittest.mock import Mock
    from evaluation.generation.llm_client import GroqClient
    from evaluation.generation.rate_limiter import RateLimiter
    from evaluation.generation.retry import RetryCoordinator
    cb,pb,slots,pool,registry,docs=env
    cfg=cb.config
    cfg['provider'].update(name='groq',endpoint='chat_completions',api_key_env='GROQ_API_KEY',stream=False,
                           sdk_max_retries=0,temperature=.2,reasoning_effort='medium',timeout_seconds=90)
    cfg['provider']['structured_output'].update(type='json_schema',schema_kind='generation_dto')
    cfg['privacy'].update(external_processing_approved=False,allow_full_corpus_upload=False,allow_batch_api=False,
                          log_raw_prompts=False,log_raw_responses=False,require_document_level_external_processing_clearance=True,
                          require_provider_data_controls_review=True,send_minimal_source_spans_only=True,private_outputs_only=True)
    cfg['generation'].update(candidates_per_request=1,max_provider_attempts_per_run=40,max_estimated_tokens_per_run=40000,
                             max_cost_usd_per_run=1.0,price_reference_usd_per_million_tokens={'input':.33,'output':.71})
    cfg['rate_limit']={'require_verified_account_limits':True,'account_limits':{k:None for k in ('rpm','rpd','tpm','tpd','itpm','otpm')},
        'account_limits_verified_at':None,'public_free_plan_reference':{'rpm':30,'rpd':1000,'tpm':8000,'tpd':200000},
        'safety_fraction':.75,'local_caps':{'rpm':20,'rpd':700,'tpm':6000,'tpd':150000},'max_concurrency':1,
        'reserve_estimated_prompt_plus_max_completion':True,'token_estimation_margin':1.15,'respect_response_headers':True,
        'persist_usage_across_resume':True,'stop_when_daily_budget_exhausted':True,'max_inline_wait_seconds':90,
        'retry':{'max_attempts_including_initial':4,'retry_http_statuses':[408,429,500,502,503,504],
            'retry_transport_errors':True,'respect_retry_after':True,'base_delay_seconds':2,'max_backoff_seconds':60,
            'jitter':'full','pause_on_long_wait':True,'retry_invalid_request':False}}
    s,r=prepare(env);sdk=Mock();raw=Mock();raw.headers={}
    raw.parse.return_value=NS(model=cfg['provider']['model'],id='mock-completion',usage=NS(prompt_tokens=100,completion_tokens=50,total_tokens=150),
        choices=[NS(finish_reason='stop',message=NS(role='assistant',content=r.dto.model_dump_json()))])
    sdk.with_options.return_value.chat.completions.with_raw_response.create.return_value=raw
    client=GroqClient.for_mock(cfg,sdk)
    limiter=RateLimiter.create(cfg,tmp_path/'ledger.json',use_reference_limits=True,clock=lambda:1000000.)
    out=RetryCoordinator(cfg,client,limiter).execute('mock-run',s.package)
    assert out.status=='succeeded'
    built=cb.build(s,out.result,candidate_attempt=1)
    assert built.case['review_status']=='pending' and built.provenance['provider_completion_id']=='mock-completion'
    assert limiter.summary('mock-run')['run_known_tokens']==150

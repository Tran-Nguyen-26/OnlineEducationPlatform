"""Offline tests: real client/limiter code, SDK mock, fake clock, private-free data."""
from dataclasses import replace
import hashlib
import json
from pathlib import Path
from types import SimpleNamespace as NS
from unittest.mock import Mock

import pytest

from evaluation.generation.evidence_pool import pool_id
from evaluation.generation.llm_client import GroqClient, MODEL, AttemptFailure, AttemptMetadata, TokenUsage, ClientConfigurationError
from evaluation.generation.prompt_builder import PromptBuilder
from evaluation.generation.rate_limiter import RateLimiter, RateLimitBlocked, LedgerError, ConfigurationError
from evaluation.generation.retry import RetryCoordinator, RetryPolicy, RetryConfigurationError


@pytest.fixture
def config():
    return {'status':'approved_for_implementation','inputs':{'corpus_version':'1.0.0','schema_version':'0.2.1'},
        'provider':{'name':'groq','model':MODEL,'endpoint':'chat_completions','api_key_env':'GROQ_API_KEY',
            'structured_output':{'type':'json_schema','strict':True,'schema_kind':'generation_dto','allow_json_mode_fallback':False},
            'stream':False,'tools_enabled':False,'sdk_max_retries':0,'temperature':0.2,'reasoning_effort':'medium',
            'max_prompt_tokens_estimate':3000,'max_completion_tokens':1800,'timeout_seconds':90},
        'privacy':{'live_generation_enabled':False,'external_processing_approved':False,'send_private_fixture_source':False,
            'allow_full_corpus_upload':False,'allow_batch_api':False,'log_raw_prompts':False,'log_raw_responses':False,
            'require_document_level_external_processing_clearance':True,'require_provider_data_controls_review':True,
            'send_minimal_source_spans_only':True,'private_outputs_only':True},
        'generation':{'candidates_per_request':1,'max_provider_attempts_per_run':40,'max_estimated_tokens_per_run':40000,
            'max_cost_usd_per_run':1.0,'price_reference_usd_per_million_tokens':{'input':.33,'output':.71}},
        'rate_limit':{'require_verified_account_limits':True,'account_limits':{k:None for k in ('rpm','rpd','tpm','tpd','itpm','otpm')},
            'account_limits_verified_at':None,'public_free_plan_reference':{'rpm':30,'rpd':1000,'tpm':8000,'tpd':200000},
            'safety_fraction':.75,'local_caps':{'rpm':20,'rpd':700,'tpm':6000,'tpd':150000},'max_concurrency':1,
            'reserve_estimated_prompt_plus_max_completion':True,'token_estimation_margin':1.15,'respect_response_headers':True,
            'persist_usage_across_resume':True,'stop_when_daily_budget_exhausted':True,'max_inline_wait_seconds':90,
            'retry':{'max_attempts_including_initial':4,'retry_http_statuses':[408,429,500,502,503,504],
                'retry_transport_errors':True,'respect_retry_after':True,'base_delay_seconds':2,'max_backoff_seconds':60,
                'jitter':'full','pause_on_long_wait':True,'retry_invalid_request':False}}}


@pytest.fixture
def package(config):
    course='machine-learning'; doc='ML-001'; text='PRIVATE_EXCERPT: Regularization penalizes overly complex models.'
    h=hashlib.sha256(text.encode()).hexdigest(); loc={'start_line':1,'end_line':1}; source='a'*64
    item={'pool_id':pool_id('1.0.0',doc,loc,source,h),'corpus_version':'1.0.0','pool_version':'0.1.0',
        'document_id':doc,'course_id':course,'source_format':'md','source_language':'en','excerpt':text,
        'excerpt_sha256':h,'source_sha256':source,'locator':loc,'external_processing_cleared':False}
    slot={'slot_id':'ML-DEVELOPMENT-direct_factual-001','course_id':course,'split':'development',
        'question_type':'direct_factual','strategy':'evidence_based','status':'unfilled'}
    registry={'default_scopes':{course:{'current_course_id':course,'expected_access_decision':'allow','readable_document_ids':[doc]}},'fixtures':{}}
    templates=Path(__file__).resolve().parents[2]/'evaluation/prompts/generation'
    return PromptBuilder(templates,config).build(slot=slot,evidence=[item],registry=registry,language='vi',difficulty='easy',profile='answer')


class Clock:
    def __init__(self): self.t=1_000_000.; self.sleeps=[]
    def __call__(self): return self.t
    def sleep(self, seconds): self.sleeps.append(seconds); self.t+=seconds


def http_error(status, headers=None):
    exc=RuntimeError('PRIVATE_PROVIDER_BODY'); exc.status_code=status; exc.response=NS(headers=headers or {})
    return exc


def completion(package, *, content=None, finish='stop', usage=True, headers=None, model=MODEL):
    data={'question':'PRIVATE_QUESTION','reference_answer':'PRIVATE_ANSWER','key_points':[{'text':'K','pool_ids':[package.selected_evidence[0][0]],'alternative_pool_sets':[]}]}
    raw=Mock(); raw.headers=headers or {}
    raw.parse.return_value=NS(model=model,id='completion-1',usage=NS(prompt_tokens=100,completion_tokens=50,total_tokens=150) if usage else None,
        choices=[NS(finish_reason=finish,message=NS(role='assistant',content=json.dumps(data) if content is None else content))])
    return raw


def setup(config,tmp_path, effects, *, fraction=.5, clock=None, sleep=None, ledger=None):
    clock=clock or Clock(); sdk=Mock(); create=sdk.with_options.return_value.chat.completions.with_raw_response.create
    create.side_effect=effects
    client=GroqClient.for_mock(config,sdk)
    limiter=ledger or RateLimiter.create(config,tmp_path/'usage.json',use_reference_limits=True,clock=clock)
    coord=RetryCoordinator(config,client,limiter,sleep=sleep or clock.sleep,monotonic=clock,random_fraction=lambda:fraction)
    return coord,limiter,clock,create


def test_success_is_accounted_and_safe(config,tmp_path,package):
    c,l,clock,call=setup(config,tmp_path,[completion(package)])
    out=c.execute('run',package)
    assert out.status=='succeeded' and out.result.dto.question=='PRIVATE_QUESTION'
    assert out.total_attempts==1 and len(out.attempts)==1 and call.call_count==1 and clock.sleeps==[]
    assert l.summary('run')['run_known_tokens']==150 and l.summary('run')['pending']==0
    assert 'PRIVATE_' not in json.dumps(out.summary()) and 'PRIVATE_' not in repr(out)
    assert 'PRIVATE_' not in l.path.read_text()


@pytest.mark.parametrize('status',[408,429,500,502,503,504])
def test_transient_then_success(config,tmp_path,package,status):
    c,l,clock,call=setup(config,tmp_path,[http_error(status),completion(package)])
    out=c.execute('run',package)
    assert out.status=='succeeded' and out.total_attempts==2 and call.call_count==2
    assert out.attempts[0].attempt_id!=out.attempts[1].attempt_id
    assert out.attempts[0].retry_delay_seconds==1 and out.attempts[0].metadata.usage is None
    assert l.summary('run')['run_unknown_attempts']==1 and l.summary('run')['pending']==0
    assert call.call_args_list[0]==call.call_args_list[1]
    assert sum(clock.sleeps)>=1


@pytest.mark.parametrize('exc',[TimeoutError,ConnectionError])
def test_transport_retries(config,tmp_path,package,exc):
    c,l,clock,call=setup(config,tmp_path,[exc('PRIVATE_ERROR'),completion(package)])
    assert c.execute('run',package).status=='succeeded' and call.call_count==2
    assert l.summary('run')['run_unknown_attempts']==1


@pytest.mark.parametrize('status',[400,401,403,404,409,413,422,498,501])
def test_nonretryable_http(config,tmp_path,package,status):
    c,l,clock,call=setup(config,tmp_path,[http_error(status)])
    out=c.execute('run',package)
    assert out.status=='fatal' and out.total_attempts==1 and not clock.sleeps and call.call_count==1
    assert l.summary('run')['pending']==0


@pytest.mark.parametrize('finish,content,expected',[('length',None,'truncated'),('content_filter',None,'refused'),('stop','{','invalid_dto'),('stop',' ','empty_or_invalid_content')])
def test_candidate_errors_not_retried(config,tmp_path,package,finish,content,expected):
    c,l,clock,call=setup(config,tmp_path,[completion(package,finish=finish,content=content)])
    out=c.execute('run',package)
    assert out.status=='candidate_rejected' and out.last_error_kind==expected and call.call_count==1
    assert l.summary('run')['run_known_tokens']==150 and not clock.sleeps


def test_model_mismatch_fatal(config,tmp_path,package):
    c,l,clock,call=setup(config,tmp_path,[completion(package,model='unexpected')])
    assert c.execute('run',package).status=='fatal' and call.call_count==1


def test_429_long_wait_persists_on_restart(config,tmp_path,package):
    c,l,clock,call=setup(config,tmp_path,[http_error(429,{'Retry-After':'120'})])
    out=c.execute('run',package)
    assert out.status=='paused' and out.total_attempts==1 and out.decision.resume_at==clock.t+120 and not clock.sleeps
    l=RateLimiter.open(config,l.path,use_reference_limits=True,clock=clock)
    c,l,clock,call=setup(config,tmp_path,[completion(package)],clock=clock,ledger=l)
    assert c.execute('run',package).status=='paused' and call.call_count==0
    clock.t+=120
    out=c.execute('run',package)
    assert out.status=='succeeded' and out.total_attempts==2 and out.attempts[0].attempt_number==2


def test_short_retry_after_never_early(config,tmp_path,package):
    c,l,clock,call=setup(config,tmp_path,[http_error(429,{'retry-after':'12'}),completion(package)])
    out=c.execute('run',package)
    assert out.status=='succeeded' and sum(clock.sleeps)>=12
    assert out.attempts[0].retry_delay_seconds==12


def test_local_backoff_persists_when_paused(config,tmp_path,package):
    config['rate_limit']['max_inline_wait_seconds']=1
    c,l,clock,call=setup(config,tmp_path,[http_error(503)],fraction=1)
    out=c.execute('run',package)
    assert out.status=='paused' and out.decision.resume_at>=clock.t+2
    l=RateLimiter.open(config,l.path,use_reference_limits=True,clock=clock)
    assert l.summary('run')['not_before']==clock.t+2


def test_provider_daily_headroom_pauses(config,tmp_path,package):
    c,l,clock,call=setup(config,tmp_path,[http_error(429,{'x-ratelimit-remaining-requests':'0','x-ratelimit-reset-requests':'2m','retry-after':'1'})])
    out=c.execute('run',package)
    assert out.status=='paused' and 'provider_rpd' in out.decision.reasons and call.call_count==1 and not clock.sleeps


def test_tpm_admission_combines_wait_with_backoff(config,tmp_path,package):
    # Each unknown attempt retains its full reservation; 2 will not fit in 6000 TPM.
    c,l,clock,call=setup(config,tmp_path,[TimeoutError(),completion(package)])
    out=c.execute('run',package)
    assert out.status=='succeeded' and clock.sleeps==[60.0] and out.waited_seconds==60


def test_cumulative_inline_wait_budget(config,tmp_path,package):
    c,l,clock,call=setup(config,tmp_path,[TimeoutError(),TimeoutError(),completion(package)])
    out=c.execute('run',package)
    assert out.status=='paused' and 'inline_wait_budget' in out.decision.reasons
    assert out.total_attempts==2 and clock.sleeps==[60.] and call.call_count==2


def test_retry_cap_including_initial_and_restart(config,tmp_path,package):
    config['rate_limit']['retry']['max_attempts_including_initial']=2
    c,l,clock,call=setup(config,tmp_path,[http_error(503),http_error(503)])
    out=c.execute('run',package)
    assert out.status=='retry_exhausted' and out.total_attempts==2 and call.call_count==2
    clock.t+=100
    l=RateLimiter.open(config,l.path,use_reference_limits=True,clock=clock)
    c,l,clock,call=setup(config,tmp_path,[completion(package)],clock=clock,ledger=l)
    out=c.execute('run',package)
    assert out.status=='retry_exhausted' and out.total_attempts==2 and call.call_count==0


def test_four_attempts_when_windows_allow(config,tmp_path,package):
    config['rate_limit']['public_free_plan_reference']['tpm']=40000
    config['rate_limit']['local_caps']['tpm']=30000
    c,l,clock,call=setup(config,tmp_path,[http_error(503)]*4)
    out=c.execute('run',package)
    assert out.status=='retry_exhausted' and out.total_attempts==4 and call.call_count==4
    assert [a.retry_delay_seconds for a in out.attempts]==[1,2,4,8]
    assert clock.sleeps==[1,2,4]


def test_run_budget_prevents_retry(config,tmp_path,package):
    config['generation']['max_provider_attempts_per_run']=1
    c,l,clock,call=setup(config,tmp_path,[http_error(503),completion(package)])
    out=c.execute('run',package)
    assert out.status=='run_exhausted' and 'run_attempts' in out.decision.reasons and call.call_count==1


def test_impossible_request_never_sent(config,tmp_path,package):
    config['rate_limit']['local_caps']['tpm']=1000
    c,l,clock,call=setup(config,tmp_path,[completion(package)])
    out=c.execute('run',package)
    assert out.status=='impossible' and out.total_attempts==0 and call.call_count==0


def test_disabled_transport_retries(config,tmp_path,package):
    config['rate_limit']['retry']['retry_transport_errors']=False
    c,l,clock,call=setup(config,tmp_path,[TimeoutError()])
    assert c.execute('run',package).status=='fatal' and call.call_count==1


def test_preflight_does_not_reserve(config,tmp_path,package):
    c,l,clock,call=setup(config,tmp_path,[completion(package)])
    with pytest.raises(ClientConfigurationError): c.execute('run',replace(package,request_sha256='bad'))
    assert l.summary('run')['run_attempts']==0 and call.call_count==0


def test_pending_recovery_is_not_automatic(config,tmp_path,package):
    c,l,clock,call=setup(config,tmp_path,[KeyboardInterrupt()])
    with pytest.raises(KeyboardInterrupt): c.execute('run',package)
    assert l.summary('run')['pending']==1
    c,l,clock,call=setup(config,tmp_path,[completion(package)],clock=clock,ledger=l)
    assert c.execute('run',package).status=='paused' and call.call_count==0
    l.recover_pending(confirm_no_request_in_flight=True)
    assert l.request_attempt_count('run',package.request_sha256)==1


def test_settlement_failure_stops_without_retry(config,tmp_path,package,monkeypatch):
    c,l,clock,call=setup(config,tmp_path,[completion(package),completion(package)])
    def fail(*args,**kwargs): raise LedgerError('Cannot persist')
    monkeypatch.setattr(l,'settle',fail)
    with pytest.raises(LedgerError): c.execute('run',package)
    assert call.call_count==1 and l.summary('run')['pending']==1


def test_unknown_success_usage_is_conservatively_charged(config,tmp_path,package):
    c,l,clock,call=setup(config,tmp_path,[completion(package,usage=False)])
    out=c.execute('run',package)
    assert out.status=='succeeded' and l.summary('run')['run_unknown_attempts']==1
    assert l.summary('run')['run_accounted_tokens']==l.summary('run')['run_estimated_tokens']


def test_provider_limit_reduction_stops_retry(config,tmp_path,package):
    c,l,clock,call=setup(config,tmp_path,[http_error(429,{'x-ratelimit-limit-tokens':'1000'})])
    out=c.execute('run',package)
    assert out.status=='paused' and out.decision.reasons==('provider_limit_below_policy_tpm',) and call.call_count==1


@pytest.mark.parametrize('key,value',[('max_attempts_including_initial',0),('max_attempts_including_initial',True),('jitter','none'),('respect_retry_after',False),('pause_on_long_wait',False),('retry_invalid_request',True),('retry_http_statuses',[401]),('retry_http_statuses',[429,429]),('base_delay_seconds',float('nan')),('max_backoff_seconds',1)])
def test_policy_invalid(config,key,value):
    config['rate_limit']['retry'][key]=value
    with pytest.raises(RetryConfigurationError): RetryPolicy.from_config(config)


def test_backoff_jitter_and_cap(config):
    config['rate_limit']['retry']['max_attempts_including_initial']=10
    p=RetryPolicy.from_config(config)
    assert [p.backoff_ceiling(i) for i in range(1,9)]==[2,4,8,16,32,60,60,60]


@pytest.mark.parametrize('header,expected',[('120',120),('2.5',2.5),('bad',1),('1m',1),(None,1),('0',0)])
def test_retry_after_parser(config,header,expected):
    p=RetryPolicy.from_config(config)
    m=AttemptMetadata('slot','a'*64,'b'*64,MODEL,1000,1800,0,429,None,None,None,{'retry-after':header} if header is not None else {})
    assert p.retry_delay(AttemptFailure('rate_limit',True,m),1,random_fraction=lambda:0)==expected


def test_policy_mismatch(config,tmp_path,package):
    c,l,clock,call=setup(config,tmp_path,[completion(package)])
    config['rate_limit']['local_caps']['rpm']=10
    with pytest.raises(RetryConfigurationError): RetryCoordinator(config,c.client,l)


def test_invalid_jitter_sample(config):
    p=RetryPolicy.from_config(config)
    m=AttemptMetadata('slot','a'*64,'b'*64,MODEL,1000,1800,0,503,None,None,None,{})
    with pytest.raises(RetryConfigurationError): p.retry_delay(AttemptFailure('server_error',True,m),1,random_fraction=lambda:1.5)


def test_atomic_request_cap_is_per_run_and_hash(config,tmp_path,package):
    c,l,clock,call=setup(config,tmp_path,[completion(package)])
    assert c.execute('run',package).status=='succeeded'
    with pytest.raises(RateLimitBlocked) as e: l.reserve_package('run',package,max_attempts_for_request=1)
    assert e.value.decision.reasons==('request_attempts',)
    r=l.reserve_package('different-run',package,max_attempts_for_request=1)
    assert r.run_id=='different-run'


def test_invalid_settlement_delay_leaves_reservation_pending(config,tmp_path,package):
    c,l,clock,call=setup(config,tmp_path,[completion(package)])
    r=l.reserve_package('run',package)
    m=AttemptMetadata('slot',r.request_sha256,'b'*64,MODEL,r.estimated_prompt_tokens,r.reserved_completion_tokens,0,429,None,None,None,{},None)
    with pytest.raises(ConfigurationError): l.settle(r,m,retry_delay_seconds=-1)
    assert l.summary('run')['pending']==1

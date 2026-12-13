from copy import deepcopy
from dataclasses import replace
import json
from pathlib import Path
from types import SimpleNamespace as NS
from unittest.mock import Mock

import pytest

from evaluation.generation.llm_client import AttemptFailure, AttemptMetadata, GroqClient, MODEL, TokenUsage
from evaluation.generation.rate_limiter import (ConfigurationError, LedgerError, RateLimitBlocked,
    RateLimiter, RatePolicy, parse_reset_seconds)


@pytest.fixture
def config():
    return {'status':'approved_for_implementation', 'provider':{'name':'groq','model':MODEL,
        'sdk_max_retries':0,'max_prompt_tokens_estimate':3000,'max_completion_tokens':1800},
        'privacy':{'live_generation_enabled':False}, 'rate_limit':{
        'require_verified_account_limits':True,'account_limits':{'rpm':None,'rpd':None,'tpm':None,'tpd':None,'itpm':None,'otpm':None},
        'account_limits_verified_at':None, 'public_free_plan_reference':{'rpm':30,'rpd':1000,'tpm':8000,'tpd':200000},
        'safety_fraction':.75,'local_caps':{'rpm':20,'rpd':700,'tpm':6000,'tpd':150000},
        'max_concurrency':1,'reserve_estimated_prompt_plus_max_completion':True,'token_estimation_margin':1.15,
        'respect_response_headers':True,'persist_usage_across_resume':True,'stop_when_daily_budget_exhausted':True,'max_inline_wait_seconds':90},
        'generation':{'max_provider_attempts_per_run':40,'max_estimated_tokens_per_run':40000,'max_cost_usd_per_run':1.0,
            'price_reference_usd_per_million_tokens':{'input':.33,'output':.71}}}


class Clock:
    def __init__(self): self.t = 1000000.
    def __call__(self): return self.t
    def advance(self, seconds): self.t += seconds


@pytest.fixture
def clock(): return Clock()


def create(config, tmp_path, clock):
    return RateLimiter.create(config, tmp_path/'usage.json', use_reference_limits=True, clock=clock)


def reserve(limiter, run='run-1', n=1000):
    return limiter.reserve(run, request_sha256='a'*64, estimated_prompt_tokens=n)


def check(limiter, run='run-1', n=1000):
    return limiter.check(run, request_sha256='a'*64, estimated_prompt_tokens=n)


def meta(r, usage=TokenUsage(1000, 500, 1500, 200, 100), status=200, headers=None):
    return AttemptMetadata('ML-slot', r.request_sha256, 'b'*64, MODEL, r.estimated_prompt_tokens,
        r.reserved_completion_tokens, .5, status, 'req-1', 'completion-1', 'stop', headers or {}, usage)


def test_policy_reference_explicit(config):
    with pytest.raises(ConfigurationError): RatePolicy.from_config(config)
    p=RatePolicy.from_config(config,use_reference_limits=True)
    assert p.limits=={'rpm':20,'rpd':700,'tpm':6000,'tpd':150000}
    assert p.limit_source=='mock_reference' and p.cost_nanos(1000,500)==685000


def test_verified_limits_and_split(config):
    config['rate_limit']['account_limits']={'rpm':10,'rpd':100,'tpm':6000,'tpd':80000,'itpm':2000,'otpm':4000}
    config['rate_limit']['account_limits_verified_at']='2026-12-09'
    p=RatePolicy.from_config(config)
    assert p.limits=={'rpm':7,'rpd':75,'tpm':4500,'tpd':60000,'itpm':1500,'otpm':3000}
    assert p.limit_source=='verified_mock'


def test_verified_date_requires_documented_format(config):
    config['rate_limit']['account_limits']={'rpm':10,'rpd':100,'tpm':6000,'tpd':80000,'itpm':None,'otpm':None}
    config['rate_limit']['account_limits_verified_at']='20261209'
    with pytest.raises(ConfigurationError, match='YYYY-MM-DD'):
        RatePolicy.from_config(config)


@pytest.mark.parametrize('group,key,value',[('privacy','live_generation_enabled',True),('rate_limit','max_concurrency',2),
    ('rate_limit','safety_fraction',1.1),('rate_limit','token_estimation_margin',.9),('rate_limit','persist_usage_across_resume',False),
    ('rate_limit','respect_response_headers',False),('provider','sdk_max_retries',1),('provider','max_completion_tokens',True),
    ('generation','max_estimated_tokens_per_run',0),('generation','max_cost_usd_per_run',float('nan'))])
def test_bad_config(config,group,key,value):
    config[group][key]=value
    with pytest.raises(ConfigurationError): RatePolicy.from_config(config,use_reference_limits=True)


def test_reservation_and_reconciliation(config,tmp_path,clock):
    l=create(config,tmp_path,clock); r=reserve(l,n=1560)
    assert (r.reserved_prompt_tokens,r.reserved_completion_tokens,r.total_tokens)==(1794,1800,3594)
    assert l.summary('run-1')['window_usage']['tpm']==3594
    assert check(l).reasons==('inflight_attempt',)
    l.settle(r,meta(r)); s=l.summary('run-1')
    assert s['window_usage']=={'rpm':1,'rpd':1,'tpm':1500,'tpd':1500}
    assert s['run_estimated_tokens']==3594 and s['run_known_tokens']==1500
    assert s['run_accounted_cost_nanos']==685000 and s['pending']==0


def test_deepseek_parallel_reservations_share_all_limits(config,tmp_path,clock):
    config['provider'].update(name='deepseek',model='deepseek-flash')
    config['rate_limit'].update(deepseek_concurrency_limit=2500,
                                deepseek_limits_checked_at='2026-12-10',max_concurrency=5)
    config['rate_limit']['local_caps'].update(rpm=5,rpd=100,tpm=15000,tpd=100000)
    limiter=RateLimiter.create(config,tmp_path/'deepseek.json',clock=clock)
    reservations=[limiter.reserve('run-1',request_sha256=f'{i:064x}',
                                  estimated_prompt_tokens=1000,operation_id=f'op-{i}') for i in range(5)]
    assert limiter.summary('run-1')['pending']==5
    assert limiter.summary('run-1')['window_usage']['tpm']==5*2950
    assert check(limiter).reasons==('inflight_attempt',)
    with pytest.raises(LedgerError,match='exactly one'):
        limiter.recover_pending(confirm_no_request_in_flight=True)
    limiter.recover_pending(confirm_no_request_in_flight=True,attempt_id=reservations[0].attempt_id)
    assert limiter.summary('run-1')['pending']==4
    assert check(limiter).reasons==('rpm','tpm')
    clock.advance(61)
    assert check(limiter).allowed
    sixth=reserve(limiter,run='run-2')
    assert sixth.attempt_id not in {r.attempt_id for r in reservations}
    assert limiter.summary('run-2')['pending']==5
    assert limiter.summary('run-2')['run_attempts']==1


@pytest.mark.parametrize('usage',[None,TokenUsage(1,2,4),TokenUsage(-1,1,0),TokenUsage(0,0,0)])
def test_unknown_usage_preserved(config,tmp_path,clock,usage):
    l=create(config,tmp_path,clock); r=reserve(l)
    l.settle(r,meta(r,usage=usage,status=429)); s=l.summary('run-1')
    assert s['run_accounted_tokens']==2950 and s['run_unknown_attempts']==1 and s['run_known_tokens']==0


def test_usage_overrun_stops(config,tmp_path,clock):
    l=create(config,tmp_path,clock); r=reserve(l)
    l.settle(r,meta(r,usage=TokenUsage(1300,500,1800)))
    assert l.summary('run-1')['run_known_tokens']==1800
    assert check(l).reasons==('usage_exceeded_reservation',)
    assert check(l).action=='pause'


@pytest.mark.parametrize('dimension,cap,estimate,usage,window',[('rpm',1,1000,TokenUsage(100,50,150),60),
    ('tpm',3000,1000,None,60),('rpd',1,1000,TokenUsage(100,50,150),86400),('tpd',3000,1000,None,86400)])
def test_sliding_windows(config,tmp_path,clock,dimension,cap,estimate,usage,window):
    config['rate_limit']['local_caps'][dimension]=cap
    l=create(config,tmp_path,clock); r=reserve(l,n=estimate); clock.advance(2)
    l.settle(r,meta(r,usage=usage)); d=check(l,n=estimate)
    assert d.action==('pause' if window==86400 else 'wait') and dimension in d.reasons
    assert d.wait_seconds==window
    clock.advance(window-.001); assert not check(l,n=estimate).allowed
    clock.advance(.001); assert check(l,n=estimate).allowed


@pytest.mark.parametrize('dimension,limit,estimate',[('itpm',1000,1000),('otpm',2000,1000),('tpm',3000,3000)])
def test_single_request_impossible(config,tmp_path,clock,dimension,limit,estimate):
    config['rate_limit']['public_free_plan_reference'][dimension]=limit
    l=create(config,tmp_path,clock); d=check(l,n=estimate)
    assert d.action=='impossible' and d.reasons==(dimension,)
    with pytest.raises(RateLimitBlocked): reserve(l,n=estimate)
    assert l.summary('run-1')['run_attempts']==0


def test_optional_split_windows(config,tmp_path,clock):
    config['rate_limit']['public_free_plan_reference'].update(itpm=2000,otpm=3000)
    l=create(config,tmp_path,clock); r=reserve(l); l.settle(r,meta(r,usage=TokenUsage(1000,1000,2000)))
    assert set(check(l).reasons)=={'itpm','otpm'}


@pytest.mark.parametrize('field,val,reason',[('max_provider_attempts_per_run',1,'run_attempts'),
    ('max_estimated_tokens_per_run',4000,'run_estimated_tokens'),('max_cost_usd_per_run',.002,'run_cost')])
def test_run_caps_do_not_reset_with_clock(config,tmp_path,clock,field,val,reason):
    config['generation'][field]=val
    l=create(config,tmp_path,clock); r=reserve(l); l.settle(r,meta(r)); clock.advance(86401)
    assert check(l).action=='run_exhausted' and reason in check(l).reasons
    assert check(l,run='other').allowed


def test_run_ids_share_quota(config,tmp_path,clock):
    config['rate_limit']['local_caps']['rpm']=1
    l=create(config,tmp_path,clock); r=reserve(l); l.settle(r,meta(r))
    assert check(l,run='other').reasons==('rpm',)


@pytest.mark.parametrize('value,expected',[('2m59.56s',179.56),('7.66s',7.66),('1h2m3s',3723),('500ms',.5),('2',2),
    ('1d2h',93600),('3s2m',None),('no',None),('-1s',None),('1s1s',None),('nan',None),('',None)])
def test_parse_duration(value,expected):
    result=parse_reset_seconds(value)
    assert result is None if expected is None else result==pytest.approx(expected)


def test_header_mapping_and_reset(config,tmp_path,clock):
    l=create(config,tmp_path,clock); r=reserve(l)
    l.settle(r,meta(r,headers={'x-ratelimit-remaining-requests':'0','x-ratelimit-reset-requests':'2m59.56s',
        'x-ratelimit-remaining-tokens':'100','x-ratelimit-reset-tokens':'7.66s'}))
    d=check(l); assert d.action=='pause' and set(d.reasons)=={'provider_rpd','provider_tpm'}
    assert d.wait_seconds==pytest.approx(179.56)
    clock.advance(180); assert check(l).allowed


def test_retry_after_persists_across_restart(config,tmp_path,clock):
    l=create(config,tmp_path,clock); r=reserve(l); l.settle(r,meta(r,usage=None,status=429,headers={'retry-after':'120'}))
    l=RateLimiter.open(config,l.path,use_reference_limits=True,clock=clock)
    assert check(l).action=='pause' and 'retry_after' in check(l).reasons
    clock.advance(119); assert not check(l).allowed
    clock.advance(1); assert check(l).allowed


def test_short_retry_after(config,tmp_path,clock):
    l=create(config,tmp_path,clock); r=reserve(l); l.settle(r,meta(r,status=429,headers={'retry-after':'2'}))
    assert check(l).action=='wait' and check(l).wait_seconds==2


def test_missing_reset_keeps_low_budget_for_full_window(config,tmp_path,clock):
    l=create(config,tmp_path,clock); r=reserve(l); l.settle(r,meta(r,headers={'x-ratelimit-remaining-tokens':'0'}))
    assert check(l).wait_seconds==60


def test_lower_provider_limit_pauses(config,tmp_path,clock):
    l=create(config,tmp_path,clock); r=reserve(l); l.settle(r,meta(r,headers={'x-ratelimit-limit-tokens':'4000'}))
    assert check(l).reasons==('provider_limit_below_policy_tpm',)


def test_header_not_refunded_without_new_provider_snapshot(config,tmp_path,clock):
    l=create(config,tmp_path,clock); r=reserve(l); l.settle(r,meta(r,headers={'x-ratelimit-remaining-tokens':'4000','x-ratelimit-reset-tokens':'60s'}))
    r=reserve(l); l.settle(r,meta(r)); assert 'provider_tpm' in check(l).reasons


def test_restart_pending_and_recovery(config,tmp_path,clock):
    l=create(config,tmp_path,clock); reserve(l); clock.advance(86401)
    l=RateLimiter.open(config,l.path,use_reference_limits=True,clock=clock)
    assert check(l).reasons==('inflight_attempt',)
    with pytest.raises(LedgerError): l.recover_pending(confirm_no_request_in_flight=False)
    l.recover_pending(confirm_no_request_in_flight=True)
    assert l.summary('run-1')['window_usage']['tpm']==2950 and l.summary('run-1')['run_unknown_attempts']==1
    with pytest.raises(LedgerError): l.recover_pending(confirm_no_request_in_flight=True)


def test_restart_settled(config,tmp_path,clock):
    l=create(config,tmp_path,clock); r=reserve(l); l.settle(r,meta(r)); l=RateLimiter.open(config,l.path,use_reference_limits=True,clock=clock)
    assert l.summary('run-1')['window_usage']['tpm']==1500
    assert l.summary('run-1')['run_attempts']==1


@pytest.mark.parametrize('change',[{'request_sha256':'c'*64},{'estimated_prompt_tokens':999},{'max_completion_tokens':42},{'mode':'live'}])
def test_metadata_mismatch_keeps_pending(config,tmp_path,clock,change):
    l=create(config,tmp_path,clock); r=reserve(l)
    with pytest.raises(LedgerError): l.settle(r,replace(meta(r),**change))
    assert l.summary('run-1')['pending']==1


def test_double_settlement(config,tmp_path,clock):
    l=create(config,tmp_path,clock); r=reserve(l); l.settle(r,meta(r))
    with pytest.raises(LedgerError): l.settle(r,meta(r))


def test_ledger_fail_closed(config,tmp_path,clock):
    l=create(config,tmp_path,clock)
    with pytest.raises(LedgerError): create(config,tmp_path,clock)
    l.path.write_text('{broken',encoding='utf-8')
    with pytest.raises(LedgerError): check(l)
    l.path.unlink()
    with pytest.raises(LedgerError): RateLimiter.open(config,l.path,use_reference_limits=True,clock=clock)


def test_policy_change_blocked(config,tmp_path,clock):
    l=create(config,tmp_path,clock); config['rate_limit']['local_caps']['rpm']=10
    with pytest.raises(LedgerError): RateLimiter.open(config,l.path,use_reference_limits=True,clock=clock)


def test_lock_and_clock_rollback(config,tmp_path,clock):
    l=create(config,tmp_path,clock); l.lock_path.write_text('other worker')
    with pytest.raises(LedgerError): reserve(l)
    l.lock_path.unlink(); reserve(l); clock.advance(-1)
    with pytest.raises(LedgerError): check(l)


def test_invalid_request_data(config,tmp_path,clock):
    l=create(config,tmp_path,clock)
    for kwargs in [{'request_sha256':'bad','estimated_prompt_tokens':1000},{'request_sha256':'a'*64,'estimated_prompt_tokens':3001}]:
        with pytest.raises(ConfigurationError): l.reserve('run-1',**kwargs)
    assert l.summary('run-1')['run_attempts']==0


def test_atomic_write_failure_no_reservation(config,tmp_path,clock,monkeypatch):
    l=create(config,tmp_path,clock)
    def fail(*args): raise OSError('simulated disk error')
    monkeypatch.setattr('evaluation.generation.rate_limiter.os.replace',fail)
    with pytest.raises(OSError): reserve(l)
    assert l.summary('run-1')['run_attempts']==0


@pytest.mark.parametrize('outcome',['success','429','invalid_dto','timeout'])
def test_integration_with_actual_mock_client(config,tmp_path,clock,outcome):
    # Build an ordinary 4.3 PromptPackage using synthetic source text only.
    from evaluation.generation.prompt_builder import PromptBuilder
    from evaluation.generation.evidence_pool import pool_id
    import hashlib
    p=config['provider']; p.update(endpoint='chat_completions',api_key_env='GROQ_API_KEY',structured_output={'type':'json_schema','strict':True,'schema_kind':'generation_dto','allow_json_mode_fallback':False},stream=False,tools_enabled=False,temperature=.2,reasoning_effort='medium',timeout_seconds=90)
    config['inputs']={'corpus_version':'1.0.0','schema_version':'0.2.1'}
    config['generation']['candidates_per_request']=1
    config['privacy'].update(external_processing_approved=False,send_private_fixture_source=False,allow_full_corpus_upload=False,allow_batch_api=False,log_raw_prompts=False,log_raw_responses=False,require_document_level_external_processing_clearance=True,require_provider_data_controls_review=True,send_minimal_source_spans_only=True,private_outputs_only=True)
    config['rate_limit']['retry']={'retry_http_statuses':[408,429,500,502,503,504],'retry_transport_errors':True,'retry_invalid_request':False}
    text='PRIVATE_SAMPLE: regularization penalizes model complexity.'; h=hashlib.sha256(text.encode()).hexdigest(); loc={'start_line':1,'end_line':1}; doc='ML-001'; course='machine-learning'; source='a'*64
    ev={'pool_id':pool_id('1.0.0',doc,loc,source,h),'corpus_version':'1.0.0','pool_version':'0.1.0','document_id':doc,'course_id':course,'source_format':'md','source_language':'en','excerpt':text,'excerpt_sha256':h,'source_sha256':source,'locator':loc,'external_processing_cleared':False}
    slot={'slot_id':'ML-DEVELOPMENT-direct_factual-001','course_id':course,'split':'development','question_type':'direct_factual','strategy':'evidence_based','status':'unfilled'}
    registry={'default_scopes':{course:{'current_course_id':course,'expected_access_decision':'allow','readable_document_ids':[doc]}},'fixtures':{}}
    package=PromptBuilder(Path(__file__).resolve().parents[2]/'evaluation/prompts/generation',config).build(slot=slot,evidence=[ev],registry=registry,language='en',difficulty='easy',profile='answer')
    sdk=Mock(); raw=Mock(); raw.headers={}; content=json.dumps({'question':'PRIVATE_QUESTION','reference_answer':'PRIVATE_ANSWER','key_points':[{'text':'K','pool_ids':[ev['pool_id']],'alternative_pool_sets':[]}]})
    if outcome=='invalid_dto': content='{}'
    raw.parse.return_value=NS(model=MODEL,id='mock-1',usage=NS(prompt_tokens=1000,completion_tokens=500,total_tokens=1500),choices=[NS(finish_reason='stop',message=NS(role='assistant',content=content))])
    call=sdk.with_options.return_value.chat.completions.with_raw_response.create; call.return_value=raw
    if outcome=='429':
        exc=RuntimeError('PRIVATE_ERROR'); exc.status_code=429; exc.response=NS(headers={'retry-after':'120'}); call.side_effect=exc
    elif outcome=='timeout': call.side_effect=TimeoutError('PRIVATE_ERROR')
    client=GroqClient.for_mock(config,sdk); client.build_request(package)
    l=create(config,tmp_path,clock); r=l.reserve_package('integration',package)
    try:
        result=client.generate(package)
    except AttemptFailure as exc:
        assert outcome!='success'; l.settle(r,exc.metadata)
    else:
        assert outcome=='success'; l.settle(r,result.metadata)
    call.assert_called_once(); s=l.summary('integration')
    assert s['run_attempts']==1 and s['pending']==0 and s['live_api_calls']==0
    assert s['run_unknown_attempts']==int(outcome in {'429','timeout'})
    assert 'PRIVATE_' not in l.path.read_text(encoding='utf-8')


def test_daily_budget_persists_between_runs_and_restarts(config,tmp_path,clock):
    config['rate_limit']['local_caps']['tpd']=4000
    l=create(config,tmp_path,clock); r=reserve(l); l.settle(r,meta(r,usage=None))
    clock.advance(61)
    l=RateLimiter.open(config,l.path,use_reference_limits=True,clock=clock)
    d=check(l,run='new-run'); assert d.action=='pause' and d.reasons==('tpd',)
    assert d.wait_seconds==86400-61


def test_multiple_expiring_events_calculate_earliest_budget(config,tmp_path,clock):
    l=create(config,tmp_path,clock)
    r=reserve(l); l.settle(r,meta(r,usage=TokenUsage(1100,1500,2600)))
    clock.advance(10)
    r=reserve(l); l.settle(r,meta(r,usage=TokenUsage(1100,1500,2600)))
    # 5200 used + 5250 needed: both prior attempts must expire.
    assert check(l,n=3000).wait_seconds==60
    clock.advance(50); assert check(l,n=3000).wait_seconds==10
    clock.advance(10); assert check(l,n=3000).allowed


def test_output_overrun_even_if_total_fits(config,tmp_path,clock):
    l=create(config,tmp_path,clock); r=reserve(l)
    l.settle(r,meta(r,usage=TokenUsage(100,1900,2000)))
    assert check(l).reasons==('usage_exceeded_reservation',)


def test_corrupted_checksum_detected(config,tmp_path,clock):
    l=create(config,tmp_path,clock); r=reserve(l); l.settle(r,meta(r))
    data=json.loads(l.path.read_text()); data['payload']['attempts']=[]; l.path.write_text(json.dumps(data))
    with pytest.raises(LedgerError,match='checksum'): check(l)


def test_unknown_run_cost_is_conservatively_charged(config,tmp_path,clock):
    l=create(config,tmp_path,clock); r=reserve(l); l.settle(r,meta(r,usage=None))
    assert l.summary('run-1')['run_accounted_cost_nanos']==r.reserved_cost_nanos

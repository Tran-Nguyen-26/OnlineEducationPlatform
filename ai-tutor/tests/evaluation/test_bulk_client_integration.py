"""Offline DeepSeek bulk transport checks; HTTP is an in-memory mock."""
from copy import deepcopy
import json
from pathlib import Path
from types import SimpleNamespace

import httpx
import pytest

from evaluation.generation.bulk_client import AuthorizedBulkDeepSeekClient
from evaluation.generation.bulk_authorization import AttemptGate
from evaluation.generation.bulk_scenarios import digest
from evaluation.generation.candidate_builder import CandidateBuilder
from evaluation.generation.llm_client import AttemptFailure
from evaluation.generation.prompt_builder import PromptBuilder
from evaluation.generation.quota_planner import load_config
from evaluation.generation.rate_limiter import RateLimiter
from evaluation.generation.retry import RetryCoordinator
from evaluation.generation.run_state import RunState, _recipe
from evaluation.generation.selector import Selection
from test_candidate_builder import env
from test_candidate_quality import quality
from test_llm_client import config, package
from test_retry import Clock


def setup(config, monkeypatch, responder, verify=None):
    config['provider'].update(name='deepseek', model='deepseek-flash',
                              endpoint='responses', api_key_env='DEEPSEEK_API_KEY',
                              reasoning_effort='none')
    config['privacy'].update(live_generation_enabled=True, external_processing_approved=True)
    monkeypatch.setenv('DEEPSEEK_API_KEY', 'offline-test-key')
    events=[]
    def checked(_package):
        events.append('reservation_checked')
        (verify or (lambda:events.append('authorization_checked')))()
    gate=SimpleNamespace(verify_current=verify or (lambda:events.append('authorization_checked')),
                         check=checked)
    state=SimpleNamespace(mode='live',limiter=SimpleNamespace(mode='live'),
                          builder=SimpleNamespace(config=config))
    def handle(request):
        events.append('http_sent')
        return responder(request)
    client=AuthorizedBulkDeepSeekClient(state,gate,transport=httpx.MockTransport(handle))
    return client,events


def test_bulk_deepseek_checks_gate_before_request(config, package, monkeypatch):
    def respond(request):
        body=json.loads(request.content)
        assert request.url.host=='api.deepseek.com'
        assert body['model']=='deepseek-flash' and body['store'] is False
        assert 'max_completion_tokens' not in body
        answer={'question':'Q','reference_answer':'A','key_points':[
            {'text':'K','pool_ids':[package.selected_evidence[0][0]],'alternative_pool_sets':[]}]}
        return httpx.Response(200,json={'id':'resp-test','model':'deepseek-flash','status':'completed',
            'usage':{'input_tokens':100,'output_tokens':50,'total_tokens':150},
            'output':[{'type':'message','status':'completed','content':[
                {'type':'output_text','text':json.dumps(answer)}]}]})
    client,events=setup(config,monkeypatch,respond)
    try:
        result=client.generate(package)
        assert result.metadata.usage.total_tokens==150
        assert events.index('reservation_checked')<events.index('http_sent')
    finally:
        client.close()


def test_revoked_authorization_sends_no_request(config, package, monkeypatch):
    def revoked():
        raise ValueError('revoked')
    client,events=setup(config,monkeypatch,lambda _:pytest.fail('HTTP must not run'),verify=revoked)
    try:
        with pytest.raises(ValueError,match='revoked'):
            client.generate(package)
        assert events==['reservation_checked']
    finally:
        client.close()


def test_bulk_deepseek_429_is_accounted_as_rate_limit(config, package, monkeypatch):
    client,events=setup(config,monkeypatch,
        lambda _:httpx.Response(429,headers={'Retry-After':'2'},json={'error':'rate limit'}))
    try:
        with pytest.raises(AttemptFailure) as caught:
            client.generate(package)
        assert caught.value.kind=='rate_limit'
        assert caught.value.metadata.status_code==429
        assert events.index('reservation_checked')<events.index('http_sent')
    finally:
        client.close()


def test_live_checkpoint_retries_429_and_assembles_offline(quality, tmp_path, monkeypatch):
    _,_,_,base,artifacts=quality
    root=Path(__file__).resolve().parents[2]
    real=load_config(root/'evaluation/configs/generation-deepseek.yaml')
    cfg=deepcopy(base.config)
    for name in ('provider','rate_limit','generation','privacy'):
        cfg[name]=deepcopy(real[name])
    cfg['privacy'].update(live_generation_enabled=True,external_processing_approved=True)
    prompts=PromptBuilder(base.prompt_builder.template_dir,cfg)
    builder=CandidateBuilder(config=cfg,slots=base.slots,pool=base.pool,
                             registry=base.registry,prompt_builder=prompts,
                             schema_path=artifacts['schema'])
    slot=builder.slots['ML-DEVELOPMENT-direct_factual-001']
    source=next(iter(builder.pool.values()))
    package=prompts.build(slot=slot,evidence=[source],registry=builder.registry,
                          language='vi',difficulty='easy',profile='answer',topic_hint='Reviewed synthetic topic')
    selection=Selection(package,None,0,1)
    plan={'recipes':[_recipe(selection)]}
    clock=Clock()
    limiter=RateLimiter.create(cfg,tmp_path/'shared-ledger.json',mode='live',clock=clock)
    checkpoint=tmp_path/'bulk.sqlite3'
    state=RunState.create(checkpoint,builder=builder,limiter=limiter,artifacts=artifacts,
                          mode='live',clock=clock)
    state.start_run('bulk-synthetic')
    operation_id=state.prepare('bulk-synthetic',selection)
    with state._transaction() as snapshot:
        snapshot['bulk']={'batch':{'run_id':'bulk-synthetic','plan_sha256':digest(plan)}}
    def verify_checkpoint():
        # The real authorization guard reopens the same checkpoint. Request
        # rendering inside RunState's transaction must not call this hook.
        with state._transaction() as snapshot:
            assert snapshot['bulk']['batch']['run_id']=='bulk-synthetic'
    gate=AttemptGate(state,plan,'bulk-synthetic',verify_checkpoint)
    calls=[]
    def respond(_request):
        calls.append(1)
        if len(calls)==1:
            return httpx.Response(429,headers={'Retry-After':'0.01'},json={'error':'slow down'})
        answer={'question':'What is the alpha principle?',
                'reference_answer':'Alpha principle.',
                'key_points':[{'text':'Alpha principle.',
                               'pool_ids':[source['pool_id']],'alternative_pool_sets':[]}]}
        return httpx.Response(200,json={'id':'resp-synthetic','model':'deepseek-flash','status':'completed',
            'usage':{'input_tokens':100,'output_tokens':50,'total_tokens':150},
            'output':[{'type':'message','status':'completed','content':[
                {'type':'output_text','text':json.dumps(answer)}]}]})
    monkeypatch.setenv('DEEPSEEK_API_KEY','offline-test-key')
    client=AuthorizedBulkDeepSeekClient(state,gate,transport=httpx.MockTransport(respond))
    coordinator=RetryCoordinator(cfg,client,limiter,sleep=clock.sleep,monotonic=clock,
                                 random_fraction=lambda:0.5)
    try:
        result=state.execute(operation_id,coordinator)
        assert result['status']=='dto_ready'
        assembled=state.assemble(operation_id)
        assert assembled['status']=='pending_review'
        assert len(calls)==2
        assert limiter.summary('bulk-synthetic')['run_attempts']==2
        assert limiter.summary('bulk-synthetic')['pending']==0
        reopened=RunState.open(checkpoint,builder=builder,limiter=limiter,artifacts=artifacts,
                               mode='live',clock=clock)
        assert reopened.operation_summary(operation_id)['status']=='pending_review'
    finally:
        client.close()

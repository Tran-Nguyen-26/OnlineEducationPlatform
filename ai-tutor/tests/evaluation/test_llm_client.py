from copy import deepcopy
from dataclasses import replace
import hashlib
import json
from pathlib import Path
from types import SimpleNamespace as NS
from unittest.mock import Mock

import pytest
import httpx

from evaluation.generation.llm_client import (GroqClient, AttemptFailure, ClientConfigurationError,
    LiveGenerationBlocked, MODEL, read_usage)
from evaluation.generation.prompt_builder import PromptBuilder, json_text
from evaluation.generation.evidence_pool import pool_id
from evaluation.generation.deepseek_client import DeepSeekClient


@pytest.fixture
def config():
    # No repo-private input files or real API keys needed by tests.
    return {'status':'approved_for_implementation','inputs':{'corpus_version':'1.0.0','schema_version':'0.2.1'},
        'provider':{'name':'groq','model':MODEL,'endpoint':'chat_completions','api_key_env':'GROQ_API_KEY',
            'structured_output':{'type':'json_schema','strict':True,'schema_kind':'generation_dto','allow_json_mode_fallback':False},
            'stream':False,'tools_enabled':False,'sdk_max_retries':0,'temperature':0.2,'reasoning_effort':'medium',
            'max_prompt_tokens_estimate':3000,'max_completion_tokens':1800,'timeout_seconds':90},
        'privacy':{'live_generation_enabled':False,'external_processing_approved':False,'send_private_fixture_source':False,
            'allow_full_corpus_upload':False,'allow_batch_api':False,'log_raw_prompts':False,'log_raw_responses':False,
            'require_document_level_external_processing_clearance':True,'require_provider_data_controls_review':True,
            'send_minimal_source_spans_only':True,'private_outputs_only':True},
        'generation':{'candidates_per_request':1},
        'rate_limit':{'retry':{'retry_http_statuses':[408,429,500,502,503,504],
            'retry_transport_errors':True,'retry_invalid_request':False}}}


@pytest.fixture
def package(config):
    course = 'machine-learning'; doc='ML-001'; text='PRIVATE_EXCERPT: Binary search halves a sorted search interval.'
    h=hashlib.sha256(text.encode()).hexdigest(); loc={'start_line':1,'end_line':1}; source='a'*64
    item={'pool_id':pool_id('1.0.0',doc,loc,source,h),'corpus_version':'1.0.0','pool_version':'0.1.0',
        'document_id':doc,'course_id':course,'source_format':'md','source_language':'en','excerpt':text,
        'excerpt_sha256':h,'source_sha256':source,'locator':loc,'external_processing_cleared':False}
    slot={'slot_id':'ML-DEVELOPMENT-direct_factual-001','course_id':course,'split':'development',
        'question_type':'direct_factual','strategy':'evidence_based','status':'unfilled'}
    registry={'default_scopes':{course:{'current_course_id':course,'expected_access_decision':'allow','readable_document_ids':[doc]}},'fixtures':{}}
    templates=Path(__file__).resolve().parents[2]/'evaluation/prompts/generation'
    return PromptBuilder(templates,config).build(slot=slot,evidence=[item],registry=registry,language='vi',difficulty='easy',profile='answer')


@pytest.fixture
def response(package):
    answer={'question':'PRIVATE_QUESTION','reference_answer':'PRIVATE_ANSWER','key_points':[{'text':'K','pool_ids':[package.selected_evidence[0][0]],'alternative_pool_sets':[]}]}
    return NS(model=MODEL,id='chatcmpl-mock',usage=NS(prompt_tokens=100,completion_tokens=50,total_tokens=150,
        completion_tokens_details=NS(reasoning_tokens=20),prompt_tokens_details=NS(cached_tokens=10)),
        choices=[NS(finish_reason='stop',message=NS(role='assistant',content=json.dumps(answer)))])


def mock_client(config,response):
    sdk=Mock(); raw=Mock(); raw.headers={'X-Request-ID':'req-test','X-RateLimit-Remaining-Tokens':'6000','Retry-After':'2','Authorization':'PRIVATE_KEY','Set-Cookie':'PRIVATE_COOKIE'}
    raw.parse.return_value=response
    create=sdk.with_options.return_value.chat.completions.with_raw_response.create
    create.return_value=raw
    return GroqClient.for_mock(config,sdk),sdk,create,raw


def test_deepseek_responses_strict_dto_offline(config, package):
    config['provider'].update(name='deepseek', model='deepseek-flash',
        endpoint='responses', api_key_env='DEEPSEEK_API_KEY', reasoning_effort='none')
    answer = {'question':'PRIVATE_QUESTION','reference_answer':'PRIVATE_ANSWER',
              'key_points':[{'text':'K','pool_ids':[package.selected_evidence[0][0]],
                             'alternative_pool_sets':[]}]}
    seen = []
    def respond(request):
        body = json.loads(request.content)
        seen.append(body)
        assert request.url.host == 'api.deepseek.com'
        return httpx.Response(200,json={'id':'resp-mock','model':'deepseek-flash',
            'status':'completed','usage':{'input_tokens':100,'output_tokens':50,'total_tokens':150},
            'output':[{'type':'message','status':'completed','content':[{'type':'output_text','text':json.dumps(answer)}]}]})
    client = DeepSeekClient.for_mock(config,httpx.MockTransport(respond))
    result = client.generate(package)
    assert result.dto.question == 'PRIVATE_QUESTION'
    assert result.metadata.usage.total_tokens == 150
    assert seen[0]['text']['format']['type'] == 'json_schema'
    assert seen[0]['store'] is False and seen[0]['reasoning'] == {'effort':'none'}
    assert 'max_completion_tokens' not in seen[0]


def test_single_strict_request_and_safe_summary(config,package,response):
    client,sdk,create,_=mock_client(config,response)
    result=client.generate(package)
    sdk.with_options.assert_called_once_with(max_retries=0)
    create.assert_called_once(); args=create.call_args.kwargs
    assert args['model']==MODEL and args['response_format']['json_schema']['strict'] is True
    assert args['max_completion_tokens']==1800 and args['timeout']==90 and args['reasoning_effort']=='medium'
    assert args['include_reasoning'] is False and args['stream'] is False and args['n']==1
    assert 'tools' not in args and 'max_tokens' not in args and 'api_key' not in args
    assert result.dto.question=='PRIVATE_QUESTION'
    assert result.metadata.usage.total_tokens==150 and result.metadata.usage.reasoning_tokens==20
    assert result.metadata.request_id=='req-test' and result.metadata.completion_id=='chatcmpl-mock'
    assert result.metadata.headers['x-ratelimit-remaining-tokens']=='6000'
    assert result.metadata.provider_request_sha256==hashlib.sha256(json_text(args).encode()).hexdigest()
    assert result.summary()['live_api_calls']==0
    assert 'PRIVATE_' not in json.dumps(result.summary()) and 'PRIVATE_' not in repr(result)


def test_live_always_blocked(config,package,monkeypatch):
    monkeypatch.setenv('GROQ_API_KEY','PRIVATE_KEY')
    config['privacy']['live_generation_enabled']=True
    config['privacy']['external_processing_approved']=True
    with pytest.raises(LiveGenerationBlocked): GroqClient.for_live(config)
    with pytest.raises(LiveGenerationBlocked): GroqClient(config).generate(package)
    with pytest.raises(ClientConfigurationError): GroqClient.for_mock(config,NS())


@pytest.mark.parametrize('key,value',[('stream',True),('tools_enabled',True),('sdk_max_retries',2),('model','other'),('max_completion_tokens',0),('reasoning_effort','default'),('temperature',float('nan'))])
def test_bad_provider_config(config,key,value):
    config['provider'][key]=value
    with pytest.raises(ClientConfigurationError): GroqClient(config)


@pytest.mark.parametrize('key,value',[('allow_full_corpus_upload',True),('send_private_fixture_source',True),('log_raw_prompts',True),('require_document_level_external_processing_clearance',False)])
def test_bad_privacy_config(config,key,value):
    config['privacy'][key]=value
    with pytest.raises(ClientConfigurationError): GroqClient(config)


@pytest.mark.parametrize('change',[{'estimated_prompt_tokens':3001},{'request_sha256':'bad'},{'expected_behavior':'abstain'},{'response_format':{'type':'json_object'}},{'messages':[{'role':'user','content':'x'}]}])
def test_bad_package(config,package,response,change):
    client,_,create,_=mock_client(config,response)
    with pytest.raises(ClientConfigurationError): client.generate(replace(package,**change))
    create.assert_not_called()


def test_mutated_prompt_even_with_new_hash_exceeds_budget(config,package):
    messages=deepcopy(package.messages); messages[1]['content']='x'*20000
    h=hashlib.sha256(json_text({'messages':messages,'response_format':package.response_format}).encode()).hexdigest()
    with pytest.raises(ClientConfigurationError): GroqClient(config).build_request(replace(package,messages=messages,request_sha256=h,estimated_prompt_tokens=10))


@pytest.mark.parametrize('status,kind,retryable',[(400,'invalid_request',False),(401,'authentication',False),(403,'permission',False),(404,'not_found',False),(408,'request_timeout',True),(409,'http_error',False),(422,'invalid_request',False),(429,'rate_limit',True),(500,'server_error',True),(502,'server_error',True),(503,'server_error',True),(504,'server_error',True),(501,'server_error',False)])
def test_http_errors(config,package,response,status,kind,retryable):
    client,_,create,_=mock_client(config,response)
    exc=RuntimeError('PRIVATE_RESPONSE'); exc.status_code=status; exc.response=NS(headers={'retry-after':'120','x-request-id':'req-failed','authorization':'PRIVATE_SECRET'})
    create.side_effect=exc
    with pytest.raises(AttemptFailure) as caught: client.generate(package)
    err=caught.value
    assert err.kind==kind and err.retryable is retryable and err.metadata.status_code==status
    assert err.metadata.headers['retry-after']=='120' and err.metadata.usage is None
    assert err.__context__ is None and 'PRIVATE_' not in str(err) and 'PRIVATE_' not in json.dumps(err.summary())
    create.assert_called_once()


@pytest.mark.parametrize('exception,kind,retryable',[(TimeoutError,'transport_timeout',True),(ConnectionError,'connection_error',True),(RuntimeError,'unexpected_provider_error',False)])
def test_transport_errors(config,package,response,exception,kind,retryable):
    client,_,create,_=mock_client(config,response); create.side_effect=exception('PRIVATE_ERROR')
    with pytest.raises(AttemptFailure) as caught: client.generate(package)
    assert caught.value.kind==kind and caught.value.retryable is retryable
    assert caught.value.metadata.usage is None; create.assert_called_once()


@pytest.mark.parametrize('finish,kind',[('length','truncated'),('content_filter','refused'),('tool_calls','unexpected_finish'),('function_call','unexpected_finish'),(None,'unexpected_finish')])
def test_finish_reason(config,package,response,finish,kind):
    response.choices[0].finish_reason=finish
    client,_,create,_=mock_client(config,response)
    with pytest.raises(AttemptFailure) as caught: client.generate(package)
    assert caught.value.kind==kind and not caught.value.retryable and caught.value.metadata.usage.total_tokens==150
    create.assert_called_once()


@pytest.mark.parametrize('content,kind',[(None,'empty_or_invalid_content'),(' ','empty_or_invalid_content'),('```json\n{}\n```','invalid_dto'),('{','invalid_dto'),('{"question":"Q","question":"X"}','invalid_dto'),('{"question":"Q","reference_answer":"A","key_points":[{"text":"K","pool_ids":["EP-unknown"],"alternative_pool_sets":[]}]}','invalid_dto')])
def test_bad_content(config,package,response,content,kind):
    response.choices[0].message.content=content
    client,_,create,_=mock_client(config,response)
    with pytest.raises(AttemptFailure) as caught: client.generate(package)
    assert caught.value.kind==kind and caught.value.metadata.usage.total_tokens==150
    assert caught.value.__context__ is None; create.assert_called_once()


@pytest.mark.parametrize('field,value,kind',[('refusal','PRIVATE_REFUSAL','refused'),('tool_calls',[{}],'unexpected_finish'),('role','user','empty_or_invalid_content')])
def test_invalid_message(config,package,response,field,value,kind):
    setattr(response.choices[0].message,field,value)
    client,_,_,_=mock_client(config,response)
    with pytest.raises(AttemptFailure) as caught: client.generate(package)
    assert caught.value.kind==kind


@pytest.mark.parametrize('field,value,kind',[('choices',[],'invalid_choices'),('choices',[None,None],'invalid_choices'),('model','different','model_mismatch')])
def test_invalid_completion(config,package,response,field,value,kind):
    setattr(response,field,value); client,_,_,_=mock_client(config,response)
    with pytest.raises(AttemptFailure) as caught: client.generate(package)
    assert caught.value.kind==kind


@pytest.mark.parametrize('usage',[None,{}, {'prompt_tokens':0,'completion_tokens':0,'total_tokens':0}, {'prompt_tokens':100,'completion_tokens':50,'total_tokens':151}, {'prompt_tokens':True,'completion_tokens':50,'total_tokens':51}, {'prompt_tokens':100,'completion_tokens':50,'total_tokens':150,'completion_tokens_details':{'reasoning_tokens':51}}])
def test_missing_or_invalid_usage_kept_unknown(config,package,response,usage):
    assert read_usage(usage) is None
    response.usage=usage; client,_,_,_=mock_client(config,response)
    result=client.generate(package)
    assert result.metadata.usage is None and result.summary()['usage_known'] is False


def test_raw_parse_failure_keeps_headers(config,package,response):
    client,_,create,raw=mock_client(config,response); raw.parse.side_effect=ValueError('PRIVATE_BODY')
    with pytest.raises(AttemptFailure) as caught: client.generate(package)
    assert caught.value.metadata.status_code==200 and caught.value.metadata.request_id=='req-test'
    assert caught.value.metadata.usage is None and not caught.value.retryable
    create.assert_called_once()


def test_config_copied_and_transport_retry_off(config,package,response):
    config['rate_limit']['retry']['retry_transport_errors']=False
    client,_,create,_=mock_client(config,response)
    config['provider']['max_completion_tokens']=0
    create.side_effect=TimeoutError()
    with pytest.raises(AttemptFailure) as caught: client.generate(package)
    assert not caught.value.retryable and caught.value.metadata.max_completion_tokens==1800


@pytest.mark.parametrize('status',[200,429])
def test_real_sdk_contract_over_mock_transport(config,package,response,status):
    """Optional SDK contract: real serialization/exception classes, zero network."""
    groq=pytest.importorskip('groq')
    import httpx
    calls=[]
    def handle(request):
        body=json.loads(request.content)
        calls.append((request.url.path,body))
        assert request.url.host=='api.groq.invalid'
        assert body['model']==MODEL and body['response_format']['json_schema']['strict'] is True
        assert body['reasoning_effort']=='medium' and body['max_completion_tokens']==1800
        assert body['include_reasoning'] is False and not body['stream']
        if status==429:
            return httpx.Response(429,headers={'retry-after':'120','x-request-id':'req-sdk-429'},json={'error':{'message':'PRIVATE_ERROR','type':'rate_limit_error'}})
        return httpx.Response(200,headers={'x-request-id':'req-sdk-ok','x-ratelimit-remaining-tokens':'5000'},json={
            'id':'chatcmpl-sdk','object':'chat.completion','created':1,'model':MODEL,
            'choices':[{'index':0,'finish_reason':'stop','message':{'role':'assistant','content':response.choices[0].message.content}}],
            'usage':{'prompt_tokens':100,'completion_tokens':50,'total_tokens':150}})
    with httpx.Client(transport=httpx.MockTransport(handle),trust_env=False) as http:
        # The SDK appends /openai/v1 itself; the test override supplies only an origin.
        with groq.Groq(api_key='offline-test-not-a-secret',base_url='https://api.groq.invalid',http_client=http,max_retries=0) as sdk:
            client=GroqClient.for_mock(config,Mock(wraps=sdk))
            if status==200:
                result=client.generate(package)
                assert result.metadata.request_id=='req-sdk-ok' and result.metadata.usage.total_tokens==150
            else:
                with pytest.raises(AttemptFailure) as caught: client.generate(package)
                assert caught.value.kind=='rate_limit' and caught.value.metadata.headers['retry-after']=='120'
                assert 'PRIVATE_ERROR' not in str(caught.value)
    assert len(calls)==1 and calls[0][0]=='/openai/v1/chat/completions'

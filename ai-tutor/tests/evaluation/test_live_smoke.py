"""M4.7 tests: all transport is mocked; never load a real credential or SDK."""
from copy import deepcopy
from datetime import timedelta
import csv
import json
from unittest.mock import Mock

import httpx
import pytest
from evaluation.generation import live_smoke as smoke
from evaluation.generation.candidate_builder import content_hash
from evaluation.generation.llm_client import GroqClient, LiveGenerationBlocked
from evaluation.generation.rate_limiter import RateLimiter, RatePolicy, ConfigurationError, LedgerError
from evaluation.generation.retry import RetryCoordinator
from evaluation.generation.run_state import RunState, _recipe, _restore, input_fingerprint
from evaluation.generation.review import read_csv, CHECKS, FIELDS
from evaluation.scripts import smoke_generation as cli
from test_candidate_builder import env, prepare
from test_candidate_quality import quality
from test_retry import config as retry_config, Clock, completion, http_error


def test_groq_sdk_uses_single_api_prefix():
    groq=pytest.importorskip('groq')
    urls=[]
    def respond(request):
        urls.append(str(request.url))
        return httpx.Response(404,json={'error':{'message':'offline test','type':'not_found'}})
    client=groq.Groq(api_key='offline-test',base_url=smoke.ENDPOINT,max_retries=0,
        http_client=httpx.Client(transport=httpx.MockTransport(respond)))
    with pytest.raises(groq.NotFoundError):
        client.chat.completions.create(model=smoke.MODEL,messages=[{'role':'user','content':'offline test'}])
    assert urls==['https://api.groq.com/openai/v1/chat/completions']


@pytest.fixture
def world(env,quality,retry_config,tmp_path):
    _,_,_,b,artifacts=quality
    for section,values in retry_config.items():
        if isinstance(values,dict): b.config.setdefault(section,{}).update(values)
        else: b.config[section]=values
    b.config['generation'].update(smoke_test_candidates=1,review_batch_size=5,require_approved_batch_before_next=True)
    sel,_=prepare(env)
    p=sel.package
    plan={'version':smoke.VERSION,'model':smoke.MODEL,'split':'development','candidate_cap':1,
          'base_fingerprint':input_fingerprint(b,artifacts),'recipes':[_recipe(sel)],
          'documents':{did:b.pool[pid]['source_sha256'] for pid,did in p.selected_evidence}}
    auth=smoke.authorization_template(plan); today=smoke._today().isoformat()
    auth.update(approved=True,owner_id='owner',organization_label='SYNTHETIC TEST ONLY',reviewed_at=today,
        pricing_verified_at=today,account_limits_verified_at=today,dedicated_project_key_confirmed=True,
        no_other_organization_usage_confirmed=True,provider_data_controls_reviewed=True,provider_data_controls_notes='Synthetic test only.',optional_limits_confirmed=True,
        prices_usd_per_million={'input':.33,'output':.71},account_limits={'rpm':30,'rpd':1000,'tpm':8000,'tpd':200000,'itpm':None,'otpm':None},reviewed_requests=[p.request_sha256])
    for a in auth['document_clearance'].values():a.update(approved=True,permission_basis='Synthetic test only')
    return b,artifacts,plan,auth,tmp_path


def open_world(w,clock=None):
    base,artifacts,plan,auth,root=w
    b=smoke.authorize(base,artifacts,plan,auth);clock=clock or Clock()
    limiter=RateLimiter.create(b.config,root/'rate.live.json',mode='live',clock=clock)
    state=RunState.create(root/'live.sqlite3',builder=b,limiter=limiter,artifacts=artifacts,mode='live',clock=clock)
    state.start_run(smoke.RUN_ID)
    return smoke.SmokeSession(state,plan,auth),clock


def fake(s,clock,effects):
    client=smoke.AuthorizedGroqClient(s.state,s.plan,s.auth,verify_current=lambda:None)
    # The only injection seam is deliberately private and used exclusively in tests.
    client._sdk=Mock(); call=client._sdk.with_options.return_value.chat.completions.with_raw_response.create
    call.side_effect=effects
    coord=RetryCoordinator(s.state.builder.config,client,s.state.limiter,sleep=clock.sleep,monotonic=clock,random_fraction=lambda:.5)
    return client,coord,call


def raw(s,question='Explain alpha principle.'):
    p=_restore(s.state.builder,s.plan['recipes'][0]).package
    return completion(p,content=json.dumps({'question':question,'reference_answer':'Alpha principle.','key_points':[{'text':'Alpha principle.','pool_ids':[p.selected_evidence[0][0]],'alternative_pool_sets':[]}]}))


def test_authorization_overlay_keeps_base_offline(world):
    b,files,plan,auth,_=world; approved=smoke.authorize(b,files,plan,auth)
    assert b.config['privacy']['live_generation_enabled'] is False
    assert approved.config['privacy']['live_generation_enabled'] is True
    assert RatePolicy.from_config(approved.config,mode='live').limit_source=='verified_live'
    with pytest.raises(ConfigurationError):RatePolicy.from_config(approved.config)
    with pytest.raises(ConfigurationError):RatePolicy.from_config(approved.config,mode='live',use_reference_limits=True)
    with pytest.raises(LiveGenerationBlocked):GroqClient.for_live(approved.config)


@pytest.mark.parametrize('key', ['approved','dedicated_project_key_confirmed','no_other_organization_usage_confirmed','provider_data_controls_reviewed','optional_limits_confirmed'])
def test_false_attestations_block(world,key):
    b,f,p,a,_=world;a[key]=False
    with pytest.raises(smoke.SmokeError):smoke.authorize(b,f,p,a)


@pytest.mark.parametrize('key',['reviewed_at','pricing_verified_at','account_limits_verified_at'])
def test_expired_attestation_blocks_dispatch(world,key):
    b,f,p,a,_=world;a[key]=(smoke._today()-timedelta(days=8)).isoformat()
    with pytest.raises(smoke.SmokeError):smoke.authorize(b,f,p,a)
    # Existing local data can still be inspected/reviewed; no dispatch allowed.
    assert smoke.authorize(b,f,p,a,fresh=False)


def test_compact_date_is_not_an_iso_attestation(world):
    b,f,p,a,_=world
    a['reviewed_at']=smoke._today().strftime('%Y%m%d')
    with pytest.raises(smoke.SmokeError,match='Verification missing'):
        smoke.authorize(b,f,p,a)


@pytest.mark.parametrize('change',['missing_doc','wrong_hash','not_approved','no_permission','wrong_plan','unreviewed_request','missing_limit','no_price','future_date'])
def test_authorization_rejects_incomplete_or_stale(world,change):
    b,f,p,a,_=world;doc=next(iter(a['document_clearance']))
    if change=='missing_doc':a['document_clearance']={}
    if change=='wrong_hash':a['document_clearance'][doc]['source_sha256']='a'*64
    if change=='not_approved':a['document_clearance'][doc]['approved']=False
    if change=='no_permission':a['document_clearance'][doc]['permission_basis']=''
    if change=='wrong_plan':a['plan_sha256']='b'*64
    if change=='unreviewed_request':a['reviewed_requests']=[]
    if change=='missing_limit':a['account_limits'].pop('itpm')
    if change=='no_price':a['prices_usd_per_million']['input']=None
    if change=='future_date':a['reviewed_at']=(smoke._today()+timedelta(days=1)).isoformat()
    with pytest.raises(smoke.SmokeError):smoke.authorize(b,f,p,a)


def test_budget_impossible(world):
    b,f,p,a,_=world;a['account_limits']['tpm']=100
    with pytest.raises(smoke.SmokeError,match='cannot fit'):smoke.authorize(b,f,p,a)


def test_dispatch_requires_explicit_confirmation(world):
    s,_=open_world(world)
    with pytest.raises(smoke.SmokeError,match='confirm-live'):cli.dispatch(s,lambda:None,False)
    assert s.state.limiter.summary(smoke.RUN_ID)['run_attempts']==0


def test_reservation_required_before_sdk(world):
    s,clock=open_world(world);c,_,call=fake(s,clock,[])
    p=_restore(s.state.builder,s.plan['recipes'][0]).package
    with pytest.raises(smoke.SmokeError,match='reservation'):c.generate(p)
    assert call.call_count==0


def test_plan_mismatch_before_sdk(world):
    from dataclasses import replace
    s,clock=open_world(world);c,_,call=fake(s,clock,[])
    p=_restore(s.state.builder,s.plan['recipes'][0]).package
    with pytest.raises(smoke.SmokeError,match='approved plan'):c.build_request(replace(p,request_sha256='f'*64))
    assert call.call_count==0


def test_current_authorization_rechecked_before_dispatch(world):
    s,clock=open_world(world);c,_,call=fake(s,clock,[])
    c.verify_current=Mock(side_effect=smoke.SmokeError('Revoked'))
    p=_restore(s.state.builder,s.plan['recipes'][0]).package
    with pytest.raises(smoke.SmokeError,match='Revoked'):c.generate(p)
    assert call.call_count==0


def test_live_mode_checkpoint_and_ledger_isolated(world):
    s,clock=open_world(world)
    with pytest.raises(ConfigurationError):RateLimiter.open(s.state.builder.config,s.state.limiter.path,clock=clock)
    with pytest.raises(LedgerError):RateLimiter.open(world[0].config,s.state.limiter.path,use_reference_limits=True,clock=clock)
    assert s.state.summary()['mode']=='live'


def test_e2e_pending_review_resume_and_approval(world):
    s,clock=open_world(world);_,coord,call=fake(s,clock,[raw(s)])
    result=s.advance(coord);oid=result[0]['operation_id'];assert result[0]['status']=='pending_review'
    assert s.state.candidate(oid).provenance['provider_mode']=='live'
    assert s.finish(oid,coord)['status']=='pending_review' and call.call_count==1
    assert s.report()['status']=='smoke_not_complete'
    root=world[-1];path=root/'batch.csv';audit=root/'audit.json';r=s.export_review(path,audit)
    assert r['rows']==1 and r['quality_status']=='ready_for_human_review'
    rows=read_csv(path);rows[0].update(decision='approved',reviewer_id='owner',notes='Synthetic test only',**dict.fromkeys(CHECKS,'yes'))
    with path.open('w',encoding='utf-8-sig',newline='') as f:
        w=csv.DictWriter(f,fieldnames=FIELDS);w.writeheader();w.writerows(rows)
    with pytest.raises(smoke.SmokeError):s.import_review(path,confirm_owner=False)
    assert s.import_review(path,confirm_owner=True)['approved_slots']==0
    report=s.report();assert report['status']=='smoke_passed' and report['smoke_approved']==1 and report['gold_exported'] is False
    assert report['usage']['live_attempt_reservations']==1 and call.call_count==1
    with pytest.raises(smoke.SmokeError):s.advance(coord)


def test_long_429_pause_and_resume(world):
    s,clock=open_world(world);_,coord,call=fake(s,clock,[http_error(429,{'retry-after':'120'})])
    r=s.advance(coord)[0];oid=r['operation_id'];assert r['status']=='paused' and call.call_count==1
    state=RunState.open(s.state.path,builder=s.state.builder,limiter=s.state.limiter,artifacts=s.state.artifacts,mode='live',clock=clock)
    s2=smoke.SmokeSession(state,s.plan,s.auth);_,coord2,call2=fake(s2,clock,[raw(s2)])
    assert s2.finish(oid,coord2)['status']=='paused' and call2.call_count==0
    clock.sleep(120)
    assert s2.finish(oid,coord2)['status']=='pending_review' and call2.call_count==1
    assert s2.report()['usage']['live_attempt_reservations']==2


def test_mock_marker_cannot_be_approved(world):
    s,clock=open_world(world);_,coord,_=fake(s,clock,[raw(s,'[MOCK ONLY] Explain alpha principle.')]);s.advance(coord)
    r=s.export_review(world[-1]/'batch.csv',world[-1]/'audit.json')
    assert r['quality_status']=='blocked'


def test_template_does_not_authorize(world):
    b,f,p,a,_=world;template=smoke.authorization_template(p)
    assert template['approved'] is False and all(v is None for v in template['account_limits'].values())
    with pytest.raises(smoke.SmokeError):smoke.authorize(b,f,p,template)


def test_two_batches_preserve_previous_approval(world,env):
    b,files,plan,auth,root=world
    b.config['generation'].update(smoke_test_candidates=2,review_batch_size=1)
    second,_=prepare(env,cat='conceptual',indices=(1,))
    plan['recipes'].append(_recipe(second));plan['candidate_cap']=2;plan['base_fingerprint']=input_fingerprint(b,files)
    auth['plan_sha256']=content_hash(plan);auth['reviewed_requests'].append(second.package.request_sha256)
    s,clock=open_world(world)
    p2=_restore(s.state.builder,plan['recipes'][1]).package
    data={'question':'Describe the consequence of beta.','reference_answer':'Beta consequence.','key_points':[{'text':'Beta consequence.','pool_ids':[p2.selected_evidence[0][0]],'alternative_pool_sets':[]}]}
    _,coord,call=fake(s,clock,[raw(s),completion(p2,content=json.dumps(data))])
    for n in range(2):
        assert s.advance(coord)[0]['status']=='pending_review'
        with pytest.raises(smoke.SmokeError):s.advance(coord)
        path=root/f'batch{n}.csv';audit=root/f'audit{n}.json';report=s.export_review(path,audit)
        assert report['quality_status']=='ready_for_human_review'
        rows=read_csv(path);rows[0].update(decision='approved',reviewer_id='owner',notes='Synthetic test only',**dict.fromkeys(CHECKS,'yes'))
        with path.open('w',encoding='utf-8-sig',newline='') as f:
            writer=csv.DictWriter(f,fieldnames=FIELDS);writer.writeheader();writer.writerows(rows)
        s.import_review(path,confirm_owner=True)
    assert s.report()['smoke_approved']==2 and s.report()['status']=='smoke_passed' and call.call_count==2

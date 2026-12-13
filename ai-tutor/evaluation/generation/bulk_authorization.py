"""Provider-neutral M5.2 plans and attestations; no SDK creation or dispatch."""
from __future__ import annotations
from datetime import date
from decimal import Decimal, ROUND_CEILING
from pathlib import Path
from copy import deepcopy
import math
from .bulk_scenarios import digest, require, iso_day, nonblank, check_scenario_spec

VERSION = 'm5-bulk-0.1.0'


def build_batch(builder, artifacts, specs, *, owner_id, split, history=(), unavailable=()):
    from .selector import Selector
    from .run_state import _recipe, input_fingerprint
    require(split in {'development','test'}, 'Invalid split')
    require(1 <= len(specs) <= min(5, builder.config['generation']['review_batch_size']), 'Batch cap exceeded')
    require(builder.config['provider']['name'].lower() == 'deepseek', 'Use current DeepSeek configuration')
    require(builder.config['privacy']['live_generation_enabled'] is False, 'Plan from offline base configuration')
    history = list(history); used = set(unavailable); recipes = []; documents = {}; seen = set()
    for spec in specs:
        sid = spec['slot_id']; slot = builder.slots[sid]
        require(sid not in used and sid not in seen and slot['split'] == split, 'Slot unavailable or wrong split')
        check_scenario_spec(slot,spec,builder.registry,owner_id=owner_id)
        selector = Selector(config=builder.config, slots=builder.slots, pool=builder.pool,
                            registry=builder.registry, builder=builder.prompt_builder, history=history)
        kwargs = {k:spec[k] for k in ('language','difficulty','profile','fixture_id','topic_hint','target_document_id') if k in spec}
        sel = selector.select(sid, topic_reviewed=slot['strategy']=='scenario_based', **kwargs)
        recipe = _recipe(sel); recipes.append(recipe); seen.add(sid); history.append(sel.summary())
        for pid,did in sel.package.selected_evidence:
            require(not did.startswith('FIX-'), 'Private fixture payload may not be sent')
            sha = builder.pool[pid]['source_sha256']
            require(documents.get(did,sha)==sha,'Inconsistent source hash')
            documents[did]=sha
    return {'version':VERSION,'provider':'deepseek','model':builder.config['provider']['model'],
            'split':split,'owner_id':owner_id,'base_fingerprint':input_fingerprint(builder,artifacts),
            'specs':deepcopy(specs),'recipes':recipes,'documents':documents}


def authorization_template(plan, *, smoke_report_sha256, organization_label='', ledger_path=''):
    return {'version':VERSION,'plan_sha256':digest(plan),'smoke_report_sha256':smoke_report_sha256,
            'owner_id':plan['owner_id'],'organization_label':organization_label,'shared_ledger_path':ledger_path,
            'approved':False,'reviewed_at':None,'account_limits_verified_at':None,'pricing_verified_at':None,
            'provider_data_controls_reviewed':False,'provider_data_controls_notes':'',
            'exclusive_account_usage_confirmed':False,'optional_limits_confirmed':False,
            'scenario_smoke_gap_acknowledged':False,'scenario_smoke_gap_notes':'',
            'account_limits_source':None,'account_limits_notes':'',
            'account_limits':dict.fromkeys(('rpm','rpd','tpm','tpd','itpm','otpm')),
            'prices_usd_per_million':{'input':None,'output':None},'reviewed_requests':[],
            'document_clearance':{d:{'source_sha256':h,'approved':False,'permission_basis':''} for d,h in plan['documents'].items()}}


def validate_authorization(plan, auth, smoke_report, *, today=None):
    """Attestation validation only. A report file is not independent proof of remote execution."""
    today = today or date.today()
    require(plan.get('version')==VERSION and plan.get('provider')=='deepseek' and nonblank(plan.get('model')),'Invalid bulk plan')
    require(auth.get('version')==VERSION and auth.get('plan_sha256')==digest(plan) and
            auth.get('smoke_report_sha256')==digest(smoke_report),'Stale plan or smoke report')
    require(smoke_report.get('status')=='smoke_passed' and smoke_report.get('smoke_approved')==10 and
            smoke_report.get('target')==10 and smoke_report.get('mode')=='live_smoke', '10/10 accepted live smoke required')
    usage = smoke_report.get('usage',{})
    require(usage.get('mode')=='live' and usage.get('pending')==0 and not usage.get('halt_reason') and
            type(usage.get('run_attempts')) is int and usage['run_attempts']>=10, 'Unsettled or missing live smoke accounting')
    require(auth.get('approved') is True and nonblank(auth.get('owner_id')) and auth['owner_id']==plan['owner_id'] and
            nonblank(auth.get('organization_label')) and nonblank(auth.get('shared_ledger_path')),'Owner, organization and ledger authorization required')
    for k in ('provider_data_controls_reviewed','exclusive_account_usage_confirmed','optional_limits_confirmed','scenario_smoke_gap_acknowledged'):
        require(auth.get(k) is True,'Missing attestation: '+k)
    for k in ('provider_data_controls_notes','scenario_smoke_gap_notes','account_limits_notes'):
        require(nonblank(auth.get(k)),'Missing review notes: '+k)
    for k in ('reviewed_at','account_limits_verified_at','pricing_verified_at'):
        require(0 <= (today-iso_day(auth.get(k))).days <=7,'Stale or future verification: '+k)
    limits=auth.get('account_limits',{}); require(set(limits)=={'rpm','rpd','tpm','tpd','itpm','otpm'},'All dimensions must be addressed')
    source=auth.get('account_limits_source')
    require(source in {'verified_account','provider_unpublished'},'Account limit source required')
    require(all(v is None or (type(v) is int and v>0) for v in limits.values()),'Invalid account limits')
    # DeepSeek's local caps are the live policy when account dimensions are not
    # published. A checked absence is recorded as null, never as a made-up limit.
    core=('rpm','rpd','tpm','tpd')
    if source=='verified_account':
        require(all(limits[k] is not None for k in core),'Verified account core limits required')
    else:
        require(any(limits[k] is None for k in core),'Use verified_account when all core limits are known')
    prices=auth.get('prices_usd_per_million',{}); require(set(prices)=={'input','output'} and all(type(v) in (int,float) and math.isfinite(v) and v>0 for v in prices.values()),'Verified prices required')
    recipes=plan.get('recipes',[])
    require(1<=len(recipes)<=5 and len({r['slot_id'] for r in recipes})==len(recipes),'Invalid batch recipes')
    hashes=[r['request_sha256'] for r in recipes]
    require(len(set(hashes))==len(hashes) and sorted(auth.get('reviewed_requests',[]))==sorted(hashes),'Review every exact request')
    docs=plan['documents']; clear=auth.get('document_clearance',{})
    require(set(clear)==set(docs),'Document clearance inventory mismatch')
    for did,sha in docs.items():
        require(not did.startswith('FIX-') and clear[did].get('source_sha256')==sha and clear[did].get('approved') is True and nonblank(clear[did].get('permission_basis')),'Missing document clearance: '+did)
    return {'status':'attestations_validated','dispatch_authorized':False,'live_api_calls':0}


def verify_live_batch(state, plan, auth, smoke_report, *, base_builder, base_artifacts, today=None):
    """Reconstruct recipes and use actual local live policy; no new ledger creation."""
    from .run_state import _restore, input_fingerprint
    validate_authorization(plan,auth,smoke_report,today=today)
    require(plan['base_fingerprint']==input_fingerprint(base_builder,base_artifacts),'Base inputs changed')
    b=state.builder; cfg=b.config; policy=state.limiter.policy
    require(state.mode=='live' and state.limiter.mode=='live' and cfg['provider']['name'].lower()=='deepseek' and cfg['provider']['model']==plan['model'],'DeepSeek live state required')
    require(cfg['privacy']['external_processing_approved'] is True and cfg['privacy']['live_generation_enabled'] is True,'Live privacy gates closed')
    require(cfg['provider']['sdk_max_retries']==0,'Disable SDK retries')
    for flag in ('send_private_fixture_source','allow_full_corpus_upload','allow_batch_api','log_raw_prompts','log_raw_responses'):
        require(cfg['privacy'].get(flag) is False,'Unsafe privacy setting: '+flag)
    require(cfg['privacy'].get('send_minimal_source_spans_only') is True,'Minimal spans required')
    require(Path(state.limiter.path).resolve()==Path(auth['shared_ledger_path']).resolve() and Path(state.limiter.path).is_file(),'Use existing shared ledger')
    require(cfg['rate_limit']['account_limits']==auth['account_limits'],'Live account limits differ from authorization')
    if auth['account_limits_source']=='verified_account':
        require(cfg['rate_limit']['account_limits_verified_at']==auth['account_limits_verified_at'],'Account verification date differs')
    require(policy.limit_source=='deepseek_local_caps','Expected DeepSeek local-cap live policy')
    require(all(policy.limits[k]<=v for k,v in auth['account_limits'].items() if v is not None and k in policy.limits),'Local cap exceeds verified account limit')
    configured=cfg['generation']['price_reference_usd_per_million_tokens']
    require(all(configured[k]>=auth['prices_usd_per_million'][k] for k in ('input','output')),'Live pricing underestimates verified rates')
    for attr in ('slots','pool','registry'):
        require(digest(getattr(b,attr))==digest(getattr(base_builder,attr)),'Live authoring inputs differ: '+attr)
    docs={}; rows=[]; total=0; cost=0
    require(plan['split'] in {'development','test'},'Invalid split')
    for recipe in plan['recipes']:
        package=_restore(b,recipe).package
        require(package.split==plan['split'],'Cross-split batch')
        for pid,did in package.selected_evidence:
            sha=b.pool[pid]['source_sha256']; require(not did.startswith('FIX-') and docs.get(did,sha)==sha,'Forbidden or inconsistent source'); docs[did]=sha
        prompt=int((Decimal(package.estimated_prompt_tokens)*Decimal(str(policy.margin))).to_integral_value(rounding=ROUND_CEILING))
        completion=policy.max_completion_tokens
        for dimension,limit in policy.limits.items():
            units=1 if dimension in {'rpm','rpd'} else prompt if dimension=='itpm' else completion if dimension=='otpm' else prompt+completion
            require(units<=limit,'Request exceeds '+dimension)
        total+=prompt+completion; cost+=policy.cost_nanos(prompt,completion)
        rows.append({'slot_id':package.slot_id,'reserved_tokens':prompt+completion})
    require(docs==plan['documents'],'Rebuilt source inventory differs')
    require(len(rows)<=policy.max_run_attempts and total<=policy.max_run_estimated_tokens and cost<=policy.max_run_cost_nanos,'No-retry batch exceeds run budget')
    return {'status':'preflight_validated','requests':rows,'reserved_tokens':total,'cost_nanos':cost,'dispatch_authorized':False}


class AttemptGate:
    """Call immediately before transport in the locally reviewed DeepSeek adapter.

    This is an in-process guard, not an SDK implementation or protection from a
    malicious local operator. Construct a fresh gate for each coordinator session.
    """
    def __init__(self, state, plan, run_id, verify_current):
        self.state,self.plan,self.run_id,self.verify_current=state,deepcopy(plan),run_id,verify_current
        self.dispatched=set()

    def check(self, package):
        from .run_state import _restore
        self.verify_current()  # fresh authorization + exact input fingerprint check
        recipes=[r for r in self.plan['recipes'] if r['request_sha256']==package.request_sha256]
        require(len(recipes)==1 and _restore(self.state.builder,recipes[0]).package==package,'Request not in authorized batch')
        pending=[r for r in self.state.limiter.attempt_index() if r['status']=='pending' and
                 r['run_id']==self.run_id and r['request_sha256']==package.request_sha256]
        with self.state._transaction() as checkpoint:
            batch=checkpoint.get('bulk',{}).get('batch')
            require(batch and batch['run_id']==self.run_id and batch['plan_sha256']==digest(self.plan),'No matching active bulk batch')
            matching=[r for r in pending if (op:=checkpoint['operations'].get(r['operation_id'])) and
                      op['status']=='in_flight' and op['recipe']['slot_id']==package.slot_id and
                      op['run_id']==self.run_id and op['recipe']['request_sha256']==package.request_sha256]
            require(len(matching)==1,'No unique matching durable reservation')
            attempt=matching[0]
            require(attempt['attempt_id'] not in self.dispatched,'Reservation already dispatched')
        self.dispatched.add(attempt['attempt_id'])
        return attempt['attempt_id']


def verify_smoke_checkpoint(smoke_state, bulk_state, report, owner_id):
    """Read the real accepted smoke checkpoint; report alone is insufficient."""
    require(smoke_state.mode=='live' and bulk_state.mode=='live' and smoke_state.path!=bulk_state.path,'Separate live checkpoints required')
    require(Path(smoke_state.limiter.path).resolve()==Path(bulk_state.limiter.path).resolve(),'Smoke and bulk must reuse one ledger')
    require(smoke_state.builder.config['provider']==bulk_state.builder.config['provider'],'Smoke and bulk provider config differs')
    with smoke_state._transaction() as s:
        smoke_state._check_ledger(s)
        ops=list(s['operations'].values())
        require(len(ops)==10 and all(o['status']=='smoke_approved' for o in ops),'Actual 10/10 smoke checkpoint required')
        require(len({o['recipe']['slot_id'] for o in ops})==10,'Duplicate smoke slots')
        for o in ops:
            b=smoke_state._candidate(o); record=o['smoke_approval']; rev=record['approval']
            require(b.provenance['provider_mode']=='live' and '[MOCK ONLY]' not in str(b.case) and
                    rev['review']['reviewer_id']==owner_id and rev['review']['decision']=='approved' and
                    rev['pending_sha256']==digest(b.case) and rev['pending_provenance_sha256']==digest(b.provenance) and
                    rev['approved_sha256']==digest(record['approved_case']),'Invalid smoke approval record')
        rid={o['run_id'] for o in ops}; require(len(rid)==1,'Expected one accepted smoke run')
        usage=smoke_state.limiter.summary(next(iter(rid)))
        pending=[a for a in smoke_state.limiter.attempt_index() if a['run_id']==next(iter(rid)) and a['status']=='pending']
        require(not pending and not usage['halt_reason'] and usage['run_attempts']==report['usage']['run_attempts'],'Smoke accounting mismatch')
        return digest(s)

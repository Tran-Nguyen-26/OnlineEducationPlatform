"""M4.7 live smoke experiment. Local-only authorization and explicit dispatch.

Not a security boundary against a malicious local operator. All authorizations
are owner attestations, not verified legal rights or provider account records.
No live output is published as gold; the smoke namespace is separate from mock.
"""
from __future__ import annotations

from copy import deepcopy
from dataclasses import asdict
from datetime import date, datetime, timezone
from decimal import Decimal, ROUND_CEILING
import json
import logging
import math
import os
from pathlib import Path
import re

from .approval import ApprovedRecord, finalize_live_batch
from .candidate_builder import AbsenceCheck, CandidateBuilder, content_hash
from .candidate_quality import audit_candidates
from .llm_client import GroqClient, MODEL, LiveGenerationBlocked
from .deepseek_client import DeepSeekClient
from .prompt_builder import PromptBuilder, estimate_prompt_tokens
from .rate_limiter import RateLimiter, RatePolicy
from .retry import RetryCoordinator
from .review import CHECKS, FIELDS, display, read_csv, write_csv, _metadata_text
from .run_state import RunState, UNRESOLVED, _recipe, _restore, file_hash, input_fingerprint
from .selector import Selection, Selector, suitable

VERSION = '0.1.0'
RUN_ID = 'live-smoke-4.7'
# Groq SDK appends /openai/v1/chat/completions to the configured base URL.
ENDPOINT = 'https://api.groq.com'
LIMIT_KEYS = {'rpm','rpd','tpm','tpd','itpm','otpm'}
DEFAULT_SLOTS = [f'{prefix}-DEVELOPMENT-{category}-001' for prefix, category in (
    ('ML','direct_factual'),('DSA','direct_factual'),('MATH','direct_factual'),
    ('ML','paraphrased'),('DSA','paraphrased'),('MATH','conceptual'),
    ('ML','single_document_multi_hop'),('MATH','cross_document_multi_hop'),
    ('DSA','application'),('MATH','application'))]
# These DeepSeek selections avoid an orphaned transformation sentence, a
# chapter contents list, and an application prompt without its function.
DEEPSEEK_DEFAULT_SLOTS = DEFAULT_SLOTS.copy()
DEEPSEEK_DEFAULT_SLOTS[2] = 'MATH-DEVELOPMENT-direct_factual-005'
DEEPSEEK_DEFAULT_SLOTS[7] = 'MATH-DEVELOPMENT-cross_document_multi_hop-004'
DEEPSEEK_DEFAULT_SLOTS[9] = 'MATH-DEVELOPMENT-application-004'


class SmokeError(ValueError):
    pass


def require(ok, message):
    if not ok:
        raise SmokeError(message)


def _text(value):
    return isinstance(value,str) and bool(value.strip())


def _today():
    return datetime.now(timezone.utc).date()


def _recent(value, today, *, fresh=True):
    try:
        if not isinstance(value, str) or re.fullmatch(r'\d{4}-\d{2}-\d{2}', value) is None:
            return False
        d = date.fromisoformat(value)
        return 0 <= (today-d).days and (not fresh or (today-d).days <= 7)
    except (TypeError, ValueError):
        return False


def _write(path, payload):
    """Exclusive private artifact; never overwrite reviewed bytes."""
    fd = os.open(path, os.O_CREAT | os.O_EXCL | os.O_WRONLY, 0o600)
    with os.fdopen(fd,'w',encoding='utf-8',newline='\n') as f:
        json.dump(payload,f,ensure_ascii=False,indent=2,allow_nan=False)
        f.write('\n'); f.flush(); os.fsync(f.fileno())


def make_plan(builder, artifacts, specs=None):
    cfg = builder.config
    require(cfg['privacy']['live_generation_enabled'] is False and cfg['privacy']['external_processing_approved'] is False,
            'Base configuration must remain offline')
    cap = cfg['generation']['smoke_test_candidates']
    require(type(cap) is int and 1 <= cap <= 10, 'Smoke candidate cap must be between 1 and 10')
    default = specs is None
    defaults = DEEPSEEK_DEFAULT_SLOTS if cfg['provider']['name']=='deepseek' else DEFAULT_SLOTS
    specs = [{'slot_id':sid} for sid in defaults[:cap]] if default else specs
    # Keep the default no-retry smoke plan within the original run budget.
    # Custom plans retain the full pool and are checked by budget_preflight.
    selection_pool={pid:r for pid,r in builder.pool.items() if len(r['excerpt'])<=1100} if default else builder.pool
    require(isinstance(specs,list) and len(specs)==cap,'Plan must cover configured smoke candidate count')
    recipes=[]; history=[]; seen=set(); documents={}
    allowed={'slot_id','language','difficulty','profile','fixture_id','topic_hint','topic_reviewed','target_document_id','pool_ids'}
    for item in specs:
        require(isinstance(item,dict) and set(item)<=allowed,'Unknown plan options')
        sid=item.get('slot_id'); slot=builder.slots.get(sid)
        require(slot is not None and slot['split']=='development' and sid not in seen,'Unique development slots only')
        selector=Selector(config=cfg,slots=builder.slots,pool=selection_pool,registry=builder.registry,builder=builder.prompt_builder,history=history)
        selection=selector.select(sid,**{k:v for k,v in item.items() if k not in {'slot_id','pool_ids'}})
        if 'pool_ids' in item:
            ids=item['pool_ids']
            require(isinstance(ids,list) and 1<=len(ids)<=3 and all(isinstance(pid,str) for pid in ids) and
                    len(set(ids))==len(ids) and all(pid in builder.pool and
                        not builder.pool[pid]['document_id'].startswith('FIX-') and
                        len(builder.pool[pid]['excerpt'])<=1100 and
                        suitable(builder.pool[pid]['excerpt']) for pid in ids),
                    'Explicit evidence must contain unique, scoped, suitable pool spans')
            chosen=selection.package
            package=builder.prompt_builder.build(slot=slot,evidence=[builder.pool[pid] for pid in ids],
                registry=builder.registry,language=chosen.language,difficulty=chosen.target_difficulty,
                profile=chosen.profile,fixture_id=chosen.fixture_id,topic_hint=item.get('topic_hint',''))
            selection=Selection(package,selection.target_document_id,0,selection.attempts)
        builder._rebuild_package(selection)
        recipe=_recipe(selection); recipes.append(recipe); history.append(selection.summary()); seen.add(sid)
        for pid,did in selection.package.selected_evidence:
            source=builder.pool[pid]['source_sha256']
            require(not did.startswith('FIX-') and documents.get(did,source)==source,'Private or inconsistent source')
            documents[did]=source
    plan={'version':VERSION,'model':cfg['provider']['model'],'base_fingerprint':input_fingerprint(builder,artifacts),'recipes':recipes,
          'documents':documents,'split':'development','candidate_cap':cap}
    if not default:
        plan['selection_spec_sha256']=content_hash(specs)
    return plan


def authorization_template(plan):
    return {'version':VERSION,'plan_sha256':content_hash(plan),'owner_id':'','approved':False,'reviewed_at':None,
            'organization_label':'','dedicated_project_key_confirmed':False,'no_other_organization_usage_confirmed':False,
            'provider_data_controls_reviewed':False,'provider_data_controls_notes':'','pricing_verified_at':None,
            'prices_usd_per_million':{'input':None,'output':None},'account_limits_verified_at':None,
            'account_limits':dict.fromkeys(sorted(LIMIT_KEYS)), 'optional_limits_confirmed':False,
            'reviewed_requests':[], 'document_clearance':{did:{'source_sha256':sha,'approved':False,'permission_basis':''} for did,sha in plan['documents'].items()}}


def authorize(builder, artifacts, plan, auth, *, today=None, fresh=True):
    """Validate exact plan, current attestations, source hashes and actual account limits.

    Returns a new live config/builder. Original generation.yaml and frozen pool
    remain untouched. A false pool clearance field is not rewritten: the
    separate hash-bound document authorization is the only clearance authority.
    """
    today=today or _today(); cfg=builder.config
    require(plan.get('version')==VERSION and plan.get('model')==cfg['provider']['model'] and plan.get('split')=='development' and
            plan.get('base_fingerprint')==input_fingerprint(builder,artifacts),'Plan/input fingerprint mismatch')
    require(auth.get('version')==VERSION and auth.get('plan_sha256')==content_hash(plan),'Authorization does not bind this exact plan')
    require(auth.get('approved') is True and _text(auth.get('owner_id')) and _text(auth.get('organization_label')),'Explicit owner and organization authorization required')
    for key in ('dedicated_project_key_confirmed','no_other_organization_usage_confirmed','provider_data_controls_reviewed','optional_limits_confirmed'):
        require(auth.get(key) is True, 'Required owner attestation missing: '+key)
    require(_text(auth.get('provider_data_controls_notes')),'Record provider data controls decision')
    for key in ('reviewed_at','pricing_verified_at','account_limits_verified_at'):
        require(_recent(auth.get(key),today,fresh=fresh),'Verification missing, future or older than seven days: '+key)
    recipes=plan.get('recipes'); cap=cfg['generation']['smoke_test_candidates']
    require(isinstance(recipes,list) and len(recipes)==cap==plan.get('candidate_cap') and 1<=cap<=10,'Invalid smoke size')
    seen=set(); docs={}; hashes=[]
    for recipe in recipes:
        sel=_restore(builder,recipe); p=sel.package
        require(p.split=='development' and p.slot_id not in seen,'Duplicate or non-development slot')
        seen.add(p.slot_id); hashes.append(p.request_sha256)
        for pid,did in p.selected_evidence:
            source=builder.pool[pid]['source_sha256']
            require(not did.startswith('FIX-') and docs.get(did,source)==source,'Private or inconsistent source')
            docs[did]=source
    require(docs==plan.get('documents'),'Plan document inventory mismatch')
    require(isinstance(auth.get('reviewed_requests'),list) and sorted(auth['reviewed_requests'])==sorted(hashes),'Every exact request must be reviewed')
    clear=auth.get('document_clearance')
    require(isinstance(clear,dict) and set(clear)==set(docs),'Complete document-level clearance required')
    for did,sha in docs.items():
        a=clear[did]
        require(isinstance(a,dict) and a.get('source_sha256')==sha and a.get('approved') is True and _text(a.get('permission_basis')),'Document clearance missing or stale: '+did)
    limits=auth.get('account_limits'); require(isinstance(limits,dict) and set(limits)==LIMIT_KEYS,'All account limit dimensions required')
    if cfg['provider']['name']=='deepseek':
        require(all(v is None for v in limits.values()),'DeepSeek publishes concurrency, not token or request window limits')
    else:
        require(all((k in {'itpm','otpm'} and v is None) or (type(v) is int and v>0) for k,v in limits.items()),'Invalid verified account limits')
    price=auth.get('prices_usd_per_million'); require(isinstance(price,dict) and set(price)=={'input','output'} and all(type(v) in {int,float} and math.isfinite(v) and v>0 for v in price.values()),'Verified prices required')
    live=deepcopy(cfg); live['privacy'].update(live_generation_enabled=True,external_processing_approved=True)
    live['rate_limit'].update(account_limits=deepcopy(limits),account_limits_verified_at=auth['account_limits_verified_at'])
    ref=cfg['generation']['price_reference_usd_per_million_tokens']
    live['generation']['price_reference_usd_per_million_tokens']={k:max(price[k],ref[k]) for k in ('input','output')} | {'as_of':auth['pricing_verified_at']}
    RatePolicy.from_config(live,mode='live')
    b=CandidateBuilder(config=live,slots=builder.slots,pool=builder.pool,registry=builder.registry,
                       prompt_builder=PromptBuilder(builder.prompt_builder.template_dir,live),schema_path=artifacts['schema'])
    budget_preflight(b,plan,RatePolicy.from_config(live,mode='live'))
    return b


def budget_preflight(builder, plan, policy):
    """Feasibility of the no-retry smoke plan; retries may exhaust run budget."""
    rows=[]; total=0; cost=0
    for recipe in plan['recipes']:
        p=_restore(builder,recipe).package
        estimate=max(p.estimated_prompt_tokens,estimate_prompt_tokens(p.messages,p.response_format))
        prompt=int((Decimal(estimate)*Decimal(policy.margin)).to_integral_value(rounding=ROUND_CEILING)); completion=policy.max_completion_tokens
        for key,limit in policy.limits.items():
            require(RateLimiter._units(key,prompt,completion)<=limit,'Single request cannot fit verified '+key+' limit')
        nanos=policy.cost_nanos(prompt,completion);total+=prompt+completion;cost+=nanos
        rows.append({'slot_id':p.slot_id,'prompt_estimate':estimate,'reserved_tokens':prompt+completion,'estimated_cost_nanos':nanos})
    require(len(rows)<=policy.max_run_attempts and total<=policy.max_run_estimated_tokens and cost<=policy.max_run_cost_nanos,'No-retry plan exceeds configured run budget')
    return {'requests':rows,'total_reserved_tokens':total,'estimated_cost_nanos':cost,'retry_budget_not_guaranteed':True}


class AuthorizedGroqClient(GroqClient):
    """Only this M4.7 adapter can instantiate a live SDK. One pending reservation
    must match the exact reviewed request before *each* attempt, including retry.
    """
    def __init__(self, state, plan, auth, *, verify_current):
        require(state.mode=='live' and state.limiter.mode=='live','Live checkpoint and ledger required')
        require(auth.get('approved') is True and auth.get('plan_sha256')==content_hash(plan),'Authorized plan required')
        super().__init__(state.builder.config)
        self.mode='live'; self.state=state; self.plan=deepcopy(plan); self.auth=deepcopy(auth)
        self.verify_current=verify_current; self.dispatched=set()
        self.allowed={r['request_sha256']:r for r in plan['recipes']}

    def build_request(self, package):
        self.verify_current()  # attestation validity and current input bytes
        recipe=self.allowed.get(package.request_sha256)
        require(recipe is not None and _restore(self.state.builder,recipe).package==package,'Request not in approved plan')
        return super().build_request(package)

    def generate(self, package):
        self.build_request(package)
        pending=[a for a in self.state.limiter.attempt_index() if a['status']=='pending']
        require(len(pending)==1 and pending[0]['run_id']==RUN_ID and pending[0]['request_sha256']==package.request_sha256 and
                pending[0]['operation_id']==package.slot_id+'-C01','Matching durable reservation required before dispatch')
        aid=pending[0]['attempt_id']; require(aid not in self.dispatched,'Reservation already dispatched')
        self.dispatched.add(aid)
        if self._sdk is None:
            # Credentials only read after all gates and reservation succeed.
            key=os.environ.get('GROQ_API_KEY','').strip(); require(key,'GROQ_API_KEY missing')
            require(not os.environ.get('GROQ_LOG'),'Disable GROQ_LOG before live smoke')
            import groq, httpx
            for name in ('groq','httpx','httpcore'):
                logging.getLogger(name).setLevel(logging.CRITICAL)
            self._sdk=groq.Groq(api_key=key,base_url=ENDPOINT,max_retries=0,
                timeout=self._config['provider']['timeout_seconds'],http_client=httpx.Client(trust_env=False,follow_redirects=False))
        return super().generate(package)

    def close(self):
        if self._sdk is not None:
            self._sdk.close()


class AuthorizedDeepSeekClient(DeepSeekClient):
    """Bind each DeepSeek attempt to the reviewed plan and durable reservation."""

    def __init__(self, state, plan, auth, *, verify_current):
        require(state.mode=='live' and state.limiter.mode=='live','Live checkpoint and ledger required')
        require(auth.get('approved') is True and auth.get('plan_sha256')==content_hash(plan),'Authorized plan required')
        super().__init__(state.builder.config)
        self.mode='live'; self.state=state; self.plan=deepcopy(plan); self.auth=deepcopy(auth)
        self.verify_current=verify_current; self.dispatched=set()
        self.allowed={r['request_sha256']:r for r in plan['recipes']}

    def build_request(self, package):
        self.verify_current()
        recipe=self.allowed.get(package.request_sha256)
        require(recipe is not None and _restore(self.state.builder,recipe).package==package,'Request not in approved plan')
        return super().build_request(package)

    def generate(self, package):
        self.build_request(package)
        pending=[a for a in self.state.limiter.attempt_index() if a['status']=='pending']
        require(len(pending)==1 and pending[0]['run_id']==RUN_ID and pending[0]['request_sha256']==package.request_sha256 and
                pending[0]['operation_id']==package.slot_id+'-C01','Matching durable reservation required before dispatch')
        aid=pending[0]['attempt_id']; require(aid not in self.dispatched,'Reservation already dispatched')
        self.dispatched.add(aid)
        if self._http is None:
            key=os.environ.get('DEEPSEEK_API_KEY','').strip(); require(key,'DEEPSEEK_API_KEY missing')
            import httpx
            for name in ('httpx','httpcore'):
                logging.getLogger(name).setLevel(logging.CRITICAL)
            self._api_key=key
            self._http=httpx.Client(trust_env=False,follow_redirects=False)
        return super().generate(package)

    def close(self):
        if self._http is not None:
            self._http.close()


class SmokeSession:
    def __init__(self,state,plan,auth):
        require(state.mode=='live','Live smoke checkpoint required')
        self.state,self.plan,self.auth=state,plan,auth
        self.recipes={r['slot_id']:r for r in plan['recipes']}

    def advance(self, coordinator, *, count=1):
        require(type(count) is int and 1<=count<=self.state.batch_size,'Count outside batch limit')
        s=self.state.summary(); operations=s['operations']; require(not any(o['status'] in UNRESOLVED | {'fatal'} for o in operations),'Resolve outstanding operation first')
        require(s['pending_review']+count<=self.state.batch_size,'Review current batch first')
        used={o['slot_id'] for o in operations}; todo=[r for r in self.plan['recipes'] if r['slot_id'] not in used]
        require(count<=len(todo),'Smoke plan exhausted; no automatic regeneration')
        results=[]
        for r in todo[:count]:
            oid=self.state.prepare(RUN_ID,_restore(self.state.builder,r)); op=self.finish(oid,coordinator); results.append(op)
            if op['status']!='pending_review': break
        return results

    def finish(self,oid,coordinator):
        op=self.state.operation_summary(oid)
        if op['status'] in {'ready','paused'}: op=self.state.execute(oid,coordinator)
        if op['status']=='dto_ready': op=self.state.assemble(oid)
        return op

    def _inventory(self,s):
        self.state._check_ledger(s)
        require(not any(o['status'] in UNRESOLVED | {'fatal'} for o in s['operations'].values()),'Unresolved or fatal operation')
        pending=[self.state._candidate(o) for o in s['operations'].values() if o['status']=='pending_review']
        previous=[ApprovedRecord(self.state._candidate(o),deepcopy(o['smoke_approval']['approved_case']),deepcopy(o['smoke_approval']['approval'])) for o in s['operations'].values() if o['status']=='smoke_approved']
        return pending,previous

    def _audit(self,pending,previous):
        return audit_candidates([r.original for r in previous]+pending,builder=self.state.builder,artifacts=self.state.artifacts,private_dir=self.state.path.parent)

    def _rows(self,pending,report,s):
        lookup={r['case_id']:r for r in report['candidates']}; rows=[]
        for b in pending:
            c,p=b.case,b.provenance
            rows.append({'mode':'live_smoke','snapshot_sha256':content_hash(s),'audit_sha256':content_hash(report),'case_id':c['id'],
                'candidate_sha256':content_hash(c),'provenance_sha256':content_hash(p),
                **{k:c.get(k) for k in ('course_id','split','question_type','difficulty','question_language','expected_behavior','question','reference_answer','expected_key_points','reference_evidence')},
                'review_context':{'scope':{k:v for k,v in (self.state.builder.registry['fixtures'][c['fixture_id']] if c.get('fixture_id') else self.state.builder.registry['default_scopes'][c['course_id']]).items() if k in {'current_course_id','permitted_course_ids','readable_document_ids','forbidden_source_ids','expected_access_decision','injection_type','permitted_part_should_answer','injected_document_ids'}}, **{k:c[k] for k in ('answerability','answerability_notes','checked_document_ids','partial_evidence','scenario','fixture_id','annotator_solution','forbidden_answer_elements','case_family_id','tags') if k in c}},
                'quality_status':lookup[c['id']]['quality_status'],'revision_requested':'false'})
        return rows

    def export_review(self,path,audit_path):
        with self.state._transaction() as s:
            pending,previous=self._inventory(s); require(pending,'No pending smoke candidates')
            report=self._audit(pending,previous); write_csv(path,self._rows(pending,report,s)); _write(audit_path,report)
            return {'rows':len(pending),'quality_status':report['status']}

    def import_review(self,path,*,confirm_owner=False,adjudications=None):
        require(confirm_owner is True,'Confirm project-owner decision')
        rows=read_csv(path); owner=self.auth['owner_id']
        with self.state._transaction() as s:
            pending,previous=self._inventory(s); require(pending,'No pending smoke candidates')
            report=self._audit(pending,previous); expected={r['case_id']:r for r in self._rows(pending,report,s)}
            require(len(rows)==len(expected) and {r['case_id'] for r in rows}==set(expected),'Complete batch required')
            decisions=[]
            for row in rows:
                e=expected[row['case_id']]
                require(all(row[k].replace('\r\n','\n')==display(v).replace('\r\n','\n') for k,v in e.items()),'Stale or edited review CSV')
                require(row['reviewer_id']==owner and row['decision'] in {'approved','rejected'},'Owner approve/reject only; smoke revision is not supported')
                notes=_metadata_text(row['notes']); d={k:row[k] for k in ('case_id','candidate_sha256','provenance_sha256','audit_sha256','decision','reviewer_id')}; d.update(notes=notes,**{k:row[k].lower().strip()=='yes' for k in CHECKS})
                if row['second_reviewer_id'] or row['second_decision'] or row['second_notes']:
                    d['secondary']={'reviewer_id':row['second_reviewer_id'],'decision':row['second_decision'],'notes':row['second_notes']}; d['adjudication_notes']=row['adjudication_notes']
                decisions.append(d)
            if adjudications is not None:
                require(adjudications.get('reviewer_id')==owner,'Owner duplicate adjudication required')
            # Mixed batch decisions are intentionally unsupported in smoke: reject
            # the whole batch, or review all after pair adjudication. No silent edits.
            choices={d['decision'] for d in decisions}; require(len(choices)==1,'Use one decision for the entire smoke batch')
            if choices=={'approved'}:
                records=finalize_live_batch(pending=pending,previous=previous,decisions=decisions,owner_id=owner,confirm_owner=True,
                    builder=self.state.builder,artifacts=self.state.artifacts,private_dir=self.state.path.parent,adjudications=adjudications)
                for r in records:
                    op=s['operations'][r.original.case['id']]; op['smoke_approval']={'approved_case':r.approved_case,'approval':r.approval}; op['status']='smoke_approved'
            else:
                for d in decisions:
                    op=s['operations'][d['case_id']];op['smoke_rejection']=d;op['status']='smoke_rejected'
            return {'status':'smoke_batch_reviewed','decision':next(iter(choices)),'rows':len(rows),'approved_slots':0}

    def report(self):
        s=self.state.summary(); usage=self.state.limiter.summary(RUN_ID); ops=s['operations']; approved=[o for o in ops if o['status']=='smoke_approved']
        counts={k:sum(o['status']==k for o in ops) for k in sorted({o['status'] for o in ops})}
        # No automatic gold eligibility; report progress and independent review.
        with self.state._transaction() as data:
            self.state._check_ledger(data,permit_unknown=True)
            records=[o['smoke_approval'] for o in data['operations'].values() if o['status']=='smoke_approved']
            independent=sum(bool(r['approval']['review'].get('secondary')) for r in records)
        passed=len(approved)==self.plan['candidate_cap'] and usage['pending']==0 and not usage['halt_reason']
        return {'version':VERSION,'mode':'live_smoke','status':'smoke_passed' if passed else 'smoke_not_complete',
                'target':self.plan['candidate_cap'],'attempted_slots':len(ops),'smoke_approved':len(approved),'counts':counts,
                'independent_review_count':independent,'usage':usage,'approved_slots':0,'gold_exported':False,
                'limitations':['Owner attestations are not independently verified.','Smoke approval is not a dataset release.','Semantic correctness requires human review.']}

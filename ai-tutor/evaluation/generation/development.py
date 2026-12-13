"""M5.3: Development-only scheduling and readiness reporting. No transport."""
from collections import Counter, defaultdict
from copy import deepcopy
from .bulk_scenarios import require, digest, scenario_options, check_scenario_spec
from .golden_plan import inventory


def development_plan(builder, pilot, *, approved=(), operations=(), replacements=(),
                     batch_active=False, specs=(), owner_id=None):
    """Pure planning function. Approval records must come from a trusted BulkSession.

    Empty approved inventory is suitable only for a baseline, never a resumed run.
    Returned specs are proposals, not dispatch authorization.
    """
    slots, cfg = builder.slots, builder.config
    inventory(slots, builder.pool, cfg)
    dev = {sid:s for sid,s in slots.items() if s['split']=='development'}
    require(Counter(s['course_id'] for s in dev.values())=={c:40 for c in cfg['quotas']['course_category']},'Expected 40 Development slots per course')
    require(len(pilot)==30 and len({c['id'] for c in pilot})==30 and all(c['split']=='pilot' and c['review_status']=='approved' for c in pilot),'Frozen pilot required')
    approved = list(approved); operations = list(operations); specs = list(specs)
    done = {}; history=[]; ids={c['id'] for c in pilot}
    for r in approved:
        c,p,a = r.approved_case,r.original.provenance,r.approval
        sid=p['slot_id']; require(sid in dev and sid not in done,'Non-development or duplicate approved slot')
        require(c['id'] not in ids and all(c[k]==dev[sid][k] for k in ('split','course_id','question_type')),'Invalid approved slot metadata')
        require(p.get('provider_mode')=='live' and '[MOCK ONLY]' not in str(c),'Mock candidate prohibited')
        require(c['review_status']=='approved' and c['generation_method']=='llm_assisted' and c['reviewer_id']==owner_id and a['review']['reviewer_id']==owner_id and a['review']['decision']=='approved','Owner approval required')
        require(a['approved_sha256']==digest(c) and a['pending_sha256']==digest(r.original.case) and a['pending_provenance_sha256']==digest(p),'Approval hash mismatch')
        require(c==dict(r.original.case,review_status='approved',reviewer_id=c['reviewer_id'],review_notes=c['review_notes']),'Approved content changed')
        done[sid]=c; ids.add(c['id'])
        # Count evidence actually used by the approved candidate, not all prompt spans.
        history.append(dict(slot_id=sid,course_id=c['course_id'],split='development',question_type=c['question_type'],language=c['question_language'],target_difficulty=c['difficulty'],profile=p['profile'],fixture_id=c.get('fixture_id'),pool_ids=[m['pool_id'] for m in p['pool_mapping']],status='selected_offline'))
    remaining=set(dev)-set(done)
    require(set(replacements)<=set(dev),'Replacement slot outside Development')
    by_slot=defaultdict(list)
    for op in operations:
        sid=op['recipe']['slot_id']; require(sid in dev,'Held-out operations must not enter Development planning')
        by_slot[sid].append(op['status'])
    regenerable={'candidate_rejected','retry_exhausted','impossible','run_exhausted','abandoned_unknown','absence_rejected'}
    blocked=sorted(s for s in remaining if len(by_slot[s])>=cfg['generation']['max_candidate_attempts_per_slot'])
    unresolved=any(st not in regenerable|{'bulk_approved'} for statuses in by_slot.values() for st in statuses)
    require(all('bulk_approved' not in statuses or sid in done for sid,statuses in by_slot.items()),'Approved operation missing from inventory')
    queue=set(replacements)&remaining or remaining
    given={s['slot_id']:s for s in specs}; require(len(given)==len(specs) and set(given)<=set(dev),'Invalid scenario spec inventory')
    waiting=[]; eligible=[]
    for sid in sorted(queue):
        if sid in blocked: continue
        s=dev[sid]
        if s['strategy']=='scenario_based':
            opts=scenario_options(s,builder.registry)
            if not opts or sid not in given:
                waiting.append({'slot_id':sid,'reason':'missing_fixture' if not opts else 'needs_reviewed_topic','options':opts}); continue
            check_scenario_spec(s,given[sid],builder.registry,owner_id=owner_id)
            eligible.append(deepcopy(given[sid]))
        else:
            require(sid not in given,'Scenario specs must not override knowledge slots')
            eligible.append({'slot_id':sid})
    counts=Counter(c['course_id'] for c in done.values()); strategy=Counter(dev[s]['strategy'] for s in done)
    # Balance course progress and rotate strategies. Approved cases drive deficits.
    selected=[]
    if not batch_active and not unresolved and not blocked:
        while eligible and len(selected)<min(5,cfg['generation']['review_batch_size']):
            best=min(eligible,key=lambda x:(counts[dev[x['slot_id']]['course_id']],strategy[dev[x['slot_id']]['strategy']],x['slot_id']))
            eligible.remove(best); selected.append(best); sl=dev[best['slot_id']]; counts[sl['course_id']]+=1;strategy[sl['strategy']]+=1
    quota=Counter((c['course_id'],c['question_type']) for c in done.values()); targets=Counter((s['course_id'],s['question_type']) for s in dev.values())
    all_cases=list(pilot)+list(done.values()); extra=list(done.values()); ct=cfg['quotas']['coverage_targets']
    docs={e['document_id'] for c in all_cases for e in c['reference_evidence']}; core={d['document_id'] for d in builder.pool.values() if not d['document_id'].startswith('FIX-')}
    formats={f for c in all_cases for f in c['source_formats']}
    metrics={'txt_evidence_cases':sum('txt' in c['source_formats'] for c in extra),'docx_evidence_cases':sum('docx' in c['source_formats'] for c in extra),'alternative_evidence_cases':sum(any(k.get('alternative_evidence_sets') for k in c['expected_key_points']) for c in extra),'socratic_cases':sum(c['expected_behavior']=='socratic_hint' for c in extra)}
    status='complete_pending_final_audit' if not remaining and not unresolved and not batch_active else 'resolve_active_batch' if batch_active or unresolved else 'attempt_cap_requires_resolution' if blocked else 'batch_proposed' if selected else 'scenario_review_required'
    return {'status':status,'target':120,'approved':len(done),'remaining':len(remaining),'approved_slot_ids':sorted(done),'quota':[{'course_id':k[0],'question_type':k[1],'target':n,'approved':quota[k],'remaining':n-quota[k]} for k,n in sorted(targets.items())], 'next_specs':selected,'scenario_worklist':waiting,'attempt_cap_slots':blocked,'replacement_slots':sorted(set(replacements)&remaining),'coverage':{'missing_core_documents':sorted(core-docs),'missing_source_formats':sorted({'pdf','md','docx','txt'}-formats),'additional_counts':metrics,'remaining_global_minima':{k:max(0,ct['additional_'+k+'_min']-v) for k,v in metrics.items()},'missing_fixtures':sorted(set(builder.registry['fixtures'])-{c.get('fixture_id') for c in all_cases}),'missing_absence_profiles':[{ 'course_id':course,'answerability':p} for course in sorted({s['course_id'] for s in dev.values()}) for p in ('partial','none') if not any(c['course_id']==course and c['question_type']=='unanswerable' and c['answerability']==p for c in all_cases)]},'soft_progress':{d:dict(Counter(c[field] for c in all_cases)) for d,field in [('language','question_language'),('difficulty','difficulty')]},'independent_reviews':sum(bool(r.approval['review'].get('secondary')) for r in approved),'snapshot_sha256':digest(sorted((s,digest(c)) for s,c in done.items())), 'selector_history':history,'dispatch_authorized':False,'live_api_calls':0,'gold_exported':False}


def from_session(session, *, specs=()):
    """Read current live M5.2 state inside its verified transaction. No mutation."""
    from .quota_planner import load_pilot
    state=session.state
    require(state.mode=='live' and state.limiter.mode=='live','Live bulk session required')
    with state._transaction() as s:
        state._check_ledger(s)
        require('bulk' in s,'Initialize the M5.2 bulk session first')
        require(not any(r['split']=='test' for r in s['runs'].values()),'Development inventory closed once held-out work starts')
        control=s['bulk']; require(control['owner_id']==session.owner_id,'Owner mismatch')
        records=session._records(s)
        pilot=load_pilot(state.artifacts['pilot'],state.builder.config)
        return development_plan(state.builder,pilot,approved=records,operations=s['operations'].values(),replacements=control.get('replacement_slots',[]),batch_active=control['batch'] is not None,specs=specs,owner_id=session.owner_id)


def stage_development(session, destination, *, confirm_owner=False, adjudications=None):
    """Validate 120 approved dev cases + pilot and stage a private immutable snapshot.

    Does not mark the dataset released or authorize held-out generation. Call only
    through the verified local M5.2 integration; external review facts remain owner attestations.
    """
    from pathlib import Path
    from tempfile import TemporaryDirectory
    import json
    state=session.state
    require(confirm_owner is True and state.mode=='live' and state.limiter.mode=='live','Explicit owner confirmation and live state required')
    from .quota_planner import load_pilot
    from .candidate_quality import audit_candidates, adjudicate_pairs, require_review_ready
    from .run_state import file_hash
    from evaluation.scripts.validate_dataset import validate_dataset
    dest=Path(destination).resolve(); private=state.path.parent.resolve()
    require(dest!=private and dest.is_relative_to(private) and dest.parent.is_dir() and not dest.exists(),'New private staging directory required')
    with state._transaction() as s:
        state._check_ledger(s)
        require('bulk' in s and s['bulk']['owner_id']==session.owner_id,'Trusted bulk session required')
        require(not any(r['split']=='test' for r in s['runs'].values()),'Cannot stage after held-out work starts')
        require(all(r['status']=='closed' for r in s['runs'].values()),'Close generation run before staging')
        c=s['bulk']; records=session._records(s); pilot=load_pilot(state.artifacts['pilot'],state.builder.config)
        progress=development_plan(state.builder,pilot,approved=records,operations=s['operations'].values(),replacements=c.get('replacement_slots',[]),batch_active=c['batch'] is not None,owner_id=session.owner_id)
        require(progress['status']=='complete_pending_final_audit','120 approved Development slots required')
        originals=[r.original for r in records]
        audit=audit_candidates(originals,builder=state.builder,artifacts=state.artifacts,private_dir=private)
        if adjudications is not None:
            require(adjudications.get('reviewer_id')==session.owner_id,'Owner duplicate adjudication required')
            audit=adjudicate_pairs(audit,adjudications)
        require_review_ready(audit)
        files={k:state.artifacts[k] for k in ('pilot','schema','manifest','registry')}
        before={k:file_hash(v) for k,v in files.items()}
        require(before==audit['release_hashes'],'Inputs changed during audit')
        with TemporaryDirectory(prefix='.dev-stage-',dir=dest.parent) as tmp:
            work=Path(tmp)/'snapshot'; work.mkdir(); data=work/'dev.jsonl'
            with data.open('x',encoding='utf-8',newline='\n') as f:
                for r in sorted(records,key=lambda r:r.approved_case['id']): f.write(json.dumps(r.approved_case,ensure_ascii=False,allow_nan=False)+'\n')
            result=validate_dataset([files['pilot'],data],files['schema'],files['manifest'],mode='golden',fixtures_path=files['registry'])
            require(result.cases==result.valid_cases==150 and result.errors==0 and not result.issues,'Combined Pilot/Development golden validation failed')
            require(before=={k:file_hash(v) for k,v in files.items()},'Inputs changed during validation')
            manifest={'status':'development_staged_not_released','count':120,'pilot_count':30,'dev_sha256':file_hash(data),'input_hashes':before,'approval_inventory_sha256':progress['snapshot_sha256'],'audit_sha256':digest(audit),'owner_id':session.owner_id,'global_coverage_remaining':progress['coverage'],'live_api_calls':0,'held_out_authorized':False}
            (work/'manifest.json').write_text(json.dumps(manifest,ensure_ascii=False,indent=2)+'\n',encoding='utf-8')
            (work/'quality-audit.json').write_text(json.dumps(audit,ensure_ascii=False,indent=2)+'\n',encoding='utf-8')
            if adjudications is not None:
                (work/'duplicate-adjudications.json').write_text(json.dumps(adjudications,ensure_ascii=False,indent=2)+'\n',encoding='utf-8')
            require(not dest.exists(),'Destination already exists'); work.rename(dest)
        return manifest

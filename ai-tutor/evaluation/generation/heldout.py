"""M5.4 private Test scheduling, Development handoff and staging. No transport."""
from collections import Counter, defaultdict
from copy import deepcopy
from pathlib import Path
import hashlib
import json
from tempfile import TemporaryDirectory

from .bulk_scenarios import digest, require, nonblank, scenario_options, check_scenario_spec
from .golden_plan import inventory


def file_hash(path):
    return hashlib.sha256(Path(path).read_bytes()).hexdigest()


def read_json(path):
    return json.loads(Path(path).read_text(encoding='utf-8-sig'))


def read_cases(path):
    return [json.loads(line) for line in Path(path).read_text(encoding='utf-8-sig').splitlines() if line.strip()]


def _validate_cases(cases, slots, split, owner):
    require(len({c['id'] for c in cases}) == len(cases), 'Duplicate case ID')
    require(all(c['split']==split and c['review_status']=='approved' and c['generation_method']=='llm_assisted' and c['reviewer_id']==owner and '[MOCK ONLY]' not in str(c) for c in cases), 'Approved owner-reviewed non-mock cases required')
    counts=Counter((c['course_id'],c['question_type']) for c in cases)
    target=Counter((s['course_id'],s['question_type']) for s in slots.values() if s['split']==split)
    require(all(n<=target[k] for k,n in counts.items()), 'Quota exceeded')
    return counts,target


def _records(builder, records, owner):
    done={}; ids=set()
    for r in records:
        c,p,a=r.approved_case,r.original.provenance,r.approval
        sid=p['slot_id']; sl=builder.slots.get(sid)
        require(sl and sid not in done and c['id'] not in ids, 'Duplicate or unknown approved slot')
        require(all(c[k]==sl[k] for k in ('course_id','question_type','split')), 'Slot metadata mismatch')
        require(p.get('provider_mode')=='live' and c['review_status']=='approved' and c['generation_method']=='llm_assisted' and c['reviewer_id']==owner and a['review']['reviewer_id']==owner and a['review']['decision']=='approved' and '[MOCK ONLY]' not in str(c), 'Live owner approval required')
        require(a['approved_sha256']==digest(c) and a['pending_sha256']==digest(r.original.case) and a['pending_provenance_sha256']==digest(p), 'Approval integrity mismatch')
        require(c==dict(r.original.case,review_status='approved',reviewer_id=c['reviewer_id'],review_notes=c['review_notes']), 'Approved content changed')
        done[sid]=r; ids.add(c['id'])
    return done


def verify_development_snapshot(builder, artifacts, snapshot, *, owner_id, expected_manifest_sha256, records=None):
    """Verify M5.3 handoff. With records, also bind to current trusted live inventory.

    The expected manifest hash must be recorded independently at M5.3 acceptance.
    An unsigned snapshot alone is not proof of approval or permission to dispatch.
    """
    require(nonblank(owner_id), 'Owner required')
    inventory(builder.slots,builder.pool,builder.config)
    root=Path(snapshot).resolve(); require(root.is_dir(), 'Development snapshot missing')
    mpath=root/'manifest.json'; before=file_hash(mpath)
    require(before==expected_manifest_sha256, 'Development manifest fingerprint mismatch')
    m=read_json(mpath); data=root/'dev.jsonl'; audit_path=root/'quality-audit.json'
    require(m['status']=='development_staged_not_released' and m['count']==120 and m['pilot_count']==30 and m['owner_id']==owner_id, 'Invalid Development handoff')
    inputs={k:file_hash(artifacts[k]) for k in ('pilot','schema','manifest','registry')}
    require(m['input_hashes']==inputs, 'Development inputs changed; migration required')
    require(file_hash(data)==m['dev_sha256'] and digest(read_json(audit_path))==m['audit_sha256'], 'Development data/audit checksum mismatch')
    audit=read_json(audit_path)
    require(audit['status']=='ready_for_human_review' and not audit['contains_mock_candidates'] and audit['release_hashes']==inputs, 'Development quality audit not ready')
    dev=read_cases(data); pilot=read_cases(artifacts['pilot'])
    counts,target=_validate_cases(dev,builder.slots,'development',owner_id)
    require(len(dev)==120 and counts==target and Counter(c['course_id'] for c in dev)=={c:40 for c in builder.config['quotas']['course_category']}, 'Development quota incomplete')
    require(len(pilot)==30 and all(c['split']=='pilot' and c['review_status']=='approved' for c in pilot), 'Frozen pilot required')
    require(len({c['id'] for c in pilot+dev})==150, 'Pilot/Development duplicate ID')
    if records is not None:
        done=_records(builder,records,owner_id)
        rows={sid:r.approved_case for sid,r in done.items() if builder.slots[sid]['split']=='development'}
        require(len(rows)==120 and digest(sorted((sid,digest(c)) for sid,c in rows.items()))==m['approval_inventory_sha256'], 'Development approval inventory changed')
        require(sorted(map(digest,rows.values()))==sorted(map(digest,dev)), 'Snapshot differs from trusted Development cases')
    require(file_hash(mpath)==before and file_hash(data)==m['dev_sha256'] and digest(read_json(audit_path))==m['audit_sha256'] and inputs=={k:file_hash(artifacts[k]) for k in inputs}, 'Inputs changed during handoff')
    return m, pilot, dev


def heldout_plan(builder, pilot, dev, *, approved=(), operations=(), replacements=(), batch_active=False, specs=(), owner_id):
    """Private proposals only; use from_session for real checkpoint-backed planning."""
    slots,cfg=builder.slots,builder.config; inventory(slots,builder.pool,cfg)
    counts,target=_validate_cases(dev,slots,'development',owner_id)
    require(len(dev)==120 and counts==target, 'Development must be complete')
    require(len(pilot)==30 and all(c['split']=='pilot' and c['review_status']=='approved' for c in pilot), 'Frozen pilot required')
    test={sid:s for sid,s in slots.items() if s['split']=='test'}
    require(Counter(s['course_id'] for s in test.values())=={c:50 for c in cfg['quotas']['course_category']}, 'Expected 50 Test slots per course')
    done=_records(builder,approved,owner_id); require(set(done)<=set(test),'Test approvals only')
    cases=[r.approved_case for r in done.values()]; all_cases=list(pilot)+list(dev)+cases
    require(len({c['id'] for c in all_cases})==len(all_cases), 'Cross-split duplicate ID')
    families={}
    for c in all_cases:
        f=c.get('case_family_id'); require(nonblank(f),'Case family required')
        require(f not in families or families[f]==c['split'],'Cross-split family leakage'); families[f]=c['split']
    from .deduplication import normalize_question
    qs=[normalize_question(c['question']) for c in all_cases]
    require(len(set(qs))==len(qs), 'Exact duplicate question across inventory')
    remaining=set(test)-set(done); require(set(replacements)<=set(test),'Replacement outside Test')
    by_slot=defaultdict(list)
    for op in operations:
        sid=op['recipe']['slot_id']; require(sid in test,'Non-Test operation'); by_slot[sid].append(op['status'])
    regenerable={'candidate_rejected','retry_exhausted','impossible','run_exhausted','abandoned_unknown','absence_rejected'}
    require(all('bulk_approved' not in sts or sid in done for sid,sts in by_slot.items()),'Approved operation missing from inventory')
    unresolved=any(st not in regenerable|{'bulk_approved'} for sts in by_slot.values() for st in sts)
    blocked=sorted(s for s in remaining if len(by_slot[s])>=cfg['generation']['max_candidate_attempts_per_slot'])
    specs=list(specs); given={s['slot_id']:s for s in specs}; require(len(given)==len(specs) and set(given)<=set(test),'Invalid Test scenario specs')
    for sid,spec in given.items():
        require(test[sid]['strategy']=='scenario_based','Scenario spec for knowledge slot'); check_scenario_spec(test[sid],spec,builder.registry,owner_id=owner_id)
    queue=set(replacements)&remaining or remaining; waiting=[]; eligible=[]
    for sid in sorted(queue):
        if sid in blocked: continue
        s=test[sid]
        if s['strategy']=='scenario_based' and sid not in given:
            opts=scenario_options(s,builder.registry); waiting.append({'slot_id':sid,'reason':'needs_reviewed_topic' if opts else 'missing_fixture','options':opts}); continue
        eligible.append(deepcopy(given.get(sid,{'slot_id':sid})))
    counts=Counter(c['course_id'] for c in cases); strategies=Counter(test[s]['strategy'] for s in done); selected=[]
    if not batch_active and not unresolved and not blocked:
        while eligible and len(selected)<min(5,cfg['generation']['review_batch_size']):
            best=min(eligible,key=lambda x:(counts[test[x['slot_id']]['course_id']],strategies[test[x['slot_id']]['strategy']],x['slot_id']))
            eligible.remove(best); selected.append(best); sl=test[best['slot_id']]; counts[sl['course_id']]+=1; strategies[sl['strategy']]+=1
    quota,target=_validate_cases(cases,slots,'test',owner_id)
    extra=list(dev)+cases; ct=cfg['quotas']['coverage_targets']; metrics={'txt_evidence_cases':sum('txt' in c['source_formats'] for c in extra),'docx_evidence_cases':sum('docx' in c['source_formats'] for c in extra),'alternative_evidence_cases':sum(any(k.get('alternative_evidence_sets') for k in c['expected_key_points']) for c in extra),'socratic_cases':sum(c['expected_behavior']=='socratic_hint' for c in extra)}
    coverage={'missing_core_documents':sorted({d['document_id'] for d in builder.pool.values() if not d['document_id'].startswith('FIX-')}-{e['document_id'] for c in all_cases for e in c['reference_evidence']}),'missing_source_formats':sorted({'pdf','md','docx','txt'}-{f for c in all_cases for f in c['source_formats']}),'additional_counts':metrics,'remaining_global_minima':{k:max(0,ct['additional_'+k+'_min']-v) for k,v in metrics.items()},'missing_fixtures':sorted(set(builder.registry['fixtures'])-{c.get('fixture_id') for c in all_cases}),'missing_absence_profiles':[{'course_id':course,'answerability':p} for course in sorted(cfg['quotas']['course_category']) for p in ('partial','none') if not any(c['course_id']==course and c['question_type']=='unanswerable' and c['answerability']==p for c in all_cases)]}
    status='complete_pending_final_audit' if not remaining and not unresolved and not batch_active else 'resolve_active_batch' if batch_active or unresolved else 'attempt_cap_requires_resolution' if blocked else 'batch_proposed' if selected else 'scenario_review_required'
    history=[dict(slot_id=sid,course_id=r.approved_case['course_id'],split='test',question_type=r.approved_case['question_type'],language=r.approved_case['question_language'],target_difficulty=r.approved_case['difficulty'],profile=r.original.provenance['profile'],fixture_id=r.approved_case.get('fixture_id'),pool_ids=[m['pool_id'] for m in r.original.provenance['pool_mapping']],status='selected_offline') for sid,r in done.items()]
    return {'status':status,'split':'test','target':150,'approved':len(done),'remaining':len(remaining),'approved_slot_ids':sorted(done),'quota':[{'course_id':k[0],'question_type':k[1],'target':n,'approved':quota[k],'remaining':n-quota[k]} for k,n in sorted(target.items())],'next_specs':selected,'scenario_worklist':waiting,'attempt_cap_slots':blocked,'coverage':coverage,'soft_progress':{d:dict(Counter(c[f] for c in all_cases)) for d,f in [('language','question_language'),('difficulty','difficulty')]},'test_independent_reviews':sum(bool(r.approval['review'].get('secondary')) for r in done.values()),'selector_history':history,'test_inventory_sha256':digest(sorted((sid,digest(r.approved_case)) for sid,r in done.items())),'private_heldout':True,'dispatch_authorized':False,'live_api_calls':0,'gold_exported':False}


def _session_plan(session,s,snapshot,expected_manifest_sha256,specs):
    state=session.state; state._check_ledger(s)
    require(state.mode=='live' and state.limiter.mode=='live','Live bulk session required')
    require('bulk' in s and s['bulk']['owner_id']==session.owner_id,'Trusted bulk session required')
    require(all(r['status']=='closed' for r in s['runs'].values() if r['split']=='development'),'Close Development runs')
    c=s['bulk']; require(c['batch'] is None or c['batch']['split']=='test','Development batch still active')
    records=session._records(s)
    require(Path(snapshot).resolve().is_relative_to(state.path.parent.resolve()),'Snapshot must be private')
    m,pilot,dev=verify_development_snapshot(state.builder,state.artifacts,snapshot,owner_id=session.owner_id,expected_manifest_sha256=expected_manifest_sha256,records=records)
    test_records=[r for r in records if r.approved_case['split']=='test']
    dev_ops=[o for o in s['operations'].values() if state.builder.slots[o['recipe']['slot_id']]['split']=='development']
    require(all(o['status'] in {'bulk_approved','candidate_rejected','retry_exhausted','impossible','run_exhausted','abandoned_unknown','absence_rejected'} for o in dev_ops),'Unresolved Development operation')
    test_ops=[o for o in s['operations'].values() if state.builder.slots[o['recipe']['slot_id']]['split']=='test']
    r=heldout_plan(state.builder,pilot,dev,approved=test_records,operations=test_ops,replacements=c.get('replacement_slots',[]),batch_active=c['batch'] is not None,specs=specs,owner_id=session.owner_id)
    r['development_manifest_sha256']=expected_manifest_sha256
    return r,records,m


def from_session(session, snapshot, *, expected_manifest_sha256, specs=()):
    with session.state._transaction() as s:
        return _session_plan(session,s,snapshot,expected_manifest_sha256,specs)[0]


def stage_test(session,snapshot,destination,*,expected_manifest_sha256,confirm_owner=False,adjudications=None):
    """Private staging only; combined validation and duplicate adjudication mandatory."""
    require(confirm_owner is True,'Explicit owner confirmation required')
    state=session.state; private=state.path.parent.resolve(); dest=Path(destination).resolve()
    require(dest!=private and dest.is_relative_to(private) and dest.parent.is_dir() and not dest.exists(),'New private staging directory required')
    require(not dest.is_relative_to(Path(snapshot).resolve()),'Keep Test outside Development snapshot')
    from .candidate_quality import audit_candidates,adjudicate_pairs,require_review_ready
    from evaluation.scripts.validate_dataset import validate_dataset
    with state._transaction() as s:
        report,records,m=_session_plan(session,s,snapshot,expected_manifest_sha256,())
        require(report['status']=='complete_pending_final_audit' and all(r['status']=='closed' for r in s['runs'].values()),'150 approved Test slots and closed runs required')
        audit=audit_candidates([r.original for r in records],builder=state.builder,artifacts=state.artifacts,private_dir=private)
        if adjudications is not None:
            require(adjudications.get('reviewer_id')==session.owner_id,'Owner duplicate adjudication required'); audit=adjudicate_pairs(audit,adjudications)
        require_review_ready(audit)
        files={k:state.artifacts[k] for k in ('pilot','schema','manifest','registry')}; before={k:file_hash(v) for k,v in files.items()}
        require(before==audit['release_hashes']==m['input_hashes'],'Inputs changed during audit')
        with TemporaryDirectory(prefix='.test-stage-',dir=dest.parent) as tmp:
            work=Path(tmp)/'snapshot'; work.mkdir(); data=work/'test.jsonl'
            with data.open('x',encoding='utf-8',newline='\n') as f:
                for r in sorted(records,key=lambda r:r.approved_case['id']):
                    if r.approved_case['split']=='test': f.write(json.dumps(r.approved_case,ensure_ascii=False,allow_nan=False)+'\n')
            result=validate_dataset([files['pilot'],Path(snapshot)/'dev.jsonl',data],files['schema'],files['manifest'],mode='golden',fixtures_path=files['registry'])
            require(result.cases==result.valid_cases==300 and result.errors==0 and not result.issues,'Combined golden validation failed')
            verify_development_snapshot(state.builder,state.artifacts,snapshot,owner_id=session.owner_id,expected_manifest_sha256=expected_manifest_sha256,records=records)
            require(before=={k:file_hash(v) for k,v in files.items()},'Inputs changed during validation')
            manifest={'status':'test_staged_not_released','count':150,'pilot_count':30,'development_count':120,'test_sha256':file_hash(data),'development_manifest_sha256':expected_manifest_sha256,'dev_sha256':m['dev_sha256'],'input_hashes':before,'approval_inventory_sha256':report['test_inventory_sha256'],'audit_sha256':digest(audit),'owner_id':session.owner_id,'global_coverage_remaining':report['coverage'],'live_api_calls':0,'gold_exported':False}
            (work/'manifest.json').write_text(json.dumps(manifest,ensure_ascii=False,indent=2)+'\n',encoding='utf-8')
            (work/'quality-audit.json').write_text(json.dumps(audit,ensure_ascii=False,indent=2)+'\n',encoding='utf-8')
            if adjudications is not None: (work/'duplicate-adjudications.json').write_text(json.dumps(adjudications,ensure_ascii=False,indent=2)+'\n',encoding='utf-8')
            require(not dest.exists(),'Destination already exists'); work.rename(dest)
        return manifest

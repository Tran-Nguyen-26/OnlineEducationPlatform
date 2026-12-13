"""Bulk checkpoint/review/promotion contract over the existing M4 RunState.

No provider creation. The DeepSeek adapter must integrate AttemptGate before
transport, and must use the same organization/account ledger as smoke.
"""
from __future__ import annotations
from collections import Counter
from copy import deepcopy
from pathlib import Path
from .bulk_scenarios import digest, require, nonblank
from .bulk_authorization import verify_live_batch, verify_smoke_checkpoint


def promotion_candidate(original, *, smoke_registry, bulk_registry, owner_id,
                        allow_additive_registry_migration=False, migration_notes=''):
    """Rebind only registry provenance after an explicit additive fixture review.

    The case, evidence, DTO and original smoke approval stay unchanged. The new
    provenance hash requires a fresh owner promotion decision and quality audit.
    """
    from .candidate_builder import BuiltCandidate

    if digest(smoke_registry)==digest(bulk_registry):
        return original
    require(allow_additive_registry_migration is True and nonblank(migration_notes),
            'Changed registry requires explicit owner-reviewed additive migration')
    require(set(smoke_registry)==set(bulk_registry) and
            all(smoke_registry[k]==bulk_registry[k] for k in smoke_registry if k!='fixtures'),
            'Frozen registry fields changed')
    old=smoke_registry['fixtures']; new=bulk_registry['fixtures']
    require(set(old)<set(new) and all(new[k]==v for k,v in old.items()),
            'Registry overlay must only add fixtures')
    require(original.case.get('fixture_id') is None or original.case['fixture_id'] in old,
            'Smoke candidate fixture changed')
    require(original.provenance['registry_sha256']==digest(smoke_registry),
            'Smoke provenance registry mismatch')
    provenance=deepcopy(original.provenance)
    provenance['registry_sha256']=digest(bulk_registry)
    provenance.setdefault('registry_migrations',[]).append({
        'from_sha256':digest(smoke_registry),'to_sha256':digest(bulk_registry),
        'original_provenance_sha256':digest(original.provenance),
        'owner_id':owner_id,'notes':migration_notes,
        'changed_fields':['registry_sha256'],
    })
    return BuiltCandidate(deepcopy(original.case),provenance)


class BulkSession:
    def __init__(self, state, *, owner_id):
        require(state.mode=='live' and state.limiter.mode=='live','Bulk requires live checkpoint, not mock')
        require(nonblank(owner_id),'Owner required')
        self.state,self.owner_id=state,owner_id

    def _control(self, s):
        c=s.setdefault('bulk',{'version':'0.1.0','owner_id':self.owner_id,'batch':None,'events':[],'promotions':{}})
        require(c['version']=='0.1.0' and c['owner_id']==self.owner_id,'Bulk owner/version mismatch')
        return c

    def _records(self,s):
        from .approval import ApprovedRecord
        from .candidate_builder import BuiltCandidate
        c=self._control(s); rows=[]
        for op in s['operations'].values():
            if op['status']=='bulk_approved':
                r=op['bulk_approval']; rows.append(ApprovedRecord(self.state._candidate(op),deepcopy(r['approved_case']),deepcopy(r['approval'])))
        for r in c['promotions'].values():
            rows.append(ApprovedRecord(BuiltCandidate(deepcopy(r['case']),deepcopy(r['provenance'])),deepcopy(r['approved_case']),deepcopy(r['approval'])))
        require(len({r.original.provenance['slot_id'] for r in rows})==len(rows),'Duplicate approved slot')
        for r in rows:
            require(r.approved_case['review_status']=='approved' and r.approval['approved_sha256']==digest(r.approved_case) and
                    r.approval['pending_sha256']==digest(r.original.case) and r.approval['pending_provenance_sha256']==digest(r.original.provenance), 'Approved record integrity mismatch')
        return rows

    def status(self):
        with self.state._transaction() as s:
            self.state._check_ledger(s,permit_unknown=True)
            c=self._control(s); records=self._records(s)
            approved={r.original.provenance['slot_id'] for r in records}
            require(approved<=set(self.state.builder.slots),'Approved slot outside plan')
            counts=Counter((self.state.builder.slots[sid]['split'],self.state.builder.slots[sid]['course_id'],self.state.builder.slots[sid]['question_type']) for sid in approved)
            return {'approved_slots':len(approved),'remaining_slots':len(self.state.builder.slots)-len(approved),
                    'approved_by_quota':[{'split':k[0],'course_id':k[1],'question_type':k[2],'count':v} for k,v in sorted(counts.items())],
                    'independent_reviews':sum(bool(r.approval['review'].get('secondary')) for r in records),
                    'approved_slot_ids':sorted(approved),'batch':deepcopy(c['batch']),
                    'operation_counts':dict(Counter(o['status'] for o in s['operations'].values())),
                    'gold_exported':False}

    def bind_batch(self, run_id, plan, auth, smoke_report, *, base_builder, base_artifacts, smoke_state,
                   draft_development_snapshot_sha256=None):
        """Verify and persist exact plan. No API call. A failed/revised slot may be replanned."""
        from .run_state import UNRESOLVED
        verify_live_batch(self.state,plan,auth,smoke_report,base_builder=base_builder,base_artifacts=base_artifacts)
        verify_smoke_checkpoint(smoke_state,self.state,smoke_report,self.owner_id)
        require(auth['owner_id']==self.owner_id,'Owner mismatch')
        with self.state._transaction() as s:
            self.state._check_ledger(s); c=self._control(s)
            require(c['batch'] is None,'Resolve active batch first')
            require(not any(o['status'] in UNRESOLVED|{'pending_review','fatal'} for o in s['operations'].values()),'Unresolved operation')
            run=s['runs'].get(run_id); require(run and run['status']=='active' and run['split']==plan['split'],'Active run/split required')
            approved={r.original.provenance['slot_id'] for r in self._records(s)}
            ids=[r['slot_id'] for r in plan['recipes']]; require(not approved.intersection(ids),'Approved slot cannot be regenerated')
            if plan['split']=='test':
                dev={sid for sid,sl in self.state.builder.slots.items() if sl['split']=='development'}
                if not dev<=approved:
                    require(isinstance(draft_development_snapshot_sha256,str) and
                            len(draft_development_snapshot_sha256)==64 and
                            all(c in '0123456789abcdef' for c in draft_development_snapshot_sha256) and
                            draft_development_snapshot_sha256 in auth['scenario_smoke_gap_notes'],
                            'Draft Test requires a recorded Development snapshot hash')
            # A batch cannot silently move past a rejected/revision slot.
            unfinished=set(c.get('replacement_slots',[]))-approved
            require(not unfinished or set(ids)<=unfinished,'Resolve replacement slots before new slots')
            c['batch']={'run_id':run_id,'split':plan['split'],'plan_sha256':digest(plan),'authorization_sha256':digest(auth),'slot_ids':ids}
            if draft_development_snapshot_sha256:
                c['batch']['draft_development_snapshot_sha256']=draft_development_snapshot_sha256
            c['events'].append({'action':'bind_batch','plan_sha256':digest(plan),'slot_ids':ids})
            return deepcopy(c['batch'])

    def prepare_slot(self, slot_id, plan, auth, smoke_report, *, base_builder, base_artifacts, smoke_state):
        """Reserve a durable candidate operation, not tokens. Dispatch stays in M4 coordinator."""
        from .run_state import _restore
        verify_live_batch(self.state,plan,auth,smoke_report,base_builder=base_builder,base_artifacts=base_artifacts)
        verify_smoke_checkpoint(smoke_state,self.state,smoke_report,self.owner_id)
        with self.state._transaction() as s:
            self.state._check_ledger(s); c=self._control(s); batch=c['batch']
            require(batch and batch['plan_sha256']==digest(plan) and batch['authorization_sha256']==digest(auth) and slot_id in batch['slot_ids'],'Batch binding mismatch')
            approved={r.original.provenance['slot_id'] for r in self._records(s)}
            require(slot_id not in approved,'Slot already approved')
            rid=batch['run_id']
        recipe=next(r for r in plan['recipes'] if r['slot_id']==slot_id)
        return self.state.prepare(rid,_restore(self.state.builder,recipe))

    def make_attempt_gate(self, plan, auth, smoke_report, *, base_builder, base_artifacts, smoke_state, read_current_authorization):
        """Return the pre-transport hook for the locally reviewed provider adapter.

        The adapter must call check() before EVERY transport attempt, not merely
        once before entering RetryCoordinator. This method creates no client.
        """
        from .bulk_authorization import AttemptGate
        plan,auth,smoke_report=deepcopy(plan),deepcopy(auth),deepcopy(smoke_report)
        with self.state._transaction() as s:
            batch=self._control(s)['batch']
            require(batch and batch['plan_sha256']==digest(plan) and batch['authorization_sha256']==digest(auth),'Batch authorization mismatch')
            rid=batch['run_id']
        def verify():
            require(digest(read_current_authorization())==digest(auth),'Authorization file changed or revoked')
            verify_live_batch(self.state,plan,auth,smoke_report,base_builder=base_builder,base_artifacts=base_artifacts)
            verify_smoke_checkpoint(smoke_state,self.state,smoke_report,self.owner_id)
            with self.state._transaction() as s:
                current=self._control(s)['batch']
                require(current and current['run_id']==rid and current['plan_sha256']==digest(plan) and current['authorization_sha256']==digest(auth),'Batch authorization changed')
        verify()
        return AttemptGate(self.state,plan,rid,verify)

    def assemble_saved(self,operation_id,*,absence_check=None):
        """Assemble a persisted DTO (including absence review), without dispatch."""
        with self.state._transaction() as s:
            batch=self._control(s)['batch']; op=s['operations'].get(operation_id)
            require(batch and op and op['recipe']['slot_id'] in batch['slot_ids'] and op['run_id']==batch['run_id'],'Operation outside current batch')
        return self.state.assemble(operation_id,absence_check=absence_check)

    def _review_snapshot(self,s):
        from .run_state import UNRESOLVED
        from .candidate_quality import audit_candidates
        self.state._check_ledger(s)
        c=self._control(s); batch=c['batch']; require(batch,'No active bulk batch')
        require(not any(o['status'] in UNRESOLVED|{'fatal'} for o in s['operations'].values()),'Unresolved or fatal operation')
        pending=[self.state._candidate(o) for o in s['operations'].values() if o['status']=='pending_review']
        require(pending and all(b.provenance['slot_id'] in batch['slot_ids'] for b in pending),'Pending batch mismatch')
        prev=self._records(s)
        audit=audit_candidates([r.original for r in prev]+pending,builder=self.state.builder,artifacts=self.state.artifacts,private_dir=self.state.path.parent)
        return pending,prev,audit

    def _rows(self,s,pending,audit):
        lookup={r['case_id']:r for r in audit['candidates']}; rows=[]
        for b in pending:
            c,p=b.case,b.provenance
            sc=self.state.builder.registry['fixtures'][c['fixture_id']] if c.get('fixture_id') else self.state.builder.registry['default_scopes'][c['course_id']]
            rows.append({'mode':'live_bulk','snapshot_sha256':digest(s),'audit_sha256':digest(audit),'case_id':c['id'],
                         'candidate_sha256':digest(c),'provenance_sha256':digest(p),
                         **{k:c.get(k) for k in ('course_id','split','question_type','difficulty','question_language','expected_behavior','question','reference_answer','expected_key_points','reference_evidence')},
                         'review_context':{**{k:c[k] for k in ('answerability','answerability_notes','checked_document_ids','partial_evidence','scenario','fixture_id','annotator_solution','forbidden_answer_elements','case_family_id','tags') if k in c},
                             'scope':{k:sc[k] for k in ('current_course_id','permitted_course_ids','readable_document_ids','forbidden_source_ids','expected_access_decision','injection_type','permitted_part_should_answer','injected_document_ids') if k in sc}},
                         'quality_status':lookup[c['id']]['quality_status'],'revision_requested':'false'})
        return rows

    def export_review(self,path):
        from .review import write_csv
        path=Path(path).resolve(); require(path.is_relative_to(self.state.path.parent),'Private review directory required')
        with self.state._transaction() as s:
            pending,prev,audit=self._review_snapshot(s); write_csv(path,self._rows(s,pending,audit)); return audit

    def _decisions(self,path,s,pending,audit):
        from .review import read_csv, display, CHECKS, _metadata_text
        path=Path(path).resolve(); require(path.is_relative_to(self.state.path.parent),'Private review directory required')
        rows=read_csv(path); expected={r['case_id']:r for r in self._rows(s,pending,audit)}
        require(len(rows)==len(expected) and {r['case_id'] for r in rows}==set(expected),'Complete batch decisions required')
        result=[]
        for row in rows:
            e=expected[row['case_id']]; require(all(row[k].replace('\r\n','\n')==display(v).replace('\r\n','\n') for k,v in e.items()),'Stale or edited immutable review fields')
            require(row['reviewer_id']==self.owner_id and row['decision'] in {'approved','revise','rejected'},'Explicit owner decision required')
            d={k:row[k] for k in ('case_id','candidate_sha256','provenance_sha256','audit_sha256','decision','reviewer_id')}
            d['notes']=_metadata_text(row['notes']); d.update({k:row[k].strip().lower()=='yes' for k in CHECKS})
            if d['decision']=='approved': require(all(d[k] for k in CHECKS),'Complete human checks required')
            if any(row[k] for k in ('second_reviewer_id','second_decision','second_notes')):
                second=_metadata_text(row['second_reviewer_id']); dec=row['second_decision']; require(second.casefold()!=self.owner_id.casefold() and dec in {'approved','revise','rejected'},'Invalid independent review')
                d['secondary']={'reviewer_id':second,'decision':dec,'notes':_metadata_text(row['second_notes'])}
                if dec!=d['decision']: d['adjudication_notes']=_metadata_text(row['adjudication_notes'])
            result.append(d)
        return result

    def _subset(self,pending,previous,decisions):
        from .candidate_quality import audit_candidates
        ids={d['case_id'] for d in decisions if d['decision']=='approved'}; selected=[b for b in pending if b.case['id'] in ids]
        audit=audit_candidates([r.original for r in previous]+selected,builder=self.state.builder,artifacts=self.state.artifacts,private_dir=self.state.path.parent) if selected else None
        return selected,audit

    def preview_import(self,path):
        """Owner checks audit for the subset surviving mixed decisions; no mutation."""
        with self.state._transaction() as s:
            pending,previous,audit=self._review_snapshot(s); decisions=self._decisions(path,s,pending,audit)
            selected,subset=self._subset(pending,previous,decisions)
            return {'review_sha256':digest(decisions),'approval_audit_sha256':digest(subset) if subset else None,'approval_audit':subset,'decisions':dict(Counter(d['decision'] for d in decisions))}

    def import_review(self,path,*,confirm_owner,review_sha256,approval_audit_sha256,adjudications=None):
        from .approval import finalize_live_batch
        require(confirm_owner is True,'Owner confirmation required')
        with self.state._transaction() as s:
            pending,previous,audit=self._review_snapshot(s); decisions=self._decisions(path,s,pending,audit)
            selected,subset=self._subset(pending,previous,decisions)
            require(review_sha256==digest(decisions) and approval_audit_sha256==(digest(subset) if subset else None),'Stale review preview')
            if adjudications is not None: require(adjudications.get('reviewer_id')==self.owner_id,'Owner duplicate adjudication required')
            approved=[]
            if selected:
                subset_rows=[dict(d,audit_sha256=digest(subset)) for d in decisions if d['decision']=='approved']
                approved=finalize_live_batch(pending=selected,previous=previous,decisions=subset_rows,owner_id=self.owner_id,confirm_owner=True,builder=self.state.builder,artifacts=self.state.artifacts,private_dir=self.state.path.parent,adjudications=adjudications)
            c=self._control(s); batch=c['batch']; records={r.original.case['id']:r for r in approved}
            for d in decisions:
                op=s['operations'][d['case_id']]; op.setdefault('bulk_review_history',[]).append(deepcopy(d))
                if d['decision']=='approved':
                    r=records[d['case_id']]; op['bulk_approval']={'approved_case':r.approved_case,'approval':r.approval}; op['status']='bulk_approved'
                else:
                    # Revision is explicit regeneration with notes, not silent mutation of hash-bound evidence.
                    op['status']='candidate_rejected'; op['revision_requested']=d['decision']=='revise'
            approved_slots={r.original.provenance['slot_id'] for r in self._records(s)}
            c['replacement_slots']=sorted((set(c.get('replacement_slots',[]))|set(batch['slot_ids']))-approved_slots)
            c['events'].append({'action':'review','review_sha256':review_sha256,'approval_audit_sha256':approval_audit_sha256,'decisions':deepcopy(decisions)})
            c['batch']=None
        return self.status()

    def close_failed_batch(self,*,confirm_owner,notes):
        """Release only terminal failed operations, never unresolved DTOs or reviews."""
        from .run_state import UNRESOLVED
        require(confirm_owner is True and nonblank(notes),'Owner and reason required')
        with self.state._transaction() as s:
            self.state._check_ledger(s); c=self._control(s); batch=c['batch']; require(batch,'No active batch')
            require(not any(o['status'] in UNRESOLVED|{'pending_review','fatal'} for o in s['operations'].values()),'Resolve unfinished work before closing')
            c['replacement_slots']=sorted(set(c.get('replacement_slots',[]))|set(batch['slot_ids']))
            c['events'].append({'action':'close_failed_batch','notes':notes,'batch':deepcopy(batch)}); c['batch']=None
        return self.status()

    def promote_smoke(self,smoke_state,case_ids,decisions,*,confirm_owner,source_snapshot_sha256,adjudications=None,
                      allow_additive_registry_migration=False,migration_notes=''):
        """Explicit re-approval from a real smoke checkpoint, not a report or exported JSON.

        Provider/schema compatibility is required. An additive fixture overlay
        needs explicit provenance migration and fresh owner review.
        """
        from .approval import finalize_live_batch
        from .candidate_quality import audit_candidates
        from .run_state import UNRESOLVED
        require(confirm_owner is True and smoke_state.mode=='live' and smoke_state.path!=self.state.path,'Separate live smoke state required')
        require(Path(smoke_state.limiter.path).resolve()==Path(self.state.limiter.path).resolve(),'Smoke and bulk must share existing ledger')
        require(smoke_state.builder.config['provider']==self.state.builder.config['provider'],'Provider differs')
        require(1<=len(case_ids)<=5 and len(set(case_ids))==len(case_ids),'Promotion cap or duplicate IDs')
        with smoke_state._transaction() as ss:
            smoke_state._check_ledger(ss); require(digest(ss)==source_snapshot_sha256,'Stale smoke snapshot')
            source=[o for o in ss['operations'].values() if o['status']=='smoke_approved']; require(len(source)==10,'10/10 smoke approval required')
            require(not any(o['status']!='smoke_approved' for o in ss['operations'].values()),'Incomplete smoke state')
            lookup={o['operation_id']:o for o in source}; require(set(case_ids)<=set(lookup),'Unknown smoke case')
            selected=[]
            for cid in case_ids:
                o=lookup[cid]; b=smoke_state._candidate(o); a=o['smoke_approval']; review=a['approval']['review']
                require(b.case['split']=='development' and review['reviewer_id']==self.owner_id and review['decision']=='approved' and a['approval']['pending_sha256']==digest(b.case) and a['approval']['pending_provenance_sha256']==digest(b.provenance) and a['approval']['approved_sha256']==digest(a['approved_case']),'Smoke review integrity mismatch')
                selected.append(promotion_candidate(b,smoke_registry=smoke_state.builder.registry,
                    bulk_registry=self.state.builder.registry,owner_id=self.owner_id,
                    allow_additive_registry_migration=allow_additive_registry_migration,
                    migration_notes=migration_notes))
        with self.state._transaction() as s:
            self.state._check_ledger(s); c=self._control(s); require(c['batch'] is None and not any(o['status'] in UNRESOLVED|{'pending_review','fatal'} for o in s['operations'].values()),'Resolve active bulk work first')
            previous=self._records(s); used={r.original.provenance['slot_id'] for r in previous}|{o['recipe']['slot_id'] for o in s['operations'].values()}
            require(not used.intersection(b.provenance['slot_id'] for b in selected),'Smoke slot already used in bulk')
            if adjudications is not None: require(adjudications.get('reviewer_id')==self.owner_id,'Owner duplicate adjudication required')
            records=finalize_live_batch(pending=selected,previous=previous,decisions=decisions,owner_id=self.owner_id,confirm_owner=True,builder=self.state.builder,artifacts=self.state.artifacts,private_dir=self.state.path.parent,adjudications=adjudications)
            for r in records:
                c['promotions'][r.original.case['id']]={'case':r.original.case,'provenance':r.original.provenance,'approved_case':r.approved_case,'approval':r.approval,'smoke_snapshot_sha256':source_snapshot_sha256}
            migrated=digest(smoke_state.builder.registry)!=digest(self.state.builder.registry)
            c['events'].append({'action':'promote_smoke','case_ids':list(case_ids),'snapshot_sha256':source_snapshot_sha256,
                                'additive_registry_migration':migrated,
                                'migration_notes':migration_notes if migrated else None})
        return self.status()

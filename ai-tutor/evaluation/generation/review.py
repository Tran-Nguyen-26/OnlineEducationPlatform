"""M4.6: transactional, hash-bound local review rehearsal.

Existing M4.4.7 checkpoint is MOCK ONLY. An approval decision is recorded as
mock_reviewed, never as an approved canonical case. No remote calls or migration.
"""
from __future__ import annotations

import csv
from copy import deepcopy
import json
from pathlib import Path
from typing import Mapping

from .candidate_builder import BuiltCandidate, content_hash
from .candidate_quality import audit_candidates, adjudicate_pairs, require_review_ready
from .run_state import UNRESOLVED

VERSION = '0.1.0'
FIELDS = ('mode','snapshot_sha256','audit_sha256','case_id','candidate_sha256',
          'provenance_sha256','course_id','split','question_type','difficulty',
          'question_language','expected_behavior','question','reference_answer',
          'expected_key_points','reference_evidence','review_context','quality_status',
          'revision_requested','content_checked','evidence_checked','policy_checked','family_checked','labels_checked','decision','reviewer_id','notes','second_reviewer_id',
          'second_decision','second_notes','adjudication_notes')
CHECKS = ('content_checked','evidence_checked','policy_checked','family_checked','labels_checked')
DECISIONS = {'approved','revise','rejected'}
EDITABLE = {'question','reference_answer','expected_key_points','difficulty','case_family_id','tags',
            'annotator_solution','forbidden_answer_elements'}

class ReviewError(ValueError):
    pass


def require(ok, message):
    if not ok:
        raise ReviewError(message)


def _nonblank(value):
    return isinstance(value,str) and bool(value.strip())


def display(value):
    """Display-only escaping. Never reverse an escaped cell into canonical text."""
    if value is None:
        return ''
    text = value if isinstance(value,str) else json.dumps(value, ensure_ascii=False, sort_keys=True)
    # Excel ignores some leading whitespace/control characters before formula tokens.
    if text and (text[0] in '\t\r\n' or text.lstrip().startswith(('=','+','-','@','＝','＋','－','＠')) or any(ord(c)<32 for c in text[:1])):
        return "'" + text
    return text


def _metadata_text(value, *, optional=False):
    require(isinstance(value,str) and len(value)<=32767, 'Invalid decision metadata')
    require(not any(ord(c)<32 and c not in '\n\r\t' for c in value), 'Invalid control character')
    # Metadata is not unescaped from Excel. Reject formula-like cells, rather than execute/interpret.
    require(not value.lstrip().startswith(('=','+','-','@','＝','＋','－','＠')), 'Formula-like decision metadata')
    require(optional or bool(value.strip()), 'Required decision metadata missing')
    return value.strip()


def read_csv(path):
    with Path(path).open(encoding='utf-8-sig', newline='') as f:
        reader = csv.DictReader(f, strict=True)
        require(tuple(reader.fieldnames or ())==FIELDS, 'Unexpected CSV columns; preserve original headers')
        rows = list(reader)
    require(all(None not in r and all(isinstance(v,str) for v in r.values()) for r in rows), 'Malformed CSV rows')
    return rows


def write_csv(path, rows):
    with Path(path).open('x', encoding='utf-8-sig', newline='') as f:
        writer = csv.DictWriter(f, fieldnames=FIELDS, lineterminator='\r\n', quoting=csv.QUOTE_ALL)
        writer.writeheader()
        writer.writerows({k:display(row.get(k,'')) for k in FIELDS} for row in rows)


def _controls(s):
    return s.get('review_workflow', {'version':VERSION,'mode':'mock','batch_slots':[],'deferred':{},'events':[]})


def _pending(s):
    return [o for o in s['operations'].values() if o['status']=='pending_review']


def _inventory(state,s):
    # Retain reviewed mock examples in screening for the next batch, not as gold.
    return [state._candidate(o) for o in s['operations'].values() if o['status'] in {'pending_review','mock_reviewed'}]


def _batch_slots(s):
    return sorted({o['recipe']['slot_id'] for o in _pending(s)})


def _remaining(s,control):
    done={o['recipe']['slot_id'] for o in s['operations'].values() if o['status']=='mock_reviewed'}
    return set(control['batch_slots'])-done-set(control['deferred'])


class ReviewWorkflow:
    def __init__(self,state,*,artifacts:Mapping[str,Path], private_dir:Path):
        self.state=state
        self.artifacts=dict(artifacts)
        self.private_dir=Path(private_dir).resolve()
        cfg=state.builder.config
        require(cfg['privacy']['live_generation_enabled'] is False and cfg['privacy']['external_processing_approved'] is False,
                'This review adapter is mock only')
        require(cfg['authoring']['require_primary_reviewer_approval'] is True and cfg['authoring']['primary_reviewer_role']=='project_owner', 'Owner approval policy required')
        require(self.private_dir==state.path.parent, 'Review files must stay in checkpoint directory')

    def private_path(self,path):
        p=Path(path).resolve()
        require(p.is_relative_to(self.private_dir), 'Review file outside private checkpoint directory')
        return p

    def _audit(self,s,embedding_payload=None):
        self.state._check_ledger(s)
        require(s['identity']['mode']=='mock', 'Mock checkpoint required')
        inventory=_inventory(self.state,s)
        require(all(b.provenance.get('provider_mode')=='mock' for b in inventory), 'Mixed provider inventory')
        unresolved=sorted(o['operation_id'] for o in s['operations'].values() if o['status'] in UNRESOLVED|{'fatal'})
        return audit_candidates(inventory,builder=self.state.builder,artifacts=self.artifacts,
            private_dir=self.private_dir, unresolved=unresolved,snapshot_sha256=content_hash(s),embedding_payload=embedding_payload)

    def audit(self,embedding_payload=None):
        with self.state._transaction() as s:
            return self._audit(s,embedding_payload)

    def _rows(self,s,report):
        by_id={r['case_id']:r for r in report['candidates']}
        rows=[]
        for o in _pending(s):
            b=self.state._candidate(o); c=b.case; p=b.provenance
            rows.append({'mode':'mock','snapshot_sha256':report['snapshot_sha256'],'audit_sha256':content_hash(report),
                'case_id':c['id'],'candidate_sha256':content_hash(c),'provenance_sha256':content_hash(p),
                **{k:c.get(k) for k in ('course_id','split','question_type','difficulty','question_language','expected_behavior','question','reference_answer','expected_key_points','reference_evidence')},
                'review_context':{'scope':{k:v for k,v in (self.state.builder.registry['fixtures'][c['fixture_id']] if c.get('fixture_id') else self.state.builder.registry['default_scopes'][c['course_id']]).items() if k in {'current_course_id','permitted_course_ids','readable_document_ids','forbidden_source_ids','expected_access_decision','injection_type','permitted_part_should_answer','injected_document_ids'}}, **{k:c[k] for k in ('tags','case_family_id','answerability','answerability_notes','checked_document_ids','partial_evidence','annotator_solution','forbidden_answer_elements','fixture_id','scenario') if k in c}},
                'quality_status':by_id[c['id']]['quality_status'], 'revision_requested':str(bool(o.get('revision_requested'))).lower()})
        return rows

    def export(self,path,*,embedding_payload=None):
        path=self.private_path(path)
        with self.state._transaction() as s:
            report=self._audit(s,embedding_payload)
            require(not report['unresolved_operations'], 'Resolve unfinished operation before review')
            rows=self._rows(s,report)
            remaining=_remaining(s,_controls(s))
            require(not remaining or set(_batch_slots(s))<=remaining,'New slots entered unresolved review batch')
            require(rows, 'No pending candidates')
            write_csv(path,rows)
        return {'status':'mock_review_exported','rows':len(rows),'audit_sha256':content_hash(report),'quality_status':report['status']}

    def import_decisions(self,path,*,owner_id,confirm_owner=False,adjudications=None,embedding_payload=None):
        owner_id=_metadata_text(owner_id)
        require(confirm_owner is True,'Explicit project-owner confirmation required')
        rows=read_csv(self.private_path(path))
        with self.state._transaction() as s:
            report=self._audit(s,embedding_payload)
            require(not report['unresolved_operations'], 'Resolve unfinished operation before review')
            expected={r['case_id']:r for r in self._rows(s,report)}
            require(expected and len(rows)==len(expected),'CSV must contain the full pending inventory')
            seen=set(); actions=[]
            for r in rows:
                cid=r['case_id']; require(cid in expected and cid not in seen,'Unknown or duplicate CSV case')
                seen.add(cid); e=expected[cid]
                for k in ('mode','snapshot_sha256','audit_sha256','candidate_sha256','provenance_sha256'):
                    require(r[k]==e[k],'Stale or modified review binding; export again')
                # Detect display edits; canonical fields never come from CSV.
                for k in ('course_id','split','question_type','difficulty','question_language','expected_behavior','question','reference_answer','expected_key_points','reference_evidence','review_context','quality_status','revision_requested'):
                    require(r[k].replace('\r\n','\n')==display(e[k]).replace('\r\n','\n'),'Read-only CSV content changed; use revision command')
                decision=r['decision'].strip()
                if not decision:
                    require(not any(r[k].strip() for k in ('reviewer_id','notes','second_reviewer_id','second_decision','second_notes','adjudication_notes',*CHECKS)), 'Decision missing')
                    continue
                require(decision in DECISIONS,'Invalid review decision')
                if decision=='approved':
                    require(all(r[k].strip().lower()=='yes' for k in CHECKS),'All content/evidence/policy/family/label checks must be confirmed')
                reviewer=_metadata_text(r['reviewer_id']); require(reviewer==owner_id,'Primary reviewer must be confirmed owner')
                notes=_metadata_text(r['notes'])  # stronger than minimum: explicit rationale even for approval
                secondary=None
                if any(r[k].strip() for k in ('second_reviewer_id','second_decision','second_notes')):
                    second=_metadata_text(r['second_reviewer_id']); second_decision=r['second_decision'].strip()
                    require(second.casefold()!=owner_id.casefold() and second_decision in DECISIONS,'Independent review requires different reviewer and valid decision')
                    secondary={'reviewer_id':second,'decision':second_decision,'notes':_metadata_text(r['second_notes'])}
                adjudication=_metadata_text(r['adjudication_notes'],optional=True)
                if secondary and secondary['decision']!=decision:
                    require(adjudication,'Review disagreement needs owner adjudication')
                actions.append((cid,decision,notes,secondary,adjudication))
            require(actions,'No decisions supplied')
            approve=any(a[1]=='approved' for a in actions)
            require(not approve or all(a[1]=='approved' for a in actions),'Resolve revisions/rejections first, then re-export for approval')
            if approve:
                if adjudications is not None:
                    report=adjudicate_pairs(report,adjudications)
                require_review_ready(report,allow_mock_inspection=True)
                require(all(not s['operations'][a[0]].get('revision_requested') for a in actions),'Apply requested revision before approval')
            control=deepcopy(_controls(s))
            require(control['version']==VERSION and control['mode']=='mock','Unsupported review state')
            pending_slots=set(_batch_slots(s)); remaining=_remaining(s,control)
            require(not remaining or pending_slots<=remaining,'New slots entered unresolved review batch')
            if not remaining:
                control['batch_slots']=sorted(pending_slots); control['deferred']={}
            for cid,decision,notes,secondary,adjudication in actions:
                op=s['operations'][cid]; b=self.state._candidate(op)
                event={'decision':decision,'mode':'mock','reviewer_id':owner_id,'notes':notes,'secondary':secondary,
                    'adjudication_notes':adjudication,'candidate_sha256':content_hash(b.case),'provenance_sha256':content_hash(b.provenance),
                    'audit_sha256':content_hash(report),'checks_confirmed':decision=='approved','at':self.state.clock()}
                if approve and adjudications is not None:
                    event['duplicate_adjudication']=deepcopy(adjudications)
                op.setdefault('review_events',[]).append(event)
                if decision=='approved':
                    op['status']='mock_reviewed' # canonical review_status remains pending, ALWAYS zero real approvals
                elif decision=='rejected':
                    op['status']='candidate_rejected'; op.pop('revision_requested',None)
                else:
                    op['revision_requested']=True
            control['events'].append({'action':'import','case_ids':[a[0] for a in actions],'at':self.state.clock()})
            s['review_workflow']=control
        return self.summary()

    def revise(self,case_id,patch,*,owner_id,confirm_owner=False,notes):
        owner_id=_metadata_text(owner_id); notes=_metadata_text(notes)
        require(confirm_owner is True,'Explicit project-owner confirmation required')
        require(isinstance(patch,dict) and isinstance(patch.get('changes'),dict) and patch['changes'] and set(patch['changes'])<=EDITABLE,'Invalid or unsupported revision fields')
        with self.state._transaction() as s:
            self.state._check_ledger(s)
            require(not any(o['status'] in UNRESOLVED|{'fatal'} for o in s['operations'].values()),'Resolve unfinished operation before revising')
            op=s['operations'].get(case_id)
            require(op and op['status']=='pending_review' and op.get('revision_requested') is True,'Revision not requested')
            b=self.state._candidate(op)
            require(patch.get('candidate_sha256')==content_hash(b.case) and patch.get('provenance_sha256')==content_hash(b.provenance),'Stale revision patch')
            # Absence, ambiguity and security content are bound to DTO/fixture attestations.
            # Regenerate rather than silently invalidate those assertions.
            require(b.case['answerability']=='full' and b.case['question_type'] not in {'adversarial','cross_course_isolation'},'Regenerate this behavior-specific candidate instead of editing')
            c=deepcopy(b.case); c.update(deepcopy(patch['changes']))
            require(c!=b.case,'Revision made no change')
            require('[MOCK ONLY]' in c['question'],'Mock marker must be preserved')
            self.state.builder._validate_case(c)
            p=deepcopy(b.provenance)
            p.setdefault('human_revisions',[]).append({'previous_case_sha256':content_hash(b.case),'previous_provenance_sha256':content_hash(b.provenance),'reviewer_id':owner_id,'notes':notes,'changed_fields':sorted(patch['changes'])})
            p['candidate_sha256']=content_hash(c)
            op['candidate']=c; op['provenance']=p; op['revision_requested']=False
            op.setdefault('review_events',[]).append({'decision':'revision_applied','reviewer_id':owner_id,'notes':notes,'previous_candidate_sha256':content_hash(b.case),'candidate_sha256':content_hash(c),'at':self.state.clock()})
            # Structural/original-source errors on the revised case must roll back.
            # Exact/near duplicates can remain for further human adjudication/rejection.
            report=self._audit(s)
            require(report['validation']['errors']==0 and report['validation']['warnings']==0 and not any(i['code']=='CANDIDATE_INTEGRITY' for i in report['issues']),'Revision failed source or integrity validation')
        return self.summary()

    def defer(self,slot_id,*,owner_id,confirm_owner=False,notes):
        owner_id=_metadata_text(owner_id); notes=_metadata_text(notes)
        require(confirm_owner is True,'Explicit project-owner confirmation required')
        with self.state._transaction() as s:
            self.state._check_ledger(s)
            control=deepcopy(_controls(s))
            require(slot_id in _remaining(s,control),'Slot not awaiting replacement')
            require(not any(o['recipe']['slot_id']==slot_id and o['status'] in UNRESOLVED|{'pending_review','fatal'} for o in s['operations'].values()),'Resolve current candidate before deferral')
            control['deferred'][slot_id]={'owner_id':owner_id,'notes':notes,'at':self.state.clock()}
            control['events'].append({'action':'defer','slot_id':slot_id,**control['deferred'][slot_id]})
            s['review_workflow']=control
        return self.summary()

    def generation_guard(self,*,slot_id,count):
        """Use before generation in the review-aware CLI (single operator only)."""
        with self.state._transaction() as s:
            self.state._check_ledger(s)
            pending=_pending(s); control=_controls(s); remaining=_remaining(s,control)
            require(not any(o.get('revision_requested') for o in pending),'Resolve requested revisions before generation')
            if remaining:
                require(slot_id in remaining and count==1,'Review batch unresolved: explicitly replace a rejected slot')
                require(not any(o['recipe']['slot_id']==slot_id for o in pending),'Slot already awaiting review')
            else:
                require(not pending,'Complete pending review before starting next batch')

    def generation_view(self, *, explicit_slot=None):
        """Read-through adapter for the old mock generator; preserve its fingerprint.

        A single local operator uses the new review CLI for subsequent batches.
        Exclude deliberately deferred slots from automatic selection (explicit
        owner retry remains possible); include mock-reviewed coverage history.
        """
        from .run_state import _restore
        workflow=self
        class View:
            def __getattr__(self, name):
                return getattr(workflow.state,name)
            def unavailable_slots(self, *, split):
                blocked=set(workflow.state.unavailable_slots(split=split))
                if explicit_slot is None:
                    with workflow.state._transaction() as s:
                        deferred={e['slot_id'] for e in _controls(s)['events'] if e['action']=='defer'}
                    blocked.update(deferred)
                return tuple(sorted(blocked))
            def selection_history(self, *, split):
                result=workflow.state.selection_history(split=split)
                with workflow.state._transaction() as s:
                    result.extend(_restore(workflow.state.builder,o['recipe']).summary()
                        for o in s['operations'].values() if o['status']=='mock_reviewed' and s['runs'][o['run_id']]['split']==split)
                return result
        return View()

    def summary(self):
        with self.state._transaction() as s:
            c=_controls(s); reviewed=[o for o in s['operations'].values() if o['status']=='mock_reviewed']
            second=sum(bool(o.get('review_events') and o['review_events'][-1].get('secondary')) for o in reviewed)
            return {'mode':'mock','pending_review':len(_pending(s)),'mock_reviewed':len(reviewed),'approved_slots':0,
                'independent_mock_reviews':second,'independent_review_target_fraction':self.state.builder.config['authoring'].get('independent_review_fraction_target',.15),
                'replacement_or_review_slots':sorted(_remaining(s,c)),'deferred_slots':sorted(c['deferred']), 'live_api_calls':0}

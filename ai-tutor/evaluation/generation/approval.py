"""Pure live-case approval contract for the future authorized live orchestrator.

No network, no checkpoint mutation, no release writer. Caller must supply the
complete trusted live inventory under its own transaction and persist the returned
records atomically. Never route M4.4.7 mock checkpoints through this contract.
"""
from __future__ import annotations

from copy import deepcopy
from dataclasses import dataclass
import json
from pathlib import Path
from tempfile import TemporaryDirectory

from evaluation.scripts.validate_dataset import validate_dataset
from .candidate_builder import BuiltCandidate, content_hash
from .candidate_quality import audit_candidates, adjudicate_pairs, require_review_ready
from .review import CHECKS, require, _metadata_text
from .run_state import file_hash


@dataclass(frozen=True)
class ApprovedRecord:
    # Preserve original pending bytes and hashes for later duplicate screening.
    original: BuiltCandidate
    approved_case: dict
    approval: dict


def _decision(candidate, row, owner_id, audit_hash):
    c,p=candidate.case,candidate.provenance
    require(isinstance(row,dict) and row.get('case_id')==c['id'] and row.get('candidate_sha256')==content_hash(c)
            and row.get('provenance_sha256')==content_hash(p) and row.get('audit_sha256')==audit_hash,
            'Stale or mismatched live review')
    require(row.get('decision')=='approved' and row.get('reviewer_id')==owner_id,'Owner approval required')
    require(all(row.get(k) is True for k in CHECKS),'All review checks required')
    notes=_metadata_text(row.get('notes'))
    second=row.get('secondary')
    if second is not None:
        require(isinstance(second,dict),'Invalid independent review')
        reviewer=_metadata_text(second.get('reviewer_id'))
        require(reviewer.casefold()!=owner_id.casefold() and second.get('decision') in {'approved','revise','rejected'},'Invalid independent review')
        _metadata_text(second.get('notes'))
        if second['decision']!='approved': _metadata_text(row.get('adjudication_notes'))
    approved=deepcopy(c); approved.update(review_status='approved',reviewer_id=owner_id,review_notes=notes)
    event={'review':deepcopy(row),'pending_sha256':content_hash(c),'pending_provenance_sha256':content_hash(p),'approved_sha256':content_hash(approved)}
    return ApprovedRecord(deepcopy(candidate),approved,event)


def _live(candidate):
    c,p=candidate.case,candidate.provenance
    require(p.get('provider_mode')=='live' and '[MOCK ONLY]' not in json.dumps(c,ensure_ascii=False)
            and not str(p.get('provider_request_id','')).startswith('mock-')
            and not str(p.get('provider_completion_id','')).startswith('mock-'), 'Mock candidate cannot enter real approval')


def finalize_live_batch(*, pending, previous=(), decisions, owner_id, confirm_owner=False,
                        builder, artifacts, private_dir, adjudications=None, embedding_payload=None):
    """Validate full live inventory and return new approved records, not a release.

    The real orchestrator must verify provenance, authenticate/authorize the local
    owner identity, check there are no unresolved operations, and enforce atomic
    persistence. No caller may fabricate provider_mode='live'. This function
    cannot attest external API execution or the truth of human checks itself.
    """
    owner_id=_metadata_text(owner_id); require(confirm_owner is True,'Owner confirmation required')
    cfg=builder.config
    require(cfg['privacy'].get('external_processing_approved') is True,'External processing approval required for live provenance')
    require(cfg['authoring'].get('require_primary_reviewer_approval') is True and cfg['authoring'].get('primary_reviewer_role')=='project_owner','Owner policy required')
    pending=list(pending); previous=list(previous)
    require(pending and len(pending)<=cfg['generation']['review_batch_size'],'Invalid live review batch size')
    for b in pending: _live(b)
    for old in previous:
        _live(old.original)
        row=old.approval['review']; reconstructed=_decision(old.original,row,row['reviewer_id'],row['audit_sha256'])
        extra=old.approval.get('duplicate_adjudication')
        if extra is not None:
            require(isinstance(extra,dict) and extra.get('audit_sha256')==row['audit_sha256'],'Prior adjudication hash mismatch')
            reconstructed.approval['duplicate_adjudication']=deepcopy(extra)
        require(reconstructed==old,'Previously approved record integrity mismatch')
    inventory=[r.original for r in previous]+pending
    report=audit_candidates(inventory,builder=builder,artifacts=artifacts,private_dir=private_dir,embedding_payload=embedding_payload)
    raw_hash=content_hash(report)
    if adjudications is not None: report=adjudicate_pairs(report,adjudications)
    require_review_ready(report)
    require(isinstance(decisions,list) and len(decisions)==len(pending),'Complete batch decisions required')
    by_id={r.get('case_id'):r for r in decisions if isinstance(r,dict)}
    require(len(by_id)==len(pending) and set(by_id)=={b.case['id'] for b in pending},'Unknown or duplicate review rows')
    new=[_decision(b,by_id[b.case['id']],owner_id,raw_hash) for b in pending]
    if adjudications is not None:
        # Retain the exact adjudication beside the immutable original and review.
        for record in new: record.approval['duplicate_adjudication']=deepcopy(adjudications)
    files={k:Path(artifacts[k]) for k in ('pilot','schema','manifest','registry')}
    before={k:file_hash(v) for k,v in files.items()}
    require(before==report['release_hashes'],'Release changed after audit')
    with TemporaryDirectory(prefix='approval-',dir=private_dir) as tmp:
        path=Path(tmp)/'approved.jsonl'
        with path.open('x',encoding='utf-8',newline='\n') as f:
            for record in previous+new: f.write(json.dumps(record.approved_case,ensure_ascii=False,allow_nan=False)+'\n')
        result=validate_dataset([files['pilot'],path],files['schema'],files['manifest'],mode='golden',fixtures_path=files['registry'])
        require(result.errors==0 and not result.issues and result.cases==result.valid_cases,'Golden approval validation failed')
    require(before=={k:file_hash(v) for k,v in files.items()},'Release changed during approval')
    return new

"""M4.5 quality gate. Read-only screening, no approval or quota mutation."""
from __future__ import annotations

from collections import Counter, defaultdict
from dataclasses import dataclass
from pathlib import Path
from tempfile import TemporaryDirectory
from typing import Sequence

from evaluation.scripts.validate_dataset import parse_json, validate_dataset
from .candidate_builder import BuiltCandidate, content_hash
from .deduplication import EmbeddingIndex, scan_pairs, VERSION as DEDUP_VERSION
from .run_state import file_hash

VERSION = '0.1.0'


class QualityError(ValueError):
    """Safe diagnostic without private excerpts."""


def require(ok, message):
    if not ok: raise QualityError(message)


def load_pilot(path: Path, config: dict) -> list[dict]:
    require(file_hash(path)==config['inputs']['pilot_sha256'], 'Frozen pilot checksum mismatch')
    rows=[parse_json(line) for line in path.read_text(encoding='utf-8-sig').splitlines() if line.strip()]
    require(len(rows)==config['inputs']['pilot_count'] and all(isinstance(c,dict) and c.get('split')=='pilot' and c.get('review_status')=='approved' for c in rows), 'Invalid frozen pilot inventory')
    return rows


def snapshot_candidates(state):
    """Read one atomic checkpoint snapshot via the existing M4.4.6 transaction.

    Intentionally does not modify RunState or its fingerprint. M4.6 must recheck
    the inventory under its approval transaction, not trust a stale report.
    """
    with state._transaction() as s:
        state._check_ledger(s, permit_unknown=True)
        candidates=[state._candidate(o) for o in s['operations'].values() if o['status']=='pending_review']
        unresolved=[o['operation_id'] for o in s['operations'].values() if o['status'] in {'ready','paused','in_flight','dto_ready','awaiting_absence_review','fatal'}]
        return candidates, sorted(unresolved), content_hash(s)


def _identity(candidate, builder):
    c,p=candidate.case,candidate.provenance
    require(isinstance(c,dict) and isinstance(p,dict),'Invalid candidate envelope')
    require(p.get('candidate_sha256')==content_hash(c),'Candidate checksum mismatch')
    require(c.get('review_status')=='pending' and c.get('reviewer_id') is None and c.get('review_notes') is None,'Expected unapproved candidate')
    require(p.get('provider_mode') in {'mock','live'},'Unknown provider mode')
    require(p['provider_mode']=='mock' or '[MOCK ONLY]' not in c.get('question',''),'Mock marker in non-mock candidate')
    require(p.get('schema_sha256')==builder.schema_sha256 and p.get('registry_sha256')==content_hash(builder.registry),'Candidate input fingerprint mismatch')
    sid=p.get('slot_id'); slot=builder.slots.get(sid)
    require(slot is not None,'Unknown candidate slot')
    ordinal=p.get('candidate_attempt')
    require(type(ordinal) is int and 1<=ordinal<=builder.config['generation']['max_candidate_attempts_per_slot'],'Invalid candidate attempt')
    require(c.get('id')==f'{sid}-C{ordinal:02d}', 'Case/operation ID mismatch')
    require(all(c.get(k)==slot[k] for k in ('course_id','split','question_type')),'Candidate slot metadata mismatch')
    require(c.get('schema_version')==builder.config['inputs']['schema_version'] and c.get('corpus_version')==builder.config['inputs']['corpus_version'],'Candidate version mismatch')
    require(c.get('generation_method')=='llm_assisted' and c.get('fixture_id')==p.get('fixture_id'),'Candidate provenance mismatch')
    require(p.get('model')==builder.config['provider']['model'],'Candidate model mismatch')
    # Reconcile every canonical evidence record against the immutable pool.
    evidence=c.get('reference_evidence'); mappings=p.get('pool_mapping')
    require(isinstance(evidence,list) and isinstance(mappings,list) and len(evidence)==len(mappings),'Evidence mapping mismatch')
    by_id={e['evidence_id']:e for e in evidence}; seen=set(); pool_seen=set()
    for m in mappings:
        eid,pid=m['evidence_id'],m['pool_id']; row=builder.pool.get(pid); e=by_id.get(eid)
        require(eid not in seen and pid not in pool_seen and row is not None and e is not None,'Unknown or duplicate mapped evidence')
        seen.add(eid); pool_seen.add(pid)
        require(all(e[k]==row[k] for k in ('document_id','source_format','locator','excerpt')),'Canonical evidence differs from pool')
        require(all(m.get(k)==row[k] for k in ('source_sha256','excerpt_sha256')),'Evidence provenance checksum mismatch')
    if c.get('answerability') in {'partial','none'}:
        require(isinstance(p.get('absence_reviewer_id'),str) and bool(p['absence_reviewer_id'].strip()) and p.get('absence_review_dto_sha256')==p.get('dto_sha256') and bool(p.get('dto_sha256')),'Missing or stale absence attestation')
    return sid


def audit_candidates(candidates: Sequence[BuiltCandidate], *, builder, artifacts: dict[str,Path], private_dir: Path,
                     unresolved=(), snapshot_sha256=None, embedding_payload=None) -> dict:
    """Gate every active candidate together with the frozen pilot.

    Run the existing original-source validator in draft mode on the combined
    inventory; warnings block readiness. Similarity is screening, not entailment.
    Reports contain only IDs, hashes, issue codes and scores (never source text).
    """
    config=builder.config; v=config['validation']
    for flag in ('require_zero_errors','require_warning_resolution','check_against_frozen_pilot','check_all_splits','near_duplicate_review_required','family_split_isolation'):
        require(v.get(flag) is True,'Required validation policy disabled')
    require(v.get('mode')=='draft' and v.get('final_mode')=='golden' and v.get('exact_normalization')=='NFC_casefold_whitespace','Unsupported validation policy')
    files={k:Path(artifacts[k]) for k in ('pilot','schema','manifest','registry')}
    before={k:file_hash(p) for k,p in files.items()}
    require(before['schema']==builder.schema_sha256,'Frozen schema checksum mismatch')
    require(content_hash(parse_json(files['registry'].read_text(encoding='utf-8-sig')))==content_hash(builder.registry),'Loaded registry differs from release')
    pilot=load_pilot(files['pilot'],config)
    rows=[]; issues=[]; slots=defaultdict(list); ids=set(); eligible=[]
    def issue(code, severity='error', case_id=None, **kw):
        issues.append({'code':code,'severity':severity,'case_id':case_id,**kw})
    for index,b in enumerate(candidates,1):
        c=b.case; cid=c.get('id') if isinstance(c,dict) and isinstance(c.get('id'),str) else None
        rows.append({'case_id':cid,'candidate_sha256':content_hash(c),'provider_mode':b.provenance.get('provider_mode'),'slot_id':b.provenance.get('slot_id'),'provenance_sha256':content_hash(b.provenance)})
        if cid in ids: issue('DUPLICATE_CANDIDATE_ID',case_id=cid)
        ids.add(cid)
        try:
            sid=_identity(b,builder); slots[sid].append(cid); eligible.append(c)
        except (QualityError,KeyError,TypeError,ValueError,AttributeError):
            issue('CANDIDATE_INTEGRITY',case_id=cid)
    for sid,cids in slots.items():
        if len(cids)>1:
            for cid in cids: issue('MULTIPLE_ACTIVE_SLOT_CANDIDATES',case_id=cid,slot_id=sid)
    # Use the established validator, including fixture expansion, full-source
    # checksums, locators, excerpts, scope, alternative evidence and split families.
    # Temporary JSONL is private and is cleaned up even if validation fails.
    private_dir=Path(private_dir).resolve(); require(private_dir.is_dir(),'Private audit directory missing')
    with TemporaryDirectory(prefix='quality-',dir=private_dir) as tmp:
        path=Path(tmp)/'candidates.jsonl'
        import json
        with path.open('x',encoding='utf-8',newline='\n') as f:
            for b in candidates: f.write(json.dumps(b.case,ensure_ascii=False,allow_nan=False)+'\n')
        paths=[files['pilot']]+([path] if candidates else [])
        report=validate_dataset(paths,files['schema'],files['manifest'],mode='draft',fixtures_path=files['registry'])
        for i in report.issues:
            issue(i.code, i.severity, i.case_id, source_kind='candidate' if i.source==str(path) else 'release_or_pilot',line=i.line,field=i.field)
        validation={'cases':report.cases,'valid_cases':report.valid_cases,'evidence_checked':report.checked_evidence,'errors':report.errors,'warnings':len(report.issues)-report.errors}
    # Do not score malformed or integrity-failed inventory: fail closed.
    matches=[]; metrics={'semantic_status':'not_measured','comparisons':0}
    inventory=pilot+eligible
    if not issues and len(inventory)==len(pilot)+len(candidates):
        require(len({c['id'] for c in inventory})==len(inventory),'Duplicate inventory ID')
        embeddings=EmbeddingIndex(embedding_payload,inventory) if embedding_payload is not None else None
        matches,metrics=scan_pairs(inventory,{c['id'] for c in eligible},embeddings=embeddings,semantic_threshold=v.get('semantic_similarity_threshold'))
        for pair in matches:
            if pair.severity=='error':
                for cid in (pair.left_id,pair.right_id):
                    if cid in ids:
                        for code in pair.reasons:
                            if code in {'EXACT_QUESTION','FAMILY_LEAKAGE'}: issue(code,case_id=cid)
    require(before=={k:file_hash(p) for k,p in files.items()},'Release inputs changed during audit')
    blocked=any(i['severity'] in {'error','warning'} for i in issues)
    flagged={cid for m in matches if m.severity=='review' for cid in (m.left_id,m.right_id)}
    for row in rows:
        row['quality_status']='blocked' if blocked else 'needs_duplicate_review' if row['case_id'] in flagged else 'ready_for_human_review'
        row['gold_eligible']=False  # No approval at M4.5, even for valid live candidates.
        row['mock_only']=row['provider_mode']=='mock'
    status='blocked' if blocked else 'incomplete' if unresolved else 'empty' if not rows else 'needs_duplicate_review' if flagged & ids else 'ready_for_human_review'
    return {'version':VERSION,'dedup_version':DEDUP_VERSION,'status':status,'snapshot_sha256':snapshot_sha256,
            'release_hashes':before,'inventory_sha256':content_hash({'pilot':before['pilot'],'candidates':sorted((r['case_id'] or '',r['candidate_sha256']) for r in rows)}),
            'validation':validation,'issues':issues,'pairs':[m.to_dict() for m in matches], 'similarity':metrics,
            'candidates':rows,'unresolved_operations':list(unresolved),'counts':dict(Counter(r['quality_status'] for r in rows)),
            'human_review_required':True,'semantic_entailment_verified':False,'approved_slots':0,'live_api_calls':0,
            'contains_mock_candidates':any(r['mock_only'] for r in rows)}


def require_review_ready(report: dict, *, allow_mock_inspection=False):
    """Batch gate for M4.6. Recompute audit before export/import/approval.

    Near-duplicate flags require documented adjudication before normal review
    readiness; M4.6 owns adjudication/approval. No mock data may become gold.
    """
    require(report['status']=='ready_for_human_review','Quality gate not ready; resolve issues or duplicate flags')
    require(allow_mock_inspection or not report['contains_mock_candidates'],'Mock candidates are never real review input')


def adjudicate_pairs(report: dict, decisions: dict) -> dict:
    """Validate human duplicate decisions against one exact, freshly recomputed audit.

    A related pair in different splits is leakage; a related same-split pair
    must be assigned the same family and re-audited. No automatic case edits.
    This is duplicate screening only, not final case approval.
    """
    from copy import deepcopy
    require(report['status']=='needs_duplicate_review', 'Only duplicate-review reports can be adjudicated')
    require(isinstance(decisions,dict) and decisions.get('audit_sha256')==content_hash(report), 'Stale duplicate review')
    reviewer=decisions.get('reviewer_id')
    require(isinstance(reviewer,str) and bool(reviewer.strip()), 'Missing duplicate reviewer')
    rows=decisions.get('pairs'); require(isinstance(rows,list),'Missing pair decisions')
    expected={(p['left_id'],p['right_id']):p for p in report['pairs'] if p['severity']=='review'}
    seen=set(); related=[]
    for row in rows:
        require(isinstance(row,dict),'Invalid pair decision')
        key=(row.get('left_id'),row.get('right_id'))
        require(key in expected and key not in seen,'Unknown or repeated pair decision')
        seen.add(key); pair=expected[key]
        choice=row.get('decision'); notes=row.get('notes')
        require(choice in {'distinct','related'} and isinstance(notes,str) and bool(notes.strip()),'Pair decision requires rationale')
        declared='DECLARED_FAMILY_REVIEW' in pair['reasons']
        if choice=='distinct' and declared:
            related.append({'code':'DECLARED_FAMILY_CONFLICT','left_id':key[0],'right_id':key[1]})
        elif choice=='related' and not declared:
            related.append({'code':'CONFIRMED_CROSS_SPLIT_LEAKAGE' if pair['left_split']!=pair['right_split'] else 'FAMILY_REVISION_REQUIRED','left_id':key[0],'right_id':key[1]})
    require(seen==set(expected),'Incomplete pair decisions')
    result=deepcopy(report)
    result['duplicate_adjudication']={'audit_sha256':content_hash(report),'decisions_sha256':content_hash(decisions),'reviewer_id':reviewer,'issues':related}
    result['status']='blocked' if related else 'ready_for_human_review'
    for row in result['candidates']:
        row['quality_status']=result['status']
    result['counts']=dict(Counter(r['quality_status'] for r in result['candidates']))
    return result

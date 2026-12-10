"""Apply one audited assistant revision to a pending live smoke candidate.

The live request and original DTO remain in the checkpoint. A changed candidate
hash forces a fresh export and project-owner review before approval.
"""
from __future__ import annotations

import argparse
from copy import deepcopy
import json
from pathlib import Path
import sys

ROOT = Path(__file__).resolve().parents[2]
if str(ROOT) not in sys.path:
    sys.path.insert(0, str(ROOT))

from evaluation.generation.candidate_builder import content_hash
from evaluation.generation.run_state import UNRESOLVED
from evaluation.scripts import smoke_generation as cli

EDITABLE = {'question', 'reference_answer', 'expected_key_points', 'forbidden_answer_elements'}


def main() -> int:
    parser = argparse.ArgumentParser(description=__doc__)
    parser.add_argument('--config', type=Path, required=True)
    parser.add_argument('--file', type=Path, required=True)
    args = parser.parse_args()
    inputs = cli.load(args.config)
    proposal = cli.read(cli.private(inputs.state_dir, args.file))
    changes = proposal.get('changes')
    if (proposal.get('version') != '0.1.0' or proposal.get('actor') != 'assistant'
            or not isinstance(changes, dict) or not changes or not set(changes) <= EDITABLE
            or not isinstance(proposal.get('reason'), str) or not proposal['reason'].strip()):
        raise ValueError('Invalid assistant revision proposal')

    smoke, _ = cli.session(inputs)
    state = smoke.state
    with state._transaction() as snapshot:
        state._check_ledger(snapshot)
        if any(op['status'] in UNRESOLVED | {'fatal'} for op in snapshot['operations'].values()):
            raise ValueError('Resolve active operation before revision')
        pending, previous = smoke._inventory(snapshot)
        before_audit = smoke._audit(pending, previous)
        cid = proposal['case_id']
        op = snapshot['operations'].get(cid)
        if op is None or op['status'] != 'pending_review':
            raise ValueError('Candidate is not pending review')
        original = state._candidate(op)
        old, provenance = original.case, original.provenance
        if old['answerability'] != 'full' or old['question_type'] in {'adversarial', 'cross_course_isolation'}:
            raise ValueError('Behavior-specific candidate must be regenerated')
        if (proposal.get('candidate_sha256') != content_hash(old)
                or proposal.get('provenance_sha256') != content_hash(provenance)):
            raise ValueError('Stale revision binding')
        updated = deepcopy(old)
        updated.update(deepcopy(changes))
        if updated == old:
            raise ValueError('Revision made no change')
        state.builder._validate_case(updated)
        new_provenance = deepcopy(provenance)
        new_provenance.setdefault('assistant_revisions', []).append({
            'previous_case_sha256': content_hash(old),
            'previous_provenance_sha256': content_hash(provenance),
            'proposal_sha256': content_hash(proposal),
            'actor': 'assistant',
            'reason': proposal['reason'],
            'changed_fields': sorted(changes),
        })
        new_provenance['candidate_sha256'] = content_hash(updated)
        op['candidate'], op['provenance'] = updated, new_provenance
        op.setdefault('review_events', []).append({
            'decision': 'assistant_candidate_revision',
            'previous_candidate_sha256': content_hash(old),
            'candidate_sha256': content_hash(updated),
            'owner_approval_recorded': False,
            'at': state.clock(),
        })
        pending, previous = smoke._inventory(snapshot)
        after_audit = smoke._audit(pending, previous)
        if (after_audit['status'] not in {'ready_for_human_review', 'needs_duplicate_review'}
                or after_audit['validation']['errors'] or after_audit['validation']['warnings']
                or after_audit['issues'] or after_audit['pairs'] != before_audit['pairs']):
            raise ValueError('Revision failed source, integrity, or duplicate screening')

    print(json.dumps({'status': 'revised_pending_owner_review', 'case_id': cid,
                      'previous_sha256': content_hash(old), 'candidate_sha256': content_hash(updated),
                      'audit_status': after_audit['status'], 'live_api_calls': 0}, ensure_ascii=False, indent=2))
    return 0


if __name__ == '__main__':
    raise SystemExit(main())

"""Apply audited question-only revisions to pending live smoke candidates.

The existing smoke CLI and checkpoint inputs remain frozen. This adapter keeps
the original DTO and request provenance, records each local revision, and
requires a fresh review export before owner approval.
"""
from __future__ import annotations

import argparse
from copy import deepcopy
import json
from pathlib import Path
import sys

PROJECT_ROOT = Path(__file__).resolve().parents[2]
if str(PROJECT_ROOT) not in sys.path:
    sys.path.insert(0, str(PROJECT_ROOT))

from evaluation.generation.candidate_builder import content_hash
from evaluation.generation.run_state import UNRESOLVED
from evaluation.scripts import smoke_generation as smoke_cli


def main() -> int:
    parser = argparse.ArgumentParser(description=__doc__)
    parser.add_argument('--config', type=Path, required=True)
    parser.add_argument('--file', type=Path, required=True, help='Private JSON revision proposal')
    args = parser.parse_args()

    inputs = smoke_cli.load(args.config)
    proposal_path = smoke_cli.private(inputs.state_dir, args.file)
    proposal = smoke_cli.read(proposal_path)
    if proposal.get('version') != '0.1.0' or proposal.get('actor') != 'assistant' or not isinstance(proposal.get('revisions'), list):
        raise ValueError('Invalid assistant revision proposal')
    revisions = proposal['revisions']
    if len(revisions) != 2 or len({r.get('case_id') for r in revisions}) != 2:
        raise ValueError('Expected exactly two distinct case revisions')

    smoke, _ = smoke_cli.session(inputs)
    state = smoke.state
    changes = []
    with state._transaction() as snapshot:
        state._check_ledger(snapshot)
        if any(op['status'] in UNRESOLVED | {'fatal'} for op in snapshot['operations'].values()):
            raise ValueError('Resolve active operation before revision')
        for row in revisions:
            cid = row['case_id']
            op = snapshot['operations'].get(cid)
            if op is None or op['status'] != 'pending_review':
                raise ValueError('Candidate is not pending review: ' + cid)
            built = state._candidate(op)
            old, provenance = built.case, built.provenance
            if old['question_type'] != 'paraphrased' or old['answerability'] != 'full':
                raise ValueError('Question-only revision requires a full paraphrased candidate')
            if row.get('candidate_sha256') != content_hash(old) or row.get('provenance_sha256') != content_hash(provenance):
                raise ValueError('Stale revision binding: ' + cid)
            question = row.get('question')
            reason = row.get('reason')
            if not isinstance(question, str) or not question.strip() or question == old['question'] or not isinstance(reason, str) or not reason.strip():
                raise ValueError('Question and reason are required: ' + cid)
            updated = deepcopy(old)
            updated['question'] = question
            state.builder._validate_case(updated)
            revised_provenance = deepcopy(provenance)
            revised_provenance.setdefault('assistant_revisions', []).append({
                'previous_case_sha256': content_hash(old),
                'previous_provenance_sha256': content_hash(provenance),
                'proposal_sha256': content_hash(proposal),
                'actor': 'assistant',
                'reason': reason,
                'changed_fields': ['question'],
            })
            revised_provenance['candidate_sha256'] = content_hash(updated)
            op['candidate'], op['provenance'] = updated, revised_provenance
            op.setdefault('review_events', []).append({
                'decision': 'assistant_question_revision',
                'previous_candidate_sha256': content_hash(old),
                'candidate_sha256': content_hash(updated),
                'owner_approval_recorded': False,
                'at': state.clock(),
            })
            changes.append({'case_id': cid, 'previous_sha256': content_hash(old), 'candidate_sha256': content_hash(updated)})

        pending, previous = smoke._inventory(snapshot)
        audit = smoke._audit(pending, previous)
        if audit['status'] != 'ready_for_human_review' or audit['validation']['errors'] or audit['validation']['warnings']:
            raise ValueError('Revised batch failed quality or source validation')

    print(json.dumps({'status': 'revised_pending_owner_review', 'changes': changes,
                      'audit_status': audit['status'], 'live_api_calls': 0}, ensure_ascii=False, indent=2))
    return 0


if __name__ == '__main__':
    raise SystemExit(main())

# M5.4 — Held-out Test Dataset Construction

Target: 150 approved Test cases, 50 per course, using the frozen M5 slot plan. This package adds private planning, handoff verification and staging; it does not create a provider adapter or authorize API calls. No changes to DeepSeek configuration, corpus, pilot or existing modules.

## Prerequisites

1. Complete the local M5.2 DeepSeek integration and end-to-end checks, including reviewed fixture overlay and per-attempt authorization/accounting.
2. Complete M5.3: 120 owner-approved Development slots, all Development runs closed, all review batches resolved. Use `stage_development()` to create the immutable-by-policy private snapshot. Independently record the SHA-256 of its `manifest.json` in the owner's acceptance record. Do not recompute the expected hash from an untrusted or changed snapshot just to bypass verification.
3. Protect Test artifacts and review reports from anyone tuning the system. Use a private Git-ignored directory and filesystem permissions; the planner is not an access-control mechanism. Record reviewer overlap and independent-review coverage. Do not use held-out questions, labels, judgments or per-case scores for optimization.

## Offline checks

From `ai-tutor`:

```powershell
uv run python -m pytest -q tests/evaluation/test_heldout.py
uv run python -m pytest -q tests/evaluation
uv run python evaluation/scripts/plan_heldout.py --help
```

Initial planning only, if Test inventory is genuinely empty. `$cfg` is your current DeepSeek YAML, `$owner` your actual reviewer ID, `$dev` the accepted private Development snapshot directory, and `$devHash` the independently recorded manifest SHA-256:

```powershell
$dir = 'evaluation/results/generation/heldout-5.4'
uv run python evaluation/scripts/plan_heldout.py `
  --config $cfg --owner $owner `
  --development-snapshot $dev --manifest-sha256 $devHash `
  --confirm-empty-test-inventory `
  --out "$dir/baseline.json" --specs-out "$dir/batch-001-specs.json"
```

If using the approved fixture overlay, supply the same `--fixture-proposal`, `--fixture-review`, `--expanded-registry` as M5.2/M5.3. `--scenario-specs` accepts actual hash-bound owner-reviewed hints. Output is private and contains scenario metadata; only aggregate counts are printed. This baseline CLI does not read the bulk checkpoint, certify owner identity, or check actual Test inventory. Do not use it for resumed runs. Snapshot mismatch, incomplete Development, changed inputs or existing output files cause failure. A plan is not authorization.

## Stateful integration

Use the locally reviewed M5.2 adapter and actual `BulkSession` with the same ledger and exact registry/schema versions used at Development acceptance. Never instantiate fake approvals or clear old accounting.

```python
from evaluation.generation.heldout import from_session, stage_test
from evaluation.generation.bulk_authorization import build_batch

# session and scenario_specs are trusted local objects.
report = from_session(session, dev_snapshot, expected_manifest_sha256=accepted_manifest_hash,
                      specs=scenario_specs)
if report['status'] == 'batch_proposed':
    plan = build_batch(session.state.builder, session.state.artifacts,
                       report['next_specs'], owner_id=session.owner_id, split='test',
                       history=report['selector_history'],
                       unavailable=report['approved_slot_ids'])
    # Follow M5.2 owner authorization and per-attempt guard.
```

`from_session()` verifies the snapshot against the current approved Development records, refuses unresolved Development operations, and plans Test only. History returned to the selector contains only Test-approved metadata. Run the private M4.5/M5.2 quality audit over the combined Pilot, Development and Test inventory before each approval; exact duplicates and cross-split family leakage are blockers, near-duplicates require adjudication. Lexical screening is not proof of semantic uniqueness; embeddings remain optional under M4.5, and human review is required. The planner reports global remaining coverage targets, not hard per-Test language/difficulty quotas. Do not change labels to meet quotas. Replace rejected/revised slots before opening new ones; stop on exhausted candidate attempts instead of resetting state.

The delivered helper is read-time planning, not a dispatch lease. Wire the verified snapshot check into the actual DeepSeek bulk orchestration before starting a Test run and before binding/resuming every Test batch. Calling the old BulkSession directly bypasses the new snapshot guard; it is not modified by this package. Keep the accepted snapshot hash in trusted local orchestration, and use one orchestrator. Do not return to Development generation or change the frozen inputs after Test begins. Access segregation and semantic review remain operational responsibilities.

## Stage Test

After all 150 Test slots are owner-approved and all runs closed:

```python
manifest = stage_test(session, dev_snapshot, session.state.path.parent / 'test-staged-v1',
                      expected_manifest_sha256=accepted_manifest_hash,
                      confirm_owner=True, adjudications=reviewed_duplicate_decisions)
```

`adjudications=None` is valid only if the combined audit is already ready. The helper rechecks all original pending records using M4.5, then runs the original Golden Validator on pilot + frozen Development + Test (300/300, no issues). It writes `test.jsonl`, `manifest.json`, `quality-audit.json` and duplicate adjudications if supplied, atomically publishes a new private directory, and checks Development remains unchanged. This is staging, not final release. M5.5 audits quotas, coverage, evidence and independent review across all 300 cases, then M5.6 freezes the release. Preserve hashes and restrict access; do not commit the snapshot.

## Verification scope

32 unit tests on synthetic case/slot/approval data; staging orchestration tests use doubles for the quality audit and Golden Validator. No actual DeepSeek calls or complete real Development/Test inventory were available. The new source must be locally verified against the latest provider adapter and validator. The old M5.3 planner tests were also run in the isolated harness (22 tests). No real cases are generated, approved or staged by those tests.

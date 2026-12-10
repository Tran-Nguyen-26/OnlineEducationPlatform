# M5.3 — Development Dataset Construction

**Owner workflow update, 10/12/2026:** Generate Development candidates in consecutive groups of five with DeepSeek and defer candidate-content decisions until the generation pass ends. Each group retains its own immutable plan, exact request hashes, authorization record, live checkpoint and shared rate ledger. Generated records remain `pending_review`; they do not count toward the 120 approved Development cases, cannot enter `dev.jsonl`, and cannot authorize held-out Test generation. Stop on provider/account limits, unresolved requests, missing source evidence or an unreviewed scenario spec. After generation, export every group for owner review, resolve revisions/rejections and duplicates, then run the existing golden validation and staging gates. The original M5.2 checkpoint's five-pending limit remains intact; the deferred campaign uses a separate checkpoint per group rather than changing or resetting it.

Scope: 120 approved Development cases (40 per course), frozen 30-case pilot unchanged. The M5.2 live acceptance run closed with two approved Development slots, so the current 5.3 inventory starts at 2/120, with 118 Development slots remaining. The planner reads Development scenario specs only; it does not use held-out case content for tuning. This package does not create a DeepSeek transport, generate new questions, authorize dispatch or release gold data. Smoke acceptance (10/10) is not promotion. No smoke case is in the approved bulk inventory yet. Keep the existing DeepSeek config and account policy; never substitute Groq or invented account limits.

## Files and current planning

- `development.py`: slot scheduling, replacement priority, approved inventory integrity, coverage progress and private Development staging.
- `plan_development.py`: read-only CLI using the verified live M5.2 bulk checkpoint by default. The `--confirm-empty-approved-inventory` baseline mode is allowed only before a bulk checkpoint exists and must not be used for this project now.
- `test_development.py`: unit tests on synthetic allocation and approval records; not evidence of remote execution or 120 reviewed cases.

From `ai-tutor`:

```powershell
uv run python -m pytest -q tests/evaluation/test_development.py
uv run python -m pytest -q tests/evaluation
uv run python evaluation/scripts/plan_development.py --help
```

Set `$cfg` to the current DeepSeek YAML and `$owner` to the actual project-owner reviewer ID. Use private Git-ignored output paths and new filenames (exclusive writes). The private `development-scenario-specs.json` contains only the 30 owner-reviewed Development scenario specs; do not pass the 36 Test specs into Development planning.

```powershell
$dir = 'evaluation/results/generation/development-5.3'
uv run python evaluation/scripts/plan_development.py --config $cfg --owner $owner `
    --scenario-specs "$dir/development-scenario-specs.json" `
    --fixture-proposal evaluation/results/generation/bulk-5.2/fixture-proposal-review.json `
    --fixture-review evaluation/results/generation/bulk-5.2/fixture-review.json `
    --expanded-registry evaluation/fixtures/registry.m5.json `
    --out "$dir/progress-001.json" --specs-out "$dir/batch-001-specs.json"
```

The current command reports 2 approved, 118 remaining and proposes up to five new Development slots. It lists scenario work needing reviewed hints or fixtures if any remain. The three overlay flags must match the active bulk checkpoint. Supply only hash-bound owner-reviewed Development specs via `--scenario-specs`. A plan is not authorization; each batch still needs a new exact M5.2 plan, request review, authorization, per-attempt gate and real human review. Do not rerun with the same output paths.

## Stateful workflow

After opening the actual live bulk session using the reviewed M5.2 DeepSeek integration:

```python
from evaluation.generation.development import from_session
from evaluation.generation.bulk_authorization import build_batch

# session, base_builder, base_artifacts: use actual local M5.2 verified objects.
# scenario_specs: only genuinely reviewed specs, not auto-approved hints.
report = from_session(session, specs=scenario_specs)
if report['status'] == 'batch_proposed':
    plan = build_batch(
        base_builder, base_artifacts, report['next_specs'],
        owner_id=session.owner_id, split='development',
        history=report['selector_history'],
        unavailable=report['approved_slot_ids'],
    )
    # Persist plan and obtain exact owner authorization through M5.2.
```

The report is a read-time snapshot, not a lease: M5.2 bind/prepare must recheck current availability, review state and hashes. Use a single orchestrator. Preserve one shared organization ledger across runs. Repeat planning only after active batch review and replacement resolution. `revise` means a new candidate attempt, not editing hashed content. Attempt exhaustion is a blocker, not a reason to reset state. The planner reports approved cases only, not pending outputs or failed attempts. Selector history uses actually cited pool IDs from approved records. Replacement slots have precedence; if their required scenario spec is absent, stop and review it. The coverage report describes global remaining goals after pilot + approved Development, not a new Development-only hard quota. Review all unmet targets before closing M5.3; plan remaining coverage in Test without tuning on it.

## Stage Development after 120 approved slots

Use the actual local session, finish all reviews, close every run, and inspect the combined quality audit and duplicate decisions. This helper does not provide a new live CLI or claim to authenticate human attestations.

```python
from evaluation.generation.development import stage_development
manifest = stage_development(
    session, session.state.path.parent / 'dev-staged-v1',
    confirm_owner=True,
    adjudications=reviewed_duplicate_decisions,  # None only if no flagged pairs
)
```

The function re-audits original pending records alongside pilot, requires quality-gate readiness, runs Golden Validator on pilot + 120 approved dev cases, checks input hashes and writes a new private directory containing `dev.jsonl`, `manifest.json`, `quality-audit.json`, and duplicate adjudications when provided. It never overwrites the frozen pilot or final `evaluation/datasets/v1/dev.jsonl`. Preserve snapshot bytes/checksums privately. This staging function has not been exercised on a complete real DeepSeek inventory in the delivered unit test environment. Test it locally before using it for acceptance. The snapshot is not an access-control or immutability mechanism: protect the directory, verify hashes, and enforce the staged Development snapshot before starting held-out generation in M5.4.

## Acceptance

- Exactly 120 unique owner-approved Development slots, 40 per course, matching category quotas; no mock cases; no unresolved operations or active review batches.
- Golden Validator and duplicate screening pass, all flagged pairs reviewed; honest coverage and independent-review counts recorded. Final 15% independent-review target is 45 of all 300 where feasible, not 45 additional Development cases.
- Private Development snapshot created and verified before starting Test. No held-out content used for tuning. Full combined dataset validation/release remain M5.5/M5.6.

M5.3 is now in progress at 2/120 approved Development cases. This read-only planner and partial golden validation do not complete Development construction or release `dev.jsonl`.

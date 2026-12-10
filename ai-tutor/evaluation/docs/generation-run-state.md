# AI Tutor — Generation checkpoint and resume

| Property                  | Value                                                 |
| ------------------------- | ----------------------------------------------------- |
| Milestone                 | 4.4.6                                                 |
| State contract            | 0.1.0                                                 |
| Scope                     | Mock generation; gated live smoke mode added in 4.7  |
| Corpus / canonical schema | Existing frozen inputs, 1.0.0 / 0.2.1                 |
| Persistence               | Local SQLite checkpoint + existing shared rate ledger |

## 1. Responsibilities and storage

`evaluation/generation/run_state.py` owns logical run and candidate-operation identities, selection recipes, state transitions, normalized DTO persistence, canonical pending cases and private provenance. It does not approve cases, fill quota slots, implement semantic deduplication, or authorize external processing. `RateLimiter` is still the sole request/token accounting authority. `RetryCoordinator` still owns per-operation provider retries.

Use one private SQLite database per frozen generation project across both splits and all runs, and one existing rate ledger per organization/model/mode. Recommended paths are `evaluation/results/generation/checkpoint.mock.sqlite3` and `evaluation/results/generation/rate-usage.mock.json`. SQLite's standard-library driver is sufficient; no new package is required. State writes use a single checksummed JSON payload in a transaction (`BEGIN IMMEDIATE`, `synchronous=FULL`). Candidate and provenance are separate fields of each operation, committed atomically. This intentionally favors a small, inspectable contract over a large relational schema for 270 slots. The SQLite DB is the canonical intermediate checkpoint, not the eventual JSONL dataset. No raw prompt or original provider response body is stored. A normalized DTO, topic hint, canonical evidence excerpts, review notes and provenance ARE private content. Keep DB, temporary/journal files, ledger, backups and review outputs ignored and access-restricted. No encryption at rest is provided by this code. Do not store these on network/sync filesystems or expose them to tuning participants. `summary()` and `selection_history()` contain metadata only; `candidate()` and `absence_proposal()` return private content for authorized review.

Do not call `create()` to replace state. It uses exclusive creation; `open()` refuses missing/corrupt/incompatible state. Do not manually edit or delete ledger/DB to clear counters. Back up both together when the worker is stopped and there is no in-flight request; retain matching input snapshots. A database checksum detects accidental changes, not deliberate tampering, and local SQLite and JSON ledger writes are not one distributed transaction.

## 2. Identities and state machine

- `run_id`: a provider/run-budget grouping, one active run at a time. Explicit split (`development` by default, `test` only when deliberately requested). Pilot is frozen.
- `slot_id`: unchanged from the prepared plan. A slot never counts as approved at this milestone.
- `operation_id`: `<slot_id>-C<ordinal>` (the eventual canonical case ID). Allocated once and persisted before dispatch. Each allocation consumes one logical candidate attempt, even if later abandoned before a provider call. Candidate cap persists across runs.
- `request_sha256`: the exact prompt/schema fingerprint. A saved recipe contains selected pool IDs, language, difficulty, profile, fixture, reviewed topic hint and package hash; reconstruct and verify it from trusted inputs rather than storing raw prompt messages.
- `provider_request_sha256`: hash of the complete prepared provider request; checked on resume and success.

The rate limiter now accepts optional `operation_id` in `reserve()`, `reserve_package()` and `request_attempt_count()`. `RetryCoordinator.execute()` accepts the same keyword and returns it on `RetryOutcome`. For an operation, the retry cap is scoped to `(run_id, operation_id)` and the ID is bound to an immutable request hash. All operations still share the run's attempt/token/cost budgets and global rolling windows. Two regenerations with identical prompt hashes can have independent retry budgets. Legacy callers omitting `operation_id` retain their previous run/hash accounting; legacy reservations without the field are readable and can settle. No ledger version migration or reset is required. The new `attempt_index()` reads detached metadata for all reservations in one locked snapshot. Checkpoint reconciliation detects missing attempts, extra attempts in tracked runs and wrong operation/hash associations. It cannot detect all deliberate ledger replacements (e.g. a replacement with the same counts/identities); maintain private backups and control all dispatch through orchestration.

| State                                                                                                           | Allowed next action                                                                                 |
| --------------------------------------------------------------------------------------------------------------- | --------------------------------------------------------------------------------------------------- |
| `ready`                                                                                                         | Claim and execute once                                                                              |
| `in_flight`                                                                                                     | Persist observed outcome; unknown after crash requires explicit operator recovery                   |
| `paused`                                                                                                        | Resume SAME run, operation and package; ledger enforces provider/time budgets                       |
| `dto_ready`                                                                                                     | Assemble from stored normalized DTO without an API call                                             |
| `awaiting_absence_review`                                                                                       | Review entire permitted original corpus; assemble with matching `AbsenceCheck` or explicitly reject |
| `pending_review`                                                                                                | Read/validate/review; re-assembly is idempotent, no provider replay                                 |
| `candidate_rejected`, `retry_exhausted`, `impossible`, `run_exhausted`, `abandoned_unknown`, `absence_rejected` | Explicit new logical candidate only within slot cap and permitted run/batch                         |
| `fatal`                                                                                                         | Stop; inspect/correct and explicitly migrate if necessary. No automatic reset                       |

`run_exhausted` marks its run exhausted and blocks new allocations in it. Closing a run requires no unresolved operation. A new run cannot be started with unresolved or pending-review candidates from the previous batch. A run can collect at most `review_batch_size` pending candidates; the pending count is not the approved count. The [4.6 review-aware mock CLI](generation-human-review.md) adds reviewed decisions and replacement/deferral handling without changing this fingerprinted module. Use that CLI for later mock batches; do not edit the DB to simulate approvals. One operation at a time can be unresolved, including an absence proposal. A partial batch may stop for absence review or provider/run exhaustion.

## 3. Input integrity and resume

`RunState` hashes the loaded config, plan slots, pool, registry, schema, all prompt templates and the existing generation modules. Optionally supplied release artifacts are hashed byte-for-byte. The [4.4.7 CLI](generation-cli.md) supplies config, manifest, schema, pilot, registry, validator, evidence pool, generation plan, skipped report and preparation report paths, plus its own code paths, after running preparation in check-only mode against the original corpus. A manifest hash alone does not prove the source bytes are unchanged. The builder must use the same config as the prompt builder and rate limiter. Client and retry policy are checked before dispatch. Changed inputs or code require explicit migration/revalidation; do not silently reset state or counters. New, unrelated modules are not included in the current code fingerprint; migration is not implemented in this milestone.

### Example (mock only)

Use already verified `config`, `slots`, `pool`, `registry`, `prompt_builder`, `schema_path`, `selection`, mock `client`, and the existing `limiter` from the preceding milestones. On initial setup:

```python
from pathlib import Path
from evaluation.generation.candidate_builder import CandidateBuilder
from evaluation.generation.run_state import RunState
from evaluation.generation.retry import RetryCoordinator

builder = CandidateBuilder(config=config, slots=slots, pool=pool,
    registry=registry, prompt_builder=prompt_builder, schema_path=schema_path)
root = Path('evaluation/results/generation')
# verified_artifact_paths is a dict[str, Path] of the verified local inputs.
state = RunState.create(root / 'checkpoint.mock.sqlite3', builder=builder,
                        limiter=limiter, artifacts=verified_artifact_paths)
state.start_run('mock-run-001', split='development')
oid = state.prepare('mock-run-001', selection)
coordinator = RetryCoordinator(config, client, limiter)
status = state.execute(oid, coordinator)
if status['status'] == 'dto_ready':
    status = state.assemble(oid)
print(status)  # metadata only
```

On restart use `RateLimiter.open(...)`, rebuild the trusted inputs and `RunState.open(..., builder=builder, limiter=limiter, artifacts=verified_artifact_paths)`. Inspect `operation_summary(oid)`. Call `execute()` only on `ready` or `paused`; call `assemble()` on `dto_ready` or `awaiting_absence_review` when appropriate. For `pending_review`, read `candidate(oid)` locally and pass it to the original-source validator and future review tooling; never dispatch again. `selection_history(split=...)` is compatible with Selector's active history, and `unavailable_slots(split=...)` identifies slots already occupied, unresolved, fatal or at their cap. Filter selection by split; do not feed test examples into development prompts. This module provides no CLI or automatic live generation.

### Absence proposal

`assemble()` saves `awaiting_absence_review` if M4.4.5 raises `AbsenceReviewRequired`. The DTO is already durable. An authorized reviewer can inspect `absence_proposal(oid)` privately and then build `AbsenceCheck(dto_sha256, request_sha256, tuple(permitted_document_ids), reviewer_id, notes)` **only after actually checking all permitted original sources**. Call `assemble(oid, absence_check=check)`. A stale or incomplete attestation fails and leaves the previous state unchanged. If answerability is wrong, `reject_absence(oid, reviewer_id=..., notes=...)` preserves the proposal/reason and permits explicit regeneration. This is not final owner approval.

## 4. Unknown outcome recovery

Checkpoint the `in_flight` claim before invoking the coordinator. Two workers using the same checkpoint cannot both claim it. A returned result is saved as `dto_ready` before the candidate builder is called. A build/validation exception leaves the DTO durable. An interruption between dispatch and durable result persistence is not exactly-once: even a settled HTTP 200 does not recover a missing DTO. Do NOT execute an `in_flight` operation again. Check the old process/request really stopped, inspect the ledger and any stale lock according to the existing limiter recovery procedure. If a pending reservation exists, run `limiter.recover_pending(confirm_no_request_in_flight=True)` only after that verification; it retains full accounting. Then `state.recover_unknown(oid, confirm_no_request_in_flight=True, notes='...')` reconciles the attempt count and marks the operation `abandoned_unknown`. No automatic retransmission; a fresh logical candidate can be allocated subject to remaining cap. No guarantee of exactly-once remote execution, cryptographic tamper resistance, or multi-host coordination is claimed.

## 5. Tests and acceptance

```powershell
uv run --group eval python -m pytest -q tests/evaluation/test_run_state.py
uv run --group eval python -m pytest -q tests/evaluation/test_rate_limiter.py tests/evaluation/test_retry.py
uv run --group eval python -m pytest -q tests/evaluation
uv run --group eval python evaluation/scripts/prepare_evidence.py --check
```

At the 4.4.6 checkpoint on this Windows repository, the 34 checkpoint tests passed using synthetic evidence and fake time/SDK, including two-handle claim exclusion, crash before result checkpoint, 429/resume, DTO assembly after restart, absence review, identical-prompt regeneration with independent retry caps, legacy ledger compatibility, batch and run caps, split-specific history, fingerprint changes and corrupted/missing state. The rate-limiter/retry subset passed 130 tests; the evaluation suite then passed 504 tests. `prepare_evidence.py --check` passed against the existing 270-slot, 3,241-span artifacts without rebuilding them. The subsequent [4.4.7 CLI](generation-cli.md) now integrates these components in mock mode. No API calls, source redistribution or approval followed from these tests. Live Groq compatibility remains untested. M4.5/M4.6 add original-source validation, deduplication and approval/review gates before live smoke testing.

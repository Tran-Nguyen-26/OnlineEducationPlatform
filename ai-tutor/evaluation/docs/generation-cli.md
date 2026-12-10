# AI Tutor — M4.4.7 Offline Generation CLI

**Status:** implementation for offline integration verification. No live Groq access or gold export. Uses the approved v0.1.1 configuration, frozen corpus 1.0.0 and schema 0.2.1 without modifying any of them.

## Architecture

`generate_dataset.py` is the orchestration boundary. `load_inputs()` recomputes the existing M4.2 preparation in check-only mode (including source checksums, frozen pilot golden validation, and all four prepared artifacts) and reuses `load_prepared()`. `open_state()` explicitly creates or opens a checkpoint and rate ledger. `generate_batch()` uses split-specific selection history and unavailable slots, selects evidence using `Selector`, allocates a logical operation via `RunState.prepare()`, and calls `finish()`. `finish()` invokes `RunState.execute()` only for ready/paused operations and `RunState.assemble()` only for saved DTOs. Provider calls use `RetryCoordinator` and `RateLimiter` for every attempt. `pending_review` is not approval and does not fill a quota slot. A failure does not automatically regenerate a candidate. Explicit regeneration of a slot requires a new candidate operation with remaining attempt budget.

`mock_provider.py` creates a local `unittest.mock.Mock` double with a strict DTO-shaped response. It generates deliberately artificial content, visibly marked `[MOCK ONLY]`, using only selected pool IDs. UUIDs distinguish responses; the mock does not prove the question, answer, or evidence entails any real knowledge. Model IDs, usage (100 input / 50 output tokens per successful simulated response), cost and failures are simulated. No SDK client with network access is constructed, no API key is read, and no raw messages are logged by the CLI. There is no `--live` option; the existing client live gate remains in force.

## Commands (from ai-tutor/, PowerShell)

```powershell
uv run --group eval python evaluation/scripts/generate_dataset.py --help
uv run --group eval python evaluation/scripts/prepare_evidence.py --check
uv run --group eval python evaluation/scripts/generate_dataset.py init --run-id mock-smoke-001
uv run --group eval python evaluation/scripts/generate_dataset.py run --run-id mock-smoke-001 --count 5
uv run --group eval python evaluation/scripts/generate_dataset.py status --run-id mock-smoke-001
```

`init` creates a single dedicated directory `evaluation/results/generation/mock-4.4.7/`, with `checkpoint.mock.sqlite3` and `rate-usage.mock.json`. It refuses to overwrite or recreate existing/incomplete state. The path must stay under private `evaluation/results/generation/`. Each invocation recomputes prepared artifacts (default M4.2 excerpt size) and compares input fingerprints; if your prepared artifacts use a custom extraction option, adapt the verification to the same option before running. Never change frozen hashes to pass the check. Keep the directory and SQLite journal, ledger, lock and exports out of Git. State is tied to a fixed absolute ledger path and code/config/artifact fingerprints, including this CLI and mock provider. No checkpoint migration is provided. Use a local filesystem, not a sync/network folder. The checkpoint contains source excerpts and is private. The mock namespace is intentionally separate from future live runs; never import its candidates into real datasets or review/approval tools.

| Command                                                                    | Behavior                                                                                                             |
| -------------------------------------------------------------------------- | -------------------------------------------------------------------------------------------------------------------- |
| `init --run-id ID [--split development/test]`                              | Creates state and first active run; default development. Test requires explicit selection.                           |
| `start-run --run-id ID [--split ...]`                                      | Creates subsequent run in existing store, subject to unresolved and pending review gates.                            |
| `run --run-id ID --count N`                                                | At most one review batch. Stops at first deferred, paused or failed operation. Requires N within remaining capacity. |
| `run --run-id ID --slot-id SID`                                            | One explicit slot; use for regeneration or scenario metadata. No implicit regeneration of failed slot.               |
| `resume --operation-id OID`                                                | Continues ready/paused operation, assembles persisted DTO, or idempotently reads pending status.                     |
| `status [--run-id ID]`                                                     | Metadata-only state; optional simulated usage breakdown.                                                             |
| `absence-export --operation-id OID`                                        | Private proposal JSON, exclusive create.                                                                             |
| `absence-review --operation-id OID --review-file PATH`                     | Imports a mock absence decision only. Not final case approval.                                                       |
| `recover --operation-id OID --confirm-no-request-in-flight --notes REASON` | Explicitly abandons interrupted operation after operator has verified prior worker stopped. Charges retained.        |
| `close-run --run-id ID`                                                    | Closes only if unresolved operations have been handled. Pending candidates still block next run.                     |

Global `--config PATH` precedes the subcommand. The config must be inside the project and have live generation and external processing disabled. `run` accepts `--language`, `--difficulty`, `--profile`, `--fixture-id`, `--target-document-id`, `--topic-hint`, `--topic-reviewed` only with an explicit slot. Scenario hints and forbidden targets must be owner-reviewed; do not put source excerpts, student details or private fixture payloads into arguments. Automatic selection stops when a required scenario hint is missing; it does not silently skip the quota. A failed slot needs explicit regeneration (or an explicitly chosen different slot); the operation cap remains enforced in RunState.

Exit codes: 0 for successful command or completed batch (including `batch_full`); 2 for controlled stops, e.g. `paused`, `awaiting_absence_review`, `selection_deferred`, `candidate_rejected`, `regeneration_required`; 1 for invalid inputs, fatal outcomes or unexpected errors. Error details from lower layers are redacted because they may contain evidence; inspect locally and use `prepare_evidence.py --check` to diagnose preparation issues. No auto-reset of ledgers or checkpoints.

## Optional failure smoke test (choose before filling the batch)

Instead of the `--count 5` command, use:

```powershell
uv run --group eval python evaluation/scripts/generate_dataset.py run --run-id mock-smoke-001 --mock-scenario rate_limit_long
uv run --group eval python evaluation/scripts/generate_dataset.py status --run-id mock-smoke-001
# Use the operation_id from output; the ledger enforces not_before.
uv run --group eval python evaluation/scripts/generate_dataset.py resume --operation-id ML-DEVELOPMENT-direct_factual-001-C01
```

The simulated first response is 429 with `Retry-After: 120`. The CLI returns `paused` rather than waiting 120 seconds. Resume before the recorded eligibility time may wait within the configured inline budget or pause again; it never dispatches early. After eligibility, `resume` defaults to a simulated success. Tests inject a fake clock to avoid real sleeping. Other scenarios: `transient_once` (503 then success), `invalid_dto`, `fatal` (401). Simulation choice applies to the current invocation only, not the persisted provider response. The `status` command shows run attempts, estimated reservation tokens, known and conservatively accounted tokens, and fake cost in nano-USD. These are not measurements of Groq throughput or actual charges.

## Optional absence workflow (alternative to automatic batch)

```powershell
uv run --group eval python evaluation/scripts/generate_dataset.py run --run-id mock-smoke-001 `
  --slot-id ML-DEVELOPMENT-unanswerable-001 --profile none `
  --topic-hint "advanced missing synthetic topic" --topic-reviewed
uv run --group eval python evaluation/scripts/generate_dataset.py absence-export `
  --operation-id ML-DEVELOPMENT-unanswerable-001-C01
```

The example hint is a mock label; it does not establish an actual missing topic. The export lives under `mock-4.4.7/absence/`. To exercise the local transition, create a separate JSON review file under the same private directory, using exact `operation_id`, `dto_sha256`, and `request_sha256` from the proposal:

```json
{
  "mode": "mock",
  "operation_id": "ML-DEVELOPMENT-unanswerable-001-C01",
  "dto_sha256": "COPY_FROM_PROPOSAL",
  "request_sha256": "COPY_FROM_PROPOSAL",
  "decision": "confirm_mock",
  "reviewer_id": "mock-reviewer",
  "notes": "Simulation of state transition only; not a real absence finding.",
  "checked_document_ids": ["COPY_ALL_PERMITTED_IDS_FROM_PROPOSAL"]
}
```

For a rejection, set `decision` to `reject` and provide the actual mock rejection reason; checked IDs are unnecessary. Run `absence-review` with `--review-file` pointing to that private file. Hash mismatch, stale operation, or incomplete checked IDs are rejected. `confirm_mock` is **not** a real human finding or final approval. It only allows the mock case to reach pending_review. Real absence review at M4.6 requires checking the original permitted corpus. No additional mock API call is made during assembly.

## Verification and limitations

```powershell
uv run --group eval python -m pytest -q tests/evaluation/test_generation_cli.py
uv run --group eval python -m pytest -q tests/evaluation
uv run --group eval python evaluation/scripts/prepare_evidence.py --check
```

At the 4.4.7 checkpoint on this Windows repository, 33 CLI integration tests and 537 evaluation tests passed with the `eval` dependency group. Loading the prepared inputs checked 270 slots, 3,241 evidence spans and 14 hashed artifact paths; `prepare_evidence.py --check` also passed. Tests covered knowledge and scenario paths, batch gate, pause/resume, unknown outcome recovery, explicit regeneration, input and ledger integrity, and safe output. The subsequent [M4.5 quality gate](generation-quality-gate.md) now screens original-source validity and duplicate/family flags outside this generation CLI. It does not prove answer correctness. M4.6 will implement the real CSV review and owner approval workflow; M4.7 will test a limited batch with the provider only after document clearance, provider controls, account limits and live-dispatch safeguards are verified. The existing batch gate deliberately cannot be bypassed through this CLI. No approval command is present; do not alter the database to unblock the next batch. Separate diagnostic mock runs may be archived as a complete checkpoint/ledger pair after closing and operator review; never delete a real rate ledger or mix its usage with mocks. No live API calls were made.

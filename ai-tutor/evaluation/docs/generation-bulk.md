# M5.2 — DeepSeek bulk generation integration

Status: M5.2 bulk integration accepted on 2026-12-10. Owner-authorized acceptance batch 002 generated and owner-approved two development candidates; the run is closed. The quality audit reported 32/32 valid with zero errors, warnings or duplicate pairs, and the shared ledger has two settled bulk attempts with no pending reservation or halt. The pre-dispatch checkpoint lock was fixed, its code-only checkpoint migration was backed up and recorded privately, and the evaluation regression passed 676 tests. The private `acceptance-002-report.json` records exact hashes and final state. The accepted 4.7 DeepSeek smoke passed 10/10 owner review but no smoke case has been promoted yet. Keep the existing offline base config; 268 slots remain for later Milestone 5 authoring.

## Files

- `bulk_scenarios.py`: audit scenario options, propose and explicitly review additive registry changes, validate hash-bound topic hints. Options are not approved cases or proof of absence.
- `bulk_authorization.py`: exact batch plan, authorization template, preflight of attested smoke/limits/prices/document rights, actual checkpoint/ledger verification and per-attempt dispatch gate. No provider SDK creation.
- `bulk_session.py`: reusable RunState extension for batch binding, candidate operation preparation, saved DTO assembly, CSV review/preview/import with mixed decisions, approval via M4.6 Golden Validator, replacement slot tracking, explicit smoke promotion, approved quota reporting. Revision means a new candidate attempt with recorded notes, not editing an immutable candidate.
- `bulk_client.py` and `bulk_runtime.py`: guarded DeepSeek Responses transport, separate live bulk checkpoint, and the existing DeepSeek smoke ledger.
- `bulk_dataset.py`: offline planning plus explicit init, run/resume, absence review, mixed CSV review, promotion and recovery commands. Live dispatch requires a current batch authorization, the existing ledger, `DEEPSEEK_API_KEY` and `--confirm-live`.
- `test_bulk_generation.py` and `test_bulk_client_integration.py`: offline contract and mock-transport checks.

## Run the offline CLI

From `ai-tutor`, use the active DeepSeek YAML. The directory below is ignored by Git. `--out` files are exclusive; use new names rather than overwrite reviewed artifacts.

```powershell
uv run python -m pytest -q tests/evaluation/test_bulk_generation.py
uv run python evaluation/scripts/bulk_dataset.py --help
$cfg = 'evaluation/configs/generation-deepseek.yaml'
$dir = 'evaluation/results/generation/bulk-5.2'
uv run python evaluation/scripts/bulk_dataset.py scenario-audit --config $cfg --out "$dir/scenario-audit.json"
uv run python evaluation/scripts/bulk_dataset.py fixture-propose --registry evaluation/fixtures/registry.json --out "$dir/fixture-proposal.json"
```

`scenario-audit` loads through the current `smoke_generation.load(config, root=...)` contract and runs frozen input checks, including original sources and pilot. The owner approved the exact two-fixture additive proposal and 66 hash-bound scenario topic specs on 2026-12-10. `registry.m5.json` preserves the frozen registry and supplies options for all 66 scenario slots; the private `scenario-topic-approvals.json` and `scenario-specs-approved.json` record planning approval. These are not approved dataset cases or evidence that absence, exclusivity and ambiguity are valid; the technical findings in `scenario-topic-review.md` remain candidate review checks. Never replace frozen `registry.json`.

Proposed additions: `ISO-MATH-OTHER-COURSE-M5` and `ISO-DSA-OTHER-COURSE-M5`. Inspect exact readable/forbidden scopes and runtime fixture provisioning feasibility. The proposal output prints a `proposal_sha256`. After owner review, create a private attestation JSON with `owner_id`, `approved: true`, `proposal_sha256`, `reviewed_at` in strict YYYY-MM-DD format, and `notes`. Do not put simulated approvals in real files. Merge:

```powershell
uv run python evaluation/scripts/bulk_dataset.py fixture-merge --registry evaluation/fixtures/registry.json --proposal "$dir/fixture-proposal.json" --review "$dir/fixture-review.json" --owner <OWNER> --out evaluation/fixtures/registry.m5.json
```

Use the three flags `--fixture-proposal`, `--fixture-review`, `--expanded-registry` on `scenario-audit`, `plan` and every live command to load the reviewed overlay after original frozen input verification. The expanded registry stays beside the original so its relative fixture source paths remain valid. Review/provision new runtime fixtures independently before running evaluation. If the overlay only adds fixtures and preserves every frozen registry field, `promote-preview --allow-additive-registry-migration --migration-notes "..."` can propose new provenance hashes for smoke cases; the owner must review those exact hashes again before promotion. Any changed existing fixture or scope still blocks promotion.

## Exact batch planning

A private `specs.json` contains 1–5 entries, one per slot. Knowledge example:

```json
[{ "slot_id": "ML-DEVELOPMENT-direct_factual-001" }]
```

Scenario specs additionally require a profile, reviewed short topic hint, and where applicable a compatible fixture ID and forbidden target ID. The `review` object binds the SHA-256 of the spec without `review` to the owner, date, approval and notes. Use `bulk_scenarios.digest()` for canonical JSON hashing. Never include private fixture payload or forbidden source excerpt in a topic hint. Use `scenario-audit` for available options. Validate absence against the full permitted original-document scope after receiving the DTO, through the existing `AbsenceCheck` workflow.

```powershell
uv run python evaluation/scripts/bulk_dataset.py plan --config $cfg --specs "$dir/specs.json" --owner <OWNER> --smoke-report <ACTUAL_SMOKE_REPORT> --out "$dir/batch-001.json" --authorization-out "$dir/batch-001-authorization.json"
uv run python evaluation/scripts/bulk_dataset.py preflight --plan "$dir/batch-001.json" --authorization "$dir/batch-001-authorization.json" --smoke-report <ACTUAL_SMOKE_REPORT>
```

Fill the authorization only from verified owner/provider facts. Set `account_limits_source` to `verified_account` when all four core account limits are known; enter those values and a current `account_limits_verified_at`. If DeepSeek does not publish one or more account dimensions, set `account_limits_source` to `provider_unpublished`, leave unknown dimensions as `null`, and explain the checked account/provider evidence in `account_limits_notes`. The current DeepSeek rate policy uses the configured local safety caps; known account limits must be at least as high as those effective caps. Do not copy Groq limits or present local caps as account limits. Preflight validates attestations only; it cannot verify external rights or make live calls. It expects the actual DeepSeek smoke report shape (`mode: live_smoke`, `status: smoke_passed`, ten accepted cases and settled live accounting).

## Guarded live CLI

Decide whether to use the owner-reviewed registry overlay before `init`: the checkpoint fingerprints the chosen registry, and switching later requires explicit migration. After a reviewed plan and authorization pass preflight, initialize a separate bulk checkpoint and start a Development run. These first commands do not call DeepSeek. Add the three `--fixture-proposal`, `--fixture-review`, `--expanded-registry` flags to each live command when using an overlay:

```powershell
uv run python evaluation/scripts/bulk_dataset.py init --owner <OWNER>
uv run python evaluation/scripts/bulk_dataset.py start-run --owner <OWNER> --run-id bulk-dev-001 --split development
uv run python evaluation/scripts/bulk_dataset.py bind --owner <OWNER> --run-id bulk-dev-001 --plan "$dir/batch-001.json" --authorization "$dir/batch-001-authorization.json"
```

Set `DEEPSEEK_API_KEY` in the process environment without printing it. Each `run` or `resume` requires `--confirm-live`; the adapter checks the current authorization, exact request and durable reservation immediately before every HTTP attempt, including retries. The CLI reports aggregate live API calls as unknown (`null`) rather than inventing a count; inspect settled ledger attempts and the provider dashboard separately.

```powershell
uv run python evaluation/scripts/bulk_dataset.py run --owner <OWNER> --plan "$dir/batch-001.json" --authorization "$dir/batch-001-authorization.json" --count 1 --confirm-live
uv run python evaluation/scripts/bulk_dataset.py status --owner <OWNER>
uv run python evaluation/scripts/bulk_dataset.py review-export --owner <OWNER> --out "$dir/review-001.csv" --audit "$dir/review-001-audit.json"
uv run python evaluation/scripts/bulk_dataset.py review-preview --owner <OWNER> --file "$dir/review-001.csv"
```

After the owner completes the CSV, use the two hashes returned by `review-preview` in `review-import`, with a hash-bound adjudication file if the preview flags duplicate pairs. Mixed `approved`, `revise` and `rejected` decisions are supported. An absence case instead requires `absence-export` and owner `absence-review` before CSV export. For a smoke candidate, use `promote-preview` (one to five exact case IDs), review its new decision file and duplicate audit, then use `promote-import --confirm-owner`. An additive registry migration must be explicit in the preview and binds the new provenance hash. Promotion rechecks the actual smoke checkpoint and never rewrites it. Do not fill approval fields on behalf of an unreviewed owner.

## Local integration contract

The CLI uses the current DeepSeek config, client, rate limiter, retry coordinator, RunState and smoke CLI. It does not restore the older Groq files. The separate bulk checkpoint is under `evaluation/results/generation/bulk-5.2/` and reopens the existing smoke rate ledger; never create a second ledger or reset usage.

1. Reopen the actual accepted smoke checkpoint and its existing organization/account ledger. Create a separate bulk checkpoint with the same live ledger and the reviewed input/config fingerprint. Do not reset usage; if the policy has changed, implement explicit migration before dispatch. Construct `BulkSession(state, owner_id=...)`. Retain the offline verified base builder and artifacts.
2. `state.start_run(run_id, split=...)`; `session.bind_batch(run_id, plan, auth, smoke_report, base_builder=..., base_artifacts=..., smoke_state=...)` checks actual smoke checkpoint and ledger, approved slots, batch cap, dev-before-test, and replacement slots. The current core assumes one local orchestrator process. The complete local CLI must prevent concurrent commands during batch setup/review and forbid dispatch outside this session.
3. `session.prepare_slot(slot_id, plan, auth, smoke_report, base_builder=..., base_artifacts=..., smoke_state=...)` creates a candidate operation. `session.make_attempt_gate(...)` creates the guard; pass `read_current_authorization` as a function re-reading the private authorization file. The reviewed DeepSeek adapter MUST call `gate.check(package)` immediately before **every** SDK/HTTP attempt (including retries), after RateLimiter reservation. Do not reuse the smoke adapter's hardcoded run/operation checks; do not skip authorization or enable automatic SDK retry. The core intentionally does not implement or expose live transport. Confirm actual client request serialization matches the authorized prompt/model/settings; bind provider request hash and verify actual metadata through existing RunState.
4. Use existing `state.execute(operation_id, coordinator)` only through the reviewed guarded adapter, with explicit live confirmation. Use `session.assemble_saved(operation_id, absence_check=...)` for saved DTOs. Resume `ready`/`paused` only after repeating current authorization checks; never replay `pending_review` or `bulk_approved`. For in-flight crash, use existing explicit `recover_unknown` flow; no silent retries. Reuse one ledger across all runs, including smoke. Close a failed batch only using `close_failed_batch(confirm_owner=True, notes=...)`; unresolved work cannot be discarded.
5. Export via `session.export_review(path)` into the checkpoint's private directory. Excel CSV uses M4.6 encoding, escaping and fields. Complete all decisions; approvals require all checks, revisions/rejections require rationale. `preview_import(path)` re-audits just the subset marked approved plus all previous approvals and pilot. Review that report, adjudicate flagged pairs through M4.5, and call `import_review(path, confirm_owner=True, review_sha256=..., approval_audit_sha256=..., adjudications=...)`. Only approved records enter quota. `revise` retains the old record and requests a replacement, not in-place editing. Replacement slots have priority; if a slot reaches its attempt cap, stop and resolve through a reviewed policy change (do not reset the ledger). For planned batches use `status`, `unavailable_slots`, and approved selection history to avoid already-filled slots; the offline planning CLI itself does not load bulk state.
6. Explicit smoke promotion uses `session.promote_smoke(...)` with a freshly checked actual smoke checkpoint snapshot hash, selected case IDs (<=5), owner decisions bound to the newly computed quality audit, and compatible provider/model/schema. Reuses `finalize_live_batch`, validates prior approvals and writes the promotion atomically to the bulk checkpoint. It does not rewrite smoke records or export JSONL. Promotion and new bulk cases for a slot are mutually exclusive. An additive fixture overlay can be migrated only with explicit notes and a new owner-reviewed provenance hash; other registry changes are rejected.
7. Complete local integration tests: actual DeepSeek serialization, request hash binding, per-attempt reservations/retry, revoked authorization, pause/resume, same ledger across runs, mixed review with original-source validator, independent review, rejection/replacement, smoke promotion and held-out separation. Run full regression suite. No live generation until these checks pass and the owner confirms verified rights, limits and costs. The default knowledge-only smoke coverage gap must be acknowledged and scenario diagnostic separately reviewed; it is not evidence of actual robustness coverage.

No final release is produced. Keep all private checkpoints, fixture overlays, CSV, evidence, prompts, authorizations, reports and held-out content outside public Git.

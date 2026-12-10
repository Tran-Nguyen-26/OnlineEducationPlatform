# Milestone 4.7 — Controlled live smoke test

## Scope and migration

This milestone provides an offline-reviewed, explicitly authorized live smoke path, not a bulk-generation release. The default plan is 10 distinct Development slots across the three courses (six grounded knowledge categories), at most 5 pending cases per review batch. It uses the existing one-candidate request, retry, rate, token and cost caps. The default selector restricts spans to at most 1,100 characters to fit the configured 40,000-token run budget; the preflight recomputes feasibility for the actual pool. Retry reservations can still exhaust that cap. Do not increase budgets or reset usage merely to force completion.

The DeepSeek run uses `--config evaluation/configs/generation-deepseek.yaml` and the separate ignored `evaluation/results/generation/live-smoke-deepseek/` namespace. Its owner-reviewed request spec supplies exact `pool_ids` per slot; the planner validates each span against the frozen pool, course scope, prompt profile and source hash, and binds the spec hash into the plan. The owner approved the ten planned requests and the clearance for 18 documents. The private DeepSeek report now records `smoke_passed`: ten attempted slots, ten owner-approved smoke candidates, zero unknown attempts, zero pending reservations and no ledger halt. Two candidates in batch 1 and two in batch 2 were revised locally before the owner approved their final hashes; the duplicate-source-span pair in batch 2 was reviewed as distinct. No smoke candidate has been promoted to the golden dataset. The Groq commands and results below remain the historical M4.7 record.

The four updated modules change the checkpoint code fingerprint. Preserve existing 4.4.7 mock checkpoints and their matching code snapshot; do not open them under the new code or delete them to bypass validation. No migration is included. New live state is isolated in `evaluation/results/generation/live-smoke-4.7/`. No real candidate counts toward the Golden Dataset or quota until a later dataset promotion step. No frozen data, fixture registry, or generation YAML needs to change.

Keep the entire live-smoke directory private and ignored by Git. Use an exclusive local operator and an organization dedicated to this run (no other traffic during the accounting period, including the preceding 24 hours). The local attestations are not independent proof of licensing, provider controls, account ownership, limits or actual pricing. Never attest to a condition you have not verified.

## 1. Verify installation and generate an offline plan

From `ai-tutor/`:

```powershell
uv run --group eval python -m pytest -q tests/evaluation/test_live_smoke.py
uv run --group eval python -m pytest -q tests/evaluation
uv run --group eval python evaluation/scripts/prepare_evidence.py --check
uv run --group eval python evaluation/scripts/smoke_generation.py plan
```

`plan` creates `plan.json` and an **unapproved** `authorization.json` in the private namespace; it does not load credentials or send requests. It refuses to overwrite an existing directory. The plan contains exact request recipes, source IDs and hashes. The default plan does not establish live performance on adversarial, ambiguous, isolation or unanswerable cases. Those remain covered by existing offline tests. An optional `plan --spec PATH` accepts a JSON array of ten explicit Development slot objects with optional `profile`, `language`, `difficulty`, `fixture_id`, `topic_hint`, `topic_reviewed` and `target_document_id`; use only reviewed public-safe hints, no private canaries. It must be chosen before creating state. Custom plans are subject to the same preflight and authorization.

## 2. Review before authorizing any external processing

Inspect every planned request (including its source spans) locally. For each recipe use `inspect_generation_prompt.py --slot-id ... --pool-id ... --profile ... --language ... --difficulty ... --show-prompt`, repeating `--pool-id` as needed and passing `--fixture-id` / `--topic-hint` when present. Match the returned `request_sha256` to the recipe. Keep console output private. Do not paste any prompt, key, or private document into public logs or external services.

Edit **only** `authorization.json` after reviewing:

- `owner_id`, `organization_label`, `approved`, `reviewed_at` (UTC ISO date).
- Every `document_clearance` entry: match its source hash, verify external processing is permitted, set `approved` and record a genuine `permission_basis`. Do not guess rights from a publicly accessible URL or from a license label.
- `reviewed_requests`: exact hashes of all reviewed plan recipes. Leave `plan_sha256` unchanged.
- Verify provider retention/data controls, applicable account terms, organization isolation, and use a dedicated project credential. Record `provider_data_controls_notes`, set the relevant confirmation flags only if true.
- Read the actual organization limits, including RPM/RPD/TPM/TPD and whether ITPM/OTPM apply. Set `account_limits_verified_at`, all `account_limits`, `optional_limits_confirmed`. `null` for ITPM/OTPM means confirmed not applicable, not unknown. Verify current prices per million tokens and `pricing_verified_at`. The runtime uses the higher of the verified price and existing conservative reference. The dates must be no older than 7 days for dispatch. Never use reference/mock limits in a real run.
- Keep `generation.yaml` and evidence pool unchanged. The authorized configuration is derived in memory and pinned to the reviewed plan and authorization bytes.

Provider references: https://console.groq.com/docs/rate-limits , https://console.groq.com/docs/models , https://console.groq.com/docs/your-data , and the actual authenticated organization settings. Documentation is not proof of your account's settings or rights to the corpus.

If any requirement fails, **stop**. No live API call is required to test preflight. An expired authorization blocks subsequent dispatch; local review/report remains available. Changing the authorization after initialization changes its fingerprint; do not edit or recreate the state to bypass it. A future reviewed migration is needed if the run expires or inputs change.

```powershell
uv run --group eval python evaluation/scripts/smoke_generation.py preflight
uv run --group eval python evaluation/scripts/smoke_generation.py init
```

A successful preflight checks the actual plan against the owner-attested limits, cost and no-retry token budget. Check `sdk_installed`; install the repository-compatible Groq SDK using your project's existing dependency policy if absent. The old `GroqClient.for_live()` remains blocked; only the controlled smoke path opens a real SDK client. `init` creates the independent SQLite checkpoint and rate ledger, no calls.

## 3. Dispatch exactly one candidate first

Set `GROQ_API_KEY` in the current process environment securely; never write it into authorization, config, or Git. Do not enable `GROQ_LOG`. Confirm that the credential belongs to the organization you attested. Run:

```powershell
uv run --group eval python evaluation/scripts/smoke_generation.py run --count 1 --confirm-live
uv run --group eval python evaluation/scripts/smoke_generation.py status
```

**Only the explicitly confirmed `run`/`resume` dispatches can incur API usage/cost.** All retries require a matching durable reservation, recheck authorization and artifact fingerprints, and use the official endpoint with SDK retries disabled. If the first candidate is structurally valid, run up to the remaining batch capacity (`--count 4` after one pending case). Never exceed 5 pending cases. For a paused operation, use the actual operation ID from status and `resume --operation-id ID --confirm-live`; respect the existing ledger/cooldown. `recover` is only for a verified stopped operation with no request in flight; do not reset the ledger or blindly resubmit ambiguous provider outcomes. Use `--help` for recovery arguments.

## 4. Audit and review locally

```powershell
uv run --group eval python evaluation/scripts/smoke_generation.py review-export --out batch1.csv --audit batch1-audit.json
```

Paths are relative to the private smoke directory. Review canonical content/evidence/policy/family/labels manually. Preserve immutable fields and hashes. Set `reviewer_id` to the exact owner ID, `decision` and nonempty `notes`. For approval set all five `*_checked` columns to `yes` only after doing the checks. Optional independent review columns are supported. If the audit needs duplicate adjudication, use the hash-bound decision JSON described in the M4.5/4.6 docs, with the same owner reviewer ID, and pass `--adjudications`. Do not approve an actual duplicate or ignore a blocking audit. Approval invokes the original Golden Validator contract for the reviewed smoke candidates and checks the earlier approved smoke inventory.

```powershell
uv run --group eval python evaluation/scripts/smoke_generation.py review-import --file batch1.csv --confirm-owner
```

This limited smoke review supports unanimous batch approve or reject; mixed decisions, automatic revision, and regeneration are not included. If a batch is not suitable, reject it and record why; a rejected plan cannot pass the strict 10/10 smoke gate. Do not turn a failed run into a pass by silently dropping cases. When the first batch is approved, repeat dispatch/review for the next batch. Use new export filenames. For custom absence scenarios, export the proposal with `absence-export --operation-id ID --out proposal.json`; inspect the full permitted scope locally and submit a JSON with the same operation ID, DTO and request hashes, exact checked document IDs, owner ID, notes and `decision: confirmed` or `rejected` using `absence-review --operation-id ID --file REVIEW.json --confirm-owner`. Do not infer checked IDs from the proposal alone.

## 5. Acceptance report

```powershell
uv run --group eval python evaluation/scripts/smoke_generation.py report --out smoke-report.json
```

`smoke_passed` requires all planned slots to be owner-approved, no pending reservation, no ledger halt. `smoke_not_complete` is not a pass. The report includes known tokens, conservative accounted usage/cost, unknown attempts, reservations, review counts and independent-review coverage. `live_api_calls: null` on aggregate usage deliberately means the ledger counts reservations, not independently confirmed provider executions; crashes may leave an ambiguous outcome. Compare usage with your provider dashboard. Do not treat smoke results as held-out evaluation metrics or a production quality certificate.

No live test was executed during this review. The transport in automated live-mode tests is mocked. Keep SDK keys, source excerpts, authorization JSON, checkpoint, usage ledger and candidate data out of Git. Real live acceptance remains outstanding until the owner completes the above procedure.

On this Windows repository, 30 live-smoke tests and all 632 evaluation tests passed with the `eval` dependency group; `prepare_evidence.py --check` passed for 270 slots and 3,241 spans. The default plan built 10 Development recipes from the current pool. A synthetic in-memory authorization and limit set passed the budget preflight; those values are test inputs, not verified account settings or document permissions. The private live-smoke directory did not exist at review time, and no live request was sent.

## Live execution update (2026-12-09)

After the offline review, an authorized request returned HTTP 404 because the adapter supplied `/openai/v1` in the Groq SDK base URL and the SDK appended the same prefix. That failed run, with a settled ledger and no pending reservation, is retained privately as `live-smoke-4.7-failed-404-20261209/`. A separate earlier retry run is retained as `live-smoke-4.7-retry1/` for audit. Neither directory is part of the active run.

The adapter now supplies the API origin; an offline SDK transport test verifies the resulting chat-completions URL. The current `live-smoke-4.7/` plan was regenerated with this code, and its ten request recipes and document hashes were checked against the owner-reviewed plan before transferring the owner's authorization. Preflight and initialization passed. The first five live candidates were generated and exported to private `batch1.csv` and `batch1-audit.json`. The automated audit reported `ready_for_human_review` with no issues, duplicate pairs or validation errors. Manual semantic review found errors in the directed-graph answer and prior-variance explanation, plus labeling and overlap concerns. The owner confirmed a unanimous batch rejection; `review-import` recorded all five as `smoke_rejected`, with zero owner-approved candidates and no pending reservation. This run cannot meet the 10/10 `smoke_passed` gate. The current live-smoke test suite has 31 passing tests.

After this rejection, generation prompt version `0.1.1` adds explicit checks for source prerequisites, directional procedures, variance terminology, coherent learning objectives and difficulty. The default selector now chooses easy or medium for direct factual slots. These changes alter the prompt and code fingerprints: do not reopen the rejected checkpoint or reuse its exact request authorization for a new live run. Plan and review the next requests under a new private namespace before dispatch. These controls reduce known error patterns but cannot establish semantic correctness without human review.

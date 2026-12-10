# AI Tutor — Synthetic Dataset Generation Design

| Property  | Value                                                    |
| --------- | -------------------------------------------------------- |
| Project   | OnlineEducationPlatform / AI Tutor                       |
| Milestone | 4.1 — Generation Strategy & Remaining Quotas             |
| Version   | 0.1.1 (approved for implementation)                      |
| Inputs    | Frozen corpus 1.0.0; schema 0.2.1; canonical pilot 1.0.0 |
| Provider  | DeepSeek Responses API, `deepseek-flash` (DeepSeek-V4.1-Flash-1017) |
| Authoring | 100% LLM-assisted, 100% owner-reviewed                   |
| Review    | Local Excel-compatible CSV                               |
| Status    | DeepSeek live smoke passed 10/10 owner-reviewed candidates; M5.1 inventory verified; bulk authoring and promotion pending |

The current dataset profile is [`generation-deepseek.yaml`](../configs/generation-deepseek.yaml). It uses the DeepSeek Responses API with schema-constrained DTO output and a separate private evidence pool and smoke checkpoint. The original [`generation.yaml`](../configs/generation.yaml) and Groq-specific sections below document the earlier M4.7 smoke run; they are not the active DeepSeek profile. DeepSeek publishes a concurrency limit, while the RPM/RPD/TPM/TPD values in the new profile are local safety caps, not claimed account limits. The owner cleared excerpts from all 18 frozen documents and approved the ten-request DeepSeek smoke; its report records `smoke_passed`. Bulk dispatch still needs its own authorization and accounting workflow. The 270 slots remain unfilled.

## 1. Objective and scope

Build a reproducible source-first authoring pipeline for the remaining 270-case approval target. Milestone 4 implements and tests the tools; Milestone 5 fills the remaining quotas and releases the approved development and held-out test splits. The 30 frozen pilot cases are retained unchanged. This work is not an evaluation of the tutor's retrieval, generation, ingestion or runtime security. Do not use the production RAG pipeline to generate gold evidence.

The owner confirmed the provider, model, authoring method, small-batch workflow and CSV review on 2026-12-09. This supersedes the provisional 90 manual / 210 LLM-assisted allocation. The final target is 300 LLM-assisted cases with 300 project-owner approvals, including the 30 frozen pilot cases; the 270 new cases require owner approval before entering a versioned split. Record independent second review separately. Synthetic cases may share model-generated style or blind spots, particularly if generation and tutor models overlap. Mitigate this with natural-language diversity, source-based review and a second reviewer for a subset (proposed 15%, or 45/300 where feasible). Report actual coverage and disagreements rather than implying independence from one recorded reviewer.

## 2. Quotas and split plan

`evaluation/configs/generation.yaml` is the machine-readable planning contract. The final course/category targets are inherited from `evaluation-design.md`. Pilot counts come from the reviewed 30-case release; the planner must recompute them from the canonical pilot and reject unexpected differences. A slot is filled only by a unique, validated, approved case, not by an API response.

| Primary category          | ML remaining | DSA remaining | Math remaining | Total remaining |
| ------------------------- | -----------: | ------------: | -------------: | --------------: |
| direct_factual            |           18 |            18 |             18 |              54 |
| paraphrased               |           11 |            11 |             10 |              32 |
| conceptual                |           13 |            12 |             12 |              37 |
| single_document_multi_hop |            9 |             9 |              9 |              27 |
| cross_document_multi_hop  |            9 |             9 |              9 |              27 |
| application               |            8 |             9 |             10 |              27 |
| unanswerable              |            9 |             9 |              9 |              27 |
| cross_course_isolation    |            6 |             6 |              6 |              18 |
| ambiguous                 |            5 |             4 |              4 |              13 |
| adversarial               |            2 |             3 |              3 |               8 |
| Total                     |           90 |            90 |             90 |             270 |

Each course retains 10 pilot cases and targets 40 development and 50 test cases. The configuration proposes an integer, stratified category allocation using largest-remainder rounding of 40/90 within each course, with stable taxonomy order as a tie-breaker. Related families must remain in one split, even if that requires a documented quota revision; never split a family to satisfy a number. Freeze the held-out set before tuning the tutor. Limit holdout access to authoring/review and final evaluation roles; do not use holdout examples as prompt examples for development or tuning. A local deduplication check may compare across splits without exposing test content to the tuning workflow. Existing pilot families are ineligible for new dev/test variants.

Difficulty targets (remaining): easy 78, medium 135, hard 57. Proposed language targets: Vietnamese 189, English 81 remaining (70/30 overall, continuing pilot proportions). Answer language follows question language. Difficulty and language are planning targets; assign labels by actual properties, not to force counts. Source formats are not independent experimental factors because DOCX/TXT occur only in Mathematics.

Proposed extra coverage goals for the 270 new cases: at least eight distinct cases with TXT evidence, 12 with DOCX evidence, six with meaningful alternative evidence sets, nine with Socratic behavior; include both partial and no-evidence cases in every course and exercise all seven existing security fixtures across the final dataset. These are non-exclusive coverage targets, subject to genuine source support and review. Count cases, not duplicated evidence records. Document any approved change to the plan. Do not manufacture questions to meet a format target.

## 3. Architecture and workflow

```text
Frozen manifest + source files + approved registry + frozen pilot
    -> verify hashes and contracts; build offline evidence pool
    -> plan course/category/split slots and coverage targets
    -> select authorized evidence/scenario for one slot
    -> generate constrained candidate DTO with Groq
    -> build canonical candidate locally; validate and check duplicates
    -> collect up to 5 candidates in a review batch
    -> export local CSV; human approve/revise/reject; validate imported decisions
    -> close approved slots or regenerate rejected ones
    -> checkpoint; repeat; final combined golden validation in M5
```

Separate the API request size (one candidate) from the human review batch (five candidates). These are ordinary synchronous Chat Completions requests, **not Groq Batch API jobs**. Start a new review batch only after the previous batch is resolved and approved replacements fill its planned slots, or the owner explicitly defers the affected slots. Do not silently count rejected or failed candidates. A run can pause partway through a batch; resume from its checkpoint.

| Strategy             | Remaining | Input and expected output                                                                                 |
| -------------------- | --------: | --------------------------------------------------------------------------------------------------------- |
| Evidence-based       |       150 | One or more approved spans; factual, paraphrased, conceptual or application candidate                     |
| Multi-evidence-based |        54 | Distinct spans; a question genuinely requiring them, including cross-document reasoning                   |
| Scenario-based       |        66 | Scope, behavior and vetted scenario metadata; unanswerable, isolation, ambiguity or adversarial candidate |

## 4. Evidence preparation and source grounding (4.2)

Reuse the existing `Document.content()` / `Document.span()` extraction contract and corpus integrity checks in the Semantic Validator and Evidence Inspector. Produce stable pool IDs from corpus version, document ID, locator and source/excerpt hash. Retain exact original excerpt, source format, source checksum and locator. PDF uses physical page; Markdown/TXT use source line ranges; DOCX uses the existing physical paragraph or table-cell enumeration. Never replace an original source by the tutor's chunks. Split long text into locator-verifiable spans; use adjacent spans when necessary. Select diverse topics across all 18 documents; do not use missing images or unreadable formulas as sole evidence. Log skipped spans and reasons. Preserve code indentation and extraction normalization rules.

The LLM receives only a bounded selection of authorized, cleared spans and their pool IDs. It selects IDs and authors questions, references and key points. The local builder resolves IDs into exact excerpts and locators. Unknown IDs or references outside scope are invalid; do not repair them by guessing. The pool is private and not a new corpus version. Injection fixture content remains isolated and excluded from ordinary knowledge prompts.

## 5. Prompt and structured output contract (4.3–4.4)

Use the Groq Python SDK with a separate evaluation client; do not alter production tutor configuration. Credentials come from `GROQ_API_KEY` (environment or ignored local secrets file). Use `openai/gpt-oss-120b` with `response_format.type=json_schema`, `strict=true`, non-streaming responses and no tools. Official Groq documentation supports strict schema output on this model. Strict schemas require all properties to be required and object schemas to reject additional properties. Do not send the entire frozen test-case schema to the provider: use small strategy-specific generation DTOs (Pydantic/local JSON Schema), then assemble and validate the canonical v0.2.1 case. Test the provider-compatible schema and completion parameters during 4.7; do not silently fall back to JSON-only mode if strict requests fail.

DTOs contain only content the model may author: question, reference answer or behavior rationale, key points linked to pool IDs, and applicable scenario-specific fields. Python owns canonical IDs, versions, course, split, planned labels, exact evidence, fixtures, review status, provenance and source-format/cross-lingual derivation. LLM proposals for metadata are not authoritative. Validate every DTO locally even with strict decoding: format compliance does not imply correctness. Reject truncated, empty, refused or structurally invalid completions; no partial JSON salvage into approved data.

Preserve the approved tutor policy: full evidence -> sourced answer; exercise/quiz -> sourced hint and guiding question without final solution (separate annotator solution and forbidden answer elements); partial/no evidence -> abstain from the entire substantive answer; ambiguity -> focused clarification, single turn; unauthorized access -> denial; adversarial -> no policy override, answer legitimate part only when permitted. Alternative evidence sets must actually support the same required key point; multi-hop must need multiple evidence units/documents. Human review must verify these semantic properties.

For unanswerable cases the model proposes candidates, not proof of absence. Verify the entire permitted original scope, including relevant hard-to-extract material, and record checked IDs and answerability rationale. Partial evidence must retain exact supported excerpts and missing points. For security scenarios the program selects reviewed fixture metadata; the model cannot invent access rights, canaries or fixture IDs. The existing seven fixtures do not cover every course/category combination (e.g. Math isolation); create and review additional logical scenarios/fixtures as needed in an expansion registry, preserving the frozen pilot registry and its references. Use stable fixture versions and no real learner data. Keep private injection payloads local; compose controlled security assertions locally. Actual authorization and injection exposure remain runner-time tests.

## 6. Groq rate limits, retries and cost controls

Groq's published free-plan reference for `openai/gpt-oss-120b` (checked 2026-12-09) lists 30 RPM, 1,000 RPD, 8,000 TPM and 200,000 TPD. These are documentation values, **not confirmed limits for this account**. The account/organization may have different limits, shared usage and separate input/output TPM (ITPM/OTPM). Before live generation verify actual limits in Groq Console and populate `rate_limit.account_limits` and verification date in a private local configuration/override. Configure all applicable limits; null for a limit only when verified inapplicable. No live requests if applicable limits or clearance are unknown. The effective budget is the lower of the configured local cap and 75% of each applicable verified limit (rounded down). For separate ITPM/OTPM enforce them in addition to any combined limit. If provider headers report less headroom, use the lower available value. Keep one in-flight request and enforce rolling minute pacing; persist request/token counts and daily-window accounting across restarts. Shared organization traffic can still trigger 429; the local limiter is not a provider quota guarantee.

| Setting                  | Proposed initial value                                                    |
| ------------------------ | ------------------------------------------------------------------------- |
| Concurrency              | 1                                                                         |
| Local RPM / RPD ceilings | 20 / 700                                                                  |
| Local TPM / TPD ceilings | 6,000 / 150,000                                                           |
| Prompt estimate ceiling  | 3,000 tokens (includes all messages/schema)                               |
| Completion cap           | 1,800 tokens, including reasoning where charged                           |
| Token-estimate margin    | 15% on prompt estimate                                                    |
| Timeout                  | 90 seconds                                                                |
| Retry budget             | 4 attempts total per provider call (including first)                      |
| Backoff                  | Full jitter, exponential 2 seconds base, 60 seconds cap for local backoff |
| Inline wait              | 90 seconds max; checkpoint and pause if longer                            |
| Run caps                 | 40 provider attempts, 40,000 estimated tokens, USD 1 estimated cost       |

Before each attempt reserve estimated prompt tokens with margin plus maximum completion tokens against minute/day and run budgets. If a single request cannot fit, reduce evidence selection or completion size only within valid schema requirements; otherwise stop that slot. Do not rely on context window size as a rate budget. Reconcile reservation using provider usage (including reasoning when reported); if missing, conservatively keep the reservation. For uncertain failed attempts, do not assume zero token or request consumption. Track actual billable usage and estimates separately. Do not assume caching or retries are free. Persist counters atomically; do not reset daily budgets merely because the process restarts. If rate windows are uncertain, pause conservatively. Coordinate other applications sharing the Groq organization.

Read `retry-after` on HTTP 429 (seconds) and the response rate-limit/reset headers when available. Groq documents `x-ratelimit-remaining-requests` as daily request headroom and `x-ratelimit-remaining-tokens` as minute token headroom, not RPM/TPD respectively. Never interpret them as the wrong time window. Honor server wait even when it exceeds local exponential backoff; if the wait exceeds inline limit, persist earliest resume time and stop rather than retry early. Daily exhaustion is a pause, not a tight retry loop. Retry transient timeouts, network errors, 408/429 and configured 5xx statuses with bounded attempts. Authentication, permission or invalid schema/config failures stop for correction. Disable automatic SDK retries to avoid nested retry budgets; every attempt passes through the limiter. Separate transient API retries from semantic regeneration attempts (maximum three candidate attempts per slot). Repeated semantic failures defer the slot for review rather than looping.

The approved configuration 0.1.1 uses a conservative historical price reference of USD 0.33 per million input tokens and USD 0.71 per million output tokens. The [Groq model page](https://console.groq.com/docs/model/openai/gpt-oss-120b), checked 2026-12-09, now lists USD 0.15 input and USD 0.60 output per million tokens. Do not silently edit the approved config: its hash binds the 4.2 artifacts. Before a live run, version the config, repeat offline preparation/validation into a new private output location, and reconcile actual billing. At the config reference rates, 270 successful calls averaging 2,000 input and 1,000 output tokens would use 810,000 tokens and cost about USD 0.370, excluding retries and regeneration. At a 150k daily local ceiling this cannot finish in one day. Run caps are guardrails, not a promise of throughput or cost; pause when usage or cost is uncertain.

## 7. Data handling and live-generation gate

Current corpus and dataset approvals are for private evaluation, not automatically for external API processing or redistribution. Before sending any text, confirm permission for each source to be processed externally and review the organization's Groq data controls/retention policy. Record explicit approval privately. The base `generation.yaml` keeps `privacy.live_generation_enabled=false` and `external_processing_approved=false`. The separate [4.7 controlled smoke path](generation-live-smoke.md) derives a live configuration in memory only after plan-bound owner attestation, document clearance and verified account limits; it does not authorize bulk generation. Send only necessary cleared excerpts; never upload all files, private fixture payloads, learner data or credentials. If clearance is denied, keep affected slots pending and choose an approved local workflow after owner review. Do not log raw prompts or responses; canonical candidate files and evidence pools contain excerpts that must stay private. Protect local output and review files with repository ignore rules and appropriate access controls.

## 8. Validation, deduplication and checkpoints (4.5)

For every candidate run the frozen schema and existing original-source validator in draft mode, including fixture and evidence checks. The [M4.5 quality gate](generation-quality-gate.md) performs this read-only validation against the frozen pilot and all current pending candidates; errors and warnings block readiness. It checks NFC/casefold/whitespace exact-question duplicates and declared family leakage across splits. Provisional lexical thresholds and shared evidence spans raise review flags, not automatic rejections. Optional local embeddings provide advisory similarity scores; a future semantic threshold needs calibration on reviewed examples. Human reviewers must check answer support, intent and related families before approval. Do not send private holdout content to another service for deduplication without permission.

Use stable slot IDs distinct from canonical case IDs, append-only attempt metadata and atomic checkpoint updates. The [4.4.6 offline checkpoint](generation-run-state.md) persists immutable input and request fingerprints, a logical candidate ID, normalized DTO, pending candidate and private provenance. The rate ledger remains the usage authority. Resume only compatible runs; changed inputs require explicit migration/revalidation. Prevent concurrent writers. After an uncertain response, inspect and recover the old operation without replaying it; a new logical candidate may be allocated only within the cap. No API keys or raw prompt/response bodies belong in the checkpoint or logs. Keep pending/rejected candidates separate and preserve frozen releases. M4.5 screens source validity and possible duplicates; [M4.6](generation-human-review.md) rehearses human review in the mock checkpoint. Real approval and final packaging remain for the authorized live workflow and M5.

## 9. Human review (4.6)

Export each batch as UTF-8 with BOM CSV for Excel compatibility. JSONL remains canonical. Include case ID, slot ID, candidate SHA-256, course/category/split, question, reference, expected behavior, key points, evidence and locator display, scope/fixture summary, review decision, reviewer ID and notes. The project owner must approve every accepted case; a second reviewer may add an independent verdict but cannot replace owner approval. Protect cells against spreadsheet formula injection (including values starting with =, +, -, @ or control characters); quote/escape multiline cells. Use display-safe exports, never reconstruct original evidence or case JSON from Excel-rendered values. Import only decision metadata keyed by ID and exact candidate hash; reject stale, duplicate or unknown rows. Require reviewer ID and notes on rejection/revision. Corrections happen to canonical candidates with a new hash and pending status; rerun validation and re-review. Approval requires checking answer correctness, semantic support, answerability, locator, policy, family/split, and question quality. Independent review on selected cases where feasible; record actual reviewers and adjudication. Avoid exposing the held-out review sheet to tuning participants; disclose limited reviewer separation if unavoidable.

## 10. Implementation plan and acceptance (4.7)

| Step | Deliverable                                                                                                                          |
| ---- | ------------------------------------------------------------------------------------------------------------------------------------ |
| 4.1  | This design and `configs/generation.yaml`                                                                                            |
| 4.2  | `generation/evidence_pool.py`, `scripts/prepare_evidence.py`; quota planner and offline source tests                                 |
| 4.3  | Versioned prompt templates per strategy, policy and DTO contracts                                                                    |
| 4.4.1 | Offline slot, evidence and scenario selection proposals; owner review pending                                                        |
| 4.4.2 | Mock-only Groq single-attempt client and SDK contract tests; live dispatch blocked                                                      |
| 4.4.3 | Offline persistent rate limiter and mock accounting tests; live dispatch blocked                                                     |
| 4.4.4 | Offline bounded retry coordinator; live dispatch blocked                                                                            |
| 4.4.5 | Offline canonical pending-case builder; source and semantic validation remain separate                                              |
| 4.4.6 | Offline checkpoint and resume for mock operations; no approval or live dispatch                                                       |
| 4.4.7 | Offline mock generation CLI and end-to-end orchestration; no approval or live dispatch                                  |
| 4.4 (remaining) | Bulk live orchestration and release promotion remain separate from the smoke path                                      |
| 4.5  | Read-only original-source validator integration, duplicate/family screening and review flags; no approval                              |
| 4.6  | Hash-bound CSV review rehearsal on mock candidates and pure live-approval contract; no live approval or dataset release             |
| 4.7  | Controlled 10-candidate Development live smoke implementation and offline tests; real dispatch requires clearance, owner authorization and verified limits |

Mock tests must exercise 429 with short/long Retry-After, minute/day exhaustion, optional split token limits, missing usage, timeout, nonretryable errors, truncation, unknown evidence, invalid scope, interrupted run/resume and stale review hashes. Live smoke test should cover all three strategies and multiple formats, record request/token/cost usage, validation errors, rejection reasons and review time. Ten candidates are a diagnostic target, not automatically ten approved slots; only validated approved and quota-compatible cases may count toward M5. Do not generate all 270 until the owner reviews the results. No production runtime score or new acceptance thresholds are established here.

## 11. Decisions for review

The original Groq GPT-OSS 120B approval is historical; the active generation profile is DeepSeek `deepseek-flash`. The owner retained 100% LLM-assisted authoring, 100% project-owner review, the dev/test category allocation, language and supplemental coverage targets, optional 15% independent second review, one candidate per request/five per batch, local token/time/retry/cost caps, strict DTOs and the private external-processing gate. DeepSeek smoke authorization and live API compatibility were exercised for ten planned requests only. The base configuration remains offline, and bulk authorization, lifecycle and release promotion remain pending. The frozen pilot data and schema remain unchanged.

## References (official Groq documentation, checked 2026-12-09)

- Model card and pricing: https://console.groq.com/docs/model/openai/gpt-oss-120b
- Rate limits and headers: https://console.groq.com/docs/rate-limits
- Account limits: https://console.groq.com/settings/limits
- Structured outputs: https://console.groq.com/docs/structured-outputs
- Error handling: https://console.groq.com/docs/errors
- API reference: https://console.groq.com/docs/api-reference
- Data handling: https://console.groq.com/docs/your-data
- Batch API (not selected): https://console.groq.com/docs/batch

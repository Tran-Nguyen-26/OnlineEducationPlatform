# AI Tutor — Generation Retry Coordinator (Milestone 4.4.4)

**Implementation version:** 0.1.0; gated live-smoke use added in 4.7
**Configuration:** generation.yaml v0.1.1, approved for implementation
**Dependencies:** Prompt Builder (4.3), Groq Client (4.4.2), Rate Limiter (4.4.3). No new Python packages.
**Live generation:** the base configuration remains offline; only the separate, owner-attested [4.7 smoke path](generation-live-smoke.md) can dispatch after preflight.

## Responsibility and contract

The coordinator handles one logical provider request for an already selected PromptPackage. It neither selects new evidence nor regenerates a candidate, constructs canonical cases, approves them, or manages batch releases. `GroqClient.generate()` remains a single-attempt adapter with SDK retries disabled. The shared `RateLimiter` owns admission, accounting and persistence.

```text
preflight request
  -> atomically reserve request, check per-request retry cap
  -> one provider attempt in the selected mock or gated live-smoke mode
  -> success: settle actual or reserved usage -> succeeded
  -> classified failure: settle usage and cooldown in one transaction
      -> candidate error: candidate_rejected
      -> non-transient error: fatal
      -> exhausted per-request attempts: retry_exhausted
      -> transient error: ask limiter for eligibility again
  -> limiter blocks: short bounded wait, or return paused/run_exhausted/impossible
```

Every invocation accepts an existing `run_id` and a `PromptPackage`. Each reservation has a different attempt ID. All attempts (including unknown/recovered attempts) with the same run ID and exact package request hash count against the per-request cap. No automatic sleep or retry lives in the rate limiter or SDK. The coordinator uses wall-clock admission from the ledger and monotonic elapsed time for cumulative inline sleep measurement; tests inject a fake clock and sleeper. No actual wait is performed during the tests.

## Retry policy

| Setting                                                  | Default from approved configuration                  |
| -------------------------------------------------------- | ---------------------------------------------------- |
| Maximum provider attempts per exact request/run          | 4, including initial attempt                         |
| Retryable HTTP status codes                              | 408, 429, 500, 502, 503, 504                         |
| Retryable transport failures                             | connection error, transport timeout (no HTTP status) |
| Base / max local backoff                                 | 2s / 60s                                             |
| Jitter                                                   | full                                                 |
| Maximum cumulative inline waiting per execute invocation | 90s                                                  |
| Honor Groq Retry-After                                   | yes, numeric seconds on HTTP 429                     |
| Candidate attempts per slot                              | separate generation policy (not implemented here)    |

After failed attempt number `n`, local ceiling = `min(max_backoff_seconds, base_delay_seconds * 2**(n-1))`. Draw a uniform fraction in [0, 1] and multiply by that ceiling. For 429 with a valid numeric Retry-After, choose the maximum of that value and local jitter. Missing/malformed Retry-After falls back to jitter with a 1-second minimum (or the ceiling if lower) for 429. Do not clip a server wait to the local backoff cap. This implements Groq's documented numeric-seconds format, not generic HTTP-date parsing. See https://console.groq.com/docs/rate-limits and https://console.groq.com/docs/errors.

Do not sleep separately for local backoff and quota reset. Store the cooldown in the ledger and let admission combine it with provider header headroom, rolling minute/day budgets, per-run budgets and concurrency. If the required wait is longer than the remaining inline wait budget, or the limiter requests a daily-budget pause, return `paused` without sleeping. The inline budget is not a request timeout or whole-run wall time; provider calls still have their own timeout. Cumulative waiting restarts per invocation; the persisted cooldown and attempt count do not.

A transient failure on the final allowed attempt still records cooldown (including server wait) to protect other work sharing the ledger, but the coordinator returns `retry_exhausted` instead of sleeping. Nonretryable HTTP errors (including authentication, permission, invalid request, unknown status) return `fatal`. `invalid_dto`, `truncated`, `refused` and `empty_or_invalid_content` return `candidate_rejected`; a human or later regeneration policy must decide whether to change the request. Model mismatch and other unexpected completion/protocol errors are fatal. A response with an HTTP status outside the allowed retry list is not retried even if a transport error was reported while parsing it.

## Backward-compatible changes to Rate Limiter

The shipped `rate_limiter.py` is the 4.4.3 implementation with three additions:

1. `reserve_package(..., max_attempts_for_request=None)` and `reserve(..., max_attempts_for_request=None)`: optional atomic cap on reservations for an exact (run ID, request hash). Cap exhaustion returns `RateLimitBlocked(Decision('run_exhausted', ('request_attempts',)))`; coordinator maps this to `retry_exhausted`. Pending/integrity halt still takes priority.
2. `request_attempt_count(run_id, request_sha256)`: counts persisted reservations including prior and recovered attempts, for attempt numbering and reporting.
3. `settle(..., retry_delay_seconds=0)`: optional nonnegative finite delay persisted into existing `not_before` in the same transaction as accounting. The existing decision reason `retry_after` now represents the combined provider/local cooldown. No ledger schema or existing method behavior changes for callers that omit new arguments.

Apply the included patch instead of replacing your local rate limiter if you have modified 4.4.3. Review the changes first; never discard user changes. No modification to the client, configuration, source corpus, frozen pilot, or schema is required. The same ledger can be opened with unchanged RatePolicy; retry-policy changes must be tracked separately by the future run manifest. Existing 4.4.3 reservation accounting, unknown-usage behavior, usage-overrun halt, and atomic write rules continue to apply.

## Usage example (mock only)

```python
from evaluation.generation.llm_client import GroqClient
from evaluation.generation.rate_limiter import RateLimiter
from evaluation.generation.retry import RetryCoordinator

# config is the approved generation configuration; package comes from the selector.
# sdk_double must be a unittest.mock.Mock backed by offline responses only.
client = GroqClient.for_mock(config, sdk_double)
# Create once for a new mock ledger; thereafter open the existing ledger.
limiter = RateLimiter.open(config, ledger_path, use_reference_limits=True)
coordinator = RetryCoordinator(config, client, limiter)
outcome = coordinator.execute(run_id, package)
print(outcome.summary())  # safe metadata only, does not serialize DTO or prompts
if outcome.status == 'succeeded':
    dto = outcome.result.dto  # pending candidate input, not approved gold
```

## Outcomes and orchestration handoff

| Status             | Meaning / next action                                                                                                                                                           |
| ------------------ | ------------------------------------------------------------------------------------------------------------------------------------------------------------------------------- |
| succeeded          | DTO passed client validation; build a canonical pending case next; inspect ledger halt/usage state before further work                                                          |
| paused             | No eligible next attempt within current inline budget, a daily window or provider cooldown is active, or operator intervention is needed; preserve the run/package and decision |
| retry_exhausted    | All attempts for the exact request in the run have been consumed                                                                                                                |
| run_exhausted      | A run-level request/token/cost cap was reached                                                                                                                                  |
| impossible         | Single request reservation cannot fit even in an empty rate window                                                                                                              |
| candidate_rejected | Nonretryable content failure; separate regeneration/review policy                                                                                                               |
| fatal              | Nonretryable provider/protocol failure; correct cause before new work                                                                                                           |

The `RetryOutcome` includes the number of ledger reservations for the exact request, per-invocation `AttemptRecord` summaries, accumulated sleep, last local error kind, and any rate-limit decision. DTO content is accessible only through `result` and excluded from repr/summary. The rate ledger stores reservation/usage metadata, not raw provider responses or questions. Preflight failures, persistence failures, and unexpected exceptions propagate rather than returning a misleading success/terminal outcome. If an exception or interrupt occurs after reserve but before settlement, the reservation stays pending; recover only after confirming no request remains in flight. Missing usage retains the full reservation. A valid DTO whose reported usage exceeded its reservation is still a DTO result, but the ledger halts further admissions pending operator review. The ledger is conservative, not a substitute for provider billing or shared-organization visibility.

**Resume boundary:** retry count and cooldown survive restart with the same ledger, run ID, exact request hash and unchanged policies. The coordinator alone is not an idempotent job executor: calling `execute` again for an already successful/fatal/rejected request with unused attempts may invoke the provider again. The [4.4.6 checkpoint](generation-run-state.md) permits execution only for ready or paused operations and persists a candidate-operation ID so identical prompts can regenerate with separate retry caps while retaining shared run/account budgets. Do not create a new run ID or change a request hash to bypass caps. If a crash occurs after settlement but before DTO persistence, the outcome remains unknown; after verifying the old worker stopped, record abandonment and allocate a new candidate within the cap. There is no exactly-once remote guarantee.

## Local verification

From `ai-tutor/`, with dependencies and prior milestones installed:

```powershell
uv run --group eval python -m pytest -q tests/evaluation/test_retry.py
uv run --group eval python -m pytest -q tests/evaluation/test_rate_limiter.py
uv run --group eval python -m pytest -q tests/evaluation
uv run --group eval python evaluation/scripts/prepare_evidence.py --check
```

No additional dependencies, API keys or live configuration changes are needed. Reference account limits are mock-only. Retain `privacy.live_generation_enabled: false` and `external_processing_approved: false` until the separately reviewed live gate is implemented. Store all real local ledgers and outputs in ignored private paths.

## Verification in the current Windows working tree

- 60 new retry tests passed using mocked SDK responses, fake clocks and synthetic evidence; 130 retry/limiter tests passed together.
- 413 evaluation tests passed with the `eval` dependency group, including both Groq SDK MockTransport contract tests.
- No live API requests, no real sleeping, no external evidence transfer.
- `prepare_evidence.py --check` passed on the unchanged 270-slot/3,241-span artifacts. A date-format regression introduced while updating the limiter for 4.4.4 was corrected; its `YYYY-MM-DD` test now passes.
- A full local pipeline checkpoint/resume integration, actual account limits, approved external processing, provider SDK/API compatibility and candidate quality remain outside the scope of this milestone.

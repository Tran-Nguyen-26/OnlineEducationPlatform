# AI Tutor — Generation Rate Limiter (Milestone 4.4.3)

| Property         | Value                                                                |
| ---------------- | -------------------------------------------------------------------- |
| Status           | Mock accounting; gated live-smoke mode added in 4.7                   |
| Configuration    | Approved `evaluation/configs/generation.yaml` (0.1.1 contract)       |
| Provider         | Groq / `openai/gpt-oss-120b`; DeepSeek / `deepseek-flash`             |
| Input            | Existing `PromptPackage`, `AttemptMetadata`, `TokenUsage`            |
| Concurrency      | Groq: 1; DeepSeek: local cap 5; shared ledger per model/mode          |
| New dependencies | None                                                                 |

## 1. Scope and design

The current DeepSeek campaign uses `evaluation/configs/generation-deepseek.yaml` with `max_concurrency: 5`, local caps of 20 requests and 30,000 reserved tokens per minute, and the existing daily and run budgets. Five is a project cap, not a claimed account limit. Each reservation counts against the shared ledger before transport; the private Test runner serializes short ledger transactions while up to four independent batches make network calls concurrently. The earlier Groq setup below is historical and retains its one-attempt cap. Changing a cap requires a checksum-verified ledger and checkpoint migration rather than deleting accounting.

This component calculates admission decisions and persists accounting. It never calls Groq, sleeps, retries, generates cases, or authorizes external processing. `GroqClient.for_live()` remains blocked. The 4.4.4 coordinator validates requests before reservation, acquires a reservation before **every** attempt (including retry), settles each attempt and obeys pause decisions. The [4.4.6 checkpoint](generation-run-state.md) assigns stable operation IDs and preserves mock/live separation. The [4.7 smoke path](generation-live-smoke.md) opts into verified live mode only after separate owner attestation and preflight; these accounting tests authorize no request by themselves.

Use an exact timestamped attempt log (sliding windows, not a token bucket) because the benchmark has a small number of attempts and requires inspectable accounting. Count settled requests through a full rolling 60-second or 86,400-second window **after settlement**, which is conservative for long calls and uncertain failures. Pending reservations count immediately and block a new attempt until explicitly settled or recovered. The rolling 24-hour local cap is not a claim about the provider's reset schedule. Do not reset at local midnight. The provider may use different windows and shared organization traffic; 429 is still possible.

## 2. Policy and budget computation

`RatePolicy.from_config(config)` requires approved configuration, disabled live generation, concurrency 1, SDK retry count 0, all safety controls, positive core limits (`rpm`, `rpd`, `tpm`, `tpd`) and a quoted ISO verification date (`YYYY-MM-DD`). Optional verified `itpm` and `otpm` may be null if inapplicable. This first implementation intentionally refuses to infer missing core limits or assume an unlimited quota. If the actual account does not expose a core limit, revise the policy explicitly before live integration. `use_reference_limits=True` explicitly opts into **mock-only** reference limits instead of verified account limits; it does not update YAML or verify account quotas. Optional split limits can also be simulated in tests.

Effective limit for each applicable dimension:

```text
min(local_cap, floor(account_limit * safety_fraction))
```

If an optional applicable split limit has no local cap, use the safety-adjusted verified limit. With the reference values in 0.1.1, effective limits are RPM 20, RPD 700, TPM 6000, TPD 150000. They are not the account's verified limits.

Reserve `ceil(max(package_estimate, recomputed_estimate) * margin)` input tokens plus `provider.max_completion_tokens` output tokens. Apply request counts and separate input/output counts to every applicable constraint. For an estimate of 1560, margin 1.15 and completion cap 1800: reserve 1794 + 1800 = 3594 tokens. At a 3000 prompt estimate the maximum reservation is 5250. A request whose reservation cannot fit even an empty window is `impossible`, not an infinite wait. `reserve_package` mirrors the effective estimate from the 4.4.2 adapter; `client.build_request(package)` must precede it.

Run-level caps apply across all attempts for the same run ID, even after windows expire and the process restarts. Each attempt consumes one attempt and its **original reserved** total toward the estimated-token cap (40000 by default); settling does not refund this particular cap. The cost guard uses reserved input/output reference prices until known usage is available, then uses the reported usage; unknown failures retain their full reserved cost. Costs are integer nano-USD (1 USD = 1,000,000,000 nano-USD), calculated using `Decimal` and rounded conservatively. Pricing is the configured reference, not a verified bill. Known reasoning and cached token details are subsets of usage, not additional tokens. Count all prompt tokens, including cached ones, conservatively; do not assume cache hits, free calls or server-error refunds. No global spend ceiling across separate runs is implemented; run IDs must not be rotated merely to evade a run cap.

The configured 0.1.1 prices are conservative historical estimates. The [Groq model page](https://console.groq.com/docs/model/openai/gpt-oss-120b), checked 2026-12-09, lists USD 0.15 input and USD 0.60 output per million tokens. Keep the approved config unchanged while it binds the 4.2 artifacts; version and reprepare it before any live run. The limiter does not prove the provider's actual charges.

## 3. Lifecycle and decisions

```text
validate request locally
 -> reserve (atomically check all limits and write pending attempt)
 -> exactly one mock client.generate(package)
 -> settle(result.metadata OR AttemptFailure.metadata)
 -> caller decides retry, stop or proceed (4.4.4)
```

`check()` is a non-mutating preview, not permission to call the provider. `reserve()` repeats admission under the lock and returns a `Reservation` only after a durable write. It raises `RateLimitBlocked` carrying a `Decision` for other outcomes:

| Action          | Meaning                                                              |
| --------------- | -------------------------------------------------------------------- |
| `allowed`       | Sufficient local and known provider budget                           |
| `wait`          | Earliest locally eligible time is within max inline wait             |
| `pause`         | Daily budget exhausted, long wait, unresolved attempt or safety halt |
| `run_exhausted` | Run-level attempt, estimated-token or cost budget exhausted          |
| `impossible`    | Single request exceeds an applicable empty window                    |

`resume_at` is UTC Unix seconds; it is an earliest local eligibility time, not a promise that provider capacity will be available. The caller must recheck on wake/resume. The component never sleeps. Daily exhaustion always pauses, even if the remaining local interval is short. Where multiple windows block a request, use the latest of their earliest eligible times.

Settlement validates reservation identity, request hash, effective estimate, completion cap and mock mode. Known usage replaces reservation for window accounting and cost. Missing, zero or inconsistent total usage retains the entire reservation and remains separately identifiable as unknown. DTO failures may still have valid token usage and must be settled. If actual input or output exceeds the reserved amount, record actual usage and halt future admissions; do not erase the overrun. Reconcile the estimates and review policy before changing state. A timeout or crash is not proof of zero usage. Unknown usage is accounted using the estimate rather than a verified amount; the retry coordinator should pause for unresolved billing uncertainty when warranted.

## 4. Provider headers

Groq documents `x-ratelimit-remaining-requests` and `x-ratelimit-reset-requests` as **RPD**, and `x-ratelimit-remaining-tokens` and `x-ratelimit-reset-tokens` as **TPM**. Never map these to RPM/TPD. The adapter in 4.4.2 already filters headers. Parse composite duration strings such as `2m59.56s` and `7.66s`. The limiter stores observed headroom plus an expiry, subtracts each subsequent reservation, and uses it as an additional bound. While a previous snapshot remains active, merge conservatively using the lower headroom and later expiry; this may throttle more than necessary. Missing or malformed reset duration falls back to a full corresponding local window. Missing remaining values do not invent a new provider budget. If a reported provider limit implies a lower safety-adjusted cap than policy, halt for re-verification. These observations cannot measure unseen organization usage.

On status 429, persist a valid numeric `retry-after` in seconds as an earliest next-attempt timestamp. Honor the longest applicable wait, even above the local backoff cap. Missing/invalid Retry-After does not invent a wait; bounded exponential backoff, jitter and fallback for 429/network errors are the responsibility of 4.4.4. Do not retry directly from `GroqClient`.

Official reference: https://console.groq.com/docs/rate-limits (checked 2026-12-09); account-specific limits: https://console.groq.com/settings/limits. Check account settings before any live smoke test.

## 5. Persistence and recovery

Use a private ignored path, e.g. `evaluation/results/generation/rate-usage.mock.json`. Use exactly one path per organization/model/mode across all run IDs; separate mock data from any later live ledger. The code cannot identify an organization from an API key, and creating multiple ledger paths would defeat local accounting. Enforce one shared path in later orchestration. Do not commit ledger/lock/temp files. No excerpts, DTOs, credentials, response body, or raw prompt are persisted. Ledger contains request hashes, run/attempt IDs, accounting, status, timestamps, optional token details, policy fingerprint and header headroom (metadata only).

`RateLimiter.create` initializes a new ledger deliberately and rejects an existing one. `RateLimiter.open` requires an existing compatible ledger and refuses missing/corrupt or changed-policy state. Preserve the path and file on restart; do not create a new file to recover from errors. Write under an exclusive lockfile, flush and fsync the temporary file, atomically replace the state and fsync directory on POSIX. On Windows, sudden power-loss durability depends on the filesystem; do not treat this as a transactional distributed database. State checksum detects accidental corruption, not deliberate tampering. A backward wall-clock jump blocks admission; a forward system-clock change cannot be reliably detected by this offline design. Keep the clock synchronized. A stale lock requires operator inspection and confirmation that no writer is active before removal; the code does not auto-remove locks. File writes and lock access require a local filesystem with appropriate atomic/exclusive semantics.

A pending attempt survives restart and blocks further reservations, regardless of age. After verifying the previous worker/request has stopped, the operator can explicitly call `recover_pending(confirm_no_request_in_flight=True)`; this retains the full reservation and restarts its accounting window from recovery time. Never use this method just to clear an active request. Policy changes, usage overrun, and lower provider caps require an explicit state migration/reconciliation workflow; preserve the existing ledger and pause. No automatic clearing of halt flags or replay of an ambiguous request. Append-only attempt records are retained in the JSON envelope for this small benchmark; not designed for high-volume distributed use. The 4.4.6 checkpoint reconciles attempt identities and counts with candidate operations, but does not provide exactly-once remote execution.

## 6. Integration example (offline only)

```python
from evaluation.generation.llm_client import AttemptFailure
from evaluation.generation.rate_limiter import RateLimiter, RateLimitBlocked

# config, package, client are the approved config, PromptPackage, and test-only
# GroqClient.for_mock(...) from previous milestones.
# Choose create only for a new mock ledger; open for subsequent invocations.
limiter = RateLimiter.create(
    config, 'evaluation/results/generation/rate-usage.mock.json',
    use_reference_limits=True,
)
client.build_request(package)  # deterministic preflight before charging
try:
    reservation = limiter.reserve_package('mock-run-001', package)
except RateLimitBlocked as exc:
    decision = exc.decision  # caller controls wait/pause; no request sent
else:
    try:
        result = client.generate(package)
    except AttemptFailure as exc:
        limiter.settle(reservation, exc.metadata)
        # No retry here; 4.4.4 will own this decision.
    else:
        limiter.settle(reservation, result.metadata)
print(limiter.summary('mock-run-001'))
```

If an unexpected exception interrupts the attempt, leave the reservation pending; no blind refund. The example intentionally does not construct a real SDK client or catch all failures and continue. Never pass a network-capable SDK as a mock double.

## 7. Verification

```powershell
uv run --group eval python -m pytest -q tests/evaluation/test_rate_limiter.py
uv run --group eval python evaluation/scripts/prepare_evidence.py --check
uv run --group eval python -m pytest -q tests/evaluation
```

The suite uses fake clocks and temporary ledgers. It covers configuration, all six dimensions, exact window boundaries, simultaneous expirations, single-request impossibility, run caps, known and unknown usage, overrun, provider headers and Retry-After, restart, stale locks, clock rollback, checksum corruption, policy mismatch, duplicate settlement, atomic write failure, and four integration outcomes using the 4.4.2 mock client and real PromptBuilder. No network or real sleep. At the 4.4.3 checkpoint in this Windows working tree, 70 limiter tests and 353 evaluation tests passed with the `eval` dependency group; both Groq SDK MockTransport contract tests ran. `prepare_evidence.py --check` passed without rebuilding the 270-slot/3,241-span artifacts. Actual Groq account quotas, price charged, estimator accuracy, retry scheduling, document clearance and live compatibility remain unverified.

## 8. Next milestone

4.4.4 now provides the [offline retry coordinator](generation-retry.md): every attempt acquires and settles a reservation, uses full-jitter backoff, honors provider waits and returns pause/terminal outcomes without nested SDK retries. Candidate regeneration, checkpointing and live privacy/account gates remain separate. Live mode stays disabled.

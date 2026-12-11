# AI Tutor — Groq generation client (Milestone 4.4.2)

> Historical contract for the offline dataset-authoring client. Its mock-only restriction applies to this authoring component, not to the production chat provider adapter. The approved dataset and current DeepSeek/Groq runtime comparison are in [the evaluation index](../README.md).

| Property      | Value                                                       |
| ------------- | ----------------------------------------------------------- |
| Version       | 0.1.0                                                       |
| Configuration | generation.yaml v0.1.1, approved_for_implementation         |
| Model         | openai/gpt-oss-120b                                         |
| Contract      | PromptPackage → validated Generation DTO + attempt metadata |
| Execution     | Mock-only; live dispatch disabled                           |

## Scope

Implement the single-attempt Chat Completions adapter. It consumes the existing PromptPackage from the selector and uses `validate_output()` from 4.3. It does not select evidence, approve cases, assign canonical IDs, write candidates, perform retry/backoff, reserve rate budgets or reconcile counters. A syntactically valid DTO is not an approved or semantically verified benchmark case. Do not change the frozen corpus, pilot, registry or schema.

## Public interface

- `GroqClient(config).build_request(package)` builds the SDK argument dictionary offline; it contains source excerpts, so do not print or persist it to routine logs.
- `GroqClient.for_mock(config, sdk_double).generate(package)` invokes one SDK-shaped mock, checks response status/finish/content and validates the DTO. The mock is a unittest.mock test seam, not a privacy or authorization mechanism. Only pass an offline double (or an SDK explicitly bound to HTTP MockTransport with a dummy key). Never wrap a network-capable client.
- `GroqClient.for_live(config)` and `GroqClient(config).generate(...)` without an injected mock raise `LiveGenerationBlocked` unconditionally. No API key is read and no real SDK is constructed. Enabling YAML flags alone cannot enable live dispatch. Real SDK construction must be introduced behind the integrated authorization/reservation path in a later milestone.
- `GenerationResult.dto` holds private candidate content; `.metadata` and `.summary()` expose metadata without the DTO or raw content. `AttemptFailure` carries a stable error kind, retryability classification and attempt metadata. Configuration errors occur before dispatch and are not provider attempts.

## Request

Use non-streaming `chat.completions.with_raw_response.create`, strict generation DTO JSON Schema, `n=1`, `temperature=0.2`, `reasoning_effort=medium`, `include_reasoning=false`, `max_completion_tokens=1800` and timeout 90 seconds from configuration. Do not add tools or fall back to JSON mode. SDK `with_options(max_retries=0)` disables hidden retries for every request. The model identifier and safety-sensitive flags are checked. Validate the response format, message roles, request fingerprint and prompt budget before dispatch; the heuristic estimate is recomputed rather than blindly trusting the supplied estimate. Request hashes distinguish the prompt package from the final provider argument dictionary (including sampling settings). This is not a cryptographic authorization boundary: PromptPackage must originate from the verified offline selector; the live layer must independently enforce scope/clearance and immutable request reservation.

The raw response wrapper exposes headers; `.parse()` returns the typed completion. Require exactly one assistant message with a normal stop and nonblank content. Reject refusals, truncation, unexpected model, tool calls or malformed output. Reuse `validate_output` for strict Pydantic parsing, duplicate JSON keys, evidence references and structural multi-hop checks. Do not salvage malformed JSON or automatically regenerate. Semantic review is still required.

## Usage and failures

Record prompt, completion, total, optional reasoning and cached prompt tokens, elapsed time, request/completion IDs, finish reason and allowlisted quota headers. Reasoning tokens are a subset of completion tokens; cached prompt tokens are a subset of prompt tokens. Do not add them again or assume a caching discount. Missing/inconsistent/zero-total usage returns `None`, not zero. Preserve usage on invalid DTOs or truncated completions; network and HTTP errors may have unknown consumption. The offline 4.4.3 limiter conservatively keeps the reservation when usage is unknown. A successful DTO with unknown usage is not permission for another attempt; the run orchestrator must reconcile or pause first.

Only status codes explicitly configured for retry (408, 429, 500, 502, 503, 504) and configured transport timeout/connection errors are classified retryable. Authentication, permission, invalid requests and unknown errors fail closed. Invalid DTOs are separate candidate-quality failures, not transient provider retries. The adapter never sleeps or retries. Retry-After and rate/reset headers are passed through as metadata; interpret their windows, scheduling and accounting in 4.4.3–4.4.4. Do not infer remaining RPM from daily-request headers. Header filtering currently retains the documented combined-limit headers and numeric/duration values; account-specific split limits will be managed by the limiter. No raw provider exception text/body, prompt, reasoning text, key or response is logged. Keep metadata private too.

## Local verification

From `ai-tutor/`, sync the declared `eval` dependency group (including Groq SDK 1.7.0 in the current lockfile):

```powershell
uv sync --group eval
uv run --group eval python -c "import groq; print(groq.__version__)"
uv run --group eval python -m pytest -q tests/evaluation/test_llm_client.py
uv run --group eval python -m pytest -q tests/evaluation
```

Two contract tests use the real SDK over `httpx.MockTransport`, a non-routable `.invalid` host and a dummy key; they test SDK serialization and a 429 exception without internet calls. The SDK appends `/openai/v1` to the configured base URL, so the test supplies only the host origin. These tests must run with the `eval` group; a skipped contract test does not verify SDK compatibility. Do not set `live_generation_enabled` or expose API keys.

Verification at the 4.4.2 checkpoint in this Windows working tree: 62 client tests passed, including both SDK contract cases with Groq SDK 1.7.0, and 283 evaluation tests passed with the `eval` group. The first SDK contract run exposed a duplicated `/openai/v1` path in the test base URL; correcting the test origin made both cases pass. A separate offline integration check loaded the current prepared pool, selected `ML-DEVELOPMENT-direct_factual-001` and built a strict request with one evidence span and a 1,613-token heuristic estimate. These checks use synthetic candidate content and usage. They do not establish a reviewed question, live Groq request, billing, server-side schema acceptance or model quality. No actual Groq API calls were made.

## Handoff

4.4.3 provides [budget reservation and reconciliation](generation-rate-limiter.md) for RPM/RPD/TPM/TPD, optional ITPM/OTPM, run caps, header headroom and unknown usage. 4.4.4 adds a [bounded retry coordinator](generation-retry.md). The base `GroqClient.for_live()` remains blocked; the separate [4.7 controlled smoke path](generation-live-smoke.md) can construct an authorized live adapter only after document clearance, provider data-controls review, verified account limits and explicit dispatch confirmation. No live call was made by the 4.4.2 tests.

Official contract references (checked 2026-12-09):

- https://console.groq.com/docs/structured-outputs
- https://console.groq.com/docs/api-reference
- https://console.groq.com/docs/reasoning
- https://github.com/groq/groq-python (raw response, exception classes and retry configuration)

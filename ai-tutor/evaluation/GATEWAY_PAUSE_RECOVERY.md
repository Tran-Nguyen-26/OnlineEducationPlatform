# Public chat recovery during M7 pause — 05/12/2026

A repeatable local probe created one enrolled Student conversation in the
indexed RAG course through the public Gateway. It paused only the M7 API Docker
container, sent one JSON chat request with an idempotency key, waited 42
seconds, unpaused M7, retried the same key and removed the exact conversation.
The test uses a reviewed RAG question. It changes no course material.

| Check | Before gateway error-handler fix | After fix |
| --- | --- | --- |
| First send after ~42 seconds | HTTP 500 | HTTP 503 `SERVICE_UNAVAILABLE`, `Retry-After: 5` |
| Same-key replay after M7 resumed | HTTP 201 | HTTP 201 |
| M7 container after run | Running, healthy | Running, healthy |
| Exact temporary conversation after cleanup | 0 rows | 0 rows |

The first run exposed a gateway error mapping defect. Spring Cloud Gateway's
circuit breaker turns M2's HTTP 503 into `CircuitBreakerStatusCodeException`;
the error handler did not classify that exception and produced HTTP 500. It
now maps circuit-breaker 503/504 to the corresponding retryable gateway status.
The focused error-handler/config tests and full gateway suite passed. The
rebuilt local Gateway returned the expected 503 on the second pause probe.
A third probe explicitly asserted the public `Retry-After: 5` header and passed:
42.132 seconds elapsed, HTTP 503 `SERVICE_UNAVAILABLE`, then HTTP 201 on
same-key replay. Its exact test conversation was also removed.

The 42-second Docker pause interrupts the M2→M7 transport rather than making
M7 produce one continuous slow response. It therefore **does not verify** a
successful public chat lasting over 35 seconds. The separate runtime timer
test in `GATEWAY_TIMEOUT_RUNTIME.md` verifies that `aiTutorSend` itself can
wait 37 seconds, while an end-to-end slow success still needs a controlled
delayed responder.

To reproduce on the local stack with an enrolled demo Student, set
`AI_TUTOR_SMOKE_EMAIL` and `AI_TUTOR_SMOKE_PASSWORD`, then run from `ai-tutor/`:

```powershell
uv run --locked python -m oep_ai_tutor.evaluation.gateway_slow_smoke --course-id COURSE_UUID --question 'A reviewed question' --expected-initial-status 503
```

The script unpauses M7 in `finally`, soft-deletes the test conversation and
purges only its exact deleted row from local M7 so it does not consume a daily
question slot.

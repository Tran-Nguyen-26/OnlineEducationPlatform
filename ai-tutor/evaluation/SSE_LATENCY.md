# Public SSE first-delta checkpoint — 30 November 2026

The local gateway, Spring proxy and M7 streamed the ten reviewed PoC questions
against the existing course sources with Jina embeddings and Groq generation.
The runner created and deleted one conversation per question, retried its send
with the same idempotency key to check replay, and recorded elapsed time from
the public POST to the first `delta` and terminal `final` or `error` event. It
paused two seconds between questions. Raw per-case timing is ignored by Git at
`evaluation/runs/sse-latency.json`; no answer text or credentials are stored.

| Measure | Observed |
|---|---:|
| Public SSE questions attempted | 10 |
| Completed `final` events with cited answers | 2 |
| Terminal provider errors | 8 |
| First delta p50 / p95 among two completions | 4.501 / 6.332 s |
| Completion p50 / p95 among two completions | 4.514 / 6.349 s |

The eight failures were HTTP 200 SSE connections ending in `error`, not completed
answers. Safe M7 logs for repeated diagnostic calls identified Groq generation
`rate_limited`, upstream HTTP 429. A separate three-question diagnostic produced
two completed cited answers and one 429 terminal error. The p95 numbers above
describe only two completions and are **not** a reliable 10-question or
20-client latency result. First-delta p95 was above the proposed three-second
target even on those two completions. The provider account's exact quota and
steady-state performance were not established.

To repeat with a provider allowance suitable for ten paced completions, start
the local stack, set `AI_TUTOR_SMOKE_EMAIL` and `AI_TUTOR_SMOKE_PASSWORD`, and
run from `ai-tutor/`:

```powershell
python -m oep_ai_tutor.evaluation_sse_latency --count 10 --pause 2
```

The report separates `final` from terminal `error`; only completed turns enter
the latency percentiles. Use a new output path when retaining multiple runs.

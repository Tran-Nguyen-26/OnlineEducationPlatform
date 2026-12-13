# Twenty-call provider concurrency diagnosis — 11/12/2026

## What the earlier result measured

The older public 20-chat test used **Jina query embeddings and Groq generation**. Only one send completed; safe logs classified 11 Jina 429s and eight Groq 429s. That result cannot be attributed to DeepSeek. The current local `ai-tutor-api` container is configured for Jina embeddings and DeepSeek `deepseek-flash` generation.

## Direct provider probe

`evaluation/scripts/probe_direct_concurrency.py` launched 20 simultaneous calls to each production provider adapter using one question from the frozen development set. It saved timings, provider usage and safe error categories in ignored `evaluation/results/integration/direct-provider-20-*.json`. The same account, Jina query task and DeepSeek prompt were used across repeats. No prompt, source excerpt, answer or credential is written to the report.

| Stage | Simultaneous callers | Successes | Errors | Successful-call p95 |
| --- | ---: | ---: | --- | ---: |
| Jina query embedding, no local gate | 20 | 7 | 13 HTTP 429 | 0.777 s |
| DeepSeek Flash generation | 20 | **20** | 0 | 2.248 s |
| Jina query embedding, 5 in flight | 20 | 14 | 6 HTTP 429 | 1.529 s |
| Jina query embedding, 2 in flight | 20 | **20** | 0 | 3.539 s |

The measured bottleneck in this session is the **embedding stage**. DeepSeek completed all 20 direct calls. A process-local two-slot gate now queues Jina query embeddings briefly, with a five-second maximum wait, before sending them upstream. The direct 20-call repeat passed after that change. Focused embedding and load-runner tests passed 17/17.

The local `ai-tutor-api` image was rebuilt with this gate. The container reported healthy, `/readyz` returned HTTP 200, and the running process reported two Jina query slots.

This is a mitigation for the measured burst, not a provider entitlement or an end-to-end chat result. The gate is per M7 process; multiple replicas or other users of the same Jina account could still trigger 429. Jina's API documents separate concurrency, request and token rate-limit errors; the adapter's safe category currently records the upstream HTTP 429, not the provider's detailed limit code. [Jina API limits](https://api.jina.ai/docs) · [DeepSeek concurrency limits](https://api-docs.deepseek.com/quick_start/rate_limit/).

## Remaining public-path gate

The current session has no `AI_TUTOR_EVAL_EMAIL` or `AI_TUTOR_EVAL_PASSWORD` configured, so the public Gateway → core LMS → M7 20-chat runner could not be repeated without an authorized evaluation learner. The N1 acceptance box remains open until a fresh public run measures 20 committed responses, p95 end-to-end latency, quota behavior and cleanup. Direct provider p95 values must not be added together as a public-chat percentile.

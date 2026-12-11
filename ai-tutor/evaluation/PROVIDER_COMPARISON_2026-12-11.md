# AI Tutor generation provider comparison — 11/12/2026

## Decision

Keep **DeepSeek `deepseek-flash`** as the default generation provider. On a paired 27-case development sample, Groq `openai/gpt-oss-120b` matched one more expected answer/abstain/clarify status, but DeepSeek produced fewer unsupported answered responses, covered more reference key points, used fewer output tokens, and had lower measured generation latency and projected cost. Groq required retries for two first-pass provider errors at the paced rate used here. This small diagnostic does not establish that one model is universally better; both adapters remain available.

## Controlled comparison

The 27 cases were chosen deterministically, up to three per `(question_type, expected_behavior)` bucket, from the approved 120-case dev split across three courses. Each model received the same frozen Jina 1024-dimensional embeddings, 3000/300 chunks, course-scoped top-8 retrieval at threshold 0.15, 3000-character excerpts and production prompt. Both used the same offline generation runner and citation/status checks. Access-control and injection fixtures were excluded because the offline runner bypasses the public route. The outputs, settings, hashes, latency, token counts and error types are saved locally in ignored `evaluation/results/generation_eval/provider-*-dev*.jsonl`; the reproducible aggregate is `evaluation/results/cost/provider-comparison-2026-12-11.json` from `evaluation/scripts/summarize_provider_comparison.py`.

| Measure | DeepSeek Flash | Groq GPT-OSS 120B |
| --- | ---: | ---: |
| Expected status matches | 25/27 | **26/27** |
| Answered | 19/27 | 21/27 |
| Grounded among answered (model judge) | **18/19** | 18/21 |
| Complete key points among answered (model judge) | **14/19** | 13/21 |
| Socratic compliant among answered (model judge) | **15/19** | 13/21 |
| First-pass provider errors | **0/27** | 2/27 |
| Errors after paced retries | 0/27 | 0/27 |
| Provider-reported input / output tokens | 73,989 / 5,406 | 75,356 / 12,221 |
| Generation-call p50 / p95 | **1.184 / 3.242 s** | 1.633 / 4.379 s |
| Projected peak cache-miss generation USD/1,000 | **$1.0624** | $1.2424 |

Twenty-four cases had a correct status with both providers. Groq alone answered two answerable cases for which DeepSeek unnecessarily clarified. DeepSeek alone clarified one ambiguous case for which Groq abstained. Status matching does not prove factual accuracy: the same judge found three ungrounded Groq answers versus one DeepSeek answer. The judge was DeepSeek, so its verdict may favor itself; independent blind human review is needed before treating those quality differences as a release gate.

Groq was paced at **22 seconds between calls** on one worker because its first faster trial encountered rate limits; this delay is excluded from per-call latency above and materially reduces throughput. Two calls still failed on the first pass with `GenerationProviderError`. One failed again on the first retry with a recorded `rate_limited` category, then both completed after further pacing. DeepSeek used four workers without an artificial inter-call pause. Thus the latency and reliability comparison describes the available account and runner settings, not a matched-throughput provider service-level comparison. Actual Groq account limits and paid-tier behavior must be measured separately.

The cost projection uses provider-reported tokens and published peak cache-miss prices: DeepSeek Flash **$0.30/M input + $1.20/M output** and Groq GPT-OSS 120B **$0.33/M input + $0.71/M output**. DeepSeek's 55.8% lower output-token total offsets Groq's lower output-token unit price in this sample. The computed Groq estimate is about **16.9% higher** per 1,000 questions. Prices can change; account-specific caching, off-peak DeepSeek rates, failed-call billing, embeddings, storage and infrastructure are excluded. [DeepSeek pricing](https://api-docs.deepseek.com/quick_start/pricing/) · [Groq model pricing](https://console.groq.com/docs/model/openai/gpt-oss-120b) · [Groq rate limits](https://console.groq.com/docs/rate-limits).

## Limits and follow-up

This is a development sample, not the locked 150-case test set or public-path load test. The 27 cases are too few for a robust provider ranking, and the judge is not independent. Production endpoints, network location, concurrency entitlements and caching can change latency and cost. The decision keeps the measured lower-cost, lower-latency, more complete provider as default while retaining Groq as an operator-selectable adapter. Re-evaluate on a larger blind reviewed paired holdout and matched account tiers before changing the default.

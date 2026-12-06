# Token-volume checkpoint — 30 November 2026

The saved ten-case strict-prompt probe records Groq's reported usage for nine
completed calls. One provider failure has no usage record and is excluded from
the per-question averages. This probe used a candidate prompt against saved
current passages; it is **not** a production end-to-end cost baseline.

| Measure | Nine completed calls |
|---|---:|
| Input tokens total / mean / median | 24,513 / 2,723.7 / 2,895 |
| Output tokens total / mean / median | 3,220 / 357.8 / 352 |

At an explicit planning assumption of **ten questions per student** for the
chosen period, linear volume forecasts are:

| Students | Questions | Input tokens | Output tokens |
|---:|---:|---:|---:|
| 100 | 1,000 | 2,723,667 | 357,778 |
| 500 | 5,000 | 13,618,333 | 1,788,889 |
| 1,000 | 10,000 | 27,236,667 | 3,577,778 |

These are generation-token volumes only. They exclude embedding calls,
indexing, failed-call billing, storage, network and infrastructure. They do
not incorporate growth in conversation history or different course material.
The provider account's actual invoiced price and request allowance were not
verified, so no dollar cost or 20% savings is claimed. The ten-case SSE run
also hit generation 429 on eight attempts; its low completion rate makes it
unsuitable for cost extrapolation.

## Stored chat usage snapshot — 2 December 2026

Run `uv run --locked python -m oep_ai_tutor.operations.usage --days 30` with the M7 database URL set. The command reads only model names and aggregate token counts; it does not read message text or Student IDs. For a model-specific generation estimate, supply `--model`, `--input-usd-per-million`, and `--output-usd-per-million` using confirmed rates. On the local demo database after V4–V6 migrations, the 30-day snapshot contained 100 historical assistant turns, all with NULL token usage and model. These predate usage persistence; their cost cannot be inferred from this report. Indexing, embedding, actual billing and 20% savings remain unmeasured.

## Public rate reference checked 1 December 2026

Groq's [supported-model list](https://console.groq.com/docs/models) lists
`openai/gpt-oss-120b` at USD 0.15 per million input tokens and USD 0.60 per
million output tokens. Applying those public list rates to the nine completed
probe calls gives **USD 0.005609 total**, or **USD 0.6232 per 1,000 equivalent
questions** at the same mean usage. This is a list-rate illustration, not an
invoice or a production cost estimate. Prompt-cache discounts, taxes, plan
terms and failed-call billing have not been reconciled. Groq's
[rate-limit guide](https://console.groq.com/docs/rate-limits) says exact limits
are account-specific; its public free-plan table lists 30 requests/minute and
8,000 tokens/minute for this model. The observed HTTP 429s require checking the
actual account limits before a 20-client availability target can be claimed.

Jina's [hosted embeddings page](https://jina.ai/embeddings/) lists free,
paid and premium rate limits of 100/500/5,000 requests per minute and
100,000/2,000,000/50,000,000 tokens per minute. Its published license FAQ
says commercial use through the hosted API is covered by its service terms
without a separate model license; self-hosting CC BY-NC model weights for a
commercial service requires a commercial license. The current account's
embedding price and token usage are still missing, so indexing and query
embedding costs remain unpriced.

The reproducible calculator reads the ignored raw provider-usage report:

```powershell
python -m oep_ai_tutor.evaluation.cost
```

It accepts `--questions-per-student` and both
`--input-usd-per-million` / `--output-usd-per-million` when a verified rate
for the exact model and account is supplied. Monetary output remains null
without both rates. A production comparison still needs per-request usage
capture from the public chat path, embedding usage for a document sample,
an independently reviewed quality holdout, and a measured candidate that
reduces cost without weakening groundedness or recall.

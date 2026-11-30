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

The reproducible calculator reads the ignored raw provider-usage report:

```powershell
python -m oep_ai_tutor.evaluation_cost
```

It accepts `--questions-per-student` and both
`--input-usd-per-million` / `--output-usd-per-million` when a verified rate
for the exact model and account is supplied. Monetary output remains null
without both rates. A production comparison still needs per-request usage
capture from the public chat path, embedding usage for a document sample,
an independently reviewed quality holdout, and a measured candidate that
reduces cost without weakening groundedness or recall.

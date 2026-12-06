# N2 public hourly-limit load — 29/11/2026

After the earlier two 20-client N1 chat runs, the local demo Student had more
than 30 new chat keys within the rolling 60-minute window. With the new M7
hourly limit and core LMS 429 mapping deployed, the repeatable public-gateway
runner created 20 conversations, synchronized one send from each, and deleted
all 20 conversations. Its ignored raw report is
`evaluation/runs/n2-chat-hourly-limit-public.json`.

| Measure | Observed |
| --- | ---: |
| Concurrent clients / conversations created | 20 / 20 |
| HTTP 429 `AI_RATE_LIMITED` sends | 20 / 20 |
| HTTP 201 answers | 0 / 20 |
| Conversations deleted | 20 / 20 |
| Send duration range | 2.888–3.520 s |

The result verifies public behavior at saturation. The separate PostgreSQL
tests verify the exact 30/31 boundary, concurrent count, another user, expiry,
and same-key replay. This run does not test whether the Jina/Groq account can
serve 20 simultaneous allowed questions; the N1 load report documents provider
HTTP 429 failures under that condition.

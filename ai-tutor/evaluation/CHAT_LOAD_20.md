# N1 public chat load — 29/11/2026

The repeatable runner created 20 separate Student conversations through the
local public gateway, synchronized 20 message sends, and deleted all 20
conversations afterward. The course had 92 indexed chunks. All clients asked
the same in-scope Vietnamese question. The gateway, core LMS, M7, Jina and Groq
were real local/demo services; this run does not represent a larger deployment.

| Measure | Observed |
| --- | ---: |
| Concurrent clients / created conversations | 20 / 20 |
| Completed HTTP 201 answers | 1 / 20 |
| HTTP 503 message responses | 19 / 20 |
| Deleted conversations | 20 / 20 |
| Wall time including setup and cleanup | 22.216 s |
| HTTP 201 send time | 11.240 s (one sample; no meaningful p95) |

The public route maps embedding, generation and source-fetch failures to the
same `AI_PROVIDER_UNAVAILABLE` 503. The initial run preceded upstream failure
classification, so its exact cause remains unknown. After adding safe stage,
category and HTTP status logging, a second 20-client run observed:

| Follow-up measure | Observed |
| --- | ---: |
| Created / deleted conversations | 20 / 20 |
| Completed HTTP 201 answers | 1 / 20 |
| HTTP 503 message responses | 19 / 20 |
| Jina embedding HTTP 429 in M7 logs | 11 |
| Groq generation HTTP 429 in M7 logs | 8 |
| Sole HTTP 201 send time | 6.246 s |

The second run establishes upstream rate limiting for its 19 failures. It does
not establish the account's exact quota or whether a larger provider allowance
would meet the proposed latency target. Its ignored raw report is
`evaluation/runs/n1-chat-20-clients-classified.json`.
The completed-answer p95 ≤10 s and reliable 20-client handling are **not met**
by either run. First-token latency cannot be measured until SSE exists.

The ignored raw report is `evaluation/runs/n1-chat-20-clients.json`. It contains
per-client status and elapsed time, with no token, question, answer or password.
To repeat, start the local stack, set `AI_TUTOR_EVAL_EMAIL` and
`AI_TUTOR_EVAL_PASSWORD` in the process, and run from `ai-tutor/`:

```powershell
uv run --locked python -m oep_ai_tutor.evaluation_chat_load --course-id 4f92cca6-e288-4a15-b824-46854f35c902 --question 'Mỗi point trong Qdrant lưu những thành phần nào?' --output evaluation/runs/n1-chat-20-clients.json
```

The runner accepts only the local gateway on port 8080. Use a separate output
file for each run. On failure, inspect remaining conversations if a delete did
not return 200/204; the report records the delete result for every client.

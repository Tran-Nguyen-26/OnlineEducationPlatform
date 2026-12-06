# N2 public daily-limit load — 05/12/2026

The current local Compose stack was rebuilt from the working tree. The demo
Student had zero new M7 chat requests in the preceding 24 hours. To avoid 20
provider calls, the local `chat_quota_settings.daily_questions` was temporarily
set from 20 to 1. The repeatable public-gateway runner created 20 conversations
in the indexed RAG course and synchronized one send from each. Its ignored raw
report is `evaluation/runs/n2-chat-daily-limit-public.json`.

| Measure | Observed |
| --- | ---: |
| Concurrent clients / conversations created | 20 / 20 |
| HTTP 201 completed answer | 1 / 20 |
| HTTP 429 `AI_RATE_LIMITED` | 19 / 20 |
| Conversations deleted through the public API | 20 / 20 |

After the run, the setting was confirmed back at 20. All 20 generated `N1 load`
test conversations and their one chat-request row were removed from the local
demo database. The isolated PostgreSQL suite separately passed the exact 20/21
daily boundary, 24-hour expiry and concurrent claim tests; the public load run
checks gateway error mapping and contention at a configured limit of one.
It does not establish provider capacity for 20 allowed simultaneous answers.

# AI Tutor operations runbook

This runbook applies to the private M7 API, RabbitMQ intake and indexing worker.
Start by checking the running environment and its configured vector store. Do
not use the local demo credentials or Compose passwords in a shared environment.

## Check service and queue state

From `backend/` in the local Compose stack:

```powershell
docker compose ps
docker compose exec ai-tutor-api python -m oep_ai_tutor.operations.status
docker compose logs --since 15m ai-tutor-api ai-index-consumer ai-index-worker
```

`/healthz` confirms the API process is alive. `/readyz` also checks required
configuration and the selected vector backend. The Compose API healthcheck uses
`/readyz`. `ops_status` reports only job status/error counts, last-hour chat
request status counts and RabbitMQ pending/dead-letter depths. It omits student
IDs, questions, source text and credentials.

The private `/metrics` route exports the same bounded counts in Prometheus text
format. Start the optional Compose monitoring profile with
`docker compose --profile observability up -d prometheus grafana` and inspect
the `oep-ai-tutor` target at <http://127.0.0.1:9090/targets>. The rules alert
on M7 scrape failure, more than 100 pending index events, any AI dead-letter
event and more than 10 retryable chat failures in the last hour. Alert delivery
still requires an Alertmanager or equivalent receiver in the deployment.

## Respond to failures

| Signal | First check | Recovery |
| --- | --- | --- |
| `/readyz` fails | M7 database, embedding space key, selected vector backend | Restore the dependency or correct configuration, then confirm `/readyz` before routing chat traffic. |
| Pending AI queue grows | Consumer process, RabbitMQ connectivity, M7 database | Restore the consumer. It acknowledges only after the job receipt commits; redelivery deduplicates by event ID. |
| Dead-letter queue is nonempty | Consumer logs and safe event metadata | Determine whether the event is malformed or conflicts with an existing event ID. Fix the M2 producer or data contract first. Do not blindly republish the same invalid payload. Use Admin reconciliation to emit a new, valid event for an eligible current source. |
| `FAILED` source jobs grow | Worker logs, provider response category, source availability | Restore the provider or source, then use Admin **Đồng bộ lại tài liệu** (or wait for the daily audit) to enqueue a retry for a current eligible version. `UNSUPPORTED` sources require content correction; they are not retried automatically. |
| Chat 503 or terminal SSE errors grow | Safe M7 provider category and upstream HTTP status | Check embedding and generation account quota and availability. HTTP 429 is not retried during a turn; throttle callers or obtain sufficient provider capacity before repeating a load test. |
| Chat 429 `AI_RATE_LIMITED` grows | Per-Student new-question limit over a rolling 24-hour window, default 20 | This is an expected policy response. Admin can inspect/change the global limit in the course-list AI Tutor control (`GET/PUT /api/admin/ai/chat-quota`, 1–1000). A new key uses the current value; same-key replay remains available. |

When investigating a dead-letter event, record only event ID, source ID,
version, action and error category in tickets. Avoid logging RabbitMQ bodies,
download grants or provider prompts. A source edit, delete or course archive must
still pass the synchronous M2–M7 invalidation handshake; queue replay cannot
substitute for it.

## Before a provider or embedding-space change

Follow [the provider migration runbook](provider-migration-runbook.md). Stop old
embedding workers before seeding a new space because current jobs do not carry a
destination space. Confirm new-space indexing and answer quality before routing
student traffic. Revert the provider configuration if quality or readiness fails.

## Data lifecycle

Soft-deleted conversations remain in PostgreSQL until an approved retention
period and backup-purge policy are configured. Use the dry-run-first
[purge procedure](retention-purge.md) only after that decision and a recoverable
backup check. The local Compose `down` command preserves volumes; `down -v`
deletes them and is not an incident-recovery step.

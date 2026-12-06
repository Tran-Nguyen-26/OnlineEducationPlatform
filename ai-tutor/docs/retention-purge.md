# AI Tutor conversation retention

The owner approved these periods on 03/12/2026:

- Soft-delete an open conversation after 30 days without a committed message.
- Physically purge a soft-deleted conversation after 7 days. Its messages,
  citations and idempotency records are removed with it.
- Expire AI database backups within 14 days. The backup store must enforce this
  separately; the M7 database worker cannot delete snapshots from a backup store.

`oep_ai_tutor.operations.retention_worker` previews both database actions with `--once`.
The `--apply` switch performs a bounded batch of up to 500 in each category;
without `--once`, it repeats hourly. A conversation with a processing chat
request is not expired. The worker prints counts only, without Student IDs or
message text. A restored database must run retention before accepting traffic.

Preview the next batch:

```powershell
uv run --locked python -m oep_ai_tutor.operations.retention_worker --once
```

After checking a recoverable backup, apply one batch:

```powershell
uv run --locked python -m oep_ai_tutor.operations.retention_worker --once --apply
```

The older manual purge command remains available with an explicit positive
number of days:

```powershell
uv run --locked python -m oep_ai_tutor.operations.purge_deleted --deleted-older-than-days 7
```

Run the same command with `--apply` to delete at most 500 eligible
conversations in one transaction. `--batch-size` may be set from 1 to 1,000.
Repeat until `selected` is zero. The selection locks rows with `SKIP LOCKED`;
the operation deletes their chat requests before conversations so the
assistant-message reference does not block the cascade. Messages and citation
snapshots then cascade with their conversation. It never selects an active
conversation or a deleted one newer than the explicit cutoff. The command
prints counts only, without Student IDs or message text. A disposable
PostgreSQL test covers preview, age boundary, cascading and repeat execution.

The recurring worker needs a narrowly scoped database account and failure
alerting. The optional local Compose override
`backend/docker-compose.ai-retention.yml` starts a daily `pg_dump` backup to
`OEP_AI_BACKUP_DIR` and the hourly retention worker after a backup exists.
Set this directory to `E:\Backups\OnlineEducationPlatform\ai-tutor` on this
machine, then run `docker compose -f docker-compose.yml -f
docker-compose.ai-retention.yml --profile ai-tutor up -d ai-backup ai-retention`
from `backend/`. The backup service checks the archive with `pg_restore -l`
and removes its own backup files before they reach 14 days during normal
operation. An actual restore was tested on 03/12/2026 before enabling the
worker. The initial local cycle purged 46 already deleted conversations; a
follow-up preview selected zero. Production M7 backup, encryption, monitoring
and deployment wiring remain open.
Deleting source revisions/vectors is a separate lifecycle decision tied to M2
source deletion and re-embedding rollback; do not infer it from conversation
retention.

# Conversation purge preparation

M7 soft-deletes conversations for the Student UI, so their messages, citation
snapshots and idempotency records remain in PostgreSQL until a later physical
purge. The owner has not yet chosen active-chat retention, deleted-chat grace
period or backup-purge period. No default period or recurring purge is enabled.

After a policy is approved and a recoverable backup is checked, preview the
next batch with an explicit positive number of days:

```powershell
uv run --locked python -m oep_ai_tutor.purge_deleted --deleted-older-than-days 30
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

A recurring job should run this bounded command only after the retention and
backup policy is approved. The job needs a narrowly scoped database account,
failure alerting, a dry-run comparison, and a documented backup-purge process.
Deleting source revisions/vectors is a separate lifecycle decision tied to M2
source deletion and re-embedding rollback; do not infer it from conversation
retention.

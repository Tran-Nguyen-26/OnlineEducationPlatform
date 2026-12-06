"""Apply the approved AI conversation retention policy in bounded hourly batches."""

from __future__ import annotations

import argparse
from datetime import datetime, timedelta, timezone
import json
import logging
import os
import time

import psycopg

from oep_ai_tutor.operations.purge_deleted import purge


LOG = logging.getLogger(__name__)
ACTIVE_INACTIVITY_DAYS = 30
DELETED_GRACE_DAYS = 7
BACKUP_MAX_AGE_DAYS = 14  # Operator policy; backup lifecycle is configured separately.
BATCH_SIZE = 500
RUN_INTERVAL_SECONDS = 3600


def expire_inactive(database_url: str, *, now: datetime | None = None,
                    batch_size: int = BATCH_SIZE, apply: bool = False) -> dict:
    if not database_url or not 1 <= batch_size <= 1000:
        raise ValueError("Database URL and batch size 1..1000 are required")
    moment = now or datetime.now(timezone.utc)
    cutoff = moment - timedelta(days=ACTIVE_INACTIVITY_DAYS)
    with psycopg.connect(database_url, connect_timeout=3) as connection:
        with connection.transaction():
            ids = [row[0] for row in connection.execute(
                "SELECT c.id FROM ai_tutor.ai_conversations c "
                "WHERE c.deleted_at IS NULL AND c.updated_at < %s "
                "AND NOT EXISTS (SELECT 1 FROM ai_tutor.ai_chat_requests r "
                "WHERE r.conversation_id = c.id AND r.status = 'PROCESSING') "
                "ORDER BY c.updated_at, c.id LIMIT %s FOR UPDATE OF c SKIP LOCKED",
                (cutoff, batch_size)).fetchall()]
            if apply and ids:
                connection.execute(
                    "UPDATE ai_tutor.ai_conversations "
                    "SET deleted_at = %s, updated_at = %s "
                    "WHERE id = ANY(%s) AND deleted_at IS NULL AND updated_at < %s",
                    (moment, moment, ids, cutoff))
    return {"inactive_older_than_days": ACTIVE_INACTIVITY_DAYS,
            "batch_size": batch_size, "selected": len(ids), "applied": apply}


def run_once(database_url: str, *, now: datetime | None = None,
             apply: bool = False) -> dict:
    moment = now or datetime.now(timezone.utc)
    expired = expire_inactive(database_url, now=moment, apply=apply)
    purged = purge(database_url, deleted_older_than_days=DELETED_GRACE_DAYS,
                   now=moment, apply=apply)
    return {"expired": expired, "purged": purged,
            "backup_max_age_days": BACKUP_MAX_AGE_DAYS}


def main() -> None:
    parser = argparse.ArgumentParser(description=__doc__)
    parser.add_argument("--once", action="store_true", help="Run one cycle and exit")
    parser.add_argument("--apply", action="store_true", help="Apply changes; default is preview")
    args = parser.parse_args()
    database_url = os.environ.get("AI_TUTOR_DATABASE_URL", "")
    if not database_url:
        parser.error("AI_TUTOR_DATABASE_URL is required")
    logging.basicConfig(level=logging.INFO)
    while True:
        try:
            LOG.info("AI conversation retention: %s", json.dumps(
                run_once(database_url, apply=args.apply)))
        except (psycopg.Error, OSError) as exc:
            LOG.error("AI conversation retention cycle failed: type=%s", type(exc).__name__)
            if args.once:
                raise
        if args.once:
            return
        time.sleep(RUN_INTERVAL_SECONDS)


if __name__ == "__main__":
    main()

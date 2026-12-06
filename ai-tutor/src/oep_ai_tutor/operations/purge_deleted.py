"""Preview or purge old soft-deleted conversations using an explicit retention period."""

from __future__ import annotations

import argparse
from datetime import datetime, timedelta, timezone
import json
import os

import psycopg


def purge(database_url: str, *, deleted_older_than_days: int,
          batch_size: int = 500, apply: bool = False,
          now: datetime | None = None) -> dict:
    if not database_url or deleted_older_than_days < 1 or not 1 <= batch_size <= 1000:
        raise ValueError("Database URL, positive retention days and batch size 1..1000 are required")
    cutoff = (now or datetime.now(timezone.utc)) - timedelta(days=deleted_older_than_days)
    with psycopg.connect(database_url, connect_timeout=3) as connection:
        with connection.transaction():
            ids = [row[0] for row in connection.execute(
                "SELECT id FROM ai_tutor.ai_conversations "
                "WHERE deleted_at IS NOT NULL AND deleted_at < %s "
                "ORDER BY deleted_at, id LIMIT %s FOR UPDATE SKIP LOCKED",
                (cutoff, batch_size)).fetchall()]
            if apply and ids:
                # Chat requests reference assistant messages; remove them before
                # the conversation cascades to messages and citation snapshots.
                connection.execute(
                    "DELETE FROM ai_tutor.ai_chat_requests WHERE conversation_id = ANY(%s)",
                    (ids,))
                connection.execute(
                    "DELETE FROM ai_tutor.ai_conversations "
                    "WHERE id = ANY(%s) AND deleted_at IS NOT NULL AND deleted_at < %s",
                    (ids, cutoff))
    return {"deleted_older_than_days": deleted_older_than_days,
            "batch_size": batch_size, "selected": len(ids), "applied": apply}


def main() -> None:
    parser = argparse.ArgumentParser(description=__doc__)
    parser.add_argument("--deleted-older-than-days", type=int, required=True)
    parser.add_argument("--batch-size", type=int, default=500)
    parser.add_argument("--apply", action="store_true")
    args = parser.parse_args()
    print(json.dumps(purge(os.environ.get("AI_TUTOR_DATABASE_URL", ""),
                           deleted_older_than_days=args.deleted_older_than_days,
                           batch_size=args.batch_size, apply=args.apply)))


if __name__ == "__main__":
    main()

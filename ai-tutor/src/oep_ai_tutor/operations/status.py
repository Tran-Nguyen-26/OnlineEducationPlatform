"""Print content-free M7 job and Rabbit dead-letter counts for operators."""

from __future__ import annotations

import json
import os

import pika
import psycopg

from oep_ai_tutor.indexing.consumer import DEAD_LETTER_QUEUE, QUEUE


def collect(database_url: str, rabbit_url: str) -> dict:
    if not database_url or not rabbit_url:
        raise ValueError("AI_TUTOR_DATABASE_URL and AI_TUTOR_RABBITMQ_URL are required")
    with psycopg.connect(database_url, connect_timeout=3) as connection:
        jobs = connection.execute(
            "SELECT status, COALESCE(error_code, 'NONE') AS error_code, count(*) "
            "FROM ai_tutor.ai_index_jobs GROUP BY status, error_code "
            "ORDER BY status, error_code").fetchall()
        chats = connection.execute(
            "SELECT status, count(*) FROM ai_tutor.ai_chat_requests "
            "WHERE created_at >= now() - interval '1 hour' GROUP BY status "
            "ORDER BY status").fetchall()
    params = pika.URLParameters(rabbit_url)
    params.socket_timeout = 3
    params.blocked_connection_timeout = 3
    with pika.BlockingConnection(params) as rabbit:
        channel = rabbit.channel()
        queued = channel.queue_declare(queue=QUEUE, passive=True).method.message_count
        dead = channel.queue_declare(queue=DEAD_LETTER_QUEUE, passive=True).method.message_count
    return {
        "index_jobs": [{"status": status, "error_code": code, "count": count}
                       for status, code, count in jobs],
        "recent_chat_requests": [{"status": status, "count": count}
                                 for status, count in chats],
        "rabbit_pending": queued,
        "rabbit_dead_letter": dead,
    }


def main() -> None:
    print(json.dumps(collect(os.environ.get("AI_TUTOR_DATABASE_URL", ""),
                             os.environ.get("AI_TUTOR_RABBITMQ_URL", "")),
                     sort_keys=True))


if __name__ == "__main__":
    main()

"""Call the private evaluation trace route for an isolated course."""

from __future__ import annotations

import argparse
from datetime import datetime, timezone
import json
import os
from pathlib import Path
from uuid import UUID, uuid4

import httpx
import jwt


def main() -> None:
    parser = argparse.ArgumentParser(description=__doc__)
    parser.add_argument("--base-url", default="http://127.0.0.1:8000")
    parser.add_argument("--course-id", type=UUID, required=True)
    parser.add_argument("--lesson-id", type=UUID, action="append", required=True)
    parser.add_argument("--question", required=True)
    parser.add_argument("--history-json", type=Path,
                        help="Optional JSON file with up to six prior role/content messages")
    args = parser.parse_args()
    secret = os.environ.get("AI_TUTOR_SERVICE_JWT_SECRET", "")
    if len(secret.encode("utf-8")) < 32:
        parser.error("AI_TUTOR_SERVICE_JWT_SECRET must be configured")
    now = int(datetime.now(timezone.utc).timestamp())
    request_id = uuid4()
    token = jwt.encode({
        "iss": "oep-core-lms", "aud": "m7-ai-tutor", "sub": "oep-core-lms",
        "scope": "ai:eval", "request_id": str(request_id), "jti": str(uuid4()),
        "iat": now, "nbf": now, "exp": now + 60,
    }, secret, algorithm="HS256")
    history = json.loads(args.history_json.read_text(encoding="utf-8")) if args.history_json else []
    with httpx.Client(timeout=90.0) as client:
        response = client.post(
            args.base_url.rstrip("/") + "/internal/v1/ai/evaluation/trace",
            headers={"Authorization": "Bearer " + token,
                     "X-Request-Id": str(request_id)},
            json={"course_id": str(args.course_id),
                  "readable_lesson_ids": [str(item) for item in args.lesson_id],
                  "question": args.question, "history": history},
        )
    print(json.dumps(response.json(), ensure_ascii=False, indent=2))
    response.raise_for_status()


if __name__ == "__main__":
    main()

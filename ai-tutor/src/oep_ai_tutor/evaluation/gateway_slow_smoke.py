"""Exercise one delayed public JSON chat through the local gateway.

Pauses only the local M7 API container while one Student send is in flight.
Always unpauses M7 and removes the exact test conversation.
"""

from __future__ import annotations

import argparse
from concurrent.futures import ThreadPoolExecutor
import json
import os
from pathlib import Path
import subprocess
import time
from uuid import UUID, uuid4

import httpx


CONTAINER = "oep-ai-tutor-api-1"
GATEWAY = "http://127.0.0.1:8080"
M7 = "http://127.0.0.1:8000"
PAUSE_SECONDS = 42


def _docker(*args: str) -> None:
    subprocess.run(["docker", *args], check=True, stdout=subprocess.DEVNULL)


def _ready() -> bool:
    try:
        with httpx.Client(timeout=3, trust_env=False) as client:
            return client.get(M7 + "/readyz").status_code == 200
    except httpx.HTTPError:
        return False


def _purge(conversation_id: str) -> None:
    _docker("exec", CONTAINER, "python", "-c",
            "import os,sys,uuid,psycopg; "
            "c=psycopg.connect(os.environ['AI_TUTOR_DATABASE_URL']); "
            "c.execute('DELETE FROM ai_tutor.ai_conversations WHERE id = %s "
            "AND deleted_at IS NOT NULL', (uuid.UUID(sys.argv[1]),)); "
            "c.commit(); c.close()", conversation_id)


def run(*, course_id: UUID, question: str, email: str, password: str,
        expected_initial_status: int = 201) -> dict:
    if not all((email, password, question)):
        raise ValueError("Student credentials and question are required")
    if not _ready():
        raise RuntimeError("Local M7 must be ready before the test")
    with httpx.Client(base_url=GATEWAY, timeout=120, trust_env=False) as client:
        login = client.post("/api/auth/login",
                            json={"email": email, "password": password})
        login.raise_for_status()
        client.headers["Authorization"] = "Bearer " + login.json()["accessToken"]
        root = f"/api/courses/{course_id}/ai/conversations"
        created = client.post(root, json={"title": "Slow gateway smoke " + str(uuid4())})
        created.raise_for_status()
        conversation_id = created.json()["id"]
        path = root + "/" + conversation_id + "/messages"
        key = str(uuid4())
        paused = False
        try:
            with ThreadPoolExecutor(max_workers=1) as executor:
                try:
                    _docker("pause", CONTAINER)
                    paused = True
                    started = time.perf_counter()
                    future = executor.submit(
                        client.post, path, headers={"Idempotency-Key": key},
                        json={"message": question})
                    time.sleep(PAUSE_SECONDS)
                finally:
                    if paused:
                        _docker("unpause", CONTAINER)
                        paused = False
                sent = future.result(timeout=75)
            elapsed = time.perf_counter() - started
            payload = sent.json() if sent.headers.get("content-type", "").startswith(
                "application/json") else {}
            assistant = payload.get("assistant_message", {})
            replay = client.post(path, headers={"Idempotency-Key": key},
                                 json={"message": question})
            replay_payload = replay.json() if replay.headers.get(
                "content-type", "").startswith("application/json") else {}
            if expected_initial_status == 201:
                outcome_ok = (sent.status_code == replay.status_code == 201
                              and assistant.get("answer_status") in
                              {"ANSWERED", "ABSTAINED", "RETRIEVED"}
                              and replay_payload.get("assistant_message") == assistant)
            else:
                outcome_ok = (sent.status_code == 503
                              and payload.get("code") == "SERVICE_UNAVAILABLE"
                              and sent.headers.get("Retry-After") == "5"
                              and replay.status_code == 201
                              and replay_payload.get("assistant_message", {}).get(
                                  "answer_status") in
                              {"ANSWERED", "ABSTAINED", "RETRIEVED"})
            passed = elapsed > 35 and outcome_ok
            return {"passed": passed, "pause_seconds": PAUSE_SECONDS,
                    "elapsed_seconds": round(elapsed, 3),
                    "send_status": sent.status_code,
                    "error_code": payload.get("code"),
                    "retry_after": sent.headers.get("Retry-After"),
                    "expected_initial_status": expected_initial_status,
                    "answer_status": assistant.get("answer_status"),
                    "replay_status": replay.status_code,
                    "conversation_id": conversation_id}
        finally:
            if paused:
                _docker("unpause", CONTAINER)
            deleted = client.delete(root + "/" + conversation_id)
            deleted.raise_for_status()
            _purge(conversation_id)


def main() -> None:
    parser = argparse.ArgumentParser(description=__doc__)
    parser.add_argument("--course-id", required=True, type=UUID)
    parser.add_argument("--question", required=True)
    parser.add_argument("--expected-initial-status", type=int, choices=(201, 503),
                        default=201)
    args = parser.parse_args()
    if Path(__file__).resolve().parents[4].joinpath(
            "backend", "docker-compose.yml").is_file() is False:
        raise ValueError("Expected the local OnlineEducationPlatform workspace")
    result = run(course_id=args.course_id, question=args.question,
                 email=os.environ["AI_TUTOR_SMOKE_EMAIL"],
                 password=os.environ["AI_TUTOR_SMOKE_PASSWORD"],
                 expected_initial_status=args.expected_initial_status)
    print(json.dumps(result, ensure_ascii=True))
    if not result["passed"]:
        raise SystemExit(1)


if __name__ == "__main__":
    main()

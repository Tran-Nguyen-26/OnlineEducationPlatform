"""Check Groq-to-Gemini failover or both-provider error through the local gateway.

The fault is confined to the local M7 container's hosts file. A forced recreate
in finally restores the container even if the public request fails.
"""

from __future__ import annotations

import argparse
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


def _docker(*args: str, cwd: Path | None = None) -> None:
    subprocess.run(["docker", *args], check=True, cwd=cwd,
                   stdout=subprocess.DEVNULL)


def _restore(backend: Path) -> None:
    _docker("compose", "up", "-d", "--no-deps", "--force-recreate", "ai-tutor-api",
            cwd=backend)
    deadline = time.monotonic() + 45
    with httpx.Client(timeout=3, trust_env=False) as client:
        while time.monotonic() < deadline:
            try:
                if client.get(M7 + "/readyz").status_code == 200:
                    return
            except httpx.HTTPError:
                pass
            time.sleep(1)
    raise RuntimeError("M7 did not become ready after fault restoration")


def run(*, course_id: UUID, question: str, email: str, password: str,
        backend: Path, expect_gemini: bool = False) -> dict:
    if not backend.joinpath("docker-compose.yml").is_file():
        raise ValueError("Expected the local backend Compose directory")
    if not email or not password or not question:
        raise ValueError("Student credentials and question are required")
    with httpx.Client(base_url=GATEWAY, timeout=120, trust_env=False) as client:
        login = client.post("/api/auth/login",
                            json={"email": email, "password": password})
        login.raise_for_status()
        client.headers["Authorization"] = "Bearer " + login.json()["accessToken"]
        root = f"/api/courses/{course_id}/ai/conversations"
        created = client.post(root, json={"title": "Fallback smoke " + str(uuid4())})
        created.raise_for_status()
        conversation_id = created.json()["id"]
        key = str(uuid4())
        path = f"{root}/{conversation_id}/messages"
        faulted = False
        try:
            blocked = "127.0.0.1 api.groq.com\n"
            if not expect_gemini:
                blocked += "127.0.0.1 generativelanguage.googleapis.com\n"
            _docker("exec", "-u", "0", CONTAINER, "python", "-c",
                    "import sys; open('/etc/hosts', 'a').write(sys.argv[1])", blocked)
            faulted = True
            sent = client.post(path, headers={"Idempotency-Key": key},
                               json={"message": question})
            response = sent.json() if sent.headers.get("content-type", "").startswith(
                "application/json") else {}
            assistant = response.get("assistant_message", {})
            citations = assistant.get("citations", [])
            replay = client.post(path, headers={"Idempotency-Key": key},
                                 json={"message": question})
            history = client.get(path)
            saved = next((item for item in history.json().get("items", [])
                          if item.get("id") == assistant.get("id")), {}) if history.is_success else {}
            if expect_gemini:
                passed = (
                    sent.status_code == replay.status_code == 201
                    and assistant.get("answer_status") == "ANSWERED"
                    and bool(citations)
                    and replay.json().get("assistant_message") == assistant
                    and saved.get("content") == assistant.get("content")
                )
            else:
                passed = (
                    sent.status_code == replay.status_code == 503
                    and response.get("code") in {"AI_PROVIDER_UNAVAILABLE", "SERVICE_UNAVAILABLE"}
                    and replay.json().get("code") == response.get("code")
                    and "citations" not in sent.text and "citations" not in replay.text
                    and not saved
                )
            return {"passed": passed, "send_status": sent.status_code,
                    "send_error": response.get("code"),
                    "answer_status": assistant.get("answer_status"),
                    "citation_count": len(citations),
                    "replay_status": replay.status_code,
                    "replay_error": replay.json().get("code"),
                    "history_status": history.status_code,
                    "saved_answer": bool(saved),
                    "conversation_id": conversation_id}
        finally:
            if faulted:
                _restore(backend)
            deleted = client.delete(root + "/" + conversation_id)
            deleted.raise_for_status()
            _docker("exec", CONTAINER, "python", "-c",
                    "import os,sys,uuid,psycopg; "
                    "c=psycopg.connect(os.environ['AI_TUTOR_DATABASE_URL']); "
                    "c.execute('DELETE FROM ai_tutor.ai_conversations WHERE id = %s "
                    "AND deleted_at IS NOT NULL', (uuid.UUID(sys.argv[1]),)); "
                    "c.commit(); c.close()", conversation_id)


def main() -> None:
    parser = argparse.ArgumentParser(description=__doc__)
    parser.add_argument("--course-id", required=True, type=UUID)
    parser.add_argument("--question", required=True)
    parser.add_argument("--expect-gemini", action="store_true",
                        help="Expect a cited Gemini answer while Groq is unavailable")
    args = parser.parse_args()
    backend = Path(__file__).resolve().parents[4] / "backend"
    result = run(course_id=args.course_id, question=args.question,
                 email=os.environ["AI_TUTOR_SMOKE_EMAIL"],
                 password=os.environ["AI_TUTOR_SMOKE_PASSWORD"], backend=backend,
                 expect_gemini=args.expect_gemini)
    print(json.dumps(result, ensure_ascii=True))
    if not result["passed"]:
        raise SystemExit(1)


if __name__ == "__main__":
    main()

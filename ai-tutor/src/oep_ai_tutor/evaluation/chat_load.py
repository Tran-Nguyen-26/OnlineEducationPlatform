"""Measure 20 simultaneous public chat sends through the local gateway.

Creates one conversation per client and deletes only those conversations. The
report contains timings and status codes, never access tokens or answer text.
"""

from __future__ import annotations

import argparse
from concurrent.futures import ThreadPoolExecutor
import json
import os
from pathlib import Path
from threading import Barrier, BrokenBarrierError
import time
from uuid import UUID, uuid4

import httpx

from oep_ai_tutor.evaluation.core import percentile


CLIENTS = 20


def run(*, base_url: str, course_id: UUID, question: str | None = None,
        questions: list[str] | None = None, email: str,
        password: str, output: Path, client_factory=httpx.Client) -> dict:
    if (question is None) == (questions is None):
        raise ValueError("Supply either one question or 20 questions")
    if questions is not None and (not isinstance(questions, list) or len(questions) != CLIENTS):
        raise ValueError("Exactly 20 questions are required")
    selected_questions = questions if questions is not None else [question] * CLIENTS
    if any(not isinstance(item, str) or not item.strip() for item in selected_questions) or not email or not password:
        raise ValueError("Nonempty questions and evaluation account are required")
    if questions is not None and len({item.strip().casefold() for item in questions}) != CLIENTS:
        raise ValueError("The 20 questions must be distinct")
    base_url = base_url.rstrip("/")
    if base_url not in ("http://127.0.0.1:8080", "http://localhost:8080"):
        raise ValueError("Chat load benchmark requires the local gateway on port 8080")

    with client_factory(timeout=120.0) as client:
        login = client.post(f"{base_url}/api/auth/login",
                            json={"email": email, "password": password})
        login.raise_for_status()
        token = login.json()["accessToken"]

    endpoint = f"{base_url}/api/courses/{course_id}/ai/conversations"
    headers = {"Authorization": f"Bearer {token}"}
    barrier = Barrier(CLIENTS)

    def one(index: int) -> dict:
        conversation_id = None
        row = {"client": index, "create_status": None, "send_status": None,
               "create_ms": None, "send_ms": None, "answer_status": None,
               "error_stage": None, "error_type": None, "error_code": None}
        at_send_barrier = False
        try:
            with client_factory(timeout=120.0) as client:
                start = time.perf_counter()
                created = client.post(endpoint, headers=headers,
                                      json={"title": f"N1 load {uuid4()}"})
                row["create_ms"] = round((time.perf_counter() - start) * 1000, 3)
                row["create_status"] = created.status_code
                if created.status_code == 201:
                    conversation_id = created.json()["id"]
                # All clients reach the send boundary even when creation fails.
                at_send_barrier = True
                barrier.wait(timeout=120.0)
                if conversation_id is None:
                    row["error_stage"] = "create"
                    return row
                start = time.perf_counter()
                sent = client.post(
                    f"{endpoint}/{conversation_id}/messages",
                    headers={**headers, "Idempotency-Key": str(uuid4())},
                    json={"message": selected_questions[index]})
                row["send_ms"] = round((time.perf_counter() - start) * 1000, 3)
                row["send_status"] = sent.status_code
                if sent.status_code == 201:
                    row["answer_status"] = sent.json()["assistant_message"]["answer_status"]
                else:
                    row["error_stage"] = "send"
                    try:
                        code = sent.json().get("code")
                        if isinstance(code, str):
                            row["error_code"] = code
                    except ValueError:
                        pass
        except (httpx.HTTPError, ValueError, KeyError, TimeoutError,
                BrokenBarrierError) as exc:
            row["error_stage"] = "send" if conversation_id else "create"
            row["error_type"] = type(exc).__name__
            if not at_send_barrier:
                try:
                    barrier.wait(timeout=120.0)
                except BrokenBarrierError:
                    pass
        finally:
            if conversation_id is not None:
                try:
                    with client_factory(timeout=30.0) as client:
                        deleted = client.delete(f"{endpoint}/{conversation_id}",
                                                headers=headers)
                    row["delete_status"] = deleted.status_code
                except httpx.HTTPError as exc:
                    row["delete_error_type"] = type(exc).__name__
        return row

    started = time.perf_counter()
    with ThreadPoolExecutor(max_workers=CLIENTS) as pool:
        rows = list(pool.map(one, range(CLIENTS)))
    wall_seconds = round(time.perf_counter() - started, 3)
    successful = [row["send_ms"] for row in rows if row["send_status"] == 201]
    report = {
        "kind": "local_public_chat_20_clients",
        "clients": CLIENTS,
        "course_id": str(course_id),
        "question_mode": "distinct" if questions is not None else "shared",
        "wall_seconds": wall_seconds,
        "created": sum(row["create_status"] == 201 for row in rows),
        "completed_answers": len(successful),
        "send_p50_ms": percentile(successful, .5),
        "send_p95_ms": percentile(successful, .95),
        "send_max_ms": max(successful, default=None),
        "create_p95_ms": percentile([row["create_ms"] for row in rows
                                      if row["create_ms"] is not None], .95),
        "deleted": sum(row.get("delete_status") in (200, 204) for row in rows),
        "results": rows,
        "scope": "Public gateway creation and simultaneous completed JSON sends; "
                 "includes provider time, not SSE first-token timing.",
    }
    output.parent.mkdir(parents=True, exist_ok=True)
    output.write_text(json.dumps(report, indent=2) + "\n", encoding="utf-8")
    return report


def main() -> None:
    parser = argparse.ArgumentParser(description=__doc__)
    parser.add_argument("--course-id", type=UUID, required=True)
    question_group = parser.add_mutually_exclusive_group(required=True)
    question_group.add_argument("--question")
    question_group.add_argument("--questions-file", type=Path)
    parser.add_argument("--output", type=Path, required=True)
    parser.add_argument("--base-url", default="http://127.0.0.1:8080")
    args = parser.parse_args()
    questions = None
    if args.questions_file is not None:
        questions = json.loads(args.questions_file.read_text(encoding="utf-8"))
    report = run(base_url=args.base_url, course_id=args.course_id,
                 question=args.question, questions=questions,
                 email=os.environ["AI_TUTOR_EVAL_EMAIL"],
                 password=os.environ["AI_TUTOR_EVAL_PASSWORD"], output=args.output)
    print(json.dumps({key: value for key, value in report.items()
                      if key != "results"}, indent=2))


if __name__ == "__main__":
    main()

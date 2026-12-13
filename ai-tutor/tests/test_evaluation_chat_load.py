"""Public gateway load runner contract without provider calls."""

from __future__ import annotations

import json
from pathlib import Path
from threading import Lock
from uuid import uuid4

import httpx

from oep_ai_tutor.evaluation.chat_load import run


def test_20_client_load_report_and_cleanup(tmp_path: Path) -> None:
    course_id = uuid4()
    conversations: set[str] = set()
    submitted_questions: set[str] = set()
    lock = Lock()

    def respond(request: httpx.Request) -> httpx.Response:
        path = request.url.path
        if path == "/api/auth/login":
            return httpx.Response(200, json={"accessToken": "private-token"})
        if path.endswith("/ai/conversations") and request.method == "POST":
            identifier = str(uuid4())
            with lock:
                conversations.add(identifier)
            return httpx.Response(201, json={"id": identifier})
        identifier = path.split("/")[-1]
        if request.method == "DELETE":
            with lock:
                conversations.remove(identifier)
            return httpx.Response(204)
        if request.method == "POST" and path.endswith("/messages"):
            assert request.headers["Authorization"] == "Bearer private-token"
            assert request.headers["Idempotency-Key"]
            with lock:
                submitted_questions.add(request.read().decode())
            return httpx.Response(201, json={
                "assistant_message": {"answer_status": "ANSWERED",
                                      "content": "private answer"}})
        return httpx.Response(404)

    def client_factory(**kwargs):
        return httpx.Client(transport=httpx.MockTransport(respond), **kwargs)

    output = tmp_path / "chat-load.json"
    report = run(base_url="http://127.0.0.1:8080", course_id=course_id,
                 questions=[f"Question {index}?" for index in range(20)],
                 email="student@example.test",
                 password="private-password", output=output,
                 client_factory=client_factory)
    assert report["clients"] == report["created"] == report["completed_answers"] == 20
    assert report["deleted"] == 20
    assert report["question_mode"] == "distinct"
    assert len(submitted_questions) == 20
    assert all(row["answer_status"] == "ANSWERED" for row in report["results"])
    assert conversations == set()
    saved = output.read_text(encoding="utf-8")
    assert json.loads(saved) == report
    assert "private-token" not in saved
    assert "private-password" not in saved
    assert "private answer" not in saved

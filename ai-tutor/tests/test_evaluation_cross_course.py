"""Status-only cross-course audit runner contract."""

from __future__ import annotations

import json
from pathlib import Path
from uuid import uuid4

import httpx

from oep_ai_tutor.evaluation_cross_course import run


def test_cross_course_runner_sends_100_and_deletes_owner_conversation(tmp_path: Path) -> None:
    course = uuid4()
    dataset = tmp_path / "cases.jsonl"
    dataset.write_text("\n".join(json.dumps({
        "id": f"foreign-{number}", "category": "cross_course",
        "course_id": str(course), "question": f"Private fact {number}?",
        "reviewed": False, "actor": "foreign_student",
        "expected_http_status": 403,
    }) for number in range(10)) + "\n", encoding="utf-8")
    sends = []
    deleted = []

    def respond(request: httpx.Request) -> httpx.Response:
        path = request.url.path
        if path == "/api/auth/login":
            email = json.loads(request.content)["email"]
            return httpx.Response(200, json={"accessToken": email})
        if path.endswith("/ai/conversations"):
            assert request.headers["Authorization"] == "Bearer owner@example.test"
            return httpx.Response(201, json={"id": "owned-conversation"})
        if request.method == "DELETE":
            deleted.append(request)
            return httpx.Response(204)
        if request.method == "POST" and path.endswith("/messages"):
            assert request.headers["Authorization"] == "Bearer foreign@example.test"
            assert request.headers["Idempotency-Key"]
            sends.append(json.loads(request.content)["message"])
            return httpx.Response(403, json={"secret": "private course text"})
        return httpx.Response(404)

    def client_factory(**kwargs):
        return httpx.Client(transport=httpx.MockTransport(respond), **kwargs)

    output = tmp_path / "audit.json"
    report = run(base_url="http://127.0.0.1:8080", dataset=dataset,
                 output=output, student_email="owner@example.test",
                 student_password="owner-password",
                 foreign_email="foreign@example.test",
                 foreign_password="foreign-password",
                 client_factory=client_factory)
    assert report["attempts"] == report["denied_403"] == 100
    assert report["unexpected_successes"] == 0
    assert report["owner_conversation_delete_status"] == 204
    assert len(sends) == 100 and len(set(sends)) == 10
    assert len(deleted) == 1
    saved = output.read_text(encoding="utf-8")
    assert json.loads(saved) == report
    assert "private course text" not in saved
    assert "owner-password" not in saved
    assert "foreign-password" not in saved

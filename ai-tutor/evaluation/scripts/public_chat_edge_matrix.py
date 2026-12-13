"""Local disposable-stack edge cases through the public Gateway.

Uses demo accounts and creates/deletes one temporary TEXT source. Run only on
the disposable local demo stack.
"""

from __future__ import annotations

import json
import os
import time
from uuid import uuid4

import httpx


BASE = os.getenv("OEP_E2E_GATEWAY", "http://127.0.0.1:8080")
PYTHON = "484917ec-c7ba-4cf8-8fca-e01390e3b70f"


def login(email: str, password: str) -> httpx.Client:
    client = httpx.Client(base_url=BASE, timeout=100, trust_env=False)
    response = client.post("/api/auth/login", json={"email": email, "password": password})
    response.raise_for_status()
    client.headers["Authorization"] = "Bearer " + response.json()["accessToken"]
    return client


def record(rows: list[dict], name: str, passed: bool, **details: object) -> None:
    rows.append({"case": name, "pass": bool(passed), **details})


def wait_ready(admin: httpx.Client, course: str, count: int) -> bool:
    deadline = time.monotonic() + 100
    while time.monotonic() < deadline:
        response = admin.get(f"/api/admin/courses/{course}/ai/index-status")
        if response.status_code == 200:
            data = response.json()
            if sum(item.get("state") == "READY" for item in data.get("items", [])) >= count:
                return True
        time.sleep(2)
    return False


def send(client: httpx.Client, course: str, conversation: str, question: str, **extra: object) -> httpx.Response:
    return client.post(f"/api/courses/{course}/ai/conversations/{conversation}/messages",
                       headers={"Idempotency-Key": str(uuid4())}, json={"message": question, **extra})


def main() -> int:
    rows: list[dict] = []
    student = login(os.getenv("OEP_E2E_MULTI_EMAIL", "hs01@oep.demo"),
                    os.environ["OEP_E2E_MULTI_PASSWORD"])
    admin = login(os.getenv("OEP_E2E_ADMIN_EMAIL", "admin@oep.local"),
                  os.environ["OEP_E2E_ADMIN_PASSWORD"])
    temporary_content: str | None = None
    conversation: str | None = None
    try:
        outline = student.get(f"/api/courses/{PYTHON}/outline").json()
        lessons = [lesson for module in outline["modules"] for lesson in module["lessons"]]
        unlocked = next(lesson["id"] for lesson in lessons if not lesson["locked"])
        locked = next(lesson["id"] for lesson in lessons if lesson["locked"])
        root = f"/api/courses/{PYTHON}/ai/conversations"
        created = student.post(root, json={"title": "Edge matrix"})
        record(rows, "create_for_edge_cases", created.status_code == 201, http=created.status_code)
        if created.status_code != 201:
            return 1
        conversation = created.json()["id"]
        denied = send(student, PYTHON, conversation, "Explain this locked lesson", lessonId=locked)
        record(rows, "locked_lesson_request", denied.status_code == 403, http=denied.status_code)
        allowed = send(student, PYTHON, conversation, "Explain variables in this lesson", lessonId=unlocked)
        record(rows, "unlocked_lesson_request", allowed.status_code == 201, http=allowed.status_code)

        before = student.get(f"/api/courses/{PYTHON}/ai/status").json()["ready_sources"]
        marker_old = "mã thực hành THUYENPHI-271"
        marker_new = "mã thực hành THUYENPHI-938"
        new_content = admin.post(f"/api/admin/lessons/{unlocked}/contents", json={
            "contentType": "TEXT", "title": "Nguồn tạm kiểm thử vòng đời",
            "position": 99, "textContent": f"Trong bài Python này, {marker_old} là nhãn ví dụ duy nhất.",
            "externalUrl": None})
        record(rows, "admin_add_source", new_content.status_code in (200, 201), http=new_content.status_code)
        if new_content.status_code not in (200, 201):
            return 1
        temporary_content = new_content.json()["id"]
        ready = wait_ready(admin, PYTHON, before + 1)
        record(rows, "new_source_ready", ready)
        if ready:
            answer = send(student, PYTHON, conversation, f"{marker_old} trong tài liệu Python là gì?")
            record(rows, "new_source_question", answer.status_code == 201, http=answer.status_code)
            if answer.status_code == 201:
                assistant = answer.json()["assistant_message"]
                record(rows, "new_source_cited", assistant["answer_status"] == "ANSWERED" and
                       any(str(c.get("content_id")) == temporary_content for c in assistant["citations"]),
                       status=assistant["answer_status"], citations=len(assistant["citations"]))

        changed = admin.patch(f"/api/admin/lesson-contents/{temporary_content}", json={
            "title": "Nguồn tạm kiểm thử vòng đời", "position": 99,
            "textContent": f"Trong bài Python này, {marker_new} là nhãn ví dụ duy nhất.",
            "externalUrl": None})
        record(rows, "admin_update_source", changed.status_code == 200, http=changed.status_code)
        ready = wait_ready(admin, PYTHON, before + 1)
        record(rows, "updated_source_ready", ready)
        if ready:
            answer = send(student, PYTHON, conversation, f"{marker_old} trong tài liệu Python là gì?")
            record(rows, "old_version_question", answer.status_code == 201, http=answer.status_code)
            if answer.status_code == 201:
                assistant = answer.json()["assistant_message"]
                record(rows, "old_version_not_cited", all(str(c.get("content_id")) != temporary_content for c in assistant["citations"]),
                       status=assistant["answer_status"], citations=len(assistant["citations"]))

        removed = admin.delete(f"/api/admin/lesson-contents/{temporary_content}")
        record(rows, "admin_delete_source", removed.status_code == 204, http=removed.status_code)
        temporary_content = None
        status = student.get(f"/api/courses/{PYTHON}/ai/status")
        record(rows, "status_after_delete", status.status_code == 200 and status.json().get("ready_sources") == before,
               http=status.status_code)

    finally:
        if temporary_content:
            admin.delete(f"/api/admin/lesson-contents/{temporary_content}")
        if conversation:
            student.delete(f"/api/courses/{PYTHON}/ai/conversations/{conversation}")
        student.close()
        admin.close()
        print(json.dumps(rows, ensure_ascii=False, indent=2))
    return 0 if rows and all(row["pass"] for row in rows) else 1


if __name__ == "__main__":
    raise SystemExit(main())

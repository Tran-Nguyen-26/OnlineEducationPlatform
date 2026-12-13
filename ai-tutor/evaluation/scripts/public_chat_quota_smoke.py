"""Check the public daily-quota boundary on the disposable demo stack."""

from __future__ import annotations

import json
import os
from uuid import uuid4

import httpx


BASE = os.getenv("OEP_E2E_GATEWAY", "http://127.0.0.1:8080")
COURSE = "484917ec-c7ba-4cf8-8fca-e01390e3b70f"


def actor(email: str, password: str) -> httpx.Client:
    client = httpx.Client(base_url=BASE, timeout=100, trust_env=False)
    response = client.post("/api/auth/login", json={"email": email, "password": password})
    response.raise_for_status()
    client.headers["Authorization"] = "Bearer " + response.json()["accessToken"]
    return client


def main() -> int:
    admin = actor(os.getenv("OEP_E2E_ADMIN_EMAIL", "admin@oep.local"),
                  os.environ["OEP_E2E_ADMIN_PASSWORD"])
    student = actor(os.getenv("OEP_E2E_PYTHON_ONLY_EMAIL", "hs04@oep.demo"),
                    os.environ["OEP_E2E_PYTHON_ONLY_PASSWORD"])
    root = f"/api/courses/{COURSE}/ai"
    rows: list[dict] = []
    original: int | None = None
    conversation: str | None = None
    try:
        admin_chat = admin.post(root + "/conversations", json={"title": "Admin denied"})
        rows.append({"case": "admin_cannot_chat", "http": admin_chat.status_code, "pass": admin_chat.status_code == 403})
        setting = admin.get("/api/admin/ai/chat-quota")
        setting.raise_for_status()
        original = setting.json()["daily_questions"]
        before = student.get(root + "/quota")
        before.raise_for_status()
        used = before.json()["used"]
        limit = used + 1
        changed = admin.put("/api/admin/ai/chat-quota", json={"daily_questions": limit})
        rows.append({"case": "configure_quota", "http": changed.status_code, "pass": changed.status_code == 200})
        created = student.post(root + "/conversations", json={"title": "Quota boundary"})
        rows.append({"case": "create_at_boundary", "http": created.status_code, "pass": created.status_code == 201})
        if created.status_code != 201:
            return 1
        conversation = created.json()["id"]
        endpoint = root + f"/conversations/{conversation}/messages"
        question = "Biến Python là gì?"
        key = str(uuid4())
        first = student.post(endpoint, headers={"Idempotency-Key": key}, json={"message": question})
        rows.append({"case": "last_allowed_question", "http": first.status_code, "pass": first.status_code == 201})
        retry = student.post(endpoint, headers={"Idempotency-Key": key}, json={"message": question})
        rows.append({"case": "same_key_allowed_at_limit", "http": retry.status_code,
                     "pass": retry.status_code == 201 and first.status_code == 201 and
                     retry.json()["assistant_message"]["id"] == first.json()["assistant_message"]["id"]})
        denied = student.post(endpoint, headers={"Idempotency-Key": str(uuid4())}, json={"message": "Kiểu dữ liệu Python là gì?"})
        rows.append({"case": "new_question_rejected_at_limit", "http": denied.status_code, "pass": denied.status_code == 429})
    finally:
        if conversation:
            student.delete(root + f"/conversations/{conversation}")
        if original is not None:
            restored = admin.put("/api/admin/ai/chat-quota", json={"daily_questions": original})
            rows.append({"case": "restore_quota", "http": restored.status_code, "pass": restored.status_code == 200})
        student.close()
        admin.close()
        print(json.dumps(rows, ensure_ascii=False, indent=2))
    return 0 if rows and all(row["pass"] for row in rows) else 1


if __name__ == "__main__":
    raise SystemExit(main())

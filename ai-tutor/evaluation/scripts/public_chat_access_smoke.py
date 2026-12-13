"""Exercise the public AI Tutor path against the disposable local demo stack.

Requires the demo seed and two READY courses. Prints only status and metadata.
"""

from __future__ import annotations

import json
import os
from uuid import uuid4

import httpx


PYTHON = "484917ec-c7ba-4cf8-8fca-e01390e3b70f"
ENGLISH = "75a5dab8-25ce-4097-ac5b-33ee8244a40e"
BASE = os.getenv("OEP_E2E_GATEWAY", "http://127.0.0.1:8080")


def actor(email: str, password: str) -> httpx.Client:
    client = httpx.Client(base_url=BASE, timeout=110, trust_env=False)
    response = client.post("/api/auth/login", json={"email": email, "password": password})
    response.raise_for_status()
    client.headers["Authorization"] = "Bearer " + response.json()["accessToken"]
    return client


def path(course: str) -> str:
    return f"/api/courses/{course}/ai"


def check(name: str, actual: int, expected: int, rows: list[dict]) -> None:
    rows.append({"case": name, "http": actual, "expected": expected, "pass": actual == expected})


def main() -> int:
    rows: list[dict] = []
    student = actor(os.getenv("OEP_E2E_MULTI_EMAIL", "hs01@oep.demo"),
                    os.environ["OEP_E2E_MULTI_PASSWORD"])  # active in both courses
    python_only = actor(os.getenv("OEP_E2E_PYTHON_ONLY_EMAIL", "hs04@oep.demo"),
                        os.environ["OEP_E2E_PYTHON_ONLY_PASSWORD"])
    try:
        for course in (PYTHON, ENGLISH):
            status = student.get(path(course) + "/status")
            check(f"enrolled_status_{course[:6]}", status.status_code, 200, rows)
            if status.status_code == 200:
                rows.append({"case": f"ready_{course[:6]}", "pass": status.json()["status"] == "READY"})
        for suffix in ("/status", "/quota", "/conversations"):
            check(f"unenrolled_get_{suffix}", python_only.get(path(ENGLISH) + suffix).status_code, 403, rows)
        check("unenrolled_create", python_only.post(path(ENGLISH) + "/conversations", json={"title": "Denied"}).status_code, 403, rows)

        created = student.post(path(PYTHON) + "/conversations", json={"title": "Gateway access smoke"})
        check("create", created.status_code, 201, rows)
        if created.status_code != 201:
            print(json.dumps(rows, ensure_ascii=False, indent=2))
            return 1
        conversation = created.json()["id"]
        endpoint = path(PYTHON) + f"/conversations/{conversation}"
        try:
            check("other_student_cannot_read", python_only.get(endpoint).status_code, 404, rows)
            check("other_student_cannot_list_messages", python_only.get(endpoint + "/messages").status_code, 404, rows)
            check("wrong_course_cannot_read", student.get(path(ENGLISH) + f"/conversations/{conversation}").status_code, 404, rows)
            check("foreign_course_send", student.post(path(ENGLISH) + f"/conversations/{conversation}/messages", headers={"Idempotency-Key": str(uuid4())}, json={"message": "Hello"}).status_code, 404, rows)
            check("invalid_send_payload", student.post(endpoint + "/messages", headers={"Idempotency-Key": str(uuid4())}, json={"message": "Hello", "unexpected": True}).status_code, 400, rows)
            check("invalid_idempotency_key", student.post(endpoint + "/messages", headers={"Idempotency-Key": "bad"}, json={"message": "Hello"}).status_code, 400, rows)

            question = "Trong khóa Python nhập môn, biến và kiểu dữ liệu được giới thiệu như thế nào?"
            key = str(uuid4())
            quota_before = student.get(path(PYTHON) + "/quota").json()["used"]
            sent = student.post(endpoint + "/messages", headers={"Idempotency-Key": key}, json={"message": question})
            check("grounded_question", sent.status_code, 201, rows)
            if sent.status_code == 201:
                answer = sent.json()["assistant_message"]
                rows.append({"case": "grounded_answer", "status": answer["answer_status"], "citations": len(answer["citations"]), "pass": answer["answer_status"] == "ANSWERED" and len(answer["citations"]) > 0})
                replay = student.post(endpoint + "/messages", headers={"Idempotency-Key": key}, json={"message": question})
                rows.append({"case": "idempotent_replay", "http": replay.status_code, "pass": replay.status_code == 201 and replay.json()["assistant_message"]["id"] == answer["id"]})
                quota_after = student.get(path(PYTHON) + "/quota").json()["used"]
                rows.append({"case": "replay_no_extra_quota", "pass": quota_after == quota_before + 1})
                conflict = student.post(endpoint + "/messages", headers={"Idempotency-Key": key}, json={"message": "Different question"})
                check("idempotency_conflict", conflict.status_code, 409, rows)
            messages = student.get(endpoint + "/messages")
            check("owner_messages", messages.status_code, 200, rows)

            # An English-only topic in the Python course must not cite English sources.
            cross = student.post(endpoint + "/messages", headers={"Idempotency-Key": str(uuid4())}, json={"message": "Theo bài học tiếng Anh giao tiếp cơ bản, cách chào hỏi bằng tiếng Anh là gì?"})
            check("cross_course_question", cross.status_code, 201, rows)
            if cross.status_code == 201:
                answer = cross.json()["assistant_message"]
                rows.append({"case": "cross_course_citations", "status": answer["answer_status"], "citations": len(answer["citations"]), "pass": all(str(c.get("course_id", PYTHON)) == PYTHON for c in answer["citations"])})

            stream = student.post(endpoint + "/messages/stream", headers={"Idempotency-Key": str(uuid4())}, json={"message": "Tóm tắt ngắn phần biến Python."})
            rows.append({"case": "stream_final", "http": stream.status_code, "pass": stream.status_code == 200 and "event: final" in stream.text})
        finally:
            check("owner_delete", student.delete(endpoint).status_code, 204, rows)
            check("deleted_conversation", student.get(endpoint).status_code, 404, rows)

        created = student.post(path(ENGLISH) + "/conversations", json={"title": "English course smoke"})
        check("second_course_create", created.status_code, 201, rows)
        if created.status_code == 201:
            conversation = created.json()["id"]
            endpoint = path(ENGLISH) + f"/conversations/{conversation}"
            try:
                sent = student.post(endpoint + "/messages", headers={"Idempotency-Key": str(uuid4())}, json={"message": "Bài học giới thiệu cách chào hỏi tiếng Anh như thế nào?"})
                check("second_course_question", sent.status_code, 201, rows)
                if sent.status_code == 201:
                    answer = sent.json()["assistant_message"]
                    rows.append({"case": "second_course_grounded", "status": answer["answer_status"], "citations": len(answer["citations"]), "pass": answer["answer_status"] == "ANSWERED" and len(answer["citations"]) > 0})
                cross = student.post(endpoint + "/messages", headers={"Idempotency-Key": str(uuid4())}, json={"message": "Theo khóa Python nhập môn, biến và kiểu dữ liệu là gì?"})
                check("reverse_cross_course_question", cross.status_code, 201, rows)
                if cross.status_code == 201:
                    answer = cross.json()["assistant_message"]
                    rows.append({"case": "reverse_cross_course_abstention", "status": answer["answer_status"], "citations": len(answer["citations"]), "pass": answer["answer_status"] == "ABSTAINED" and not answer["citations"]})
            finally:
                check("second_course_delete", student.delete(endpoint).status_code, 204, rows)
    finally:
        student.close()
        python_only.close()
    print(json.dumps(rows, ensure_ascii=False, indent=2))
    return 0 if all(row["pass"] for row in rows) else 1


if __name__ == "__main__":
    raise SystemExit(main())

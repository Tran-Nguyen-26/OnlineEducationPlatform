"""Run a small, cleaned-up practice-format smoke through the public Gateway."""

from __future__ import annotations

import argparse
import json
import os
import re
from uuid import uuid4

import httpx


PROMPTS = {
    "mcq": "Tạo 2 câu trắc nghiệm ôn tập từ tài liệu khóa học này.",
    "open": "Tạo 2 câu tự luận ôn tập từ tài liệu khóa học này.",
    "mixed": "Tạo 2 câu trắc nghiệm và tự luận ôn tập từ tài liệu khóa học này.",
}
LABELS = {"mcq": "trắc nghiệm", "open": "tự luận", "mixed": "kết hợp"}


def run(course_id: str, *, gateway: str, email: str, password: str,
        continuation: bool = False) -> list[dict]:
    root = f"/api/courses/{course_id}/ai"
    results: list[dict] = []
    with httpx.Client(base_url=gateway, timeout=110, trust_env=False) as client:
        login = client.post("/api/auth/login", json={"email": email, "password": password})
        login.raise_for_status()
        client.headers["Authorization"] = "Bearer " + login.json()["accessToken"]
        status = client.get(root + "/status")
        status.raise_for_status()
        if status.json()["status"] != "READY":
            raise RuntimeError("AI source status is not READY")
        for scenario, prompt in PROMPTS.items():
            created = client.post(root + "/conversations", json={"title": "Practice smoke"})
            created.raise_for_status()
            conversation = created.json()["id"]
            path = root + f"/conversations/{conversation}/messages"
            row: dict = {"scenario": scenario}
            try:
                key = str(uuid4())
                response = client.post(path, headers={"Idempotency-Key": key},
                                       json={"message": prompt})
                row["http_status"] = response.status_code
                if response.status_code == 201:
                    assistant = response.json()["assistant_message"]
                    content = assistant["content"]
                    row["answer_status"] = assistant["answer_status"]
                    row["format_line"] = f"Hình thức: {LABELS[scenario]}" in content
                    row["numbered_questions"] = len(re.findall(r"(?m)^\d+\. ", content))
                    row["citation_count"] = len(assistant["citations"])
                    row["valid"] = (row["answer_status"] == "ANSWERED" and
                                    row["format_line"] and row["numbered_questions"] == 2 and
                                    row["citation_count"] > 0)
                    if scenario == "mcq":
                        replay = client.post(path, headers={"Idempotency-Key": key},
                                             json={"message": prompt})
                        conflict = client.post(path, headers={"Idempotency-Key": key},
                                               json={"message": "A different question"})
                        row["replay_http_status"] = replay.status_code
                        row["replay_same_message"] = (
                            replay.status_code == 201 and
                            replay.json()["assistant_message"]["id"] == assistant["id"])
                        row["conflict_http_status"] = conflict.status_code
                        row["valid"] = (row["valid"] and row["replay_same_message"] and
                                        conflict.status_code == 409)
                    if row["valid"] and scenario == "open":
                        feedback = client.post(
                            path, headers={"Idempotency-Key": str(uuid4())},
                            json={"message": "Câu 1: Em chưa biết trả lời. Hãy hướng dẫn và dẫn nguồn."})
                        row["feedback_http_status"] = feedback.status_code
                        if feedback.status_code == 201:
                            follow_up = feedback.json()["assistant_message"]
                            row["feedback_answer_status"] = follow_up["answer_status"]
                            row["feedback_citation_count"] = len(follow_up["citations"])
                results.append(row)
            finally:
                removed = client.delete(root + f"/conversations/{conversation}")
                row["cleanup_http_status"] = removed.status_code
        if continuation:
            created = client.post(root + "/conversations", json={"title": "Practice continuation smoke"})
            created.raise_for_status()
            conversation = created.json()["id"]
            path = root + f"/conversations/{conversation}/messages"
            row = {"scenario": "mixed12_continuation"}
            try:
                for step, message, expected in (
                    ("first", "Tạo 12 câu trắc nghiệm và tự luận ôn tập từ tài liệu khóa học này.",
                     "Bài tập (1-10/12):"),
                    ("next", "tiếp", "Bài tập (11-12/12):"),
                ):
                    response = client.post(path, headers={"Idempotency-Key": str(uuid4())},
                                           json={"message": message})
                    row[step + "_http_status"] = response.status_code
                    if response.status_code != 201:
                        break
                    assistant = response.json()["assistant_message"]
                    row[step + "_answer_status"] = assistant["answer_status"]
                    row[step + "_heading_valid"] = assistant["content"].startswith(expected)
                    row[step + "_citation_count"] = len(assistant["citations"])
                    if assistant["answer_status"] != "ANSWERED":
                        break
                row["valid"] = all(
                    row.get(step + "_http_status") == 201 and
                    row.get(step + "_answer_status") == "ANSWERED" and
                    row.get(step + "_heading_valid") and
                    row.get(step + "_citation_count", 0) > 0
                    for step in ("first", "next")
                )
                results.append(row)
            finally:
                removed = client.delete(root + f"/conversations/{conversation}")
                row["cleanup_http_status"] = removed.status_code
    return results


def main() -> None:
    parser = argparse.ArgumentParser(description=__doc__)
    parser.add_argument("--course-id", required=True)
    parser.add_argument("--gateway", default="http://127.0.0.1:8080")
    parser.add_argument("--continuation", action="store_true")
    args = parser.parse_args()
    results = run(args.course_id, gateway=args.gateway,
                  email=os.getenv("AI_TUTOR_SMOKE_EMAIL", "hs01@oep.demo"),
                  password=os.getenv("AI_TUTOR_SMOKE_PASSWORD", "Demo@12345"),
                  continuation=args.continuation)
    print(json.dumps(results, ensure_ascii=False, indent=2))
    if not all(row.get("valid") and row["cleanup_http_status"] == 204 for row in results):
        raise SystemExit(1)


if __name__ == "__main__":
    main()

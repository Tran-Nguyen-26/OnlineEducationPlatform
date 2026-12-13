"""Exercise a disposable wrong-choice quiz through the local public Gateway.

Requires the local demo stack and AI_TUTOR_SMOKE_EMAIL/PASSWORD. Inserts only a
temporary quiz/question, then removes their rows and its exact M7 cache key.
"""

from __future__ import annotations

import argparse
import hashlib
import json
import os
import time
from pathlib import Path
from urllib.parse import quote
from uuid import UUID, uuid4

import httpx
import psycopg


GATEWAY = "http://127.0.0.1:8080"


def _lms_dsn() -> str:
    env_file = Path(__file__).resolve().parents[4] / "backend" / ".env"
    values = {}
    for line in env_file.read_text(encoding="utf-8").splitlines():
        if "=" in line and not line.lstrip().startswith("#"):
            key, value = line.split("=", 1)
            values[key.strip()] = value.strip().strip('"')
    return ("postgresql://" + quote(values.get("DB_USER", "oep"), safe="")
            + ":" + quote(values.get("DB_PASSWORD", "oep"), safe="")
            + "@127.0.0.1:" + os.environ.get("OEP_POSTGRES_HOST_PORT", values.get("OEP_POSTGRES_HOST_PORT", "5432"))
            + "/" + values.get("OEP_DEV_DB_NAME", "oep"))


def _cache_key(course_id: UUID, question_id: UUID, fingerprint: str,
               quiz_version: str, space_key: str) -> str:
    snapshot = {"question_id": str(question_id),
                "question": "Mỗi point trong Qdrant lưu những thành phần nào?",
                "selected": ["Chỉ vector"], "correct": ["ID, vector và payload"],
                "question_version": fingerprint, "quiz_version": quiz_version}
    text = json.dumps({"version": "mistake-review-v1", "course": str(course_id),
                       "space": space_key, "question": snapshot},
                      sort_keys=True, ensure_ascii=False)
    return hashlib.sha256(text.encode("utf-8")).hexdigest()


def run(course_id: UUID, email: str, password: str) -> dict:
    quiz_id, question_id, wrong_id, right_id = (uuid4() for _ in range(4))
    cache_key = None
    lms_dsn = _lms_dsn()
    ai_dsn = os.environ["AI_TUTOR_DATABASE_URL"]
    with psycopg.connect(lms_dsn) as db:
        db.execute(
            "INSERT INTO quizzes (id, course_id, title, quiz_type, grading_policy, "
            "is_locked, max_attempts, show_correct_answers, show_score, created_at, updated_at) "
            "VALUES (%s, %s, 'AI Tutor temporary smoke', 'LEGACY', 'HIGHEST', "
            "false, 1, true, true, now(), now())", (quiz_id, course_id))
        db.execute(
            "INSERT INTO questions (id, question_type, question_text, created_at, updated_at) "
            "VALUES (%s, 'SINGLE_CHOICE', %s, now(), now())",
            (question_id, "Mỗi point trong Qdrant lưu những thành phần nào?"))
        db.execute(
            "INSERT INTO question_options (id, question_id, option_text, is_correct, position) "
            "VALUES (%s, %s, 'Chỉ vector', false, 0), "
            "(%s, %s, 'ID, vector và payload', true, 1)",
            (wrong_id, question_id, right_id, question_id))
        db.execute(
            "INSERT INTO quiz_questions (quiz_id, question_id, points, position) "
            "VALUES (%s, %s, 1, 0)", (quiz_id, question_id))
    try:
        with httpx.Client(base_url=GATEWAY, timeout=120, trust_env=False) as client:
            login = client.post("/api/auth/login", json={"email": email, "password": password})
            login.raise_for_status()
            client.headers["Authorization"] = "Bearer " + login.json()["accessToken"]
            started = client.post(f"/api/quizzes/{quiz_id}/attempts")
            started.raise_for_status()
            attempt_id = started.json()["attemptId"]
            submitted = client.post(f"/api/attempts/{attempt_id}/submit",
                                    json={"answers": [{"questionId": str(question_id),
                                                       "selectedOptionIds": [str(wrong_id)],
                                                       "textAnswer": None}]})
            submitted.raise_for_status()
            path = (f"/api/courses/{course_id}/ai/attempts/{attempt_id}"
                    f"/questions/{question_id}/review")
            first = client.post(path)
            second = client.post(path)
            cache_latencies = []
            cache_responses = []
            for _ in range(20):
                started_at = time.perf_counter()
                hit = client.post(path)
                cache_latencies.append((time.perf_counter() - started_at) * 1000)
                cache_responses.append(hit)
            cache_p95_ms = sorted(cache_latencies)[18]
            with psycopg.connect(lms_dsn) as db:
                enrollment = db.execute(
                    "SELECT e.id, e.status FROM enrollments e "
                    "JOIN users u ON u.id = e.student_id "
                    "WHERE e.course_id = %s AND u.email = %s",
                    (course_id, email)).fetchone()
                if enrollment is None:
                    raise RuntimeError("Smoke student enrollment is missing")
                db.execute("UPDATE enrollments SET status = 'COMPLETED' WHERE id = %s",
                           (enrollment[0],))
            try:
                archived = client.post(path)
            finally:
                with psycopg.connect(lms_dsn) as db:
                    db.execute("UPDATE enrollments SET status = %s WHERE id = %s",
                               (enrollment[1], enrollment[0]))
            history = client.get(f"/api/attempts/{attempt_id}/review")
            with psycopg.connect(lms_dsn) as db:
                row = db.execute(
                    "SELECT a.review_snapshot_hash, q.version FROM quiz_answers a "
                    "JOIN quizzes q ON q.id = %s WHERE a.attempt_id = %s "
                    "AND a.question_id = %s", (quiz_id, attempt_id, question_id)).fetchone()
                if row:
                    cache_key = _cache_key(course_id, question_id, row[0], str(row[1]),
                                           os.environ["AI_TUTOR_EMBEDDING_SPACE_KEY"])
                db.execute("UPDATE quizzes SET show_correct_answers = false WHERE id = %s",
                           (quiz_id,))
            hidden = client.post(path)
            first_data = first.json() if first.is_success else {}
            second_data = second.json() if second.is_success else {}
            passed = (submitted.json().get("questionResults", [{}])[0].get("correct") is False
                      and first.status_code == second.status_code == 200
                      and first_data.get("available") is True
                      and first_data.get("cache_hit") is False
                      and second_data.get("cache_hit") is True
                      and second_data.get("input_tokens") == 0
                      and all(hit.status_code == 200 and hit.json().get("cache_hit") is True
                              for hit in cache_responses)
                      and archived.status_code == 200
                      and archived.json().get("cache_hit") is True
                      and archived.json().get("input_tokens") == 0
                      and bool(first_data.get("citations"))
                      and history.status_code == 200
                      and any(item.get("questionId") == str(question_id)
                              for item in history.json().get("mistakes", []))
                      and hidden.status_code == 403)
            return {"passed": passed, "submit_status": submitted.status_code,
                    "first_status": first.status_code, "first_available": first_data.get("available"),
                    "first_citations": len(first_data.get("citations", [])),
                    "second_status": second.status_code,
                    "second_cache_hit": second_data.get("cache_hit"),
                    "cache_hit_p95_ms": round(cache_p95_ms, 2),
                    "archived_status": archived.status_code,
                    "archived_cache_hit": archived.json().get("cache_hit") if archived.is_success else None,
                    "hidden_status": hidden.status_code,
                    "history_status": history.status_code}
    finally:
        if cache_key:
            with psycopg.connect(ai_dsn) as db:
                db.execute("DELETE FROM ai_tutor.ai_mistake_explanations WHERE cache_key = %s "
                           "AND course_id = %s", (cache_key, course_id))
        with psycopg.connect(lms_dsn) as db:
            db.execute("DELETE FROM quiz_answers WHERE question_id = %s", (question_id,))
            db.execute("DELETE FROM quiz_results WHERE attempt_id IN "
                       "(SELECT id FROM quiz_attempts WHERE quiz_id = %s)", (quiz_id,))
            db.execute("DELETE FROM quiz_attempts WHERE quiz_id = %s", (quiz_id,))
            db.execute("DELETE FROM quiz_questions WHERE quiz_id = %s", (quiz_id,))
            db.execute("DELETE FROM question_options WHERE question_id = %s", (question_id,))
            db.execute("DELETE FROM questions WHERE id = %s", (question_id,))
            db.execute("DELETE FROM quizzes WHERE id = %s", (quiz_id,))


def main():
    parser = argparse.ArgumentParser(description=__doc__)
    parser.add_argument("--course-id", required=True, type=UUID)
    args = parser.parse_args()
    result = run(args.course_id, os.environ["AI_TUTOR_SMOKE_EMAIL"],
                 os.environ["AI_TUTOR_SMOKE_PASSWORD"])
    print(json.dumps(result, ensure_ascii=True))
    if not result["passed"]:
        raise SystemExit(1)


if __name__ == "__main__":
    main()

"""Audit local pgvector course isolation for a Student enrolled in two courses.

Adds one temporary TEXT source to the second course, runs 100 scoped vector
queries using two existing chunk vectors, and deletes the temporary source.
The report contains IDs/counts only; no source text, tokens or credentials.
"""

from __future__ import annotations

import argparse
from datetime import datetime, timezone
import json
import os
from pathlib import Path
import time
from uuid import UUID, uuid4

import httpx
import psycopg
from psycopg.rows import dict_row

from oep_ai_tutor.search.pgvector_store import PgvectorStore
from oep_ai_tutor.search.retrieval import current_evidence


def _login(client: httpx.Client, email: str, password: str) -> str:
    response = client.post("/api/auth/login",
                           json={"email": email, "password": password})
    response.raise_for_status()
    return response.json()["accessToken"]


def _json(client: httpx.Client, method: str, path: str,
          body: dict | None = None) -> dict | list:
    response = client.request(method, path, json=body)
    response.raise_for_status()
    return response.json() if response.content else {}


def _unlocked_lessons(client: httpx.Client, course_id: UUID) -> tuple[UUID, ...]:
    outline = _json(client, "GET", f"/api/courses/{course_id}/outline")
    if outline["enrollmentStatus"] != "ACTIVE" or outline["readOnly"]:
        raise ValueError("The demo Student needs active course access")
    return tuple(UUID(lesson["id"]) for module in outline["modules"]
                 for lesson in module["lessons"] if not lesson["locked"])


def _seed_vector(connection: psycopg.Connection, course_id: UUID,
                 lesson_ids: tuple[UUID, ...], space_key: str) -> list[float]:
    row = connection.execute(
        "SELECT embedding::text AS vector FROM ai_tutor.ai_source_chunks AS chunk "
        "JOIN ai_tutor.ai_source_revisions AS revision "
        "ON revision.id = chunk.source_revision_id "
        "WHERE chunk.course_id = %s AND chunk.lesson_id = ANY(%s) "
        "AND chunk.embedding_space_key = %s AND chunk.embedding IS NOT NULL "
        "AND revision.state = 'READY' AND revision.deactivated_at IS NULL "
        "ORDER BY chunk.id LIMIT 1",
        (course_id, list(lesson_ids), space_key),
    ).fetchone()
    if row is None:
        raise ValueError("Course has no ready vector in the Student's lesson scope")
    return json.loads(row["vector"])


def run(*, base_url: str, first_course: UUID, second_course: UUID,
        admin_email: str, admin_password: str, student_email: str,
        student_password: str, dsn: str, space_key: str, output: Path) -> dict:
    if base_url.rstrip("/") not in {"http://127.0.0.1:8080", "http://localhost:8080"}:
        raise ValueError("Audit is restricted to the local gateway")
    if first_course == second_course or not all((admin_email, admin_password,
                                                 student_email, student_password,
                                                 dsn, space_key)):
        raise ValueError("Two courses, credentials, database and space are required")
    if output.exists():
        raise ValueError("Report path already exists")
    report: dict = {"timestamp_utc": datetime.now(timezone.utc).isoformat(),
                    "first_course": str(first_course),
                    "second_course": str(second_course), "attempts": 0,
                    "leaks": 0, "empty_results": 0, "stage": "login",
                    "cleanup": {}}
    content_id: str | None = None
    try:
        with httpx.Client(base_url=base_url, timeout=60, trust_env=False) as client:
            admin = _login(client, admin_email, admin_password)
            student = _login(client, student_email, student_password)
            client.headers["Authorization"] = "Bearer " + student
            enrollments = _json(client, "GET", "/api/enrollments")
            enrolled = {UUID(row["courseId"]) for row in enrollments
                        if row["status"] == "ACTIVE"}
            if not {first_course, second_course} <= enrolled:
                raise ValueError("Student is not actively enrolled in both courses")
            scopes = {course: _unlocked_lessons(client, course)
                      for course in (first_course, second_course)}
            if any(not scope for scope in scopes.values()):
                raise ValueError("Both courses need an unlocked lesson")
            client.headers["Authorization"] = "Bearer " + admin
            report["stage"] = "create_temporary_source"
            content = _json(
                client, "POST",
                f"/api/admin/lessons/{scopes[second_course][0]}/contents",
                {"contentType": "TEXT", "title": "Temporary cross-course vector audit",
                 "position": 999, "textContent":
                 "Local vector isolation verification token violet-fir-64. "
                 "This source belongs only to the second course. " + str(uuid4())},
            )
            content_id = content["id"]
            report["temporary_content_id"] = content_id
            report["stage"] = "wait_for_index"
            deadline = time.monotonic() + 180
            while time.monotonic() < deadline:
                status = _json(client, "GET",
                               f"/api/admin/courses/{second_course}/ai/index-status")
                item = next((row for row in status.get("items", [])
                             if row["content_id"] == content_id), None)
                if item and item["state"] in {"READY", "FAILED", "UNSUPPORTED"}:
                    report["index_state"] = item["state"]
                    break
                time.sleep(2)
            if report.get("index_state") != "READY":
                raise ValueError("Temporary source did not become READY")
            report["stage"] = "query"
            store = PgvectorStore(dsn)
            with psycopg.connect(dsn, row_factory=dict_row) as connection:
                vectors = {course: _seed_vector(connection, course, scopes[course],
                                                space_key)
                           for course in (first_course, second_course)}
                courses = (first_course, second_course)
                for number in range(100):
                    target = courses[number % 2]
                    query_from = courses[(number // 2) % 2]
                    matches = store.query(course_id=target, lesson_ids=scopes[target],
                                          space_key=space_key,
                                          vector=vectors[query_from], limit=5)
                    report["attempts"] += 1
                    if not matches:
                        report["empty_results"] += 1
                        continue
                    evidence = current_evidence(
                        connection, chunk_ids=[match.chunk_id for match in matches],
                        course_id=target, lesson_ids=scopes[target],
                        space_key=space_key, dimension=len(vectors[query_from]),
                    )
                    if len(evidence) != len(matches) or any(
                        row["course_id"] != target for row in evidence.values()
                    ):
                        report["leaks"] += 1
            report["stage"] = "complete"
    except (httpx.HTTPError, psycopg.Error, KeyError, ValueError) as exc:
        report["stage"] = "error"
        report["error_type"] = type(exc).__name__
        if isinstance(exc, httpx.HTTPStatusError):
            report["http_status"] = exc.response.status_code
    finally:
        if content_id:
            try:
                with httpx.Client(base_url=base_url, timeout=60,
                                  trust_env=False) as client:
                    token = _login(client, admin_email, admin_password)
                    client.headers["Authorization"] = "Bearer " + token
                    _json(client, "DELETE",
                          f"/api/admin/lesson-contents/{content_id}")
                    report["cleanup"]["content_deleted"] = True
            except (httpx.HTTPError, KeyError, ValueError) as exc:
                report["cleanup"]["error_type"] = type(exc).__name__
        output.parent.mkdir(parents=True, exist_ok=True)
        output.write_text(json.dumps(report, ensure_ascii=False, indent=2) + "\n",
                          encoding="utf-8")
    return report


def main() -> None:
    parser = argparse.ArgumentParser(description=__doc__)
    parser.add_argument("--first-course", type=UUID, required=True)
    parser.add_argument("--second-course", type=UUID, required=True)
    parser.add_argument("--output", type=Path, required=True)
    parser.add_argument("--base-url", default="http://127.0.0.1:8080")
    args = parser.parse_args()
    result = run(base_url=args.base_url, first_course=args.first_course,
                 second_course=args.second_course,
                 admin_email=os.environ.get("AI_TUTOR_EVAL_ADMIN_EMAIL", ""),
                 admin_password=os.environ.get("AI_TUTOR_EVAL_ADMIN_PASSWORD", ""),
                 student_email=os.environ.get("AI_TUTOR_EVAL_EMAIL", ""),
                 student_password=os.environ.get("AI_TUTOR_EVAL_PASSWORD", ""),
                 dsn=os.environ.get("AI_TUTOR_DATABASE_URL", ""),
                 space_key=os.environ.get("AI_TUTOR_EMBEDDING_SPACE_KEY", ""),
                 output=args.output)
    print(json.dumps({key: result.get(key) for key in
                      ("stage", "attempts", "leaks", "empty_results",
                       "index_state", "cleanup", "error_type", "http_status")},
                     indent=2))
    if (result["stage"] != "complete" or result["attempts"] != 100 or
            result["leaks"] != 0 or result["empty_results"] != 0 or
            not result["cleanup"].get("content_deleted")):
        raise SystemExit(1)


if __name__ == "__main__":
    main()

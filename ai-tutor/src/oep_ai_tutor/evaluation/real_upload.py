"""Measure a local Admin PDF upload through M2, MinIO, outbox and M7 indexing."""

from __future__ import annotations

import argparse
from datetime import datetime, timezone
from hashlib import sha256
import json
import os
from pathlib import Path
import time
from urllib.parse import urlparse

import httpx
from pypdf import PdfReader


def _json(client: httpx.Client, method: str, path: str, *, body: dict | None = None) -> dict:
    response = client.request(method, path, json=body)
    response.raise_for_status()
    return response.json() if response.content else {}


def run(*, pdf: Path, output: Path, base_url: str, subject_id: str,
        email: str, password: str, timeout_seconds: int = 180) -> dict:
    host = urlparse(base_url).hostname
    if host not in {"127.0.0.1", "localhost"}:
        raise ValueError("This benchmark runs only against a local gateway")
    if not email or not password or not pdf.is_file() or timeout_seconds < 1:
        raise ValueError("Admin credentials, an existing PDF and a positive timeout are required")
    reader = PdfReader(pdf)
    if len(reader.pages) != 50 or not all((page.extract_text() or "").strip()
                                           for page in reader.pages):
        raise ValueError("Benchmark PDF must have exactly 50 text-extractable pages")
    size = pdf.stat().st_size
    report: dict = {"timestamp_utc": datetime.now(timezone.utc).isoformat(),
                    "file_name": pdf.name, "file_bytes": size,
                    "file_sha256": sha256(pdf.read_bytes()).hexdigest(),
                    "pdf_pages": 50, "course_id": None, "content_id": None,
                    "state": "NOT_STARTED", "stage": "login", "cleanup": {}}
    course_id = content_id = None
    started = time.monotonic()
    try:
        with httpx.Client(base_url=base_url, timeout=60, trust_env=False) as client:
            auth = _json(client, "POST", "/api/auth/login",
                         body={"email": email, "password": password})
            if auth.get("role") != "ADMIN" or auth.get("mustChangePassword"):
                raise ValueError("A fully activated Admin account is required")
            client.headers["Authorization"] = "Bearer " + auth["accessToken"]
            report["stage"] = "create_course"
            course = _json(client, "POST", "/api/admin/courses", body={
                "subjectId": subject_id,
                "title": "AI Tutor 50-page indexing benchmark " +
                         datetime.now(timezone.utc).strftime("%Y-%m-%d %H:%M UTC"),
                "description": "Temporary local indexing measurement",
                "learningMode": "FREE_NAVIGATION", "feeAmount": 0,
            })
            course_id = course["id"]
            report["course_id"] = course_id
            report["stage"] = "create_lesson"
            module = _json(client, "POST", f"/api/admin/courses/{course_id}/modules",
                           body={"title": "Benchmark", "position": 1})
            lesson = _json(client, "POST", f"/api/admin/modules/{module['id']}/lessons",
                           body={"title": "50-page source", "position": 1, "required": True})
            _json(client, "PATCH", f"/api/admin/courses/{course_id}/status",
                  body={"status": "PUBLISHED"})
            report["stage"] = "create_content"
            content = _json(client, "POST", f"/api/admin/lessons/{lesson['id']}/contents",
                            body={"contentType": "PDF", "title": "50-page RAG benchmark",
                                  "position": 1})
            content_id = content["id"]
            report["content_id"] = content_id
            upload_started = time.monotonic()
            report["stage"] = "upload_grant"
            grant = _json(client, "POST", f"/api/admin/lesson-contents/{content_id}/upload-url",
                          body={"fileName": pdf.name, "mimeType": "application/pdf",
                                "fileSize": size})
            upload_url = httpx.URL(grant["uploadUrl"])
            report["upload_host"] = upload_url.host
            if upload_url.host not in {"minio", "host.docker.internal", "127.0.0.1", "localhost"}:
                raise ValueError("Local benchmark received an unexpected storage host")
            upload_headers = {"Content-Type": "application/pdf"}
            if upload_url.host in {"minio", "host.docker.internal"}:
                # The signed Host remains the Docker hostname; the host machine
                # reaches the published MinIO port through loopback instead.
                upload_headers["Host"] = upload_url.netloc.decode("ascii")
                upload_url = upload_url.copy_with(host="127.0.0.1")
            report["upload_connection_host"] = upload_url.host
            report["stage"] = "object_upload"
            with httpx.Client(timeout=60, trust_env=False) as storage:
                uploaded = storage.put(upload_url, content=pdf.read_bytes(),
                                       headers=upload_headers)
            uploaded.raise_for_status()
            report["upload_seconds"] = round(time.monotonic() - upload_started, 3)
            report["stage"] = "complete_upload"
            completed = _json(client, "POST",
                              f"/api/admin/lesson-contents/{content_id}/complete-upload",
                              body={"fileSize": size})
            report["m2_upload_status"] = completed.get("uploadStatus")
            report["m2_complete_seconds"] = round(time.monotonic() - upload_started, 3)
            report["stage"] = "wait_for_index"
            deadline = upload_started + timeout_seconds
            while time.monotonic() < deadline:
                status = _json(client, "GET", f"/api/admin/courses/{course_id}/ai/index-status")
                item = next((item for item in status.get("items", [])
                             if str(item.get("content_id")) == content_id), None)
                if item and item.get("state") in {"READY", "FAILED", "UNSUPPORTED"}:
                    report["state"] = item["state"]
                    report["error_code"] = item.get("error_code")
                    break
                time.sleep(2)
            else:
                report["state"] = "TIMEOUT"
            report["upload_to_state_seconds"] = round(time.monotonic() - upload_started, 3)
            report["stage"] = "complete"
    except (httpx.HTTPError, ValueError, KeyError) as exc:
        report["state"] = "ERROR"
        report["error_type"] = type(exc).__name__
        if isinstance(exc, httpx.HTTPStatusError):
            report["http_status"] = exc.response.status_code
    finally:
        report["total_seconds"] = round(time.monotonic() - started, 3)
        if course_id:
            try:
                with httpx.Client(base_url=base_url, timeout=60, trust_env=False) as client:
                    auth = _json(client, "POST", "/api/auth/login",
                                 body={"email": email, "password": password})
                    client.headers["Authorization"] = "Bearer " + auth["accessToken"]
                    _json(client, "PATCH", f"/api/admin/courses/{course_id}/status",
                          body={"status": "ARCHIVED"})
                    report["cleanup"]["archived"] = True
                    if content_id:
                        _json(client, "DELETE", f"/api/admin/lesson-contents/{content_id}")
                        report["cleanup"]["content_deleted"] = True
            except (httpx.HTTPError, ValueError, KeyError) as exc:
                report["cleanup"]["error_type"] = type(exc).__name__
        output.parent.mkdir(parents=True, exist_ok=True)
        output.write_text(json.dumps(report, ensure_ascii=False, indent=2) + "\n",
                          encoding="utf-8")
    return report


def main() -> None:
    parser = argparse.ArgumentParser(description=__doc__)
    parser.add_argument("--pdf", type=Path, required=True)
    parser.add_argument("--output", type=Path, required=True)
    parser.add_argument("--base-url", default="http://127.0.0.1:8080")
    parser.add_argument("--subject-id", required=True)
    parser.add_argument("--timeout-seconds", type=int, default=180)
    args = parser.parse_args()
    result = run(pdf=args.pdf, output=args.output, base_url=args.base_url,
                 subject_id=args.subject_id,
                 email=os.environ.get("AI_TUTOR_EVAL_ADMIN_EMAIL", ""),
                 password=os.environ.get("AI_TUTOR_EVAL_ADMIN_PASSWORD", ""),
                 timeout_seconds=args.timeout_seconds)
    print(json.dumps(result, ensure_ascii=False, indent=2))
    if result["state"] != "READY" or result["cleanup"].get("error_type"):
        raise SystemExit(1)


if __name__ == "__main__":
    main()

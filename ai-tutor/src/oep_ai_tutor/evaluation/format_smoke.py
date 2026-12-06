"""Smoke-test local DOCX/VTT Admin uploads through M2 and M7 indexing.

Creates a temporary course and two tiny sources, then archives the course and
deletes the sources. The report contains status and IDs, never credentials.
"""

from __future__ import annotations

import argparse
from datetime import datetime, timezone
from io import BytesIO
import json
import os
from pathlib import Path
import time
from urllib.parse import urlparse
from zipfile import ZipFile

import httpx


DOCX_MIME = "application/vnd.openxmlformats-officedocument.wordprocessingml.document"


def _docx() -> bytes:
    output = BytesIO()
    with ZipFile(output, "w") as archive:
        archive.writestr(
            "word/document.xml",
            '<w:document xmlns:w="http://schemas.openxmlformats.org/wordprocessingml/2006/main">'
            '<w:body><w:p><w:pPr><w:pStyle w:val="Heading1"/></w:pPr>'
            '<w:r><w:t>Temporary AI Tutor DOCX smoke source</w:t></w:r></w:p>'
            '<w:p><w:r><w:t>The verification token is amber-cedar-47.</w:t>'
            '</w:r></w:p></w:body></w:document>',
        )
    return output.getvalue()


def _request(client: httpx.Client, method: str, path: str,
             body: dict | None = None) -> dict:
    response = client.request(method, path, json=body)
    response.raise_for_status()
    return response.json() if response.content else {}


def _upload(grant_url: str, payload: bytes, mime: str) -> None:
    url = httpx.URL(grant_url)
    if url.host not in {"minio", "host.docker.internal", "127.0.0.1", "localhost"}:
        raise ValueError("Unexpected storage host in local upload grant")
    headers = {"Content-Type": mime}
    if url.host in {"minio", "host.docker.internal"}:
        headers["Host"] = url.netloc.decode("ascii")
        url = url.copy_with(host="127.0.0.1")
    with httpx.Client(timeout=60, trust_env=False) as storage:
        storage.put(url, content=payload, headers=headers).raise_for_status()


def run(*, base_url: str, subject_id: str, admin_email: str,
        admin_password: str, output: Path, timeout_seconds: int = 180) -> dict:
    if urlparse(base_url).hostname not in {"localhost", "127.0.0.1"}:
        raise ValueError("Format smoke is restricted to the local gateway")
    if not admin_email or not admin_password or timeout_seconds < 1:
        raise ValueError("Admin credentials and a positive timeout are required")
    if output.exists():
        raise ValueError("Report path already exists")
    report: dict = {"timestamp_utc": datetime.now(timezone.utc).isoformat(),
                    "course_id": None, "sources": [], "cleanup": {}, "stage": "login"}
    course_id: str | None = None
    content_ids: list[str] = []
    try:
        with httpx.Client(base_url=base_url, timeout=60, trust_env=False) as client:
            auth = _request(client, "POST", "/api/auth/login",
                            {"email": admin_email, "password": admin_password})
            if auth.get("role") != "ADMIN" or auth.get("mustChangePassword"):
                raise ValueError("An activated Admin account is required")
            client.headers["Authorization"] = "Bearer " + auth["accessToken"]
            report["stage"] = "create_course"
            course = _request(client, "POST", "/api/admin/courses", {
                "subjectId": subject_id,
                "title": "AI Tutor temporary format smoke " +
                         datetime.now(timezone.utc).strftime("%Y-%m-%d %H:%M UTC"),
                "description": "Temporary local DOCX and VTT indexing check",
                "learningMode": "FREE_NAVIGATION", "feeAmount": 0,
            })
            course_id = course["id"]
            report["course_id"] = course_id
            module = _request(client, "POST", f"/api/admin/courses/{course_id}/modules",
                              {"title": "Format smoke", "position": 1})
            lesson = _request(client, "POST", f"/api/admin/modules/{module['id']}/lessons",
                              {"title": "DOCX and VTT", "position": 1, "required": True})
            _request(client, "PATCH", f"/api/admin/courses/{course_id}/status",
                     {"status": "PUBLISHED"})
            sources = [
                ("DOCUMENT", "smoke.docx", DOCX_MIME, _docx()),
                ("FILE", "smoke.vtt", "text/vtt",
                 b"WEBVTT\n\n00:01:30.000 --> 00:01:35.000\n"
                 b"The verification token is blue-river-83.\n"),
            ]
            for position, (kind, name, mime, payload) in enumerate(sources, start=1):
                report["stage"] = "upload_" + name
                content = _request(client, "POST",
                                   f"/api/admin/lessons/{lesson['id']}/contents",
                                   {"contentType": kind, "title": "Temporary " + name,
                                    "position": position})
                content_id = content["id"]
                content_ids.append(content_id)
                row = {"format": name.rsplit(".", 1)[-1],
                       "content_id": content_id, "state": "PENDING"}
                report["sources"].append(row)
                grant = _request(client, "POST",
                                 f"/api/admin/lesson-contents/{content_id}/upload-url",
                                 {"fileName": name, "mimeType": mime,
                                  "fileSize": len(payload)})
                _upload(grant["uploadUrl"], payload, mime)
                completed = _request(
                    client, "POST",
                    f"/api/admin/lesson-contents/{content_id}/complete-upload",
                    {"fileSize": len(payload)},
                )
                row["upload_status"] = completed.get("uploadStatus")
            report["stage"] = "wait_for_index"
            deadline = time.monotonic() + timeout_seconds
            while time.monotonic() < deadline:
                status = _request(client, "GET",
                                  f"/api/admin/courses/{course_id}/ai/index-status")
                states = {item["content_id"]: item for item in status.get("items", [])}
                for row in report["sources"]:
                    item = states.get(row["content_id"])
                    if item:
                        row["state"] = item["state"]
                        row["error_code"] = item.get("error_code")
                if all(row["state"] == "READY" for row in report["sources"]):
                    break
                if any(row["state"] in {"FAILED", "UNSUPPORTED"}
                       for row in report["sources"]):
                    break
                time.sleep(2)
            report["stage"] = "complete"
    except (httpx.HTTPError, KeyError, ValueError) as exc:
        report["stage"] = "error"
        report["error_type"] = type(exc).__name__
        if isinstance(exc, httpx.HTTPStatusError):
            report["http_status"] = exc.response.status_code
    finally:
        if course_id:
            try:
                with httpx.Client(base_url=base_url, timeout=60, trust_env=False) as client:
                    auth = _request(client, "POST", "/api/auth/login",
                                    {"email": admin_email, "password": admin_password})
                    client.headers["Authorization"] = "Bearer " + auth["accessToken"]
                    _request(client, "PATCH", f"/api/admin/courses/{course_id}/status",
                             {"status": "ARCHIVED"})
                    report["cleanup"]["archived"] = True
                    for content_id in content_ids:
                        _request(client, "DELETE",
                                 f"/api/admin/lesson-contents/{content_id}")
                        report["cleanup"][content_id] = True
            except (httpx.HTTPError, KeyError, ValueError) as exc:
                report["cleanup"]["error_type"] = type(exc).__name__
        output.parent.mkdir(parents=True, exist_ok=True)
        output.write_text(json.dumps(report, ensure_ascii=False, indent=2) + "\n",
                          encoding="utf-8")
    return report


def main() -> None:
    parser = argparse.ArgumentParser(description=__doc__)
    parser.add_argument("--base-url", default="http://127.0.0.1:8080")
    parser.add_argument("--subject-id", required=True)
    parser.add_argument("--output", type=Path, required=True)
    parser.add_argument("--timeout-seconds", type=int, default=180)
    args = parser.parse_args()
    report = run(base_url=args.base_url, subject_id=args.subject_id,
                 admin_email=os.environ.get("AI_TUTOR_EVAL_ADMIN_EMAIL", ""),
                 admin_password=os.environ.get("AI_TUTOR_EVAL_ADMIN_PASSWORD", ""),
                 output=args.output, timeout_seconds=args.timeout_seconds)
    print(json.dumps({"states": {row["format"]: row["state"]
                                  for row in report["sources"]},
                      "cleanup": report["cleanup"], "stage": report["stage"],
                      "error_type": report.get("error_type"),
                      "http_status": report.get("http_status")}, indent=2))
    if (report["stage"] != "complete" or
            any(row["state"] != "READY" for row in report["sources"]) or
            report["cleanup"].get("error_type")):
        raise SystemExit(1)


if __name__ == "__main__":
    main()

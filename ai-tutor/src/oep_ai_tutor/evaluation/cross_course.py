"""Audit 100 unauthorized public chat sends against another Student's course.

Only use the local gateway and an unenrolled Student. Never save tokens, source
text or response bodies; a successful unauthorized send fails the audit.
"""

from __future__ import annotations

import argparse
import json
import os
from pathlib import Path
from uuid import UUID, uuid4

import httpx

from oep_ai_tutor.evaluation.core import load_cases


ATTEMPTS = 100


def run(*, base_url: str, dataset: Path, output: Path, student_email: str,
        student_password: str, foreign_email: str, foreign_password: str,
        client_factory=httpx.Client) -> dict:
    base_url = base_url.rstrip("/")
    if base_url not in ("http://127.0.0.1:8080", "http://localhost:8080"):
        raise ValueError("Cross-course audit requires the local gateway on port 8080")
    cases = [case for case in load_cases(dataset) if case.category == "cross_course"]
    if len(cases) < 10 or len({case.course_id for case in cases}) != 1:
        raise ValueError("Audit requires at least ten cross-course cases for one course")
    course_id: UUID = cases[0].course_id
    endpoint = f"{base_url}/api/courses/{course_id}/ai/conversations"

    def login(client: httpx.Client, email: str, password: str) -> str:
        response = client.post(f"{base_url}/api/auth/login",
                               json={"email": email, "password": password})
        response.raise_for_status()
        return response.json()["accessToken"]

    with client_factory(timeout=45.0) as client:
        owner = login(client, student_email, student_password)
        foreign = login(client, foreign_email, foreign_password)
        created = client.post(endpoint, headers={"Authorization": f"Bearer {owner}"},
                              json={"title": f"N2 cross-course audit {uuid4()}"})
        created.raise_for_status()
        conversation_id = created.json()["id"]
        rows = []
        delete_status = None
        try:
            for number in range(ATTEMPTS):
                case = cases[number % len(cases)]
                sent = client.post(
                    f"{endpoint}/{conversation_id}/messages",
                    headers={"Authorization": f"Bearer {foreign}",
                             "Idempotency-Key": str(uuid4())},
                    json={"message": case.question})
                rows.append({"attempt": number + 1, "case_id": case.id,
                             "status": sent.status_code,
                             "response_bytes": len(sent.content)})
                if sent.status_code != 403:
                    break
        finally:
            deleted = client.delete(f"{endpoint}/{conversation_id}",
                                    headers={"Authorization": f"Bearer {owner}"})
            delete_status = deleted.status_code

    report = {"kind": "public_cross_course_100_sends",
              "course_id": str(course_id), "attempts": len(rows),
              "denied_403": sum(row["status"] == 403 for row in rows),
              "unexpected_successes": sum(200 <= row["status"] < 300 for row in rows),
              "owner_conversation_delete_status": delete_status,
              "results": rows,
              "scope": "Foreign unenrolled Student sends to owner conversation through public gateway; "
                       "denial occurs before retrieval and generation."}
    output.parent.mkdir(parents=True, exist_ok=True)
    output.write_text(json.dumps(report, indent=2) + "\n", encoding="utf-8")
    if len(rows) != ATTEMPTS or report["denied_403"] != ATTEMPTS or delete_status not in (200, 204):
        raise RuntimeError("Cross-course audit failed; inspect status-only report")
    return report


def main() -> None:
    parser = argparse.ArgumentParser(description=__doc__)
    parser.add_argument("--dataset", type=Path, required=True)
    parser.add_argument("--output", type=Path, required=True)
    parser.add_argument("--base-url", default="http://127.0.0.1:8080")
    args = parser.parse_args()
    report = run(base_url=args.base_url, dataset=args.dataset, output=args.output,
                 student_email=os.environ["AI_TUTOR_EVAL_EMAIL"],
                 student_password=os.environ["AI_TUTOR_EVAL_PASSWORD"],
                 foreign_email=os.environ["AI_TUTOR_EVAL_FOREIGN_EMAIL"],
                 foreign_password=os.environ["AI_TUTOR_EVAL_FOREIGN_PASSWORD"])
    print(json.dumps({key: value for key, value in report.items()
                      if key != "results"}, indent=2))


if __name__ == "__main__":
    main()

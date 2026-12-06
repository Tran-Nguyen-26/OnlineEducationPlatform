"""Exercise one public SSE turn and same-key replay through the local gateway."""

from __future__ import annotations

import argparse
import json
import os
import time
from uuid import UUID, uuid4

import httpx


def events(response: httpx.Response, started: float) -> tuple[list[tuple[str, dict]], float | None]:
    frames = []
    first_delta_ms = None
    event = None
    data = None
    for line in response.iter_lines():
        if not line:
            if event is not None and data is not None:
                frames.append((event, json.loads(data)))
                if event == "delta" and first_delta_ms is None:
                    first_delta_ms = (time.perf_counter() - started) * 1000
            event, data = None, None
        elif line.startswith("event: "):
            event = line[7:]
        elif line.startswith("data: "):
            data = line[6:]
    if event is not None and data is not None:
        frames.append((event, json.loads(data)))
        if event == "delta" and first_delta_ms is None:
            first_delta_ms = (time.perf_counter() - started) * 1000
    return frames, first_delta_ms


def run(course_id: UUID, question: str, email: str, password: str) -> dict:
    base = "http://127.0.0.1:8080"
    with httpx.Client(timeout=120.0) as client:
        login = client.post(base + "/api/auth/login",
                            json={"email": email, "password": password})
        login.raise_for_status()
        headers = {"Authorization": "Bearer " + login.json()["accessToken"]}
        root = f"{base}/api/courses/{course_id}/ai/conversations"
        created = client.post(root, headers=headers,
                              json={"title": "SSE smoke " + str(uuid4())})
        created.raise_for_status()
        conversation_id = created.json()["id"]
        key = str(uuid4())
        path = root + "/" + conversation_id + "/messages/stream"
        try:
            outputs = []
            for _ in range(2):
                started = time.perf_counter()
                with client.stream("POST", path,
                                   headers={**headers, "Idempotency-Key": key,
                                            "Accept": "text/event-stream"},
                                   json={"message": question}) as response:
                    frames, first_delta_ms = (events(response, started)
                                              if response.status_code == 200 else ([], None))
                    outputs.append({"status": response.status_code,
                                    "content_type": response.headers.get("content-type", ""),
                                    "events": frames, "first_delta_ms": first_delta_ms,
                                    "completion_ms": (time.perf_counter() - started) * 1000,
                                    "bytes": response.num_bytes_downloaded,
                                    "server": response.headers.get("server", "")})
            first, replay = outputs
            first_names = [name for name, _ in first["events"]]
            replay_names = [name for name, _ in replay["events"]]
            final = next((data for name, data in first["events"] if name == "final"), None)
            terminal_error = next((data for name, data in first["events"] if name == "error"), None)
            passed = (first["status"] == replay["status"] == 200 and
                      first["content_type"].startswith("text/event-stream") and
                      first_names[0:1] == ["start"] and first_names[-1:] == ["final"] and
                      "delta" in first_names and "error" not in first_names and
                      replay_names == ["start", "final"] and final is not None and
                      final.get("assistant_message", {}).get("answer_status") == "ANSWERED" and
                      len(final["assistant_message"].get("citations", [])) >= 1)
            return {"passed": passed, "first_status": first["status"],
                    "first_events": ([first_names[0], f"delta x{first_names.count('delta')}",
                                      first_names[-1]] if first_names else []),
                    "first_bytes": first["bytes"],
                    "terminal_event": first_names[-1] if first_names else None,
                    "error_code": terminal_error.get("code") if terminal_error else None,
                    "first_delta_ms": first["first_delta_ms"],
                    "completion_ms": first["completion_ms"],
                    "replay_status": replay["status"], "replay_bytes": replay["bytes"],
                    "replay_content_type": replay["content_type"],
                    "replay_server": replay["server"],
                    "replay_events": replay_names,
                    "answer_status": final.get("assistant_message", {}).get("answer_status")
                    if final else None,
                    "citation_count": len(final["assistant_message"].get("citations", []))
                    if final else 0}
        finally:
            client.delete(root + "/" + conversation_id, headers=headers)


def main() -> None:
    parser = argparse.ArgumentParser(description=__doc__)
    parser.add_argument("--course-id", type=UUID, required=True)
    parser.add_argument("--question", required=True)
    args = parser.parse_args()
    result = run(args.course_id, args.question,
                 os.environ["AI_TUTOR_SMOKE_EMAIL"],
                 os.environ["AI_TUTOR_SMOKE_PASSWORD"])
    print(json.dumps(result, ensure_ascii=True))
    if not result["passed"]:
        raise SystemExit(1)


if __name__ == "__main__":
    main()

from __future__ import annotations

from datetime import datetime, timedelta, timezone
from uuid import uuid4

import jwt
import pytest
from fastapi.testclient import TestClient
from pydantic import ValidationError

from oep_ai_tutor.app import create_app
from oep_ai_tutor.chat.routes import SendTurn, _cited_chunks, _looks_like_refusal
from oep_ai_tutor.indexing.parsing import chunk_passages, parse_json
from oep_ai_tutor.search.retrieval import Evidence
from oep_ai_tutor.security import AUDIENCE, ISSUER, STUDENT_SCOPE, AssertionVerifier


def test_send_turn_enforces_1000_char_limit():
    SendTurn(message="a" * 1000, readable_lesson_ids=[])
    with pytest.raises(ValidationError):
        SendTurn(message="a" * 1001, readable_lesson_ids=[])


def test_cited_chunks_ignores_code_blocks_and_array_identifiers():
    chunk1 = uuid4()
    ev = [Evidence(chunk_id=chunk1, revision_id=uuid4(), content_id=uuid4(), course_id=uuid4(),
                   lesson_id=uuid4(), version_number=1, source_title="Intro", page_number=1,
                   heading=None, json_path=None, text="hello", score=0.9)]
    # Array indexing and code block [2] should be ignored
    answer = "Use `arr[2]` in ```python\nx = items[9]\n``` as shown [1]."
    assert _cited_chunks(answer, ev) == (chunk1,)
    assert not _looks_like_refusal("Here is code ```\ninsufficient_evidence\n``` [1].")


def test_assertion_verifier_rejects_replayed_jti(monkeypatch):
    secret = "s" * 32
    verifier = AssertionVerifier(secret)
    now = int(datetime.now(timezone.utc).timestamp())
    course_id = uuid4()
    req_id = uuid4()
    token = jwt.encode(
        {
            "iss": ISSUER,
            "aud": AUDIENCE,
            "sub": str(uuid4()),
            "iat": now,
            "nbf": now,
            "exp": now + 30,
            "jti": str(uuid4()),
            "course_id": str(course_id),
            "request_id": str(req_id),
            "scope": STUDENT_SCOPE,
        },
        secret,
        algorithm="HS256",
    )
    verifier.verify_student(token, course_id=course_id, request_id=req_id)
    with pytest.raises(Exception):
        verifier.verify_student(token, course_id=course_id, request_id=req_id)


def test_parse_json_coalesces_tiny_adjacent_leaves():
    payload = '{"items": ["a", "b", "c", "d"]}'
    chunks = chunk_passages(parse_json(payload))
    assert len(chunks) == 1
    assert '"a"' in chunks[0].text and '"d"' in chunks[0].text


def test_correlation_id_and_metrics_endpoint(monkeypatch):
    monkeypatch.setenv("AI_TUTOR_SERVICE_JWT_SECRET", "s" * 32)
    monkeypatch.setattr("oep_ai_tutor.app.render_metrics", lambda *_: "oep_ai_rabbit_pending 0\n")
    client = TestClient(create_app())
    r1 = client.get("/healthz", headers={"X-Correlation-Id": "corr-wave0-123"})
    assert r1.status_code == 200
    assert r1.headers.get("X-Correlation-Id") == "corr-wave0-123"

    r2 = client.get("/metrics")
    assert r2.status_code == 200
    assert "oep_ai_rabbit_pending 0" in r2.text

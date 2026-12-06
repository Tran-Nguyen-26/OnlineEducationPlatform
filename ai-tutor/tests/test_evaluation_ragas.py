import hashlib
import json
from dataclasses import dataclass
from uuid import uuid4

import pytest

from oep_ai_tutor.evaluation import ragas as evaluation_ragas


@dataclass
class Hit:
    text: str
    chunk_id: str = "chunk"


def test_prepare_preserves_retrieval_order_and_cited_context(tmp_path, monkeypatch):
    course_id, content_id = uuid4(), uuid4()
    dataset = tmp_path / "cases.jsonl"
    dataset.write_text(json.dumps({
        "id": "case-1", "course_id": str(course_id), "question": "Câu hỏi?",
        "relevant_evidence": [{"content_id": str(content_id),
                               "page_number": 1, "version_number": 1}],
        "expected_facts": ["Sự thật A", "Sự thật B"], "reviewed": True,
    }) + "\n", encoding="utf-8")
    report = tmp_path / "run.json"
    report.write_text(json.dumps({"cases": [{"id": "case-1", "question": "Câu hỏi?",
        "retrieval_hits": [{"chunk_id": str(uuid4())}, {"chunk_id": str(uuid4())}]}],
        "dataset_sha256": hashlib.sha256(dataset.read_bytes()).hexdigest(),
        "embedding_space": "test"}), encoding="utf-8")
    monkeypatch.setattr(evaluation_ragas, "build_packet", lambda *a, **kw: {
        "cases": [{"id": "case-1", "answer": "Trả lời", "answer_status": "ANSWERED",
                   "chat_status": 201, "citations": [{"chunk_id": "cited-id",
                                                       "full_chunk_text": "Cited full text"}],
                   "review": {"all_claims_grounded": None}}]})
    monkeypatch.setattr(evaluation_ragas, "saved_evidence", lambda *a, **kw: [
        Hit("First retrieved"), Hit("Second retrieved")])

    packet = evaluation_ragas.prepare(dataset, report, connection=object(),
                                      space_key="test", dimension=1024)
    row = evaluation_ragas.validate_packet(packet)[0]
    assert row["retrieved_contexts"] == ["First retrieved", "Second retrieved"]
    assert row["cited_contexts"] == ["Cited full text"]
    assert row["reference"] == "Sự thật A\nSự thật B"


def test_validate_packet_rejects_answer_without_cited_source():
    packet = {"dataset_sha256": "digest", "embedding_space": "test", "cases": [{
        "id": "case-1", "question": "Q", "reference": "A", "response": "A",
        "answer_status": "ANSWERED", "chat_status": 201,
        "retrieved_contexts": ["A"], "cited_contexts": [],
    }]}
    with pytest.raises(ValueError, match="grounded answer inputs"):
        evaluation_ragas.validate_packet(packet)


def test_score_uses_cited_chunks_for_faithfulness_and_retrieved_for_precision(
        tmp_path, monkeypatch):
    metrics = pytest.importorskip("ragas.metrics.collections")
    calls = []

    class Faithfulness:
        def __init__(self, llm):
            assert llm == "fake-judge"

        def score(self, **kwargs):
            calls.append(("faithfulness", kwargs))
            return type("Result", (), {"value": 0.8})()

    class ContextPrecision:
        def __init__(self, llm):
            assert llm == "fake-judge"

        def score(self, **kwargs):
            calls.append(("precision", kwargs))
            return type("Result", (), {"value": 0.6})()

    monkeypatch.setattr(metrics, "Faithfulness", Faithfulness)
    monkeypatch.setattr(metrics, "ContextPrecision", ContextPrecision)
    packet = {"dataset_sha256": "digest", "embedding_space": "test", "cases": [{
        "id": "case-1", "question": "Q", "reference": "A", "response": "A",
        "answer_status": "ANSWERED", "chat_status": 201,
        "retrieved_contexts": ["top hit", "cited hit"],
        "cited_contexts": ["cited hit"],
    }]}
    output = tmp_path / "scores.json"
    summary = evaluation_ragas.score(packet, model="fake-model", judge="fake-judge",
                                     output=output)
    assert summary["cases_scored"] == 1
    assert calls[0][1]["retrieved_contexts"] == ["cited hit"]
    assert calls[1][1]["retrieved_contexts"] == ["top hit", "cited hit"]
    assert evaluation_ragas.score(packet, model="fake-model", judge="fake-judge",
                                  output=output, resume=True)["cases_scored"] == 1
    assert len(calls) == 2


def test_judge_error_is_sanitized_and_only_failed_metric_retries(tmp_path, monkeypatch):
    metrics = pytest.importorskip("ragas.metrics.collections")
    attempts = {"faithfulness": 0, "context_precision": 0}

    class Faithfulness:
        def __init__(self, llm):
            pass

        def score(self, **kwargs):
            attempts["faithfulness"] += 1
            if attempts["faithfulness"] == 1:
                raise ValueError("private provider body")
            return type("Result", (), {"value": 0.75, "reason": "checked"})()

    class ContextPrecision:
        def __init__(self, llm):
            pass

        def score(self, **kwargs):
            attempts["context_precision"] += 1
            return type("Result", (), {"value": 0.5, "reason": None})()

    monkeypatch.setattr(metrics, "Faithfulness", Faithfulness)
    monkeypatch.setattr(metrics, "ContextPrecision", ContextPrecision)
    packet = {"dataset_sha256": "digest", "embedding_space": "test", "cases": [{
        "id": "case-1", "question": "Q", "reference": "A", "response": "A",
        "answer_status": "ANSWERED", "chat_status": 201,
        "retrieved_contexts": ["A"], "cited_contexts": ["A"],
    }]}
    output = tmp_path / "scores.json"
    first = evaluation_ragas.score(packet, model="judge", judge=object(), output=output)
    assert first["judge_error_cases"] == 1
    assert "private provider body" not in output.read_text(encoding="utf-8")
    second = evaluation_ragas.score(packet, model="judge", judge=object(),
                                    output=output, resume=True, retry_errors=True)
    assert second["judge_error_cases"] == 0
    assert attempts == {"faithfulness": 2, "context_precision": 1}

from __future__ import annotations

from copy import deepcopy
from dataclasses import replace
import json
import sys
from uuid import uuid4

import pytest

from oep_ai_tutor.evaluation import grounding as evaluation_grounding
from oep_ai_tutor.evaluation.core import EvalCase, GoldEvidence
from oep_ai_tutor.search.retrieval import Evidence


def _sample():
    course, lesson, content, chunk = (uuid4() for _ in range(4))
    case = EvalCase("in-01", course, "What is the answer?",
                    (GoldEvidence(content, 2, 3),), ("The answer is 42",), True)
    citation = {"chunk_id": str(chunk), "content_id": str(content),
                "lesson_id": str(lesson), "source_title": "Current PDF",
                "excerpt": "The answer is 42.", "version_number": 3,
                "page_number": 2, "heading": None, "json_path": None}
    report = {"dataset_sha256": "digest", "embedding_space": "space", "incomplete": False,
              "cases": [{"id": case.id, "question": case.question, "chat_status": 201,
                         "answer_status": "ANSWERED", "answer": "42 [1]",
                         "citations": [citation]}]}
    source = {"content_id": content, "lesson_id": lesson, "version_number": 3,
              "source_title": "Current PDF", "page_number": 2, "heading": None,
              "json_path": None, "chunk_text": "The answer is 42."}
    return case, report, chunk, source


def test_packet_requires_current_matching_full_source(monkeypatch):
    case, report, chunk, source = _sample()
    monkeypatch.setattr(evaluation_grounding, "current_evidence",
                        lambda *args, **kwargs: {chunk: source})
    packet = evaluation_grounding.build_packet(
        [case], report, connection=object(), dimension=1024,
        dataset_sha256="digest", space_key="space")
    item = packet["cases"][0]
    assert item["citations"][0]["full_chunk_text"] == "The answer is 42."
    assert item["review"]["all_claims_grounded"] is None

    stale = deepcopy(report)
    stale["cases"][0]["citations"][0]["version_number"] = 2
    with pytest.raises(ValueError, match="no longer matches source"):
        evaluation_grounding.build_packet(
            [case], stale, connection=object(), dimension=1024,
            dataset_sha256="digest", space_key="space")
    monkeypatch.setattr(evaluation_grounding, "current_evidence",
                        lambda *args, **kwargs: {})
    with pytest.raises(ValueError, match="stale or foreign"):
        evaluation_grounding.build_packet(
            [case], report, connection=object(), dimension=1024,
            dataset_sha256="digest", space_key="space")


def test_packet_scoring_requires_explicit_review(monkeypatch):
    case, report, chunk, source = _sample()
    monkeypatch.setattr(evaluation_grounding, "current_evidence",
                        lambda *args, **kwargs: {chunk: source})
    packet = evaluation_grounding.build_packet(
        [case], report, connection=object(), dimension=1024,
        dataset_sha256="digest", space_key="space")
    with pytest.raises(ValueError, match="needs two human verdicts"):
        evaluation_grounding.score_packet(packet)
    packet["cases"][0]["review"] = {"all_claims_grounded": False,
                                     "answer_matches_expected_facts": True,
                                     "notes": "The answer adds an unsupported claim."}
    assert evaluation_grounding.score_packet(packet)["groundedness_among_answers"] == 0


def test_packet_rejects_unreviewed_and_incomplete_cases(monkeypatch):
    case, report, chunk, source = _sample()
    monkeypatch.setattr(evaluation_grounding, "current_evidence",
                        lambda *args, **kwargs: {chunk: source})
    report["incomplete"] = True
    with pytest.raises(ValueError, match="complete run"):
        evaluation_grounding.build_packet(
            [case], report, connection=object(), dimension=1024,
            dataset_sha256="digest", space_key="space")
    report["incomplete"] = False
    report["cases"][0]["chat_status"] = 503
    with pytest.raises(ValueError, match="without a successful chat"):
        evaluation_grounding.build_packet(
            [case], report, connection=object(), dimension=1024,
            dataset_sha256="digest", space_key="space")


def test_probe_packet_exports_current_source_and_rejects_foreign_citation(monkeypatch):
    case, _, chunk, source = _sample()
    lesson = source["lesson_id"]
    evidence = Evidence(chunk, uuid4(), source["content_id"], case.course_id,
                        lesson, 3, "Current PDF", "The answer is 42.", 2,
                        None, None, .8)
    monkeypatch.setattr(evaluation_grounding, "saved_evidence",
                        lambda *args, **kwargs: [evidence])
    retrieval = {"dataset_sha256": "digest", "embedding_space": "space",
                 "incomplete": False, "cases": [{"id": case.id,
                 "question": case.question, "retrieval_hits": []}]}
    probe = {"dataset_sha256": "digest", "embedding_space": "space",
             "prompt_sha256": "prompt", "incomplete": False,
             "cases": [{"id": case.id, "answer_status": "ANSWERED",
                        "answer": "42 [1]", "cited_chunks": [str(chunk)]}]}
    kwargs = dict(connection=object(), dimension=1024,
                  dataset_sha256="digest", space_key="space")
    packet = evaluation_grounding.build_probe_packet(
        [case], probe, retrieval, **kwargs)
    assert packet["cases"][0]["citations"][0]["full_chunk_text"] == "The answer is 42."
    assert packet["cases"][0]["review"]["all_claims_grounded"] is None
    probe["cases"][0]["cited_chunks"] = [str(uuid4())]
    with pytest.raises(ValueError, match="outside saved retrieval"):
        evaluation_grounding.build_probe_packet([case], probe, retrieval, **kwargs)


def test_cli_selects_in_scope_cases_from_full_dataset(monkeypatch, tmp_path):
    case, report, _, _ = _sample()
    other = replace(case, id="out-01", category="out_of_scope")
    dataset = tmp_path / "benchmark.jsonl"
    dataset.write_text("full dataset", encoding="utf-8")
    run = tmp_path / "run.json"
    run.write_text(json.dumps(report), encoding="utf-8")
    output = tmp_path / "packet.json"
    monkeypatch.setenv("AI_TUTOR_DATABASE_URL", "test")
    monkeypatch.setenv("AI_TUTOR_EMBEDDING_DIMENSION", "1024")
    monkeypatch.setenv("AI_TUTOR_EMBEDDING_SPACE_KEY", "space")
    monkeypatch.setattr(evaluation_grounding, "load_cases", lambda path: [case, other])
    monkeypatch.setattr(evaluation_grounding.psycopg, "connect",
                        lambda *args, **kwargs: _Connection())
    monkeypatch.setattr(evaluation_grounding, "build_packet",
                        lambda cases, report, **kwargs: {"cases": [{"review": {}}]
                                                   if [item.id for item in cases] == [case.id]
                                                   else []})
    monkeypatch.setattr(sys, "argv", ["evaluation_grounding", "--dataset", str(dataset),
                                      "--run", str(run), "--output", str(output),
                                      "--category", "in_scope"])
    evaluation_grounding.main()
    assert len(json.loads(output.read_text(encoding="utf-8"))["cases"]) == 1


class _Connection:
    def __enter__(self):
        return self

    def __exit__(self, *args):
        return False

from __future__ import annotations

import json
from uuid import uuid4

import httpx
import pytest

from oep_ai_tutor.evaluation import prompt_probe as probe
from oep_ai_tutor.evaluation.core import EvalCase, GoldEvidence
from oep_ai_tutor.generation.provider import GenerationProviderError, GenerationResult
from oep_ai_tutor.search.retrieval import Evidence


class FakeProvider:
    model = "fake"
    calls = 0

    def generate(self, instructions, messages):
        self.calls += 1
        assert instructions == "Candidate instructions"
        assert "The answer is 42." in messages[0].content
        return GenerationResult("The answer is 42. 【1】", 20, 10, self.model)


def _case_and_report():
    course, lesson, content, revision, chunk = (uuid4() for _ in range(5))
    case = EvalCase("rag-01", course, "What is the answer?",
                    (GoldEvidence(content, 2, 1),), ("42",), True)
    evidence = Evidence(chunk, revision, content, course, lesson, 1,
                        "Current PDF", "The answer is 42.", 2, None, None, .8)
    report = {"dataset_sha256": "digest", "embedding_space": "space",
              "incomplete": False,
              "cases": [{"id": "rag-01", "question": case.question,
                         "retrieval_hits": [{"chunk_id": str(chunk),
                                             "content_id": str(content),
                                             "page_number": 2, "score": .8}]}]}
    return case, evidence, report


def test_probe_replays_current_hits_and_resumes_without_new_provider_call(monkeypatch, tmp_path):
    case, evidence, report = _case_and_report()
    monkeypatch.setattr(probe, "saved_evidence", lambda *args, **kwargs: [evidence])
    provider = FakeProvider()
    output = tmp_path / "probe.json"
    kwargs = dict(connection=object(), provider=provider,
                  instructions="Candidate instructions", space_key="space",
                  dimension=1024, dataset_sha256="digest", pause_seconds=0,
                  output=output)
    result = probe.probe([case], report, **kwargs)
    assert result == {"cases": 1, "answered": 1, "abstained": 0,
                      "provider_errors": 0, "gold_citations": 1}
    assert provider.calls == 1
    saved = json.loads(output.read_text(encoding="utf-8"))
    assert saved["incomplete"] is False
    assert saved["cases"][0]["cited_chunks"] == [str(evidence.chunk_id)]
    assert probe.probe([case], report, resume=True, **kwargs) == result
    assert provider.calls == 1


def test_probe_rejects_changed_prompt_or_dataset(monkeypatch, tmp_path):
    case, evidence, report = _case_and_report()
    monkeypatch.setattr(probe, "saved_evidence", lambda *args, **kwargs: [evidence])
    output = tmp_path / "probe.json"
    kwargs = dict(connection=object(), provider=FakeProvider(),
                  instructions="Candidate instructions", space_key="space",
                  dimension=1024, dataset_sha256="digest", pause_seconds=0,
                  output=output)
    probe.probe([case], report, **kwargs)
    with pytest.raises(ValueError, match="Cannot resume"):
        probe.probe([case], report, **{**kwargs, "instructions": "Changed", "resume": True})
    report["dataset_sha256"] = "other"
    with pytest.raises(ValueError, match="approved retrieval run"):
        probe.probe([case], report, **kwargs)


def test_probe_records_provider_http_status(monkeypatch, tmp_path):
    case, evidence, report = _case_and_report()
    monkeypatch.setattr(probe, "saved_evidence", lambda *args, **kwargs: [evidence])

    class FailingProvider:
        model = "fake"

        def generate(self, instructions, messages):
            response = httpx.Response(
                429, headers={"retry-after": "60"},
                request=httpx.Request("POST", "https://example.test/generate"))
            try:
                response.raise_for_status()
            except httpx.HTTPStatusError as exc:
                raise GenerationProviderError("Provider unavailable") from exc

    output = tmp_path / "probe.json"
    summary = probe.probe(
        [case], report, connection=object(), provider=FailingProvider(),
        instructions="Candidate instructions", space_key="space", dimension=1024,
        dataset_sha256="digest", pause_seconds=0, output=output)
    assert summary["provider_errors"] == 1
    saved = json.loads(output.read_text(encoding="utf-8"))["cases"][0]
    assert saved["provider_http_status"] == 429
    assert saved["retry_after"] == "60"

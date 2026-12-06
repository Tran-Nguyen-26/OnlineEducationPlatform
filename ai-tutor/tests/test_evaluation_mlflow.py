import hashlib
import json
from types import SimpleNamespace

import pytest

from oep_ai_tutor.evaluation.mlflow import checked_results, publish, summarize


def _sample():
    packet = {"dataset_sha256": "dataset", "embedding_space": "space",
              "source_metrics": {"recall_at_5": 0.9}, "cases": [{
        "id": "case-1", "question": "Private course question", "reference": "Private fact",
        "response": "Private answer", "answer_status": "ANSWERED", "chat_status": 201,
        "retrieved_contexts": ["Private retrieved text"],
        "cited_contexts": ["Private cited text"],
    }]}
    scores = {"packet_sha256": hashlib.sha256(json.dumps(
        packet, ensure_ascii=False, sort_keys=True).encode()).hexdigest(),
        "dataset_sha256": "dataset", "embedding_space": "space",
        "judge_model": "judge-v1", "incomplete": False,
        "cases": [{"id": "case-1", "answer_status": "ANSWERED",
                   "faithfulness": 0.8, "context_precision": 0.6}]}
    return packet, scores


def test_publish_logs_comparable_metrics_without_course_text(monkeypatch):
    packet, scores = _sample()
    calls = []

    class FakeMlflow:
        def set_tracking_uri(self, uri):
            calls.append(("uri", uri))

        def set_experiment(self, name):
            calls.append(("experiment", name))

        def start_run(self, **kwargs):
            calls.append(("start", kwargs))
            return self

        def __enter__(self):
            self.info = SimpleNamespace(run_id="run-id", experiment_id="experiment-id")
            return self

        def __exit__(self, *_):
            return False

        def log_params(self, values):
            calls.append(("params", values))

        def log_metrics(self, values):
            calls.append(("metrics", values))

        def log_table(self, values, name):
            calls.append(("table", values, name))

        def log_dict(self, values, name):
            calls.append(("dict", values, name))

    monkeypatch.setattr("oep_ai_tutor.evaluation.mlflow._git_commit", lambda: "abc123")
    outcome = publish(packet, scores, tracking_uri="http://127.0.0.1:5000",
                      experiment="AI Tutor RAG", mlflow_module=FakeMlflow())
    assert outcome["run_id"] == "run-id"
    assert outcome["metrics"]["mean_faithfulness"] == 0.8
    assert outcome["metrics"]["source_recall_at_5"] == 0.9
    assert outcome["metrics"]["coverage"] == 1
    assert [item for item in calls if item[0] == "table"][0][2] == "per_case_scores.json"
    assert "Private" not in str(calls)


def test_publish_rejects_different_packet_and_invalid_score():
    packet, scores = _sample()
    scores["packet_sha256"] = "wrong"
    with pytest.raises(ValueError, match="do not match"):
        checked_results(packet, scores)
    packet, scores = _sample()
    scores["cases"][0]["faithfulness"] = 1.1
    with pytest.raises(ValueError, match="invalid faithfulness"):
        checked_results(packet, scores)


def test_partial_run_does_not_mix_full_source_metrics():
    packet, scores = _sample()
    packet["cases"].append({"id": "case-2"})
    metrics = summarize(packet, scores["cases"])
    assert metrics["coverage"] == 0.5
    assert "source_recall_at_5" not in metrics

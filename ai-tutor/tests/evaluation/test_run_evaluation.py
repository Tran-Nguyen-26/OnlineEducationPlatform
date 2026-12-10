"""Regression checks for the offline retrieval scorer's policy semantics."""
from pathlib import Path
import sys

sys.path.insert(0, str(Path(__file__).resolve().parents[2]))
from evaluation.scripts.run_evaluation import gold_match, metrics


def test_page_evidence_requires_correct_document_and_page():
    gold = {"document_id": "ML-002", "locator": {"page": 4}, "excerpt": "example"}
    assert gold_match({"document_id": "ML-002", "page": 4, "text": "different text"}, gold)
    assert not gold_match({"document_id": "ML-002", "page": 3, "text": "example"}, gold)
    assert not gold_match({"document_id": "DSA-002", "page": 4, "text": "example"}, gold)


def test_threshold_gates_best_score_without_filtering_lower_hits():
    chunks = [{"text": "a" * 100}, {"text": "b" * 100}]
    rows = [{"id": "answer", "type": "direct_factual", "behavior": "answer_with_citations", "gold_ranks": [2],
             "hits": [(0, 0.8), (1, 0.1)]},
            {"id": "absent", "type": "unanswerable", "behavior": "abstain", "gold_ranks": [],
             "hits": [(1, 0.2)]},
            {"id": "partial", "type": "unanswerable", "behavior": "abstain", "gold_ranks": [1],
             "hits": [(0, 0.8), (1, 0.1)]}]
    result = metrics(rows, chunks, 2, 0.5)
    assert result["hit_rate"] == 1
    assert result["answerable_cases"] == 1
    assert result["mrr"] == 0.5
    assert result["mean_context_chars"] == 200
    assert result["negative_gate_rate"] == 0.5

from pathlib import Path

from oep_ai_tutor.evaluation import load_cases
import pytest

from oep_ai_tutor.evaluation_chunking import (
    cosine, score_questions, validate_gold_versions,
)


DATASET = Path(__file__).resolve().parents[1] / "evaluation" / "poc_cases.jsonl"


def test_page_preserving_chunk_ranking_matches_gold_page():
    case = load_cases(DATASET)[0]
    source = case.relevant_evidence[0]
    chunks = [(source.content_id, 999, "wrong"),
              (source.content_id, source.page_number, "gold")]
    result = score_questions([case], [[1.0, 0.0]], chunks,
                             [[0.0, 1.0], [1.0, 0.0]])
    assert result["recall_at_5"] == 1
    assert result["mrr_at_5"] == 1
    assert result["case_ranks"] == {case.id: 1}
    assert cosine([1.0, 0.0], [0.0, 1.0]) == 0


def test_chunk_experiment_rejects_stale_gold_source():
    case = load_cases(DATASET)[0]
    gold = case.relevant_evidence[0]
    page = (gold.content_id, gold.version_number, gold.page_number, "text")
    validate_gold_versions([case], [page])
    stale = (gold.content_id, gold.version_number + 1, gold.page_number, "text")
    with pytest.raises(ValueError, match=case.id):
        validate_gold_versions([case], [stale])

from dataclasses import replace
import json

from oep_ai_tutor.evaluation.core import GoldEvidence, load_cases
import pytest

from oep_ai_tutor.evaluation.chunking import (
    cosine, rescore_saved, score_questions, validate_gold_versions,
)


@pytest.fixture
def case(tmp_path):
    path = tmp_path / "case.jsonl"
    path.write_text(json.dumps({
        "id": "synthetic-page", "course_id": "11111111-1111-4111-8111-111111111111",
        "question": "What does page 5 explain?",
        "relevant_evidence": [{"content_id": "22222222-2222-4222-8222-222222222222",
                               "page_number": 5, "version_number": 1}],
        "expected_facts": ["synthetic fact"], "reviewed": True,
    }) + "\n", encoding="utf-8")
    return load_cases(path)[0]


def test_page_preserving_chunk_ranking_matches_gold_page(case):
    source = case.relevant_evidence[0]
    chunks = [(source.content_id, 999, "wrong"),
              (source.content_id, source.page_number, "gold")]
    result = score_questions([case], [[1.0, 0.0]], chunks,
                             [[0.0, 1.0], [1.0, 0.0]])
    assert result["recall_at_5"] == 1
    assert result["mrr_at_5"] == 1
    assert result["case_ranks"] == {case.id: 1}
    assert cosine([1.0, 0.0], [0.0, 1.0]) == 0


def test_chunk_experiment_rejects_stale_gold_source(case):
    gold = case.relevant_evidence[0]
    page = (gold.content_id, gold.version_number, gold.page_number, "text")
    validate_gold_versions([case], [page])
    stale = (gold.content_id, gold.version_number + 1, gold.page_number, "text")
    with pytest.raises(ValueError, match=case.id):
        validate_gold_versions([case], [stale])


def test_saved_top_five_can_be_rescored_after_label_review(case):
    gold = case.relevant_evidence[0]
    chunks = [(gold.content_id, 999, "alternate"),
              (gold.content_id, gold.page_number, "original")]
    result = score_questions([case], [[1.0, 0.0]], chunks,
                             [[1.0, 0.0], [0.0, 1.0]])
    assert result["case_ranks"][case.id] == 2
    previous = {"course_id": str(case.course_id),
                "case_questions": {case.id: case.question},
                "source_versions": {str(gold.content_id): gold.version_number},
                "variants": [result]}
    revised = replace(case, relevant_evidence=(
        gold, GoldEvidence(gold.content_id, 999, gold.version_number)))
    rescored = rescore_saved([revised], previous)
    assert rescored["variants"][0]["case_ranks"][case.id] == 1
    assert rescored["variants"][0]["mrr_at_5"] == 1
    with pytest.raises(ValueError, match="source version"):
        rescore_saved([replace(revised, relevant_evidence=(
            GoldEvidence(gold.content_id, 999, gold.version_number + 1),))], previous)
    with pytest.raises(ValueError, match="per-case top-five"):
        rescore_saved([revised], {**previous, "variants": [{"case_hits": {}}]})

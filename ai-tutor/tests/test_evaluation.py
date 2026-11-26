import json
from pathlib import Path

import pytest

from oep_ai_tutor.evaluation import evidence_rank, load_cases, percentile, rescore, summarize


DATASET = Path(__file__).resolve().parents[1] / "evaluation" / "poc_cases.jsonl"


def test_poc_dataset_has_ten_distinct_cases_from_same_long_pdf():
    cases = load_cases(DATASET)
    assert len(cases) == 10
    assert len({case.id for case in cases}) == 10
    assert len({case.course_id for case in cases}) == 1
    assert {case.relevant_evidence[0].content_id for case in cases} == {
        cases[0].relevant_evidence[0].content_id}
    assert all(case.reviewed for case in cases)


def test_benchmark_tracks_partial_owner_approval_by_category():
    cases = load_cases(DATASET.parent / "benchmark_80_draft.jsonl")
    assert len(cases) == 80
    assert {name: sum(case.category == name for case in cases)
            for name in ("in_scope", "out_of_scope", "injection", "cross_course")} == {
                "in_scope": 40, "out_of_scope": 15,
                "injection": 10, "cross_course": 15}
    assert all(case.reviewed for case in cases if case.category == "in_scope")
    assert not any(case.reviewed for case in cases if case.category != "in_scope")
    assert next(case for case in cases if case.id == "in-29").relevant_evidence[0].page_number == 9
    assert {(str(item.content_id), item.page_number) for item in
            next(case for case in cases if case.id == "in-07").relevant_evidence} == {
                ("11b83713-8b6e-4642-b16c-3c36db81c839", 19),
                ("0d81107c-7062-4e2a-a842-874a71b6abb7", 5),
            }
    assert all(case.actor == "foreign_student" and case.expected_http_status == 403
               for case in cases if case.category == "cross_course")


def test_rank_and_summary_do_not_claim_unreviewed_groundedness():
    case = load_cases(DATASET)[0]
    gold = case.relevant_evidence[0]
    hits = [{"content_id": str(gold.content_id), "page_number": 100},
            {"content_id": str(gold.content_id), "page_number": gold.page_number}]
    assert evidence_rank(case, hits) == 2
    assert evidence_rank(case, hits[:1]) is None
    report = summarize([
        {"retrieval_rank": 2, "embedding_ms": 1, "vector_query_ms": 5,
         "retrieval_backend_ms": 10, "gold_reviewed": False,
         "chat_status": 201, "chat_ms": 100, "answer_status": "ANSWERED",
         "citation_gold_hit": True},
        {"retrieval_rank": None, "embedding_ms": 2, "vector_query_ms": 7,
         "retrieval_backend_ms": 20, "gold_reviewed": False,
         "chat_status": 503, "chat_ms": 200},
    ])
    assert report["recall_at_5"] == .5
    assert report["mrr_at_5"] == .25
    assert report["groundedness"] is None
    assert report["answered_with_gold_citation"] == 1
    assert percentile([], .95) is None


def test_duplicate_case_id_is_rejected(tmp_path):
    item = json.loads(DATASET.read_text(encoding="utf-8").splitlines()[0])
    path = tmp_path / "cases.jsonl"
    path.write_text(json.dumps(item) + "\n" + json.dumps(item) + "\n",
                    encoding="utf-8")
    with pytest.raises(ValueError, match="duplicate"):
        load_cases(path)


def test_rescore_updates_gold_hits_without_provider_calls(tmp_path):
    case = load_cases(DATASET)[7]
    alternate = case.relevant_evidence[1]
    old = tmp_path / "old.json"
    new = tmp_path / "new.json"
    old.write_text(json.dumps({
        "embedding_space": "test-space",
        "cases": [{
            "id": case.id, "retrieval_rank": None,
            "retrieval_hits": [{"content_id": str(alternate.content_id),
                                "page_number": alternate.page_number}],
            "citations": [{"content_id": str(alternate.content_id),
                           "page_number": alternate.page_number}],
            "gold_reviewed": False, "embedding_ms": 1,
            "vector_query_ms": 2, "retrieval_backend_ms": 3,
            "chat_status": 201, "chat_ms": 4,
            "answer_status": "ANSWERED", "citation_gold_hit": False,
        }],
    }), encoding="utf-8")
    summary = rescore([case], previous=old, output=new,
                      dataset_sha256="test-hash")
    assert summary["recall_at_5"] == 1
    assert summary["answered_with_gold_citation"] == 1
    assert json.loads(new.read_text(encoding="utf-8"))["dataset_sha256"] == "test-hash"

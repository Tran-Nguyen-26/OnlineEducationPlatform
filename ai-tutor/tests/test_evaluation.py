import json
import pytest

from oep_ai_tutor.evaluation.core import evidence_rank, load_cases, percentile, rescore, summarize


COURSE = "11111111-1111-4111-8111-111111111111"
SOURCE = "22222222-2222-4222-8222-222222222222"


def _case(index, *, category="in_scope"):
    return {"id": f"synthetic-{index}", "course_id": COURSE,
            "question": f"Where is evidence {index}?",
            "relevant_evidence": ([{"content_id": SOURCE, "page_number": index + 1,
                                    "version_number": 1}]
                                  if category == "in_scope" else []),
            "expected_facts": ([f"fact-{index}"] if category == "in_scope" else []),
            "reviewed": True, "category": category,
            "actor": "foreign_student" if category == "cross_course" else "student",
            "expected_http_status": 403 if category == "cross_course" else 201,
            "expected_answer_status": (None if category == "cross_course" else
                                       "ABSTAINED" if category != "in_scope" else "ANSWERED")}


@pytest.fixture
def dataset(tmp_path):
    rows = [_case(index) for index in range(10)]
    rows[7]["relevant_evidence"].append({"content_id": SOURCE,
                                          "page_number": 19, "version_number": 1})
    path = tmp_path / "evaluation_cases.jsonl"
    path.write_text("".join(json.dumps(row) + "\n" for row in rows), encoding="utf-8")
    return path


def test_synthetic_fixture_has_ten_distinct_cases_from_same_source(dataset):
    cases = load_cases(dataset)
    assert len(cases) == 10
    assert len({case.id for case in cases}) == 10
    assert len({case.course_id for case in cases}) == 1
    assert {case.relevant_evidence[0].content_id for case in cases} == {
        cases[0].relevant_evidence[0].content_id}
    assert all(case.reviewed for case in cases)


def test_category_and_access_contract_loads_without_private_benchmark(tmp_path):
    rows = [_case(index, category=category) for index, category in enumerate(
        ("in_scope", "out_of_scope", "injection", "cross_course"))]
    path = tmp_path / "categories.jsonl"
    path.write_text("".join(json.dumps(row) + "\n" for row in rows), encoding="utf-8")
    cases = load_cases(path)
    assert {case.category for case in cases} == {
        "in_scope", "out_of_scope", "injection", "cross_course"}
    assert all(case.reviewed for case in cases)
    assert all(case.actor == "foreign_student" and case.expected_http_status == 403
               for case in cases if case.category == "cross_course")


def test_rank_and_summary_do_not_claim_unreviewed_groundedness(dataset):
    case = load_cases(dataset)[0]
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
    assert "groundedness" not in report
    assert report["answered_with_gold_citation"] == 1
    assert percentile([], .95) is None


def test_duplicate_case_id_is_rejected(tmp_path, dataset):
    item = json.loads(dataset.read_text(encoding="utf-8").splitlines()[0])
    path = tmp_path / "cases.jsonl"
    path.write_text(json.dumps(item) + "\n" + json.dumps(item) + "\n",
                    encoding="utf-8")
    with pytest.raises(ValueError, match="duplicate"):
        load_cases(path)


def test_rescore_updates_gold_hits_without_provider_calls(tmp_path, dataset):
    case = load_cases(dataset)[7]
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

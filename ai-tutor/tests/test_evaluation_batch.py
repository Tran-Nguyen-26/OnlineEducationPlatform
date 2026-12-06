import json
from uuid import uuid4

from oep_ai_tutor.evaluation import core as evaluation
from oep_ai_tutor.evaluation.core import EvalCase, GoldEvidence


class Context:
    def __enter__(self):
        return self

    def __exit__(self, *args):
        return False


class Embedding:
    dimension = 2

    def embed_query(self, query):
        return [1.0, 0.0]


def test_bounded_evaluation_resumes_and_marks_completion(monkeypatch, tmp_path):
    course, content = uuid4(), uuid4()
    cases = [EvalCase(f"in-{index}", course, f"question {index}",
                      (GoldEvidence(content, 1, 1),), ("fact",), True)
             for index in (1, 2)]
    monkeypatch.setenv("AI_TUTOR_DATABASE_URL", "test")
    monkeypatch.setenv("AI_TUTOR_EMBEDDING_SPACE_KEY", "space")
    monkeypatch.setattr(evaluation.httpx, "Client", lambda **kwargs: Context())
    monkeypatch.setattr(evaluation.psycopg, "connect", lambda *args, **kwargs: Context())
    monkeypatch.setattr(evaluation, "embedding_provider_from_env", lambda client: Embedding())
    monkeypatch.setattr(evaluation, "vector_store_from_env", lambda **kwargs: object())
    monkeypatch.setattr(evaluation, "_source_lessons", lambda *args, **kwargs: ())
    monkeypatch.setattr(evaluation, "retrieve", lambda *args, **kwargs: [])
    output = tmp_path / "run.json"
    kwargs = dict(output=output, base_url="http://localhost", chat=False,
                  minimum_pages=1, dataset_sha256="digest", max_new_cases=1)
    assert evaluation.run(cases, **kwargs)["cases"] == 1
    assert json.loads(output.read_text(encoding="utf-8"))["incomplete"] is True
    assert evaluation.run(cases, resume=True, **kwargs)["cases"] == 2
    assert json.loads(output.read_text(encoding="utf-8"))["incomplete"] is False


def test_resume_retries_expired_login_and_refreshes_token_per_case(monkeypatch, tmp_path):
    course, content = uuid4(), uuid4()
    cases = [EvalCase(f"in-{index}", course, f"question {index}",
                      (GoldEvidence(content, 1, 1),), ("fact",), True)
             for index in (1, 2)]
    output = tmp_path / "run.json"
    output.write_text(json.dumps({"dataset_sha256": "digest",
                                  "embedding_space": "space",
                                  "cases": [{"id": "in-1", "chat_status": 401,
                                             "chat_stage": "create",
                                             "chat_error": "expired"}]}), encoding="utf-8")
    monkeypatch.setenv("AI_TUTOR_DATABASE_URL", "test")
    monkeypatch.setenv("AI_TUTOR_EMBEDDING_SPACE_KEY", "space")
    monkeypatch.setattr(evaluation.httpx, "Client", lambda **kwargs: Context())
    monkeypatch.setattr(evaluation.psycopg, "connect", lambda *args, **kwargs: Context())
    monkeypatch.setattr(evaluation, "embedding_provider_from_env", lambda client: Embedding())
    monkeypatch.setattr(evaluation, "vector_store_from_env", lambda **kwargs: object())
    monkeypatch.setattr(evaluation, "_source_lessons", lambda *args, **kwargs: ())
    monkeypatch.setattr(evaluation, "retrieve", lambda *args, **kwargs: [])
    logins = []
    monkeypatch.setattr(evaluation, "_login",
                        lambda client, base_url, actor: logins.append(actor) or "fresh-token")
    monkeypatch.setattr(evaluation, "_public_chat",
                        lambda client, base_url, token, case:
                        {"chat_status": 201, "answer_status": "ANSWERED",
                         "answer": "fact", "citations": [], "chat_ms": 1,
                         "citation_gold_hit": False})
    summary = evaluation.run(cases, output=output, base_url="http://localhost",
                             chat=True, minimum_pages=1, dataset_sha256="digest",
                             resume=True)
    rows = json.loads(output.read_text(encoding="utf-8"))["cases"]
    assert summary["cases"] == 2
    assert logins == ["student", "student"]
    assert rows[0]["prior_chat_attempts"][0]["chat_status"] == 401
    assert rows[0]["chat_status"] == 201

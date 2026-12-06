from __future__ import annotations

import os
from uuid import uuid4

import psycopg
import pytest
from psycopg import sql
from psycopg.conninfo import make_conninfo

from oep_ai_tutor.migrate import migrate
from oep_ai_tutor.operations.usage import collect, summarize


def test_usage_summary_prices_only_exact_model_and_valid_samples() -> None:
    rows = [("model-a", 3, 2, 3000, 600)]
    result = summarize(rows, model="model-a", input_usd_per_million=1.0,
                       output_usd_per_million=2.0)[0]
    assert result["missing_usage"] == 1
    assert result["generation_usd_for_samples"] == 0.0042
    assert result["generation_usd_per_1000_sampled_questions"] == 2.1
    with pytest.raises(ValueError):
        summarize(rows, input_usd_per_million=1.0, output_usd_per_million=2.0)
    with pytest.raises(ValueError):
        summarize(rows, model="model-a", input_usd_per_million=float("nan"),
                  output_usd_per_million=2.0)


@pytest.mark.integration
def test_usage_report_reads_only_stored_assistant_totals() -> None:
    base = os.environ.get("AI_TUTOR_TEST_DATABASE_URL")
    if not base:
        pytest.skip("Set AI_TUTOR_TEST_DATABASE_URL")
    name = f"oep_ai_usage_{uuid4().hex}"
    with psycopg.connect(base, autocommit=True) as admin:
        admin.execute(sql.SQL("CREATE DATABASE {}").format(sql.Identifier(name)))
    dsn = make_conninfo(base, dbname=name)
    try:
        migrate(dsn)
        assert collect(dsn)["models"] == []
        conversation = uuid4()
        with psycopg.connect(dsn) as connection:
            connection.execute(
                "INSERT INTO ai_tutor.ai_conversations (id, user_id, course_id, title) "
                "VALUES (%s, %s, %s, 'Cost')", (conversation, uuid4(), uuid4()))
            for role, model, input_tokens, output_tokens in (
                ("USER", None, None, None),
                ("ASSISTANT", "model-a", 1000, 200),
                ("ASSISTANT", "model-a", None, None),
                ("ASSISTANT", "model-b", 500, 100),
            ):
                connection.execute(
                    "INSERT INTO ai_tutor.ai_messages "
                    "(id, conversation_id, role, content, answer_status, "
                    "generation_model, input_tokens, output_tokens) "
                    "VALUES (%s, %s, %s, 'private text', %s, %s, %s, %s)",
                    (uuid4(), conversation, role,
                     "ABSTAINED" if role == "ASSISTANT" else None,
                     model, input_tokens, output_tokens))
        report = collect(dsn, model="model-a", input_usd_per_million=1.0,
                         output_usd_per_million=2.0)
        assert report["models"][0]["assistant_turns"] == 2
        assert report["models"][0]["usage_samples"] == 1
        assert report["models"][0]["generation_usd_per_1000_sampled_questions"] == 1.4
        assert "private text" not in str(report)
        assert len(collect(dsn)["models"]) == 2
    finally:
        with psycopg.connect(base, autocommit=True) as admin:
            admin.execute(sql.SQL("DROP DATABASE {} WITH (FORCE)").format(sql.Identifier(name)))

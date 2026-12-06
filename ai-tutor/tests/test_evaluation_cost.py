from __future__ import annotations

import pytest

from oep_ai_tutor.evaluation_cost import summarize


def test_cost_forecast_excludes_failed_call_and_uses_supplied_prices() -> None:
    result = summarize([
        {"input_tokens": 1000, "output_tokens": 200},
        {"input_tokens": 2000, "output_tokens": 400},
        {"error": "provider unavailable"},
    ], questions_per_student=10,
        input_usd_per_million=1.0, output_usd_per_million=2.0)
    assert result["attempts"] == 3
    assert result["usage_samples"] == 2
    assert result["generation_usd_per_1000_questions"] == 2.1
    assert result["forecast"][0] == {
        "students": 100, "questions": 1000, "input_tokens": 1_500_000,
        "output_tokens": 300_000, "generation_usd": 2.1}


def test_cost_forecast_requires_real_usage() -> None:
    with pytest.raises(ValueError, match="No valid provider usage"):
        summarize([{"error": "rate limited"}], questions_per_student=10,
                  input_usd_per_million=None, output_usd_per_million=None)

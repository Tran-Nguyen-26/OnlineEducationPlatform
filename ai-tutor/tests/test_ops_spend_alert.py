from __future__ import annotations

import pytest

from oep_ai_tutor.operations import spend_alert as ops_spend_alert
from oep_ai_tutor.operations.spend_alert import check_spend


def report(*, turns: int, samples: int, cost: float) -> dict:
    return {"window_days": 1, "model_filter": "model-a", "models": [{
        "assistant_turns": turns, "usage_samples": samples,
        "generation_usd_for_samples": cost,
    }]}


def test_alerts_on_spend_and_missing_usage_without_content() -> None:
    over = check_spend(report(turns=10, samples=10, cost=1.5), budget_usd=1.0)
    assert over["status"] == "OVER_BUDGET"
    assert over["sampled_generation_usd"] == 1.5
    assert "content" not in str(over)
    assert check_spend(report(turns=10, samples=10, cost=0.5),
                       budget_usd=1.0)["status"] == "WITHIN_BUDGET"
    assert check_spend(report(turns=10, samples=8, cost=0.5),
                       budget_usd=1.0)["status"] == "INSUFFICIENT_USAGE"
    assert check_spend(report(turns=0, samples=0, cost=0),
                       budget_usd=1.0)["status"] == "WITHIN_BUDGET"


def test_rejects_invalid_budget_and_coverage() -> None:
    with pytest.raises(ValueError):
        check_spend(report(turns=1, samples=1, cost=0), budget_usd=float("nan"))
    with pytest.raises(ValueError):
        check_spend(report(turns=1, samples=1, cost=0), budget_usd=1,
                    minimum_coverage=0)


def test_cli_exit_code_is_usable_by_scheduler(monkeypatch, capsys) -> None:
    monkeypatch.setattr(ops_spend_alert, "collect", lambda *args, **kwargs:
                        report(turns=1, samples=1, cost=2.0))
    monkeypatch.setattr("sys.argv", ["ops_spend_alert", "--model", "model-a",
                                     "--input-usd-per-million", "1",
                                     "--output-usd-per-million", "1",
                                     "--budget-usd", "1"])
    assert ops_spend_alert.main() == 2
    assert '"status": "OVER_BUDGET"' in capsys.readouterr().out

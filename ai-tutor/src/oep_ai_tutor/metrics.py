"""Content-free Prometheus snapshot for the private AI Tutor service."""

from __future__ import annotations

import re
import os

from oep_ai_tutor.operations.status import collect
from oep_ai_tutor.operations.usage import collect as collect_usage
from oep_ai_tutor.operations.spend_alert import check_spend


_SAFE_LABEL = re.compile(r"[A-Z0-9_]{1,64}\Z")


def _label(value: str) -> str:
    return value if _SAFE_LABEL.fullmatch(value) else "OTHER"


def _env_float(name: str) -> float | None:
    raw = os.environ.get(name, "").strip()
    if not raw:
        return None
    try:
        return float(raw)
    except ValueError:
        return None


def render(database_url: str, rabbit_url: str) -> str:
    snapshot = collect(database_url, rabbit_url)
    lines = [
        "# HELP oep_ai_index_jobs Current index jobs by status and safe error code.",
        "# TYPE oep_ai_index_jobs gauge",
    ]
    for item in snapshot["index_jobs"]:
        lines.append(
            'oep_ai_index_jobs{status="%s",error_code="%s"} %d'
            % (_label(item["status"]), _label(item["error_code"]), item["count"])
        )
    lines.extend([
        "# HELP oep_ai_recent_chat_requests Chat requests created in the last hour by status.",
        "# TYPE oep_ai_recent_chat_requests gauge",
    ])
    for item in snapshot["recent_chat_requests"]:
        lines.append(
            'oep_ai_recent_chat_requests{status="%s"} %d'
            % (_label(item["status"]), item["count"])
        )
    lines.extend([
        "# HELP oep_ai_rabbit_pending Pending AI index messages.",
        "# TYPE oep_ai_rabbit_pending gauge",
        f'oep_ai_rabbit_pending {snapshot["rabbit_pending"]}',
        "# HELP oep_ai_rabbit_dead_letter AI index dead-letter messages.",
        "# TYPE oep_ai_rabbit_dead_letter gauge",
        f'oep_ai_rabbit_dead_letter {snapshot["rabbit_dead_letter"]}',
    ])
    model = os.environ.get("AI_TUTOR_SPEND_MODEL")
    in_rate = _env_float("AI_TUTOR_SPEND_INPUT_USD_PER_MILLION")
    out_rate = _env_float("AI_TUTOR_SPEND_OUTPUT_USD_PER_MILLION")
    daily_budget = _env_float("AI_TUTOR_SPEND_DAILY_BUDGET_USD")
    if daily_budget is None:
        daily_budget = _env_float("AI_TUTOR_DAILY_BUDGET_USD")
    if model and in_rate is not None and out_rate is not None and daily_budget is not None:
        report = collect_usage(
            database_url, days=1, model=model,
            input_usd_per_million=in_rate,
            output_usd_per_million=out_rate,
        )
        spend = check_spend(report, budget_usd=daily_budget)
        lines.extend([
            "# HELP oep_ai_generation_spend_usd Sampled generation spend in the last day.",
            "# TYPE oep_ai_generation_spend_usd gauge",
            f'oep_ai_generation_spend_usd {spend["sampled_generation_usd"]}',
            "# HELP oep_ai_generation_budget_usd Configured daily generation budget.",
            "# TYPE oep_ai_generation_budget_usd gauge",
            f'oep_ai_generation_budget_usd {spend["budget_usd"]}',
            "# HELP oep_ai_generation_usage_coverage Share of model turns with provider usage.",
            "# TYPE oep_ai_generation_usage_coverage gauge",
            f'oep_ai_generation_usage_coverage {spend["usage_coverage"]}',
        ])
    return "\n".join(lines) + "\n"

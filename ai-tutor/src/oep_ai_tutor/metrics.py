"""Content-free Prometheus snapshot for the private AI Tutor service."""

from __future__ import annotations

import re

from oep_ai_tutor.ops_status import collect


_SAFE_LABEL = re.compile(r"[A-Z0-9_]{1,64}\Z")


def _label(value: str) -> str:
    return value if _SAFE_LABEL.fullmatch(value) else "OTHER"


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
    return "\n".join(lines) + "\n"

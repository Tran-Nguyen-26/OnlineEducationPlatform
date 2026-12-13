"""Course-scoped readiness derived from the latest M7 source revision."""

from __future__ import annotations

from datetime import datetime, timedelta, timezone
from uuid import UUID

from fastapi import APIRouter, Depends, Request

from oep_ai_tutor.db import database
from oep_ai_tutor.errors import AiTutorError
from oep_ai_tutor.security import StudentAssertion, require_student_assertion


router = APIRouter(prefix="/internal/v1/ai/courses/{courseId}", include_in_schema=False)


@router.get("/quota")
def student_quota(request: Request,
                  identity: StudentAssertion = Depends(require_student_assertion)) -> dict:
    """Report the same rolling limit and request ledger used when claiming a turn."""
    with database(request) as connection:
        row = connection.execute(
            "SELECT q.daily_questions, count(r.id) AS used, min(r.created_at) AS oldest, "
            "now() AS checked_at FROM ai_tutor.chat_quota_settings q "
            "LEFT JOIN ai_tutor.ai_chat_requests r ON r.user_id = %s "
            "AND r.created_at > now() - interval '24 hours' "
            "WHERE q.singleton = true GROUP BY q.daily_questions",
            (identity.user_id,),
        ).fetchone()
        reset_source = row["oldest"] if row is not None else None
        if row is not None and row["used"] >= row["daily_questions"]:
            slot = connection.execute(
                "SELECT created_at FROM ai_tutor.ai_chat_requests "
                "WHERE user_id = %s AND created_at > now() - interval '24 hours' "
                "ORDER BY created_at DESC OFFSET %s LIMIT 1",
                (identity.user_id, row["daily_questions"] - 1),
            ).fetchone()
            reset_source = slot["created_at"] if slot is not None else None
    if row is None:
        raise AiTutorError("AI_TUTOR_UNAVAILABLE", 503, "AI Tutor quota is unavailable")
    used = row["used"]
    limit = row["daily_questions"]
    reset_at = (reset_source or row["checked_at"]) + timedelta(hours=24)
    return {"used": used, "limit": limit, "remaining": max(0, limit - used),
            "resetAt": reset_at}


@router.get("/status")
def course_status(request: Request, courseId: UUID,
                  identity: StudentAssertion = Depends(require_student_assertion)) -> dict:
    space_key = request.app.state.embedding_space_key
    if not space_key:
        raise AiTutorError("AI_TUTOR_UNAVAILABLE", 503, "AI Tutor is unavailable")
    with database(request) as connection:
        rows = connection.execute(
            "WITH latest_revision AS ("
            " SELECT DISTINCT ON (content_id) content_id, version_number, state "
            " FROM ai_tutor.ai_source_revisions "
            " WHERE course_id = %s AND embedding_space_key = %s "
            " ORDER BY content_id, version_number DESC, created_at DESC, id DESC"
            "), latest_job AS ("
            " SELECT DISTINCT ON (content_id) content_id, version_number, action, status "
            " FROM ai_tutor.ai_index_jobs WHERE course_id = %s "
            " ORDER BY content_id, version_number DESC, action ASC, created_at DESC, id DESC"
            "), effective AS ("
            " SELECT CASE "
            " WHEN job.action = 'DEACTIVATE' AND job.version_number >= "
            " coalesce(revision.version_number, 0) THEN 'INACTIVE' "
            " WHEN job.version_number > coalesce(revision.version_number, 0) THEN "
            " CASE WHEN job.status IN ('QUEUED', 'PROCESSING') THEN 'PROCESSING' "
            " WHEN job.status = 'FAILED' THEN 'FAILED' ELSE 'INACTIVE' END "
            " WHEN job.version_number = revision.version_number "
            " AND revision.state IN ('FAILED', 'UNSUPPORTED') "
            " AND job.status IN ('QUEUED', 'PROCESSING') THEN 'PROCESSING' "
            " ELSE revision.state END AS state "
            " FROM latest_revision AS revision FULL OUTER JOIN latest_job AS job "
            " USING (content_id)"
            ") SELECT state, count(*) AS source_count FROM effective "
            "WHERE state IS NOT NULL GROUP BY state",
            (identity.course_id, space_key, identity.course_id),
        ).fetchall()
    counts = {row["state"]: row["source_count"] for row in rows}
    ready = counts.get("READY", 0)
    indexing = counts.get("PENDING", 0) + counts.get("PROCESSING", 0)
    failed = counts.get("FAILED", 0) + counts.get("UNSUPPORTED", 0)
    if ready == 0:
        state = "INDEXING" if indexing else "NOT_READY"
    else:
        state = "DEGRADED" if indexing or failed else "READY"
    return {
        "course_id": courseId,
        "status": state,
        "ready_sources": ready,
        "indexing_sources": indexing,
        "failed_sources": failed,
        "checked_at": datetime.now(timezone.utc),
    }

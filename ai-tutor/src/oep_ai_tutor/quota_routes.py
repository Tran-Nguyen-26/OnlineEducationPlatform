"""Internal, scope-limited global chat quota configuration."""

from fastapi import APIRouter, Depends, Request
from pydantic import BaseModel, ConfigDict, Field

from oep_ai_tutor.db import database
from oep_ai_tutor.errors import AiTutorError
from oep_ai_tutor.security import require_config_assertion


router = APIRouter(prefix="/internal/v1/ai/config", include_in_schema=False,
                   dependencies=[Depends(require_config_assertion)])


class ChatQuotaBody(BaseModel):
    model_config = ConfigDict(extra="forbid")
    daily_questions: int = Field(ge=1, le=1000)


@router.get("/chat-quota")
def get_chat_quota(request: Request) -> dict:
    with database(request) as connection:
        row = connection.execute(
            "SELECT daily_questions, updated_at FROM ai_tutor.chat_quota_settings "
            "WHERE singleton = true").fetchone()
    if row is None:
        raise AiTutorError("AI_TUTOR_UNAVAILABLE", 503, "AI Tutor quota is unavailable")
    return row


@router.put("/chat-quota")
def put_chat_quota(request: Request, body: ChatQuotaBody) -> dict:
    with database(request) as connection:
        row = connection.execute(
            "UPDATE ai_tutor.chat_quota_settings "
            "SET daily_questions = %s, updated_at = now() "
            "WHERE singleton = true RETURNING daily_questions, updated_at",
            (body.daily_questions,)).fetchone()
    if row is None:
        raise AiTutorError("AI_TUTOR_UNAVAILABLE", 503, "AI Tutor quota is unavailable")
    return row

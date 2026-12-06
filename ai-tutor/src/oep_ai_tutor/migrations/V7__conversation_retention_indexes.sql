CREATE INDEX ai_conversations_inactive_retention
    ON ai_tutor.ai_conversations (updated_at, id)
    WHERE deleted_at IS NULL;

CREATE INDEX ai_conversations_deleted_retention
    ON ai_tutor.ai_conversations (deleted_at, id)
    WHERE deleted_at IS NOT NULL;

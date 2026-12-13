-- Wave 4: Video subtitle indexing, timestamp provenance (±90s), FALLBACK status & FinOps/session columns
ALTER TABLE ai_tutor.ai_messages
    DROP CONSTRAINT IF EXISTS ai_messages_role_status;

ALTER TABLE ai_tutor.ai_messages
    ADD CONSTRAINT ai_messages_role_status CHECK (
        (role = 'USER' AND answer_status IS NULL)
        OR (role = 'ASSISTANT' AND answer_status IN ('ANSWERED', 'ABSTAINED', 'RETRIEVED', 'FALLBACK', 'CLARIFYING'))
    );

ALTER TABLE ai_tutor.ai_messages
    ADD COLUMN IF NOT EXISTS model VARCHAR(120),
    ADD COLUMN IF NOT EXISTS latency_ms INTEGER,
    ADD COLUMN IF NOT EXISTS prompt_version VARCHAR(32),
    ADD COLUMN IF NOT EXISTS ephemeral_session_hash VARCHAR(64),
    ADD COLUMN IF NOT EXISTS video_timestamp_seconds INTEGER;

CREATE INDEX IF NOT EXISTS idx_ai_messages_created_finops
    ON ai_tutor.ai_messages (created_at DESC)
    WHERE role = 'ASSISTANT';

ALTER TABLE ai_tutor.ai_source_revisions
    DROP CONSTRAINT IF EXISTS ai_source_revisions_type;

ALTER TABLE ai_tutor.ai_source_revisions
    ADD CONSTRAINT ai_source_revisions_type
    CHECK (content_type IN ('TEXT', 'PDF', 'FILE', 'DOCUMENT', 'VIDEO'));

ALTER TABLE ai_tutor.ai_source_chunks
    ADD COLUMN IF NOT EXISTS start_seconds INTEGER,
    ADD COLUMN IF NOT EXISTS end_seconds INTEGER;

CREATE INDEX IF NOT EXISTS idx_ai_source_chunks_timestamps
    ON ai_tutor.ai_source_chunks (lesson_id, start_seconds, end_seconds)
    WHERE start_seconds IS NOT NULL;

ALTER TABLE ai_tutor.ai_message_citations
    ADD COLUMN IF NOT EXISTS start_seconds INTEGER,
    ADD COLUMN IF NOT EXISTS end_seconds INTEGER;

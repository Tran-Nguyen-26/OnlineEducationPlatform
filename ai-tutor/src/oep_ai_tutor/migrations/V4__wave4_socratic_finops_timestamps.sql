-- Wave 4: Socratic RAG 2.0, FinOps telemetry, and video/document provenance timestamps.

ALTER TABLE ai_tutor.ai_messages
    DROP CONSTRAINT ai_messages_role_status,
    ADD CONSTRAINT ai_messages_role_status CHECK (
        (role = 'USER' AND answer_status IS NULL)
        OR (role = 'ASSISTANT' AND answer_status IN ('ANSWERED', 'ABSTAINED', 'FALLBACK'))
    );

ALTER TABLE ai_tutor.ai_messages
    ADD COLUMN input_tokens INT,
    ADD COLUMN output_tokens INT,
    ADD COLUMN model VARCHAR(120),
    ADD COLUMN latency_ms INT,
    ADD COLUMN prompt_version VARCHAR(32),
    ADD COLUMN ephemeral_session_hash VARCHAR(64),
    ADD COLUMN video_timestamp_seconds INT;

CREATE INDEX idx_ai_messages_created_finops
    ON ai_tutor.ai_messages (created_at DESC)
    WHERE role = 'ASSISTANT';

ALTER TABLE ai_tutor.ai_source_revisions
    DROP CONSTRAINT ai_source_revisions_type,
    ADD CONSTRAINT ai_source_revisions_type CHECK (
        content_type IN ('TEXT', 'PDF', 'FILE', 'DOCUMENT', 'VIDEO')
    );

ALTER TABLE ai_tutor.ai_source_chunks
    ADD COLUMN start_seconds INT,
    ADD COLUMN end_seconds INT;

CREATE INDEX idx_ai_source_chunks_timestamps
    ON ai_tutor.ai_source_chunks (lesson_id, start_seconds, end_seconds)
    WHERE start_seconds IS NOT NULL;

ALTER TABLE ai_tutor.ai_message_citations
    ADD COLUMN start_seconds INT,
    ADD COLUMN end_seconds INT;

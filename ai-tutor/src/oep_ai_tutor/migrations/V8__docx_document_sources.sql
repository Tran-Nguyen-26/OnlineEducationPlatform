ALTER TABLE ai_tutor.ai_source_revisions
    DROP CONSTRAINT ai_source_revisions_type;

ALTER TABLE ai_tutor.ai_source_revisions
    ADD CONSTRAINT ai_source_revisions_type
    CHECK (content_type IN ('TEXT', 'PDF', 'FILE', 'DOCUMENT'));

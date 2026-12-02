ALTER TABLE ai_tutor.ai_messages
    ADD COLUMN input_tokens integer,
    ADD COLUMN output_tokens integer,
    ADD COLUMN generation_model varchar(150);
ALTER TABLE ai_tutor.ai_messages
    ADD CONSTRAINT ai_messages_usage_nonnegative CHECK (
        (input_tokens IS NULL OR input_tokens >= 0)
        AND (output_tokens IS NULL OR output_tokens >= 0)
    );

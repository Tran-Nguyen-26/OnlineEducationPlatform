ALTER TABLE ai_tutor.ai_messages DROP CONSTRAINT ai_messages_role_status;
ALTER TABLE ai_tutor.ai_messages ADD CONSTRAINT ai_messages_role_status CHECK (
    (role = 'USER' AND answer_status IS NULL)
    OR (role = 'ASSISTANT' AND answer_status IN ('ANSWERED', 'ABSTAINED', 'RETRIEVED', 'CLARIFYING'))
);

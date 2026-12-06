CREATE TABLE ai_tutor.chat_quota_settings (
    singleton boolean PRIMARY KEY DEFAULT true CHECK (singleton),
    daily_questions integer NOT NULL CHECK (daily_questions BETWEEN 1 AND 1000),
    updated_at timestamptz NOT NULL DEFAULT now()
);

INSERT INTO ai_tutor.chat_quota_settings (singleton, daily_questions)
VALUES (true, 20);

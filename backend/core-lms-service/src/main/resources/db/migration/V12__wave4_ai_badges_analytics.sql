-- Wave 4: Course Surveys (CSAT/NPS), AI Mistake Explanations Cache & Open Badges 3.0 Certificates

-- 1. Course Surveys (CSAT 1..5 & NPS 0..10 per completed/completing enrollment)
CREATE TABLE IF NOT EXISTS course_surveys (
    id            uuid PRIMARY KEY DEFAULT gen_random_uuid(),
    enrollment_id uuid NOT NULL UNIQUE REFERENCES enrollments(id) ON DELETE CASCADE,
    course_id     uuid NOT NULL REFERENCES courses(id) ON DELETE CASCADE,
    student_id    uuid NOT NULL REFERENCES users(id) ON DELETE CASCADE,
    csat_score    integer NOT NULL CHECK (csat_score BETWEEN 1 AND 5),
    nps_score     integer NOT NULL CHECK (nps_score BETWEEN 0 AND 10),
    comment       text,
    submitted_at  timestamptz NOT NULL DEFAULT now()
);
CREATE INDEX IF NOT EXISTS idx_course_surveys_course_submitted
    ON course_surveys (course_id, submitted_at DESC);

-- 2. AI Mistake Explanations Cache (keyed by question, selected option, prompt version)
CREATE TABLE IF NOT EXISTS ai_mistake_explanations (
    id                 uuid PRIMARY KEY DEFAULT gen_random_uuid(),
    course_id          uuid NOT NULL REFERENCES courses(id) ON DELETE CASCADE,
    question_id        uuid NOT NULL REFERENCES questions(id) ON DELETE CASCADE,
    selected_option_id uuid NOT NULL REFERENCES question_options(id) ON DELETE CASCADE,
    prompt_version     varchar(32) NOT NULL DEFAULT 'v1',
    explanation        text NOT NULL,
    source             varchar(20) NOT NULL DEFAULT 'AI_GENERATED' CHECK (source IN ('AI_GENERATED', 'ADMIN_EDITED')),
    hit_count          bigint NOT NULL DEFAULT 0,
    input_tokens       integer,
    output_tokens      integer,
    model              varchar(120),
    created_at         timestamptz NOT NULL DEFAULT now(),
    updated_at         timestamptz NOT NULL DEFAULT now(),
    CONSTRAINT uq_ai_mistake_key UNIQUE (question_id, selected_option_id, prompt_version)
);
CREATE INDEX IF NOT EXISTS idx_ai_mistake_course_updated
    ON ai_mistake_explanations (course_id, updated_at DESC);

-- 3. Certificates: Open Badges 3.0 signed JSON-LD, final percentage & revocation metadata
ALTER TABLE certificates
    ADD COLUMN IF NOT EXISTS final_percent NUMERIC(5,2),
    ADD COLUMN IF NOT EXISTS open_badge_json JSONB,
    ADD COLUMN IF NOT EXISTS open_badge_jwt TEXT,
    ADD COLUMN IF NOT EXISTS badge_kid VARCHAR(128),
    ADD COLUMN IF NOT EXISTS revoked_at TIMESTAMPTZ,
    ADD COLUMN IF NOT EXISTS revocation_reason VARCHAR(500);

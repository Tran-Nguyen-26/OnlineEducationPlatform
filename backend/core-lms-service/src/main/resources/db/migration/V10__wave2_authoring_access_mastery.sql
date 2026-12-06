-- Wave 2: Authoring, Learning Outcomes, Access Period, Rubric Criteria, Progress Telemetry & Content Issue Flags

-- 1. Courses: access period (days) and default learning mode SEQUENTIAL
ALTER TABLE courses ADD COLUMN IF NOT EXISTS access_period_days integer;
ALTER TABLE courses ALTER COLUMN learning_mode SET DEFAULT 'SEQUENTIAL';

-- 2. Learning Outcomes (per-course catalog)
CREATE TABLE IF NOT EXISTS learning_outcomes (
    id          uuid PRIMARY KEY DEFAULT gen_random_uuid(),
    course_id   uuid NOT NULL REFERENCES courses(id) ON DELETE CASCADE,
    code        varchar(32) NOT NULL,
    title       varchar(255) NOT NULL,
    description text,
    bloom_level varchar(20) NOT NULL,
    position    integer NOT NULL DEFAULT 0,
    created_at  timestamptz NOT NULL DEFAULT now(),
    updated_at  timestamptz NOT NULL DEFAULT now(),
    CONSTRAINT uq_learning_outcomes_course_code UNIQUE (course_id, code)
);
CREATE INDEX IF NOT EXISTS idx_learning_outcomes_course_position ON learning_outcomes (course_id, position);

-- 3. Optional Learning Outcome & Bloom links on lessons, lesson_contents, questions
ALTER TABLE lessons ADD COLUMN IF NOT EXISTS learning_outcome_id uuid REFERENCES learning_outcomes(id) ON DELETE SET NULL;
ALTER TABLE lesson_contents ADD COLUMN IF NOT EXISTS learning_outcome_id uuid REFERENCES learning_outcomes(id) ON DELETE SET NULL;
ALTER TABLE questions ADD COLUMN IF NOT EXISTS learning_outcome_id uuid REFERENCES learning_outcomes(id) ON DELETE SET NULL;
ALTER TABLE questions ADD COLUMN IF NOT EXISTS bloom_level varchar(20);

-- 4. Assessments: quiz type & weighted grading (V8__quiz_type already created quiz_type with LEGACY default)
ALTER TABLE quizzes ADD COLUMN IF NOT EXISTS quiz_type varchar(30) NOT NULL DEFAULT 'POST_TEST';
ALTER TABLE quizzes ALTER COLUMN quiz_type SET DEFAULT 'POST_TEST';
UPDATE quizzes SET quiz_type = 'POST_TEST' WHERE quiz_type = 'LEGACY';
ALTER TABLE quizzes ADD COLUMN IF NOT EXISTS weight_percent numeric(5,2);
ALTER TABLE assignments ADD COLUMN IF NOT EXISTS weight_percent numeric(5,2);

-- 5. Assignment Rubric Criteria
CREATE TABLE IF NOT EXISTS assignment_rubric_criteria (
    id            uuid PRIMARY KEY DEFAULT gen_random_uuid(),
    assignment_id uuid NOT NULL REFERENCES assignments(id) ON DELETE CASCADE,
    title         varchar(255) NOT NULL,
    description   text,
    max_points    numeric(6,2) NOT NULL,
    position      integer NOT NULL DEFAULT 0,
    created_at    timestamptz NOT NULL DEFAULT now()
);
CREATE INDEX IF NOT EXISTS idx_rubric_criteria_assignment ON assignment_rubric_criteria (assignment_id, position);

-- 6. Invite codes: batching, extension codes, revocation & reissuance
ALTER TABLE course_invite_codes ADD COLUMN IF NOT EXISTS code_type varchar(20) NOT NULL DEFAULT 'ENROLLMENT';
ALTER TABLE course_invite_codes ADD COLUMN IF NOT EXISTS extension_days integer;
ALTER TABLE course_invite_codes ADD COLUMN IF NOT EXISTS batch_id uuid;
ALTER TABLE course_invite_codes ADD COLUMN IF NOT EXISTS revoked_at timestamptz;
ALTER TABLE course_invite_codes ADD COLUMN IF NOT EXISTS revoked_reason varchar(255);
ALTER TABLE course_invite_codes ADD COLUMN IF NOT EXISTS reissued_from_id uuid REFERENCES course_invite_codes(id) ON DELETE SET NULL;

-- 7. Enrollments: access expiration & archived timestamp
ALTER TABLE enrollments ADD COLUMN IF NOT EXISTS access_expires_at timestamptz;
ALTER TABLE enrollments ADD COLUMN IF NOT EXISTS archived_at timestamptz;
CREATE INDEX IF NOT EXISTS idx_enrollments_active_expires ON enrollments (status, access_expires_at);

-- 8. Lesson completion rules & progress telemetry (doc read, watched buckets, fast-track)
ALTER TABLE lesson_completion_rules ADD COLUMN IF NOT EXISTS require_doc_read boolean NOT NULL DEFAULT false;

ALTER TABLE lesson_progress ADD COLUMN IF NOT EXISTS watched_seconds integer NOT NULL DEFAULT 0;
ALTER TABLE lesson_progress ADD COLUMN IF NOT EXISTS watched_buckets text;
ALTER TABLE lesson_progress ADD COLUMN IF NOT EXISTS doc_read_at timestamptz;
ALTER TABLE lesson_progress ADD COLUMN IF NOT EXISTS fast_tracked boolean NOT NULL DEFAULT false;
ALTER TABLE lesson_progress ADD COLUMN IF NOT EXISTS fast_track_source_quiz_id uuid;

-- 9. Q&A Messages: optional video timestamp reference
ALTER TABLE messages ADD COLUMN IF NOT EXISTS video_timestamp_seconds integer;

-- 10. Content Issue Flags
CREATE TABLE IF NOT EXISTS content_issue_flags (
    id              uuid PRIMARY KEY DEFAULT gen_random_uuid(),
    course_id       uuid NOT NULL REFERENCES courses(id) ON DELETE CASCADE,
    target_type     varchar(30) NOT NULL,
    target_id       uuid NOT NULL,
    reported_by     uuid NOT NULL REFERENCES users(id),
    category        varchar(30) NOT NULL,
    description     text NOT NULL,
    status          varchar(20) NOT NULL DEFAULT 'OPEN',
    resolved_by     uuid REFERENCES users(id),
    resolved_at     timestamptz,
    resolution_note text,
    version         bigint NOT NULL DEFAULT 0,
    created_at      timestamptz NOT NULL DEFAULT now(),
    updated_at      timestamptz NOT NULL DEFAULT now()
);
CREATE INDEX IF NOT EXISTS idx_content_issue_flags_course_status ON content_issue_flags (course_id, status);

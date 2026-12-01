-- Wave 0 Integrity & Concurrency Hardening (INV-19 compliant)

-- 1. LMS-02: Case-insensitive email uniqueness
CREATE UNIQUE INDEX IF NOT EXISTS uq_users_email_lower ON users (lower(trim(email)));

-- 2. ASSESS-04: At most one IN_PROGRESS attempt per (quiz_id, enrollment_id)
CREATE UNIQUE INDEX IF NOT EXISTS uq_quiz_attempts_in_progress
    ON quiz_attempts (quiz_id, enrollment_id)
    WHERE status = 'IN_PROGRESS';

-- 3. ASSESS-15: Optimistic lock on assignment_grades (prevents silent lost update on regrade)
ALTER TABLE assignment_grades ADD COLUMN IF NOT EXISTS version bigint NOT NULL DEFAULT 0;

-- 4. ASSESS-16: Optimistic lock on grade_appeals & track human grader on quiz_answers (essay)
ALTER TABLE grade_appeals ADD COLUMN IF NOT EXISTS version bigint NOT NULL DEFAULT 0;
ALTER TABLE quiz_answers ADD COLUMN IF NOT EXISTS graded_by uuid REFERENCES users(id);

-- 5. CM-02: Prevent numeric(5,2) overflow when quiz total score >= 1000
ALTER TABLE quiz_results ALTER COLUMN auto_score TYPE numeric(8,2);
ALTER TABLE quiz_results ALTER COLUMN final_score TYPE numeric(8,2);

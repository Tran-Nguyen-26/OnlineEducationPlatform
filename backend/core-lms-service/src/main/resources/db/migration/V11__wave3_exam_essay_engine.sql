-- Wave 3: Mass Exam, Essay Engine, Claim-Based Grading & Rubric Scores

-- 1. Quizzes: scheduled window (for MASS_EXAM) & optional module link (for PRE_TEST/POST_TEST scoping)
ALTER TABLE quizzes ADD COLUMN IF NOT EXISTS start_time timestamptz;
ALTER TABLE quizzes ADD COLUMN IF NOT EXISTS end_time timestamptz;
ALTER TABLE quizzes ADD COLUMN IF NOT EXISTS module_id uuid REFERENCES course_modules(id) ON DELETE SET NULL;
CREATE INDEX IF NOT EXISTS idx_quizzes_mass_exam_end ON quizzes (quiz_type, end_time);

-- 2. Quiz attempts & answers: client interaction timestamp and async queue timestamp
ALTER TABLE quiz_attempts ADD COLUMN IF NOT EXISTS interaction_timestamp timestamptz;
ALTER TABLE quiz_attempts ADD COLUMN IF NOT EXISTS queued_at timestamptz;

ALTER TABLE quiz_answers ADD COLUMN IF NOT EXISTS interaction_timestamp timestamptz;

-- 3. Assignment submissions: instructor claim lease & lock token
ALTER TABLE assignment_submissions ADD COLUMN IF NOT EXISTS claimed_by uuid REFERENCES users(id) ON DELETE SET NULL;
ALTER TABLE assignment_submissions ADD COLUMN IF NOT EXISTS claimed_at timestamptz;
ALTER TABLE assignment_submissions ADD COLUMN IF NOT EXISTS claim_expires_at timestamptz;
ALTER TABLE assignment_submissions ADD COLUMN IF NOT EXISTS lock_token uuid;
CREATE INDEX IF NOT EXISTS idx_assignment_submissions_status_claim_expires ON assignment_submissions (status, claim_expires_at);

-- 4. Assignment grade rubric scores
CREATE TABLE IF NOT EXISTS assignment_grade_rubric_scores (
    id              uuid PRIMARY KEY DEFAULT gen_random_uuid(),
    grade_id        uuid NOT NULL REFERENCES assignment_grades(id) ON DELETE CASCADE,
    criterion_id    uuid REFERENCES assignment_rubric_criteria(id) ON DELETE SET NULL,
    criterion_title varchar(255) NOT NULL,
    max_points      numeric(6,2) NOT NULL,
    awarded_points  numeric(6,2) NOT NULL,
    comment         text,
    position        integer NOT NULL DEFAULT 0
);
CREATE INDEX IF NOT EXISTS idx_grade_rubric_scores_grade ON assignment_grade_rubric_scores (grade_id, position);

-- 5. Submission files: extracted text counts for essay files
ALTER TABLE submission_files ADD COLUMN IF NOT EXISTS extracted_word_count integer;
ALTER TABLE submission_files ADD COLUMN IF NOT EXISTS extracted_char_count integer;

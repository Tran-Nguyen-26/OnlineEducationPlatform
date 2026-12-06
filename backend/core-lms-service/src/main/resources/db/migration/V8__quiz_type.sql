-- Existing quizzes remain conservatively locked during an active attempt.
ALTER TABLE quizzes ADD COLUMN quiz_type varchar(30) NOT NULL DEFAULT 'LEGACY';
ALTER TABLE quizzes ADD CONSTRAINT quizzes_quiz_type_check
    CHECK (quiz_type IN ('LEGACY', 'PRE_TEST', 'POST_TEST', 'MINI_QUIZ', 'MASS_EXAM'));

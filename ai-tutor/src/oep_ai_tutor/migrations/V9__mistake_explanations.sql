CREATE TABLE ai_tutor.ai_mistake_explanations (
    cache_key char(64) PRIMARY KEY,
    course_id uuid NOT NULL,
    embedding_space_key text NOT NULL,
    explanation text NOT NULL,
    open_question text NOT NULL,
    cited_chunk_ids uuid[] NOT NULL,
    generation_model text,
    input_tokens integer,
    output_tokens integer,
    created_at timestamptz NOT NULL DEFAULT now()
);

CREATE INDEX ai_mistake_explanations_course_idx
    ON ai_tutor.ai_mistake_explanations (course_id, created_at DESC);

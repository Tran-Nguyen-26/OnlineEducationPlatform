-- Enable HNSW approximate cosine search for 768-dimensional embeddings (e.g. Gemini gemini-embedding-001)
-- and deactivate legacy VIDEO subtitle revisions per the 2026-12-06 document-only RAG scope decision.
CREATE INDEX IF NOT EXISTS ai_source_chunks_hnsw_768
    ON ai_tutor.ai_source_chunks
    USING hnsw ((embedding::vector(768)) vector_cosine_ops)
    WHERE embedding_dimension = 768 AND embedding IS NOT NULL;

UPDATE ai_tutor.ai_source_revisions
SET state = 'INACTIVE',
    deactivated_at = COALESCE(deactivated_at, now()),
    updated_at = now()
WHERE content_type = 'VIDEO' AND state = 'READY';

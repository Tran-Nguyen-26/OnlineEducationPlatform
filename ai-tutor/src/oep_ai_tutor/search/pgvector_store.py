"""Scoped pgvector search, exact by default with an opt-in HNSW candidate path."""

from __future__ import annotations

import math
import time
from uuid import UUID

import psycopg
import httpx
from psycopg.rows import dict_row
from pgvector import Vector
from pgvector.psycopg import register_vector

from oep_ai_tutor.search.vector_store import VectorMatch, VectorRecord


def _checked_vector(values: list[float]) -> Vector:
    if not values:
        raise ValueError("Vector values must be finite nonzero numbers")
    checked: list[float] = []
    for value in values:
        if isinstance(value, bool) or not isinstance(value, (int, float)):
            raise ValueError("Vector values must be finite nonzero numbers")
        try:
            number = float(value)
        except OverflowError as exc:
            raise ValueError("Vector values must be finite nonzero numbers") from exc
        if not math.isfinite(number):
            raise ValueError("Vector values must be finite nonzero numbers")
        checked.append(number)
    if not any(checked):
        raise ValueError("Cosine search requires a nonzero vector")
    return Vector(checked)


HNSW_DIMENSIONS = frozenset({768, 1024})


class PgvectorStore:
    def __init__(self, dsn: str, *, search_mode: str = "exact",
                 deadline: float | None = None, hnsw_ef_search: int = 100,
                 hnsw_candidate_factor: int = 20):
        if not dsn:
            raise ValueError("PostgreSQL DSN is required")
        if search_mode not in ("exact", "hnsw"):
            raise ValueError("Unsupported pgvector search mode")
        if not 1 <= hnsw_ef_search <= 1000 or not 1 <= hnsw_candidate_factor <= 100:
            raise ValueError("Invalid bounded HNSW search settings")
        self.dsn = dsn
        self.search_mode = search_mode
        self.deadline = deadline
        self.hnsw_ef_search = hnsw_ef_search
        self.hnsw_candidate_factor = hnsw_candidate_factor

    def _remaining(self) -> float | None:
        if self.deadline is None:
            return None
        remaining = self.deadline - time.monotonic()
        if remaining <= 0:
            raise httpx.ReadTimeout("AI Tutor request deadline exceeded")
        return remaining

    def _connect(self) -> psycopg.Connection:
        remaining = self._remaining()
        if remaining is None:
            connection = psycopg.connect(self.dsn, row_factory=dict_row)
        else:
            connection = psycopg.connect(
                self.dsn, row_factory=dict_row,
                connect_timeout=max(1, min(3, math.ceil(remaining))),
                options=f"-c statement_timeout={max(1, min(5000, math.ceil(remaining * 1000)))}",
            )
        try:
            register_vector(connection)
            self._remaining()
        except Exception:
            connection.close()
            raise
        return connection

    def upsert(self, record: VectorRecord) -> None:
        if not record.space_key:
            raise ValueError("Embedding space is required")
        embedding = _checked_vector(record.values)
        with self._connect() as connection:
            row = connection.execute(
                "UPDATE ai_tutor.ai_source_chunks AS chunk SET embedding = %s "
                "WHERE chunk.id = %s AND chunk.source_revision_id = %s "
                "AND chunk.course_id = %s AND chunk.lesson_id = %s "
                "AND chunk.embedding_space_key = %s AND chunk.embedding_dimension = %s "
                "AND EXISTS (SELECT 1 FROM ai_tutor.ai_source_revisions AS revision "
                "WHERE revision.id = chunk.source_revision_id "
                "AND revision.state IN ('PENDING', 'PROCESSING', 'READY')) RETURNING chunk.id",
                (embedding, record.chunk_id, record.revision_id, record.course_id,
                 record.lesson_id, record.space_key, len(record.values)),
            ).fetchone()
            if row is None:
                raise ValueError("Chunk is missing, inactive or has different scope/dimension")

    def query(self, *, course_id: UUID, lesson_ids: tuple[UUID, ...], space_key: str,
              vector: list[float], limit: int) -> list[VectorMatch]:
        if not space_key or not 1 <= limit <= 100:
            raise ValueError("Embedding space and bounded positive limit are required")
        embedding = _checked_vector(vector)
        if not lesson_ids:
            return []
        with self._connect() as connection:
            rows = (self._query_hnsw(connection, course_id, lesson_ids, space_key,
                                     embedding, len(vector), limit)
                    if self.search_mode == "hnsw" and len(vector) in HNSW_DIMENSIONS
                    else self._query_exact(connection, course_id, lesson_ids,
                                           space_key, embedding, len(vector), limit))
        self._remaining()
        return [VectorMatch(row["id"], float(row["score"])) for row in rows]

    def _query_exact(self, connection: psycopg.Connection, course_id: UUID,
                     lesson_ids: tuple[UUID, ...], space_key: str,
                     embedding: Vector, dimension: int, limit: int) -> list[dict]:
        return connection.execute(
                "WITH eligible AS MATERIALIZED ("
                " SELECT chunk.id, chunk.embedding FROM ai_tutor.ai_source_chunks AS chunk "
                " JOIN ai_tutor.ai_source_revisions AS revision "
                " ON revision.id = chunk.source_revision_id "
                " WHERE chunk.course_id = %s AND chunk.lesson_id = ANY(%s) "
                " AND chunk.embedding_space_key = %s AND chunk.embedding_dimension = %s "
                " AND chunk.embedding IS NOT NULL AND revision.state = 'READY' "
                " AND revision.deactivated_at IS NULL "
                " AND revision.course_id = %s AND revision.lesson_id = chunk.lesson_id "
                " AND revision.embedding_space_key = %s "
                " AND NOT EXISTS (SELECT 1 FROM ai_tutor.ai_course_access AS access "
                " WHERE access.course_id = revision.course_id AND access.active = false)"
                " AND NOT EXISTS (SELECT 1 FROM ai_tutor.ai_source_revisions AS newer "
                " WHERE newer.content_id = revision.content_id "
                " AND newer.embedding_space_key = revision.embedding_space_key "
                " AND newer.version_number > revision.version_number)"
                " AND NOT EXISTS (SELECT 1 FROM ai_tutor.ai_index_jobs AS newer_job "
                " WHERE newer_job.content_id = revision.content_id "
                " AND (newer_job.version_number > revision.version_number "
                " OR (newer_job.version_number = revision.version_number "
                " AND newer_job.action = 'DEACTIVATE')))"
                ") SELECT id, 1 - (embedding <=> %s) AS score FROM eligible "
                "ORDER BY embedding <=> %s, id LIMIT %s",
                (course_id, list(lesson_ids), space_key, dimension, course_id,
                 space_key, embedding, embedding, limit),
            ).fetchall()

    def _query_hnsw(self, connection: psycopg.Connection, course_id: UUID,
                    lesson_ids: tuple[UUID, ...], space_key: str,
                    embedding: Vector, dimension: int, limit: int) -> list[dict]:
        if dimension not in HNSW_DIMENSIONS:
            return self._query_exact(connection, course_id, lesson_ids,
                                     space_key, embedding, dimension, limit)
        # pgvector applies scope filters after HNSW scan. Iterative scanning
        # can find more scoped candidates, while an exact fallback handles a
        # short candidate list. The mode remains opt-in until quality review.
        connection.execute("SET LOCAL hnsw.iterative_scan = 'strict_order'")
        connection.execute("SELECT set_config('hnsw.ef_search', %s, true)",
                           (str(self.hnsw_ef_search),))
        candidate_limit = min(1000, max(100, limit * self.hnsw_candidate_factor))
        rows = connection.execute(
            "WITH nearest AS MATERIALIZED ("
            " SELECT chunk.id, chunk.source_revision_id, chunk.lesson_id, "
            " chunk.embedding FROM ai_tutor.ai_source_chunks AS chunk "
            " WHERE chunk.course_id = %s AND chunk.lesson_id = ANY(%s) "
            " AND chunk.embedding_space_key = %s "
            " AND chunk.embedding_dimension = %s "
            " AND chunk.embedding IS NOT NULL "
            f" ORDER BY (chunk.embedding::vector({dimension})) <=> %s LIMIT %s"
            ") SELECT nearest.id, 1 - (nearest.embedding <=> %s) AS score "
            "FROM nearest JOIN ai_tutor.ai_source_revisions AS revision "
            "ON revision.id = nearest.source_revision_id "
            "WHERE revision.state = 'READY' AND revision.deactivated_at IS NULL "
            "AND revision.course_id = %s AND revision.lesson_id = nearest.lesson_id "
            "AND revision.embedding_space_key = %s "
            "AND NOT EXISTS (SELECT 1 FROM ai_tutor.ai_course_access AS access "
            "WHERE access.course_id = revision.course_id AND access.active = false) "
            "AND NOT EXISTS (SELECT 1 FROM ai_tutor.ai_source_revisions AS newer "
            "WHERE newer.content_id = revision.content_id "
            "AND newer.embedding_space_key = revision.embedding_space_key "
            "AND newer.version_number > revision.version_number) "
            "AND NOT EXISTS (SELECT 1 FROM ai_tutor.ai_index_jobs AS newer_job "
            "WHERE newer_job.content_id = revision.content_id "
            "AND (newer_job.version_number > revision.version_number "
            "OR (newer_job.version_number = revision.version_number "
            "AND newer_job.action = 'DEACTIVATE'))) "
            "ORDER BY nearest.embedding <=> %s, nearest.id LIMIT %s",
            (course_id, list(lesson_ids), space_key, dimension, embedding, candidate_limit,
             embedding, course_id, space_key, embedding, limit),
        ).fetchall()
        if len(rows) < limit:
            return self._query_exact(connection, course_id, lesson_ids,
                                     space_key, embedding, dimension, limit)
        return rows

    def deactivate_revision(self, revision_id: UUID) -> None:
        with self._connect() as connection:
            connection.execute(
                "UPDATE ai_tutor.ai_source_revisions SET state = 'INACTIVE', "
                "deactivated_at = now(), updated_at = now() WHERE id = %s",
                (revision_id,),
            )
            connection.execute(
                "UPDATE ai_tutor.ai_source_chunks SET embedding = NULL "
                "WHERE source_revision_id = %s", (revision_id,),
            )

    def health(self) -> bool:
        try:
            with psycopg.connect(self.dsn, connect_timeout=2) as connection:
                return connection.execute("SELECT 1 FROM pg_extension WHERE extname = 'vector'").fetchone() is not None
        except psycopg.Error:
            return False

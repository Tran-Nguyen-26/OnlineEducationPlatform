"""Resolve vector matches against current, authorized M7 source rows."""

from __future__ import annotations

from dataclasses import dataclass
from uuid import UUID

import psycopg

from oep_ai_tutor.search.embeddings import EmbeddingProvider
from oep_ai_tutor.search.vector_store import VectorStore


TIMESTAMP_WINDOW_SECONDS = 90
MIN_COSINE_SIMILARITY = 0.15


@dataclass(frozen=True)
class Evidence:
    chunk_id: UUID
    revision_id: UUID
    content_id: UUID
    course_id: UUID
    lesson_id: UUID
    version_number: int
    source_title: str
    text: str
    page_number: int | None
    heading: str | None
    json_path: str | None
    score: float
    start_seconds: int | None = None
    end_seconds: int | None = None

    def citation(self) -> dict:
        return {
            "chunk_id": self.chunk_id,
            "content_id": self.content_id,
            "lesson_id": self.lesson_id,
            "source_title": self.source_title,
            "excerpt": self.text[:1000],
            "version_number": self.version_number,
            "page_number": self.page_number,
            "heading": self.heading,
            "json_path": self.json_path,
            "start_seconds": self.start_seconds,
            "end_seconds": self.end_seconds,
        }


ACTIVE_COURSE = (
    "AND NOT EXISTS (SELECT 1 FROM ai_tutor.ai_course_access AS access "
    "WHERE access.course_id = revision.course_id AND access.active = false) "
)

CURRENT_SOURCE = (
    "revision.state = 'READY' AND revision.deactivated_at IS NULL "
    "AND revision.course_id = chunk.course_id "
    "AND revision.lesson_id = chunk.lesson_id "
    "AND revision.embedding_space_key = chunk.embedding_space_key "
    + ACTIVE_COURSE +
    "AND NOT EXISTS (SELECT 1 FROM ai_tutor.ai_source_revisions AS newer "
    "WHERE newer.content_id = revision.content_id "
    "AND newer.embedding_space_key = revision.embedding_space_key "
    "AND newer.version_number > revision.version_number) "
    "AND NOT EXISTS (SELECT 1 FROM ai_tutor.ai_index_jobs AS newer_job "
    "WHERE newer_job.content_id = revision.content_id "
    "AND (newer_job.version_number > revision.version_number "
    "OR (newer_job.version_number = revision.version_number "
    "AND newer_job.action = 'DEACTIVATE')))"
)


def has_ready_source(connection: psycopg.Connection, *, course_id: UUID,
                     space_key: str, dimension: int) -> bool:
    row = connection.execute(
        "SELECT EXISTS (SELECT 1 FROM ai_tutor.ai_source_chunks AS chunk "
        "JOIN ai_tutor.ai_source_revisions AS revision "
        "ON revision.id = chunk.source_revision_id "
        "WHERE chunk.course_id = %s AND chunk.embedding_space_key = %s "
        "AND chunk.embedding_dimension = %s AND " + CURRENT_SOURCE + ") AS ready",
        (course_id, space_key, dimension),
    ).fetchone()
    return bool(row["ready"])


def current_evidence(connection: psycopg.Connection, *, chunk_ids: list[UUID],
                     course_id: UUID, lesson_ids: tuple[UUID, ...],
                     space_key: str, dimension: int, lock: bool = False,
                     allow_inactive_course: bool = False) -> dict[UUID, dict]:
    if not chunk_ids or not lesson_ids:
        return {}
    rows = connection.execute(
        "SELECT chunk.id AS chunk_id, revision.id AS revision_id, "
        "revision.content_id, revision.version_number, revision.source_title, "
        "chunk.course_id, chunk.lesson_id, chunk.chunk_text, chunk.page_number, "
        "chunk.heading, chunk.json_path, chunk.start_seconds, chunk.end_seconds "
        "FROM ai_tutor.ai_source_chunks AS chunk "
        "JOIN ai_tutor.ai_source_revisions AS revision ON revision.id = chunk.source_revision_id "
        "WHERE chunk.id = ANY(%s) AND chunk.course_id = %s "
        "AND chunk.lesson_id = ANY(%s) AND chunk.embedding_space_key = %s "
        "AND chunk.embedding_dimension = %s AND "
        + (CURRENT_SOURCE.replace(ACTIVE_COURSE, "") if allow_inactive_course
           else CURRENT_SOURCE) +
        (" FOR SHARE OF revision, chunk" if lock else ""),
        (chunk_ids, course_id, list(lesson_ids), space_key, dimension),
    ).fetchall()
    return {row["chunk_id"]: row for row in rows}


def _timestamp_window_evidence(
    connection: psycopg.Connection,
    *,
    course_id: UUID,
    lesson_id: UUID,
    space_key: str,
    dimension: int,
    video_timestamp_seconds: int,
    window_seconds: int = TIMESTAMP_WINDOW_SECONDS,
    limit: int = 8,
) -> list[dict]:
    low = max(0, video_timestamp_seconds - window_seconds)
    high = video_timestamp_seconds + window_seconds
    return connection.execute(
        "SELECT chunk.id AS chunk_id, revision.id AS revision_id, "
        "revision.content_id, revision.version_number, revision.source_title, "
        "chunk.course_id, chunk.lesson_id, chunk.chunk_text, chunk.page_number, "
        "chunk.heading, chunk.json_path, chunk.start_seconds, chunk.end_seconds "
        "FROM ai_tutor.ai_source_chunks AS chunk "
        "JOIN ai_tutor.ai_source_revisions AS revision ON revision.id = chunk.source_revision_id "
        "WHERE chunk.course_id = %s AND chunk.lesson_id = %s "
        "AND chunk.embedding_space_key = %s AND chunk.embedding_dimension = %s "
        "AND chunk.start_seconds IS NOT NULL "
        "AND coalesce(chunk.end_seconds, chunk.start_seconds) >= %s "
        "AND chunk.start_seconds <= %s AND " + CURRENT_SOURCE +
        " ORDER BY abs(((chunk.start_seconds + coalesce(chunk.end_seconds, chunk.start_seconds)) / 2.0) - %s), "
        "chunk.chunk_index LIMIT %s",
        (course_id, lesson_id, space_key, dimension, low, high,
         float(video_timestamp_seconds), limit),
    ).fetchall()


def overlaps_timestamp_window(
    item: Evidence,
    *,
    lesson_id: UUID,
    video_timestamp_seconds: int,
    window_seconds: int = TIMESTAMP_WINDOW_SECONDS,
) -> bool:
    if item.lesson_id != lesson_id or item.start_seconds is None:
        return False
    low = max(0, video_timestamp_seconds - window_seconds)
    high = video_timestamp_seconds + window_seconds
    end = item.end_seconds if item.end_seconds is not None else item.start_seconds
    return end >= low and item.start_seconds <= high


def prioritize_evidence(
    evidence: list[Evidence],
    *,
    preferred_lesson_id: UUID | None = None,
    video_timestamp_seconds: int | None = None,
    limit: int | None = None,
) -> list[Evidence]:
    ordered = list(evidence)
    if preferred_lesson_id is not None and video_timestamp_seconds is not None:
        ordered.sort(key=lambda item: (
            not overlaps_timestamp_window(
                item, lesson_id=preferred_lesson_id,
                video_timestamp_seconds=video_timestamp_seconds,
            ),
            item.lesson_id != preferred_lesson_id,
            -item.score,
        ))
    elif preferred_lesson_id is not None:
        ordered.sort(key=lambda item: item.lesson_id != preferred_lesson_id)
    return ordered[:limit] if limit is not None else ordered


def retrieve(connection: psycopg.Connection, *, store: VectorStore,
             embedding: EmbeddingProvider, course_id: UUID,
             lesson_ids: tuple[UUID, ...], space_key: str, query: str,
             preferred_lesson_id: UUID | None = None,
             video_timestamp_seconds: int | None = None,
             limit: int = 8) -> list[Evidence]:
    if not space_key or not query.strip() or not 1 <= limit <= 20:
        raise ValueError("Retrieval requires a space, question and bounded limit")
    if preferred_lesson_id is not None and preferred_lesson_id not in lesson_ids:
        raise ValueError("Preferred lesson is outside the signed lesson scope")
    if video_timestamp_seconds is not None and video_timestamp_seconds < 0:
        raise ValueError("Video timestamp must be non-negative")
    if not lesson_ids:
        return []
    vector = embedding.embed_query(query)
    timestamp_mode = preferred_lesson_id is not None and video_timestamp_seconds is not None
    query_limit = min(100, max(limit * 3, 20)) if timestamp_mode else limit
    matches = store.query(course_id=course_id, lesson_ids=lesson_ids,
                          space_key=space_key, vector=vector, limit=query_limit)
    if not matches:
        return []
    ids = [match.chunk_id for match in matches]
    if len(ids) != len(set(ids)):
        raise ValueError("Vector store returned duplicate chunk IDs")
    rows = current_evidence(connection, chunk_ids=ids, course_id=course_id,
                            lesson_ids=lesson_ids, space_key=space_key,
                            dimension=embedding.dimension)
    evidence = [
        Evidence(
            match.chunk_id, row["revision_id"], row["content_id"],
            row["course_id"], row["lesson_id"], row["version_number"],
            row["source_title"], row["chunk_text"], row["page_number"],
            row["heading"], row["json_path"], match.score,
            row.get("start_seconds"), row.get("end_seconds"),
        )
        for match in matches if (row := rows.get(match.chunk_id)) is not None
    ]
    if timestamp_mode and evidence and max(item.score for item in evidence) >= MIN_COSINE_SIMILARITY:
        seen_ids = {item.chunk_id for item in evidence}
        ts_rows = _timestamp_window_evidence(
            connection, course_id=course_id, lesson_id=preferred_lesson_id,
            space_key=space_key, dimension=embedding.dimension,
            video_timestamp_seconds=video_timestamp_seconds, limit=limit,
        )
        baseline = max(MIN_COSINE_SIMILARITY, min(item.score for item in evidence))
        for row in ts_rows:
            if row["chunk_id"] not in seen_ids:
                seen_ids.add(row["chunk_id"])
                evidence.append(Evidence(
                    row["chunk_id"], row["revision_id"], row["content_id"],
                    row["course_id"], row["lesson_id"], row["version_number"],
                    row["source_title"], row["chunk_text"], row["page_number"],
                    row["heading"], row["json_path"], baseline,
                    row.get("start_seconds"), row.get("end_seconds"),
                ))
    return prioritize_evidence(
        evidence,
        preferred_lesson_id=preferred_lesson_id,
        video_timestamp_seconds=video_timestamp_seconds,
        limit=limit,
    )

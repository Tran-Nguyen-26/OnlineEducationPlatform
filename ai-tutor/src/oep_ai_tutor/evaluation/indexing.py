"""Benchmark a real 50-page PDF through the M7 indexing worker with live embeddings.

M2 source and object download are local HTTP fakes. The worker, parser, provider,
database writes and vector store are production code. Use only a new disposable
local PostgreSQL database named n1_pdf_benchmark.
"""

from __future__ import annotations

import argparse
from io import BytesIO
import json
import os
from pathlib import Path
import time
from uuid import uuid4

import httpx
import psycopg
from psycopg.rows import dict_row
from pypdf import PdfWriter
from pypdf.generic import DecodedStreamObject, DictionaryObject, NameObject

from oep_ai_tutor.search.embeddings import EmbeddingProvider, embedding_provider_from_env
from oep_ai_tutor.indexing.jobs import IndexEvent, enqueue_index_event
from oep_ai_tutor.indexing.worker import IndexWorker
from oep_ai_tutor.migrate import migrate
from oep_ai_tutor.search.pgvector_store import PgvectorStore


DATABASE_NAME = "n1_pdf_benchmark"


def make_pdf(pages: int = 50) -> bytes:
    if pages != 50:
        raise ValueError("N1 indexing benchmark requires exactly 50 pages")
    writer = PdfWriter()
    font = writer._add_object(DictionaryObject({
        NameObject("/Type"): NameObject("/Font"),
        NameObject("/Subtype"): NameObject("/Type1"),
        NameObject("/BaseFont"): NameObject("/Helvetica"),
    }))
    for number in range(1, pages + 1):
        page = writer.add_blank_page(width=612, height=792)
        page[NameObject("/Resources")] = DictionaryObject({
            NameObject("/Font"): DictionaryObject({NameObject("/F1"): font})})
        body = (f"Benchmark page {number:02d}. " +
                "Retrieval evidence from this page has a unique marker. " * 18)
        stream = DecodedStreamObject()
        stream.set_data(f"BT /F1 12 Tf 72 720 Td ({body}) Tj ET".encode("ascii"))
        page[NameObject("/Contents")] = writer._add_object(stream)
    output = BytesIO()
    writer.write(output)
    return output.getvalue()


def require_disposable(dsn: str) -> None:
    with psycopg.connect(dsn) as connection:
        if (connection.info.dbname != DATABASE_NAME or
                connection.info.host not in ("localhost", "127.0.0.1", "::1")):
            raise ValueError("Benchmark requires local n1_pdf_benchmark database")
        if connection.execute("SELECT to_regclass('ai_tutor.ai_index_jobs')").fetchone()[0]:
            count = connection.execute(
                "SELECT count(*) FROM ai_tutor.ai_index_jobs").fetchone()[0]
            if count:
                raise ValueError("Benchmark database must have no existing jobs")


class TimedEmbedding:
    def __init__(self, provider: EmbeddingProvider):
        self.provider = provider
        self.model = provider.model
        self.dimension = provider.dimension
        self.batch_sizes: list[int] = []
        self.batch_seconds: list[float] = []

    def embed_passages(self, passages: list[str]) -> list[list[float]]:
        self.batch_sizes.append(len(passages))
        start = time.perf_counter()
        try:
            return self.provider.embed_passages(passages)
        finally:
            self.batch_seconds.append(round(time.perf_counter() - start, 3))

    def embed_query(self, query: str) -> list[float]:
        return self.provider.embed_query(query)


def run(dsn: str, *, output: Path) -> dict:
    require_disposable(dsn)
    migrate(dsn)
    payload = make_pdf()
    event = IndexEvent(uuid4(), uuid4(), uuid4(), uuid4(), 1, "UPSERT")
    with psycopg.connect(dsn, autocommit=True) as connection:
        job, _ = enqueue_index_event(connection, event)
    source = {"content_id": str(event.content_id),
              "course_id": str(event.course_id),
              "lesson_id": str(event.lesson_id),
              "version_number": 1, "content_type": "PDF",
              "source_title": "Synthetic 50-page N1 PDF", "text_content": None,
              "file_name": "n1-50-pages.pdf", "mime_type": "application/pdf",
              "file_size": len(payload), "download_url": "https://storage.test/benchmark.pdf"}

    def source_http(request: httpx.Request) -> httpx.Response:
        if request.url.host == "m2.test" and request.url.path.endswith(str(event.content_id)):
            return httpx.Response(200, json=source)
        if request.url.host == "storage.test" and request.url.path == "/benchmark.pdf":
            return httpx.Response(200, content=payload)
        return httpx.Response(404)

    with httpx.Client(timeout=30.0) as provider_client, httpx.Client(
            transport=httpx.MockTransport(source_http), timeout=30.0) as source_client:
        embedding = TimedEmbedding(embedding_provider_from_env(provider_client))
        worker = IndexWorker(
            database_url=dsn, m2_base_url="https://m2.test",
            service_secret="n1-benchmark-service-secret-at-least-32-bytes",
            storage_origin="https://storage.test",
            space_key=os.environ["AI_TUTOR_EMBEDDING_SPACE_KEY"],
            embedding=embedding, store=PgvectorStore(dsn), client=source_client)
        start = time.perf_counter()
        if not worker.run_once():
            raise RuntimeError("Benchmark job was not claimed")
        elapsed = round(time.perf_counter() - start, 3)

    with psycopg.connect(dsn, row_factory=dict_row) as connection:
        state = connection.execute(
            "SELECT status, error_code FROM ai_tutor.ai_index_jobs WHERE id = %s",
            (job["id"],)).fetchone()
        counts = connection.execute(
            "SELECT count(*) AS chunks, count(DISTINCT page_number) AS pages, "
            "count(embedding) AS embedded FROM ai_tutor.ai_source_chunks "
            "WHERE course_id = %s", (event.course_id,)).fetchone()
    report = {"kind": "synthetic_50_page_pdf_live_embedding",
              "source_bytes": len(payload), "provider": os.environ.get(
                  "AI_TUTOR_EMBEDDING_PROVIDER", "jina"),
              "model": embedding.model, "dimension": embedding.dimension,
              "elapsed_seconds": elapsed, "target_seconds": 180,
              "target_met": elapsed <= 180 and state["status"] == "SUCCEEDED",
              "job_status": state["status"], "error_code": state["error_code"],
              "pages": counts["pages"], "chunks": counts["chunks"],
              "embedded_chunks": counts["embedded"],
              "batch_sizes": embedding.batch_sizes,
              "batch_seconds": embedding.batch_seconds,
              "scope": "Mock M2/source download; real M7 worker, pgvector and embedding provider. "
                       "Single job; no parallel-job or public-chat measurement."}
    output.parent.mkdir(parents=True, exist_ok=True)
    output.write_text(json.dumps(report, indent=2) + "\n", encoding="utf-8")
    if (state["status"] != "SUCCEEDED" or counts["pages"] != 50 or
            counts["embedded"] != counts["chunks"] or
            any(size > 32 for size in embedding.batch_sizes)):
        raise RuntimeError("Indexing benchmark did not complete correctly; inspect report")
    return report


def main() -> None:
    parser = argparse.ArgumentParser(description=__doc__)
    parser.add_argument("--output", type=Path, required=True)
    args = parser.parse_args()
    print(json.dumps(run(os.environ["AI_TUTOR_TEST_DATABASE_URL"], output=args.output),
                     indent=2))


if __name__ == "__main__":
    main()

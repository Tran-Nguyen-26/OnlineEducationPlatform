"""FastAPI entry point for the private M7 service."""

from __future__ import annotations

import os
import threading
import uuid

import httpx
import pika
import psycopg
from fastapi import FastAPI, HTTPException, Request
from fastapi.responses import Response

from oep_ai_tutor.analytics_routes import router as analytics_router
from oep_ai_tutor.chat.conversations import router as conversations_router
from oep_ai_tutor.chat.routes import router as chat_router
from oep_ai_tutor.chat.stream import router as chat_stream_router
from oep_ai_tutor.chat.mistakes import router as mistakes_router
from oep_ai_tutor.evaluation.trace_routes import router as evaluation_trace_router
from oep_ai_tutor.errors import AiTutorError, handle_ai_tutor_error
from oep_ai_tutor.indexing.routes import router as index_router
from oep_ai_tutor.metrics import render as render_metrics
from oep_ai_tutor.quota_routes import router as quota_router
from oep_ai_tutor.security import AssertionVerifier
from oep_ai_tutor.status import router as status_router
from oep_ai_tutor.search.vector_store import vector_store_from_env


def create_app() -> FastAPI:
    secret = os.environ.get("AI_TUTOR_SERVICE_JWT_SECRET", "")
    app = FastAPI(title="OEP AI Tutor", docs_url=None, redoc_url=None, openapi_url=None)
    app.state.assertion_verifier = AssertionVerifier(secret)
    app.state.database_url = os.environ.get("AI_TUTOR_DATABASE_URL", "")
    app.state.embedding_space_key = os.environ.get("AI_TUTOR_EMBEDDING_SPACE_KEY", "")
    app.add_exception_handler(AiTutorError, handle_ai_tutor_error)
    app.include_router(conversations_router)
    app.include_router(chat_router)
    app.include_router(chat_stream_router)
    app.include_router(mistakes_router)
    app.include_router(status_router)
    app.include_router(index_router)
    app.include_router(analytics_router)
    app.include_router(quota_router)
    app.include_router(evaluation_trace_router)

    metrics_lock = threading.Lock()
    request_counts: dict[int, int] = {}

    @app.middleware("http")
    async def correlation_and_metrics_middleware(request: Request, call_next) -> Response:
        correlation_id = (request.headers.get("X-Correlation-Id") or "").strip()[:64] or str(uuid.uuid4())
        request.state.correlation_id = correlation_id
        response = await call_next(request)
        response.headers.setdefault("X-Correlation-Id", correlation_id)
        if request.url.path != "/metrics":
            with metrics_lock:
                request_counts[response.status_code] = request_counts.get(response.status_code, 0) + 1
        return response

    @app.get("/healthz", include_in_schema=False)
    def healthz() -> dict[str, str]:
        return {"status": "ok"}

    @app.get("/readyz", include_in_schema=False)
    def readyz() -> dict[str, str]:
        if not app.state.database_url or not app.state.embedding_space_key or not secret:
            raise HTTPException(status_code=503, detail="AI Tutor is not ready")
        try:
            with httpx.Client(timeout=3.0) as client:
                store = vector_store_from_env(
                    client=client,
                    environ={**os.environ, "AI_TUTOR_DATABASE_URL": app.state.database_url})
                if store.health():
                    return {"status": "ready"}
        except (ValueError, httpx.HTTPError):
            pass
        raise HTTPException(status_code=503, detail="AI Tutor is not ready")

    @app.get("/metrics", include_in_schema=False)
    def metrics() -> Response:
        try:
            body = render_metrics(app.state.database_url,
                                  os.environ.get("AI_TUTOR_RABBITMQ_URL", ""))
        except (ValueError, psycopg.Error, pika.exceptions.AMQPError) as exc:
            raise HTTPException(status_code=503, detail="AI Tutor metrics unavailable") from exc
        return Response(body, media_type="text/plain; version=0.0.4")
    return app

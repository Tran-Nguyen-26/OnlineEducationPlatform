"""FastAPI entry point for the private M7 service."""

from __future__ import annotations

import os

import httpx
import pika
import psycopg
from fastapi import FastAPI, HTTPException
from fastapi.responses import Response

from oep_ai_tutor.conversations import router as conversations_router
from oep_ai_tutor.chat_routes import router as chat_router
from oep_ai_tutor.chat_stream import router as chat_stream_router
from oep_ai_tutor.errors import AiTutorError, handle_ai_tutor_error
from oep_ai_tutor.index_routes import router as index_router
from oep_ai_tutor.metrics import render as render_metrics
from oep_ai_tutor.security import AssertionVerifier
from oep_ai_tutor.status import router as status_router
from oep_ai_tutor.vector_store import vector_store_from_env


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
    app.include_router(status_router)
    app.include_router(index_router)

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

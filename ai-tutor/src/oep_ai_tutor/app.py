"""FastAPI entry point for the private M7 service."""

from __future__ import annotations

import os
import threading
import uuid

from fastapi import FastAPI, Request, Response
from fastapi.responses import PlainTextResponse

from oep_ai_tutor.analytics_routes import router as analytics_router
from oep_ai_tutor.conversations import router as conversations_router
from oep_ai_tutor.chat_routes import router as chat_router
from oep_ai_tutor.errors import AiTutorError, handle_ai_tutor_error
from oep_ai_tutor.index_routes import router as index_router
from oep_ai_tutor.security import AssertionVerifier
from oep_ai_tutor.status import router as status_router


def create_app() -> FastAPI:
    secret = os.environ.get("AI_TUTOR_SERVICE_JWT_SECRET", "")
    app = FastAPI(title="OEP AI Tutor", docs_url=None, redoc_url=None, openapi_url=None)
    app.state.assertion_verifier = AssertionVerifier(secret)
    app.state.database_url = os.environ.get("AI_TUTOR_DATABASE_URL", "")
    app.state.embedding_space_key = os.environ.get("AI_TUTOR_EMBEDDING_SPACE_KEY", "")
    app.add_exception_handler(AiTutorError, handle_ai_tutor_error)
    app.include_router(conversations_router)
    app.include_router(chat_router)
    app.include_router(status_router)
    app.include_router(index_router)
    app.include_router(analytics_router)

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

    @app.get("/metrics", include_in_schema=False)
    def metrics() -> PlainTextResponse:
        lines = [
            "# HELP ai_tutor_up Service readiness gauge",
            "# TYPE ai_tutor_up gauge",
            "ai_tutor_up 1",
            "# HELP ai_tutor_http_requests_total HTTP requests served by status code",
            "# TYPE ai_tutor_http_requests_total counter",
        ]
        with metrics_lock:
            for code, count in sorted(request_counts.items()):
                lines.append(f'ai_tutor_http_requests_total{{status="{code}"}} {count}')
        return PlainTextResponse("\n".join(lines) + "\n", media_type="text/plain; version=0.0.4")

    return app

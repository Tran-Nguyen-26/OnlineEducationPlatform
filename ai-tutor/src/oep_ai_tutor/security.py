"""Verification for short-lived assertions issued by the Spring Boot service."""

from __future__ import annotations

from dataclasses import dataclass
from datetime import date, datetime, timezone
from hashlib import sha256
import hmac
import re
import threading
import time
from uuid import UUID

import jwt
import psycopg
from fastapi import HTTPException, Request, status

from oep_ai_tutor.errors import AiTutorError


ISSUER = "oep-core-lms"
AUDIENCE = "m7-ai-tutor"
STUDENT_SCOPE = "ai:student"
MISTAKE_CACHE_SCOPE = "ai:mistake:cache"
INDEX_SCOPE = "ai:index"
CONFIG_SCOPE = "ai:config"
EVALUATION_SCOPE = "ai:eval"
MAX_TTL_SECONDS = 60
CLOCK_LEEWAY_SECONDS = 3


@dataclass(frozen=True)
class StudentAssertion:
    user_id: UUID
    course_id: UUID
    request_id: UUID
    token_id: UUID
    lesson_scope_sha256: str | None
    cache_only: bool = False

    def require_lesson_scope(self, lesson_ids: list[str]) -> tuple[UUID, ...]:
        """Verify the private chat body's lesson set against the signed assertion."""
        if self.lesson_scope_sha256 is None or not isinstance(lesson_ids, list):
            raise InvalidServiceAssertion("Missing signed lesson scope")
        try:
            parsed = tuple(UUID(item) for item in lesson_ids)
            if any(str(value) != raw for value, raw in zip(parsed, lesson_ids)):
                raise ValueError("Lesson IDs must use canonical UUID spelling")
            if len(set(parsed)) != len(parsed):
                raise ValueError("Duplicate lesson ID")
            canonical = "\n".join(sorted(str(value) for value in parsed))
            digest = sha256(canonical.encode("utf-8")).hexdigest()
            if not hmac.compare_digest(digest, self.lesson_scope_sha256):
                raise ValueError("Lesson scope does not match assertion")
            return parsed
        except (ValueError, TypeError, AttributeError) as exc:
            raise InvalidServiceAssertion("Invalid signed lesson scope") from exc


class InvalidServiceAssertion(ValueError):
    """The caller did not present a valid internal student assertion."""


def ephemeral_session_hash(user_id: UUID, conversation_id: UUID, secret: str,
                           *, day: date | None = None) -> str:
    """Rotate an opaque provider session identifier each UTC day."""
    if len(secret.encode("utf-8")) < 32:
        raise ValueError("Session hash secret must contain at least 32 bytes")
    period = day or datetime.now(timezone.utc).date()
    payload = f"ai-session:v1:{period.isoformat()}:{user_id}:{conversation_id}".encode()
    return hmac.new(secret.encode(), payload, sha256).hexdigest()


class AssertionVerifier:
    def __init__(self, secret: str):
        if len(secret.encode("utf-8")) < 32:
            raise ValueError("AI_TUTOR_SERVICE_JWT_SECRET must contain at least 32 bytes")
        self._secret = secret
        self._jti_lock = threading.Lock()
        self._seen_jtis: dict[str, float] = {}

    def _claim_jti(self, token_id: UUID) -> None:
        now = time.monotonic()
        key = str(token_id)
        with self._jti_lock:
            expired = [k for k, exp in self._seen_jtis.items() if exp <= now]
            for k in expired:
                del self._seen_jtis[k]
            if key in self._seen_jtis:
                raise ValueError("Replayed service assertion jti")
            self._seen_jtis[key] = now + 65.0

    def verify_student(self, token: str, *, course_id: UUID, request_id: UUID,
                       allow_cache_only: bool = False) -> StudentAssertion:
        try:
            claims = jwt.decode(
                token,
                self._secret,
                algorithms=["HS256"],
                issuer=ISSUER,
                audience=AUDIENCE,
                leeway=CLOCK_LEEWAY_SECONDS,
                options={
                    "require": [
                        "iss", "aud", "sub", "iat", "nbf", "exp", "jti",
                        "course_id", "request_id", "scope",
                    ]
                },
            )
            now = datetime.now(timezone.utc).timestamp()
            issued_at = claims["iat"]
            not_before = claims["nbf"]
            expires_at = claims["exp"]
            if not all(isinstance(value, int) and not isinstance(value, bool)
                       for value in (issued_at, not_before, expires_at)):
                raise ValueError("Assertion timestamps must be integer seconds")
            if not (0 < expires_at - issued_at <= MAX_TTL_SECONDS):
                raise ValueError("Assertion lifetime exceeds the contract")
            if issued_at > now + CLOCK_LEEWAY_SECONDS or not_before < issued_at:
                raise ValueError("Assertion time window is invalid")
            cache_only = claims["scope"] == MISTAKE_CACHE_SCOPE
            if claims["scope"] != STUDENT_SCOPE and not (allow_cache_only and cache_only):
                raise ValueError("Assertion scope is not student access")
            user_id = UUID(claims["sub"])
            asserted_course_id = UUID(claims["course_id"])
            asserted_request_id = UUID(claims["request_id"])
            token_id = UUID(claims["jti"])
            if asserted_course_id != course_id or asserted_request_id != request_id:
                raise ValueError("Assertion does not match the request")
            lesson_scope_sha256 = claims.get("lesson_scope_sha256")
            if lesson_scope_sha256 is not None and (
                not isinstance(lesson_scope_sha256, str)
                or re.fullmatch(r"[0-9a-f]{64}", lesson_scope_sha256) is None
            ):
                raise ValueError("Malformed lesson scope digest")
            if cache_only and lesson_scope_sha256 is None:
                raise ValueError("Cache-only assertion needs a signed lesson scope")
            self._claim_jti(token_id)
            return StudentAssertion(user_id, course_id, request_id, token_id,
                                    lesson_scope_sha256, cache_only)
        except (jwt.PyJWTError, ValueError, TypeError, KeyError) as exc:
            raise InvalidServiceAssertion("Invalid internal service assertion") from exc

    def verify_service(self, token: str, *, request_id: UUID, scope: str) -> UUID:
        """Service operations use distinct scopes, never a student assertion."""
        try:
            claims = jwt.decode(
                token, self._secret, algorithms=["HS256"], issuer=ISSUER,
                audience=AUDIENCE, leeway=CLOCK_LEEWAY_SECONDS,
                options={"require": ["iss", "aud", "sub", "iat", "nbf", "exp",
                                     "jti", "request_id", "scope"]},
            )
            now = datetime.now(timezone.utc).timestamp()
            issued_at, not_before, expires_at = (claims[key] for key in ("iat", "nbf", "exp"))
            if not all(type(value) is int for value in (issued_at, not_before, expires_at)):
                raise ValueError("Invalid assertion timestamps")
            if not (0 < expires_at - issued_at <= MAX_TTL_SECONDS):
                raise ValueError("Invalid assertion lifetime")
            if issued_at > now + CLOCK_LEEWAY_SECONDS or not_before < issued_at:
                raise ValueError("Invalid assertion time window")
            if claims["scope"] != scope or claims["sub"] != "oep-core-lms":
                raise ValueError("Invalid service identity")
            if UUID(claims["request_id"]) != request_id:
                raise ValueError("Assertion request mismatch")
            self._claim_jti(UUID(claims["jti"]))
            return request_id
        except (jwt.PyJWTError, ValueError, TypeError, KeyError) as exc:
            raise InvalidServiceAssertion("Invalid internal service assertion") from exc

    def verify_indexer(self, token: str, *, request_id: UUID) -> UUID:
        return self.verify_service(token, request_id=request_id, scope=INDEX_SCOPE)

    def verify_config(self, token: str, *, request_id: UUID) -> UUID:
        return self.verify_service(token, request_id=request_id, scope=CONFIG_SCOPE)

    def verify_student_or_indexer(self, token: str, *, request_id: UUID) -> StudentAssertion | UUID:
        """Accept either a valid ai:student assertion or an ai:index service assertion."""
        try:
            claims = jwt.decode(
                token,
                self._secret,
                algorithms=["HS256"],
                issuer=ISSUER,
                audience=AUDIENCE,
                leeway=CLOCK_LEEWAY_SECONDS,
                options={
                    "require": [
                        "iss", "aud", "sub", "iat", "nbf", "exp", "jti",
                        "request_id", "scope",
                    ]
                },
            )
            now = datetime.now(timezone.utc).timestamp()
            issued_at, not_before, expires_at = (claims[k] for k in ("iat", "nbf", "exp"))
            if not all(type(value) is int for value in (issued_at, not_before, expires_at)):
                raise ValueError("Invalid assertion timestamps")
            if not (0 < expires_at - issued_at <= MAX_TTL_SECONDS):
                raise ValueError("Invalid assertion lifetime")
            if issued_at > now + CLOCK_LEEWAY_SECONDS or not_before < issued_at:
                raise ValueError("Invalid assertion time window")
            if UUID(claims["request_id"]) != request_id:
                raise ValueError("Assertion request mismatch")
            scope = claims["scope"]
            token_id = UUID(claims["jti"])
            if scope == INDEX_SCOPE:
                if claims["sub"] != "oep-core-lms":
                    raise ValueError("Invalid index service identity")
                self._claim_jti(token_id)
                return request_id
            if scope == STUDENT_SCOPE:
                user_id = UUID(claims["sub"])
                course_id = UUID(claims["course_id"])
                lesson_scope_sha256 = claims.get("lesson_scope_sha256")
                if lesson_scope_sha256 is not None and (
                    not isinstance(lesson_scope_sha256, str)
                    or re.fullmatch(r"[0-9a-f]{64}", lesson_scope_sha256) is None
                ):
                    raise ValueError("Malformed lesson scope digest")
                self._claim_jti(token_id)
                return StudentAssertion(user_id, course_id, request_id, token_id, lesson_scope_sha256)
            raise ValueError("Unsupported assertion scope")
        except (jwt.PyJWTError, ValueError, TypeError, KeyError) as exc:
            raise InvalidServiceAssertion("Invalid internal service assertion") from exc


def require_student_assertion(request: Request, courseId: UUID) -> StudentAssertion:
    """FastAPI dependency for private course-scoped student routes."""
    return _require_student_assertion(request, courseId, allow_cache_only=False)


def require_mistake_assertion(request: Request, courseId: UUID) -> StudentAssertion:
    """Allow an archived learner to read existing mistake cache entries only."""
    return _require_student_assertion(request, courseId, allow_cache_only=True)


def _require_student_assertion(request: Request, courseId: UUID,
                               *, allow_cache_only: bool) -> StudentAssertion:
    authorization = request.headers.get("authorization", "")
    scheme, _, token = authorization.partition(" ")
    try:
        request_id = UUID(request.headers.get("x-request-id", ""))
        if scheme.lower() != "bearer" or not token or token.strip() != token:
            raise InvalidServiceAssertion("Missing bearer assertion")
        identity = request.app.state.assertion_verifier.verify_student(
            token, course_id=courseId, request_id=request_id,
            allow_cache_only=allow_cache_only
        )
    except (InvalidServiceAssertion, ValueError) as exc:
        raise HTTPException(
            status_code=status.HTTP_401_UNAUTHORIZED,
            detail="Invalid internal service assertion",
            headers={"WWW-Authenticate": "Bearer"},
        ) from exc
    dsn = request.app.state.database_url
    if dsn:
        try:
            with psycopg.connect(dsn) as connection:
                row = connection.execute(
                    "SELECT active FROM ai_tutor.ai_course_access WHERE course_id = %s",
                    (courseId,),
                ).fetchone()
        except psycopg.Error as exc:
            raise AiTutorError("AI_TUTOR_UNAVAILABLE", 503, "AI Tutor is unavailable") from exc
        if row is not None and not row[0] and not identity.cache_only:
            raise AiTutorError("AI_COURSE_ACCESS_DENIED", 403, "Course AI access is inactive")
    return identity


def require_index_assertion(request: Request) -> UUID:
    return _require_service_assertion(request, INDEX_SCOPE)


def require_config_assertion(request: Request) -> UUID:
    return _require_service_assertion(request, CONFIG_SCOPE)


def require_evaluation_assertion(request: Request) -> UUID:
    """A distinct service credential for private, opt-in evaluation traces."""
    return _require_service_assertion(request, EVALUATION_SCOPE)


def _require_service_assertion(request: Request, scope: str) -> UUID:
    authorization = request.headers.get("authorization", "")
    scheme, _, token = authorization.partition(" ")
    try:
        request_id = UUID(request.headers.get("x-request-id", ""))
        if scheme.lower() != "bearer" or not token or token.strip() != token:
            raise InvalidServiceAssertion("Missing bearer assertion")
        return request.app.state.assertion_verifier.verify_service(
            token, request_id=request_id, scope=scope)
    except (InvalidServiceAssertion, ValueError) as exc:
        raise HTTPException(
            status_code=status.HTTP_401_UNAUTHORIZED,
            detail="Invalid internal service assertion",
            headers={"WWW-Authenticate": "Bearer"},
        ) from exc


def require_signed_lesson_scope(assertion: StudentAssertion, lesson_ids: list[str]) -> tuple[UUID, ...]:
    """HTTP boundary for the private send-message handler before source retrieval."""
    try:
        return assertion.require_lesson_scope(lesson_ids)
    except InvalidServiceAssertion as exc:
        raise HTTPException(
            status_code=status.HTTP_401_UNAUTHORIZED,
            detail="Invalid internal service assertion",
            headers={"WWW-Authenticate": "Bearer"},
        ) from exc


_EMAIL_RE = re.compile(r"\b[A-Za-z0-9._%+-]+@[A-Za-z0-9.-]+\.[A-Za-z]{2,}\b")
_PHONE_RE = re.compile(r"(?<!\d)(?:\+84|0)(?:[\s.-]?\d){8,10}(?!\d)")
_CCCD_RE = re.compile(r"(?<!\d)\d{12}(?!\d)")


def redact_pii(text: str) -> str:
    """Strip common personal identifiers (email, VN phone, 12-digit ID) before external LLM calls."""
    if not text:
        return text
    cleaned = _EMAIL_RE.sub("[REDACTED_EMAIL]", text)
    cleaned = _PHONE_RE.sub("[REDACTED_PHONE]", cleaned)
    cleaned = _CCCD_RE.sub("[REDACTED_ID]", cleaned)
    return cleaned


def require_student_or_index_assertion(request: Request) -> StudentAssertion | UUID:
    """FastAPI dependency accepting either ai:student or ai:index internal assertions."""
    authorization = request.headers.get("authorization", "")
    scheme, _, token = authorization.partition(" ")
    try:
        request_id = UUID(request.headers.get("x-request-id", ""))
        if scheme.lower() != "bearer" or not token or token.strip() != token:
            raise InvalidServiceAssertion("Missing bearer assertion")
        return request.app.state.assertion_verifier.verify_student_or_indexer(
            token, request_id=request_id,
        )
    except (InvalidServiceAssertion, ValueError) as exc:
        raise HTTPException(
            status_code=status.HTTP_401_UNAUTHORIZED,
            detail="Invalid internal service assertion",
            headers={"WWW-Authenticate": "Bearer"},
        ) from exc

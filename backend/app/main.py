"""FastAPI application entrypoint for WhatsApp Utility User Panel backend."""

from __future__ import annotations

import logging
from contextlib import asynccontextmanager

from fastapi import FastAPI, Request, status
from fastapi.middleware.cors import CORSMiddleware
from fastapi.responses import JSONResponse
from sqlalchemy import text

from app.api.routes import router as v1_router
from app.config import get_settings
from app.database import SessionLocal, engine, wait_for_database
from app.security.auth import SlidingWindowRateLimiter, client_ip_from_request
from app.services.job_processor import BackgroundJobRunner, recover_stuck_jobs

settings = get_settings()

logging.basicConfig(
    level=getattr(logging, settings.log_level.upper(), logging.INFO),
    format="%(asctime)s %(levelname)s [%(name)s] %(message)s",
)
logger = logging.getLogger("whatsapp_utility.api")

_rate_limiter = SlidingWindowRateLimiter(
    max_requests=settings.rate_limit_requests_per_minute,
    window_seconds=60,
)
_worker_runner = BackgroundJobRunner(poll_interval=1.5)


@asynccontextmanager
async def lifespan(app: FastAPI):
    # Ensure JWT secret & encryption key fail fast in production if misconfigured
    settings.resolve_jwt_secret()
    wait_for_database()
    with SessionLocal() as db:
        recover_stuck_jobs(db)
    if settings.run_embedded_worker:
        _worker_runner.start()
    yield
    if settings.run_embedded_worker:
        _worker_runner.stop()


app = FastAPI(
    title=f"{settings.app_name} User Panel API",
    version=settings.app_version,
    docs_url=None if settings.is_production else "/docs",
    redoc_url=None if settings.is_production else "/redoc",
    lifespan=lifespan,
)

cors_origins = settings.cors_origin_list
if cors_origins:
    app.add_middleware(
        CORSMiddleware,
        allow_origins=cors_origins,
        allow_credentials=False,
        allow_methods=["GET", "POST", "PATCH", "OPTIONS"],
        allow_headers=["Authorization", "Content-Type", "Idempotency-Key"],
    )


@app.middleware("http")
async def security_and_rate_limit_middleware(request: Request, call_next):
    path = request.url.path
    if path != "/health":
        ip = client_ip_from_request(request)
        bucket = "auth" if path.startswith("/api/v1/auth/") else "api"
        limit_key = f"{ip}:{bucket}"
        if not _rate_limiter.allow(limit_key):
            return JSONResponse(
                status_code=status.HTTP_429_TOO_MANY_REQUESTS,
                content={"detail": "rate_limit_exceeded"},
            )

    response = await call_next(request)
    response.headers["X-Content-Type-Options"] = "nosniff"
    response.headers["X-Frame-Options"] = "DENY"
    response.headers["Referrer-Policy"] = "no-referrer"
    response.headers["Cache-Control"] = "no-store"
    return response


@app.get("/health", tags=["health"])
def health_check():
    try:
        with engine.connect() as conn:
            conn.execute(text("SELECT 1"))
        return {"status": "ok", "database": "connected"}
    except Exception:
        return JSONResponse(
            status_code=status.HTTP_503_SERVICE_UNAVAILABLE,
            content={"status": "degraded", "database": "unavailable"},
        )


app.include_router(v1_router)

"""SQLAlchemy 2.x PostgreSQL database configuration with startup retry and pooling."""

from __future__ import annotations

import logging
import time
from typing import Generator

from sqlalchemy import create_engine, text
from sqlalchemy.orm import DeclarativeBase, Session, sessionmaker

from app.config import get_settings

logger = logging.getLogger(__name__)


class Base(DeclarativeBase):
    """Base declarative class for all SQLAlchemy ORM models."""


def _build_engine():
    settings = get_settings()
    url = settings.database_url
    kwargs: dict = {
        "pool_pre_ping": True,
        "future": True,
    }
    if url.startswith("sqlite"):
        kwargs["connect_args"] = {"check_same_thread": False}
    else:
        kwargs["pool_size"] = settings.db_pool_size
        kwargs["max_overflow"] = settings.db_max_overflow
        kwargs["pool_recycle"] = 1800
        kwargs["pool_timeout"] = 30
    return create_engine(url, **kwargs)


engine = _build_engine()
SessionLocal = sessionmaker(bind=engine, autoflush=False, autocommit=False, expire_on_commit=False, class_=Session)


def get_db() -> Generator[Session, None, None]:
    db = SessionLocal()
    try:
        yield db
    finally:
        db.close()


def wait_for_database(max_attempts: int = 10, base_delay_seconds: float = 1.5) -> None:
    """Retry database connectivity on container startup with exponential backoff."""
    attempt = 1
    while attempt <= max_attempts:
        try:
            with engine.connect() as conn:
                conn.execute(text("SELECT 1"))
            logger.info("Database connection verified on attempt %d.", attempt)
            return
        except Exception as exc:
            if attempt == max_attempts:
                logger.error("Database connection failed after %d attempts.", max_attempts)
                raise
            sleep_for = min(base_delay_seconds * (1.5 ** (attempt - 1)), 15.0)
            logger.warning(
                "Database not ready (attempt %d/%d): %s. Retrying in %.1fs...",
                attempt,
                max_attempts,
                type(exc).__name__,
                sleep_for,
            )
            time.sleep(sleep_for)
            attempt += 1

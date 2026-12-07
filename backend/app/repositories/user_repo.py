"""Repository helpers using parameterized SQLAlchemy 2.x queries with strict user ownership."""

from __future__ import annotations

import uuid
from typing import Optional

from sqlalchemy import func, select
from sqlalchemy.orm import Session

from app.models.entities import AuditEvent, Job, User, UserPreference, WhatsAppConnection


def record_audit_event(
    db: Session,
    event_type: str,
    user_id: Optional[uuid.UUID] = None,
    metadata: Optional[dict] = None,
) -> None:
    """Persist a non-sensitive audit log row (never include passwords, tokens, or raw phone lists)."""
    event = AuditEvent(
        user_id=user_id,
        event_type=event_type,
        event_metadata=metadata or {},
    )
    db.add(event)


def get_or_create_whatsapp_connection(db: Session, user_id: uuid.UUID, provider: str) -> WhatsAppConnection:
    conn = db.scalar(select(WhatsAppConnection).where(WhatsAppConnection.user_id == user_id))
    if conn is None:
        conn = WhatsAppConnection(
            user_id=user_id,
            provider=provider,
            connection_status="not_connected",
        )
        db.add(conn)
        db.flush()
    return conn


def get_or_create_user_preference(db: Session, user: User, timezone_name: str) -> UserPreference:
    pref = db.scalar(select(UserPreference).where(UserPreference.user_id == user.id))
    if pref is None:
        pref = UserPreference(
            user_id=user.id,
            language=user.preferred_language or "en",
            timezone=timezone_name,
            notification_preferences={"job_completed": True},
        )
        db.add(pref)
        db.flush()
    return pref


def get_owned_job(db: Session, user_id: uuid.UUID, job_id: uuid.UUID) -> Optional[Job]:
    """Fetch a job strictly scoped to its authenticated owner."""
    return db.scalar(select(Job).where(Job.id == job_id, Job.user_id == user_id))


def get_queue_position(db: Session, user_id: uuid.UUID, job: Job) -> Optional[int]:
    if job.job_status != "queued":
        return None
    count_ahead = db.scalar(
        select(func.count(Job.id)).where(
            Job.user_id == user_id,
            Job.job_status.in_(["processing", "queued"]),
            Job.created_at < job.created_at,
        )
    )
    return int(count_ahead or 0) + 1

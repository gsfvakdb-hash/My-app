"""Server-side daily limit calculation and atomic reservation in Asia/Dhaka policy."""

from __future__ import annotations

import uuid
from dataclasses import dataclass
from datetime import date, datetime, time, timedelta, timezone
from typing import Optional

from sqlalchemy import select
from sqlalchemy.dialects.postgresql import insert as pg_insert
from sqlalchemy.orm import Session

from app.config import get_settings
from app.models.entities import DailyUsage, UserEntitlement


@dataclass
class EffectiveLimitInfo:
    timezone_name: str
    usage_date: date
    daily_limit: int
    used_today: int
    remaining_today: int
    is_exhausted: bool
    plan_name: str
    is_premium: bool
    premium_expires_at: Optional[datetime]
    resets_at_dhaka: str
    resets_at_utc: datetime
    server_time_utc: datetime


def current_dhaka_date_and_reset(now_utc: Optional[datetime] = None) -> tuple[date, datetime, str, datetime]:
    """Compute today's date and next midnight (00:00) reset in Asia/Dhaka (authoritative server time)."""
    settings = get_settings()
    tz = settings.zone_info
    now = now_utc or datetime.now(timezone.utc)
    if now.tzinfo is None:
        now = now.replace(tzinfo=timezone.utc)
    now_local = now.astimezone(tz)
    today_local = now_local.date()
    next_midnight_local = datetime.combine(today_local + timedelta(days=1), time(0, 0, 0), tzinfo=tz)
    next_midnight_utc = next_midnight_local.astimezone(timezone.utc)
    return today_local, next_midnight_utc, next_midnight_local.strftime("%Y-%m-%d 00:00 (%Z)"), now


def get_active_entitlement(db: Session, user_id: uuid.UUID, now_utc: Optional[datetime] = None) -> Optional[UserEntitlement]:
    now = now_utc or datetime.now(timezone.utc)
    stmt = (
        select(UserEntitlement)
        .where(
            UserEntitlement.user_id == user_id,
            UserEntitlement.is_active.is_(True),
            UserEntitlement.starts_at <= now,
        )
        .order_by(UserEntitlement.daily_limit.desc(), UserEntitlement.created_at.desc())
    )
    rows = db.scalars(stmt).all()
    for ent in rows:
        exp = ent.expires_at
        if exp is None:
            return ent
        exp_aware = exp if exp.tzinfo is not None else exp.replace(tzinfo=timezone.utc)
        if exp_aware > now:
            return ent
    return None


def get_effective_limit(db: Session, user_id: uuid.UUID) -> EffectiveLimitInfo:
    settings = get_settings()
    usage_date, resets_at_utc, resets_at_dhaka, now_utc = current_dhaka_date_and_reset()

    ent = get_active_entitlement(db, user_id, now_utc)
    if ent and ent.plan_name.lower() == "premium":
        plan_name = "premium"
        is_premium = True
        daily_limit = max(1, int(ent.daily_limit))
        premium_expires_at = ent.expires_at
    elif ent:
        plan_name = ent.plan_name
        is_premium = False
        daily_limit = max(1, int(ent.daily_limit))
        premium_expires_at = ent.expires_at
    else:
        plan_name = "free"
        is_premium = False
        daily_limit = settings.default_daily_limit
        premium_expires_at = None

    usage_row = db.scalar(
        select(DailyUsage).where(DailyUsage.user_id == user_id, DailyUsage.usage_date == usage_date)
    )
    used_today = int(usage_row.used_count) if usage_row else 0
    remaining = max(0, daily_limit - used_today)
    return EffectiveLimitInfo(
        timezone_name=settings.app_timezone,
        usage_date=usage_date,
        daily_limit=daily_limit,
        used_today=used_today,
        remaining_today=remaining,
        is_exhausted=remaining == 0,
        plan_name=plan_name,
        is_premium=is_premium,
        premium_expires_at=premium_expires_at,
        resets_at_dhaka=resets_at_dhaka,
        resets_at_utc=resets_at_utc,
        server_time_utc=now_utc,
    )


def reserve_daily_quota(db: Session, user_id: uuid.UUID, requested_count: int) -> tuple[int, EffectiveLimitInfo]:
    """Atomically reserve up to requested_count against the user's daily quota.

    Returns (granted_count, updated_limit_info). Uses row-level locking on PostgreSQL
    so concurrent requests cannot exceed the user's daily limit.
    """
    info = get_effective_limit(db, user_id)
    if requested_count <= 0:
        return 0, info

    dialect_name = db.bind.dialect.name if db.bind is not None else ""
    if dialect_name == "postgresql":
        insert_stmt = (
            pg_insert(DailyUsage)
            .values(user_id=user_id, usage_date=info.usage_date, used_count=0)
            .on_conflict_do_nothing(constraint="uq_daily_usage_user_date")
        )
        db.execute(insert_stmt)
        usage_row = db.scalar(
            select(DailyUsage)
            .where(DailyUsage.user_id == user_id, DailyUsage.usage_date == info.usage_date)
            .with_for_update()
        )
    else:
        usage_row = db.scalar(
            select(DailyUsage).where(DailyUsage.user_id == user_id, DailyUsage.usage_date == info.usage_date)
        )
        if usage_row is None:
            usage_row = DailyUsage(user_id=user_id, usage_date=info.usage_date, used_count=0)
            db.add(usage_row)
            db.flush()

    assert usage_row is not None
    available = max(0, info.daily_limit - int(usage_row.used_count))
    if available <= 0:
        return 0, get_effective_limit(db, user_id)

    granted = min(requested_count, available)
    usage_row.used_count = int(usage_row.used_count) + granted
    db.flush()
    return granted, get_effective_limit(db, user_id)


def refund_daily_quota(db: Session, user_id: uuid.UUID, usage_date: date, refund_count: int) -> None:
    """Refund unused reserved quota when a queued/processing job is cancelled."""
    if refund_count <= 0:
        return
    usage_row = db.scalar(
        select(DailyUsage).where(DailyUsage.user_id == user_id, DailyUsage.usage_date == usage_date)
    )
    if usage_row is not None:
        usage_row.used_count = max(0, int(usage_row.used_count) - refund_count)
        db.flush()

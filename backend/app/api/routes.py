"""REST API routes strictly for WhatsApp Utility User Panel (zero admin endpoints)."""

from __future__ import annotations

import os
import tempfile
import uuid
from datetime import datetime, timedelta, timezone
from typing import Literal, Optional

from fastapi import APIRouter, Depends, File, Form, Header, HTTPException, Query, UploadFile, status
from fastapi.responses import Response
from sqlalchemy import func, select, update
from sqlalchemy.orm import Session

from app.config import get_settings
from app.database import get_db
from app.models.entities import Job, JobItem, RefreshToken, User, UserPreference, WhatsAppConnection
from app.repositories.user_repo import (
    get_or_create_user_preference,
    get_or_create_whatsapp_connection,
    get_owned_job,
    get_queue_position,
    record_audit_event,
)
from app.schemas.dto import (
    AuthTokenResponse,
    CreateJobRequest,
    DashboardResponse,
    HelpResponse,
    HelpStep,
    InvalidEntry,
    JobItemResultResponse,
    JobResultsPageResponse,
    JobSummaryResponse,
    LimitStatusResponse,
    LoginRequest,
    LogoutRequest,
    MessageResponse,
    PublicConfigResponse,
    RefreshRequest,
    RegisterRequest,
    UpdatePreferencesRequest,
    UserProfileResponse,
    WhatsAppConnectRequest,
    WhatsAppStatusResponse,
)
from app.security.auth import (
    create_access_token,
    create_refresh_token_value,
    decrypt_phone,
    encrypt_phone,
    get_current_user,
    hash_password,
    hash_token,
    verify_password,
)
from app.services.limit_service import (
    current_dhaka_date_and_reset,
    get_effective_limit,
    refund_daily_quota,
    reserve_daily_quota,
)
from app.services.phone_utils import (
    ALLOWED_EXTENSIONS,
    ALLOWED_MIME_TYPES,
    build_txt_export,
    build_xlsx_export,
    mask_phone,
    parse_phone_tokens,
    parse_raw_text,
    parse_txt_bytes,
    parse_xlsx_bytes,
)
from app.services.whatsapp_adapter import OfficialWhatsAppAdapter

router = APIRouter(prefix="/api/v1", tags=["user-panel"])


def _build_user_profile(db: Session, user: User) -> UserProfileResponse:
    settings = get_settings()
    limit_info = get_effective_limit(db, user.id)
    pref = get_or_create_user_preference(db, user, settings.app_timezone)
    lang = "bn" if pref.language == "bn" else "en"
    return UserProfileResponse(
        id=str(user.id),
        email=user.email,
        display_name=user.display_name,
        preferred_language=lang,
        timezone=pref.timezone or settings.app_timezone,
        is_active=user.is_active,
        plan_name=limit_info.plan_name,
        is_premium=limit_info.is_premium,
        premium_expires_at=limit_info.premium_expires_at,
        created_at=user.created_at,
        last_login_at=user.last_login_at,
    )


def _build_limit_response(db: Session, user_id: uuid.UUID) -> LimitStatusResponse:
    settings = get_settings()
    info = get_effective_limit(db, user_id)
    return LimitStatusResponse(
        timezone=info.timezone_name,
        usage_date=info.usage_date.isoformat(),
        daily_limit=info.daily_limit,
        used_today=info.used_today,
        remaining_today=info.remaining_today,
        is_exhausted=info.is_exhausted,
        plan_name=info.plan_name,
        is_premium=info.is_premium,
        premium_expires_at=info.premium_expires_at,
        resets_at_dhaka=info.resets_at_dhaka,
        resets_at_utc=info.resets_at_utc,
        server_time_utc=info.server_time_utc,
        support_fast_url=settings.support_fast_url,
        support_second_url=settings.support_second_url,
    )


def _build_wa_status(conn: WhatsAppConnection) -> WhatsAppStatusResponse:
    adapter = OfficialWhatsAppAdapter()
    return WhatsAppStatusResponse(
        provider=conn.provider,
        provider_configured=adapter.is_configured,
        connection_status=conn.connection_status,
        provider_reference=conn.provider_reference,
        display_phone_masked=conn.display_phone_masked,
        connected_at=conn.connected_at,
        disconnected_at=conn.disconnected_at,
        last_error_code=conn.last_error_code,
        supported_methods=adapter.supported_methods(),
        policy_notice_bn=(
            "এই অ্যাপটি শুধুমাত্র অফিসিয়াল WhatsApp Business Platform API সমর্থন করে। "
            "ব্যক্তিগত WhatsApp-এর unofficial QR pairing বা অনুমতিহীন bulk নম্বর স্ক্যান সমর্থিত নয়।"
        ),
        policy_notice_en=(
            "This app supports only the official WhatsApp Business Platform API. "
            "Unofficial personal QR pairing and unauthorized bulk number scanning are not supported."
        ),
        server_time_utc=datetime.now(timezone.utc),
    )


def _build_job_summary(
    db: Session,
    job: Job,
    invalid_samples: Optional[list[InvalidEntry]] = None,
    limit_truncated_count: int = 0,
) -> JobSummaryResponse:
    remaining = max(0, int(job.input_count) - int(job.processed_count))
    return JobSummaryResponse(
        id=str(job.id),
        job_status=job.job_status,
        source_type=job.source_type,
        source_filename=job.source_filename,
        input_count=job.input_count,
        duplicate_count=job.duplicate_count,
        invalid_count=job.invalid_count,
        processed_count=job.processed_count,
        success_count=job.success_count,
        failed_count=job.failed_count,
        error_count=job.error_count,
        remaining_count=remaining,
        queue_position=get_queue_position(db, job.user_id, job),
        created_at=job.created_at,
        started_at=job.started_at,
        completed_at=job.completed_at,
        invalid_samples=invalid_samples or [],
        limit_truncated_count=limit_truncated_count,
    )


def _issue_tokens(db: Session, user: User) -> AuthTokenResponse:
    access_token, expires_seconds = create_access_token(user.id)
    raw_refresh, refresh_hash, refresh_expires = create_refresh_token_value()
    db.add(RefreshToken(user_id=user.id, token_hash=refresh_hash, expires_at=refresh_expires))
    db.commit()
    return AuthTokenResponse(
        access_token=access_token,
        refresh_token=raw_refresh,
        expires_in_seconds=expires_seconds,
        user=_build_user_profile(db, user),
    )


def _parse_uuid_or_400(raw_id: str) -> uuid.UUID:
    try:
        return uuid.UUID(raw_id)
    except ValueError as exc:
        raise HTTPException(status_code=status.HTTP_400_BAD_REQUEST, detail="invalid_job_id") from exc


def _create_job_records(
    db: Session,
    user: User,
    valid_numbers: list[str],
    duplicate_count: int,
    invalid_entries: list[tuple[str, str]],
    source_type: str,
    source_filename: Optional[str],
    consent_confirmed: bool,
    idempotency_key: Optional[str],
) -> JobSummaryResponse:
    settings = get_settings()
    if not consent_confirmed:
        raise HTTPException(
            status_code=status.HTTP_400_BAD_REQUEST,
            detail="consent_required",
        )

    clean_idem = idempotency_key.strip()[:120] if idempotency_key and idempotency_key.strip() else None
    if clean_idem:
        existing = db.scalar(
            select(Job).where(Job.user_id == user.id, Job.idempotency_key == clean_idem)
        )
        if existing is not None:
            return _build_job_summary(db, existing)

    if not valid_numbers:
        raise HTTPException(
            status_code=status.HTTP_400_BAD_REQUEST,
            detail="no_valid_numbers",
        )

    if len(valid_numbers) > settings.max_items_per_job:
        raise HTTPException(
            status_code=status.HTTP_400_BAD_REQUEST,
            detail=f"max_items_exceeded:{settings.max_items_per_job}",
        )

    granted, _ = reserve_daily_quota(db, user.id, len(valid_numbers))
    if granted <= 0:
        raise HTTPException(
            status_code=status.HTTP_429_TOO_MANY_REQUESTS,
            detail="daily_limit_exhausted",
        )

    truncated = max(0, len(valid_numbers) - granted)
    selected_numbers = valid_numbers[:granted]
    retention_expiry = datetime.now(timezone.utc) + timedelta(days=settings.job_retention_days)

    job = Job(
        user_id=user.id,
        idempotency_key=clean_idem,
        source_type=source_type,
        source_filename=source_filename[:255] if source_filename else None,
        consent_confirmed=True,
        job_status="queued",
        input_count=len(selected_numbers),
        duplicate_count=duplicate_count,
        invalid_count=len(invalid_entries),
    )
    db.add(job)
    db.flush()

    db.add_all(
        [
            JobItem(
                job_id=job.id,
                phone_number_encrypted=encrypt_phone(phone),
                processing_status="pending",
                expires_at=retention_expiry,
            )
            for phone in selected_numbers
        ]
    )
    record_audit_event(
        db,
        event_type="job_created",
        user_id=user.id,
        metadata={
            "job_id": str(job.id),
            "source_type": source_type,
            "input_count": len(selected_numbers),
            "duplicate_count": duplicate_count,
            "invalid_count": len(invalid_entries),
            "truncated": truncated,
        },
    )
    db.commit()
    db.refresh(job)

    samples = [InvalidEntry(raw_value=val, reason=reason) for val, reason in invalid_entries[:25]]
    return _build_job_summary(db, job, invalid_samples=samples, limit_truncated_count=truncated)


# ─── Public Config & Help ───────────────────────────────────────────────────────


@router.get("/config/public", response_model=PublicConfigResponse)
def get_public_config() -> PublicConfigResponse:
    settings = get_settings()
    adapter = OfficialWhatsAppAdapter()
    return PublicConfigResponse(
        app_name=settings.app_name,
        app_version=settings.app_version,
        timezone=settings.app_timezone,
        default_daily_limit=settings.default_daily_limit,
        max_upload_size_mb=settings.max_upload_size_mb,
        max_items_per_job=settings.max_items_per_job,
        channel_url=settings.channel_url,
        support_fast_url=settings.support_fast_url,
        support_second_url=settings.support_second_url,
        whatsapp_provider=settings.whatsapp_provider,
        whatsapp_provider_configured=adapter.is_configured,
        server_time_utc=datetime.now(timezone.utc),
    )


@router.get("/help", response_model=HelpResponse)
def get_help() -> HelpResponse:
    settings = get_settings()
    return HelpResponse(
        steps=[
            HelpStep(
                step_number=1,
                title_bn="WhatsApp সংযুক্ত করুন",
                title_en="Connect WhatsApp",
                bullets_bn=[
                    "Home স্ক্রিন থেকে 'Connect WhatsApp' খুলুন।",
                    "অফিসিয়াল WhatsApp Cloud API পদ্ধতিতে আপনার অনুমোদিত Business Phone Number ID দিন।",
                    "সংযোগের অবস্থা 'Connected' হলে পরবর্তী ধাপে যান।",
                ],
                bullets_en=[
                    "Open 'Connect WhatsApp' from the Home screen.",
                    "Enter your approved Business Phone Number ID for the official WhatsApp Cloud API.",
                    "Proceed once connection status shows 'Connected'.",
                ],
            ),
            HelpStep(
                step_number=2,
                title_bn="অনুমোদিত নম্বর যোগ করুন",
                title_en="Add Permitted Numbers",
                bullets_bn=[
                    "একটি নম্বর অথবা প্রতি লাইনে একটি করে একাধিক নম্বর লিখুন।",
                    "অবশ্যই country code যুক্ত করুন (যেমন: 8801712345678, 91..., 1...)।",
                    "শুধুমাত্র নিজের বা স্পষ্ট সম্মতিপ্রাপ্ত (opt-in) contact তালিকা ব্যবহার করুন।",
                ],
                bullets_en=[
                    "Enter a single number or multiple numbers, one per line.",
                    "Always include country code (e.g., 8801712345678, 91..., 1...).",
                    "Use only your own or explicitly consented (opt-in) contacts.",
                ],
            ),
            HelpStep(
                step_number=3,
                title_bn="TXT বা XLSX ফাইল আপলোড",
                title_en="Upload TXT or XLSX File",
                bullets_bn=[
                    "Android File Picker দিয়ে .txt বা .xlsx ফাইল নির্বাচন করুন।",
                    "আপলোডের আগেই duplicate এবং invalid নম্বরের হিসাব দেখুন।",
                    f"সর্বোচ্চ ফাইল সাইজ {settings.max_upload_size_mb} MB এবং প্রতি জবে {settings.max_items_per_job}টি নম্বর।",
                ],
                bullets_en=[
                    "Select a .txt or .xlsx file using Android File Picker (no storage permission needed).",
                    "Review duplicate and invalid number reports before submission.",
                    f"Maximum file size is {settings.max_upload_size_mb} MB and {settings.max_items_per_job} items per job.",
                ],
            ),
            HelpStep(
                step_number=4,
                title_bn="ফলাফল দেখুন ও Export করুন",
                title_en="View Results & Export",
                bullets_bn=[
                    "Live progress স্ক্রিনে processed, success, failed ও remaining দেখুন।",
                    "চলমান জব থাকলে নতুন ব্যাচ স্বয়ংক্রিয়ভাবে queue-তে যুক্ত হবে।",
                    "কাজ শেষে TXT অথবা XLSX ফরম্যাটে নিজের ফোনে নিরাপদে সেভ করুন।",
                ],
                bullets_en=[
                    "Track processed, success, failed, and remaining counts on the live progress screen.",
                    "If a job is running, new batches are queued sequentially on the server.",
                    "Save your final report as timestamped TXT or XLSX via Storage Access Framework.",
                ],
            ),
            HelpStep(
                step_number=5,
                title_bn="দৈনিক সীমা (My Limit) দেখুন",
                title_en="Check Daily Limit",
                bullets_bn=[
                    "'My Limit' স্ক্রিনে আজকের limit, ব্যবহৃত ও অবশিষ্ট সংখ্যা দেখুন।",
                    "সক্রিয় Premium প্ল্যান থাকলে তার মেয়াদ শেষ হওয়ার তারিখ দেখাবে।",
                    "প্রতিদিন রাত ১২:০০টায় (Asia/Dhaka) দৈনিক সীমা স্বয়ংক্রিয়ভাবে রিসেট হয়।",
                ],
                bullets_en=[
                    "Open 'My Limit' to see today's quota, used count, and remaining count.",
                    "If you have an active Premium entitlement, its expiry date is shown automatically.",
                    "Daily limits reset every midnight (00:00 Asia/Dhaka) on the server.",
                ],
            ),
        ],
        compliance_note_bn=(
            "নীতিগত সতর্কতা: অনুমতি ছাড়া তৃতীয় পক্ষের অজানা নম্বর bulk স্ক্যান বা ব্যক্তিগত তথ্য সংগ্রহ সম্পূর্ণ নিষিদ্ধ। "
            "সকল কার্যক্রম WhatsApp Business Platform নীতিমালা অনুযায়ী পরিচালিত হয়।"
        ),
        compliance_note_en=(
            "Policy Notice: Bulk scanning or enumerating unknown third-party phone numbers without consent is prohibited. "
            "All workflows follow official WhatsApp Business Platform policies."
        ),
        reset_policy_bn="প্রতিদিন রাত ১২:০০টায় (Asia/Dhaka, UTC+6) সার্ভার সময় অনুযায়ী লিমিট রিসেট হয়।",
        reset_policy_en="Limits reset daily at 00:00 (Asia/Dhaka, UTC+6) based on authoritative server time.",
        channel_url=settings.channel_url,
    )


# ─── Authentication ─────────────────────────────────────────────────────────────


@router.post("/auth/register", response_model=AuthTokenResponse, status_code=status.HTTP_201_CREATED)
def register(payload: RegisterRequest, db: Session = Depends(get_db)) -> AuthTokenResponse:
    settings = get_settings()
    normalized_email = payload.email.strip().lower()
    existing = db.scalar(select(User).where(User.email == normalized_email))
    if existing is not None:
        raise HTTPException(status_code=status.HTTP_409_CONFLICT, detail="email_already_registered")

    now = datetime.now(timezone.utc)
    user = User(
        email=normalized_email,
        password_hash=hash_password(payload.password),
        display_name=payload.display_name,
        preferred_language=payload.preferred_language,
        is_active=True,
        last_login_at=now,
    )
    db.add(user)
    db.flush()

    db.add(
        UserPreference(
            user_id=user.id,
            language=payload.preferred_language,
            timezone=settings.app_timezone,
            notification_preferences={"job_completed": True},
        )
    )
    db.add(
        WhatsAppConnection(
            user_id=user.id,
            provider=settings.whatsapp_provider,
            connection_status="not_connected",
        )
    )
    record_audit_event(db, event_type="user_registered", user_id=user.id, metadata={"lang": payload.preferred_language})
    return _issue_tokens(db, user)


@router.post("/auth/login", response_model=AuthTokenResponse)
def login(payload: LoginRequest, db: Session = Depends(get_db)) -> AuthTokenResponse:
    normalized_email = payload.email.strip().lower()
    user = db.scalar(select(User).where(User.email == normalized_email))
    if user is None or not verify_password(payload.password, user.password_hash):
        record_audit_event(db, event_type="login_failed", user_id=user.id if user else None)
        db.commit()
        raise HTTPException(status_code=status.HTTP_401_UNAUTHORIZED, detail="invalid_credentials")
    if not user.is_active:
        raise HTTPException(status_code=status.HTTP_403_FORBIDDEN, detail="account_disabled")

    user.last_login_at = datetime.now(timezone.utc)
    record_audit_event(db, event_type="user_login", user_id=user.id)
    return _issue_tokens(db, user)


@router.post("/auth/refresh", response_model=AuthTokenResponse)
def refresh_token(payload: RefreshRequest, db: Session = Depends(get_db)) -> AuthTokenResponse:
    token_hash = hash_token(payload.refresh_token)
    now = datetime.now(timezone.utc)
    stored = db.scalar(select(RefreshToken).where(RefreshToken.token_hash == token_hash))
    if stored is None or stored.revoked_at is not None:
        raise HTTPException(status_code=status.HTTP_401_UNAUTHORIZED, detail="invalid_refresh_token")

    exp = stored.expires_at
    exp_aware = exp if exp.tzinfo is not None else exp.replace(tzinfo=timezone.utc)
    if exp_aware <= now:
        raise HTTPException(status_code=status.HTTP_401_UNAUTHORIZED, detail="refresh_token_expired")

    user = db.get(User, stored.user_id)
    if user is None or not user.is_active:
        raise HTTPException(status_code=status.HTTP_401_UNAUTHORIZED, detail="account_unavailable")

    # Rotate refresh token immediately
    stored.revoked_at = now
    record_audit_event(db, event_type="token_refreshed", user_id=user.id)
    return _issue_tokens(db, user)


@router.post("/auth/logout", response_model=MessageResponse)
def logout(
    payload: LogoutRequest,
    current_user: User = Depends(get_current_user),
    db: Session = Depends(get_db),
) -> MessageResponse:
    now = datetime.now(timezone.utc)
    if payload.refresh_token:
        token_hash = hash_token(payload.refresh_token)
        db.execute(
            update(RefreshToken)
            .where(RefreshToken.user_id == current_user.id, RefreshToken.token_hash == token_hash)
            .values(revoked_at=now)
        )
    else:
        db.execute(
            update(RefreshToken)
            .where(RefreshToken.user_id == current_user.id, RefreshToken.revoked_at.is_(None))
            .values(revoked_at=now)
        )
    record_audit_event(db, event_type="user_logout", user_id=current_user.id)
    db.commit()
    return MessageResponse(
        status="ok",
        message_bn="সফলভাবে লগআউট হয়েছে।",
        message_en="Logged out successfully.",
    )


# ─── Authenticated User Profile & Dashboard ─────────────────────────────────────


@router.get("/me", response_model=UserProfileResponse)
def get_me(current_user: User = Depends(get_current_user), db: Session = Depends(get_db)) -> UserProfileResponse:
    return _build_user_profile(db, current_user)


@router.patch("/me/preferences", response_model=UserProfileResponse)
def update_preferences(
    payload: UpdatePreferencesRequest,
    current_user: User = Depends(get_current_user),
    db: Session = Depends(get_db),
) -> UserProfileResponse:
    settings = get_settings()
    pref = get_or_create_user_preference(db, current_user, settings.app_timezone)
    pref.language = payload.language
    current_user.preferred_language = payload.language
    if payload.notification_preferences is not None:
        pref.notification_preferences = payload.notification_preferences
    record_audit_event(
        db, event_type="preferences_updated", user_id=current_user.id, metadata={"language": payload.language}
    )
    db.commit()
    db.refresh(current_user)
    return _build_user_profile(db, current_user)


@router.get("/dashboard", response_model=DashboardResponse)
def get_dashboard(
    current_user: User = Depends(get_current_user),
    db: Session = Depends(get_db),
) -> DashboardResponse:
    settings = get_settings()
    conn = get_or_create_whatsapp_connection(db, current_user.id, settings.whatsapp_provider)
    db.commit()

    active_job = db.scalars(
        select(Job)
        .where(Job.user_id == current_user.id, Job.job_status.in_(["processing", "queued"]))
        .order_by(Job.created_at.asc())
        .limit(1)
    ).first()

    latest_job = db.scalars(
        select(Job)
        .where(Job.user_id == current_user.id)
        .order_by(Job.created_at.desc())
        .limit(1)
    ).first()

    queued_count = int(
        db.scalar(
            select(func.count(Job.id)).where(Job.user_id == current_user.id, Job.job_status == "queued")
        )
        or 0
    )

    return DashboardResponse(
        user=_build_user_profile(db, current_user),
        whatsapp=_build_wa_status(conn),
        limits=_build_limit_response(db, current_user.id),
        active_job=_build_job_summary(db, active_job) if active_job else None,
        latest_job=_build_job_summary(db, latest_job) if latest_job else None,
        queued_jobs_count=queued_count,
        channel_url=settings.channel_url,
        server_time_utc=datetime.now(timezone.utc),
    )


# ─── WhatsApp Connection (Official Business API Only) ───────────────────────────


@router.get("/whatsapp/status", response_model=WhatsAppStatusResponse)
def whatsapp_status(
    current_user: User = Depends(get_current_user),
    db: Session = Depends(get_db),
) -> WhatsAppStatusResponse:
    settings = get_settings()
    conn = get_or_create_whatsapp_connection(db, current_user.id, settings.whatsapp_provider)
    db.commit()
    return _build_wa_status(conn)


@router.post("/whatsapp/connect", response_model=WhatsAppStatusResponse)
def whatsapp_connect(
    payload: WhatsAppConnectRequest,
    current_user: User = Depends(get_current_user),
    db: Session = Depends(get_db),
) -> WhatsAppStatusResponse:
    if payload.method in ("qr_code", "phone_pairing"):
        raise HTTPException(
            status_code=status.HTTP_501_NOT_IMPLEMENTED,
            detail="unsupported_connection_method_official_policy",
        )

    settings = get_settings()
    conn = get_or_create_whatsapp_connection(db, current_user.id, settings.whatsapp_provider)
    adapter = OfficialWhatsAppAdapter()
    result = adapter.verify_and_connect(payload.phone_number_id)

    now = datetime.now(timezone.utc)
    if result.ok:
        conn.connection_status = "connected"
        conn.provider_reference = result.provider_reference
        conn.display_phone_masked = mask_phone(result.display_phone) if result.display_phone else None
        conn.connected_at = now
        conn.disconnected_at = None
        conn.last_error_code = None
        record_audit_event(
            db,
            event_type="whatsapp_connected",
            user_id=current_user.id,
            metadata={"provider": conn.provider},
        )
        db.commit()
        return _build_wa_status(conn)

    conn.connection_status = result.status
    conn.last_error_code = result.error_code
    record_audit_event(
        db,
        event_type="whatsapp_connect_failed",
        user_id=current_user.id,
        metadata={"error_code": result.error_code},
    )
    db.commit()
    if result.error_code == "provider_not_configured":
        raise HTTPException(status_code=status.HTTP_503_SERVICE_UNAVAILABLE, detail=result.error_code)
    raise HTTPException(status_code=status.HTTP_400_BAD_REQUEST, detail=result.error_code or "connect_failed")


@router.post("/whatsapp/disconnect", response_model=WhatsAppStatusResponse)
def whatsapp_disconnect(
    current_user: User = Depends(get_current_user),
    db: Session = Depends(get_db),
) -> WhatsAppStatusResponse:
    settings = get_settings()
    conn = get_or_create_whatsapp_connection(db, current_user.id, settings.whatsapp_provider)
    conn.connection_status = "disconnected"
    conn.provider_reference = None
    conn.display_phone_masked = None
    conn.disconnected_at = datetime.now(timezone.utc)
    conn.last_error_code = None
    record_audit_event(db, event_type="whatsapp_disconnected", user_id=current_user.id)
    db.commit()
    return _build_wa_status(conn)


# ─── Limits ─────────────────────────────────────────────────────────────────────


@router.get("/limits/me", response_model=LimitStatusResponse)
def get_my_limits(
    current_user: User = Depends(get_current_user),
    db: Session = Depends(get_db),
) -> LimitStatusResponse:
    return _build_limit_response(db, current_user.id)


# ─── Permitted Contact Jobs & Exports ───────────────────────────────────────────


@router.get("/jobs", response_model=list[JobSummaryResponse])
def list_my_jobs(
    limit: int = Query(default=20, ge=1, le=50),
    current_user: User = Depends(get_current_user),
    db: Session = Depends(get_db),
) -> list[JobSummaryResponse]:
    jobs = db.scalars(
        select(Job)
        .where(Job.user_id == current_user.id)
        .order_by(Job.created_at.desc())
        .limit(limit)
    ).all()
    return [_build_job_summary(db, j) for j in jobs]


@router.post("/jobs", response_model=JobSummaryResponse, status_code=status.HTTP_201_CREATED)
def create_job_json(
    payload: CreateJobRequest,
    idempotency_key_header: Optional[str] = Header(default=None, alias="Idempotency-Key"),
    current_user: User = Depends(get_current_user),
    db: Session = Depends(get_db),
) -> JobSummaryResponse:
    if payload.numbers:
        report = parse_phone_tokens(payload.numbers)
    elif payload.raw_text:
        report = parse_raw_text(payload.raw_text)
    else:
        raise HTTPException(status_code=status.HTTP_400_BAD_REQUEST, detail="empty_input")

    return _create_job_records(
        db=db,
        user=current_user,
        valid_numbers=report.valid_numbers,
        duplicate_count=report.duplicate_count,
        invalid_entries=report.invalid_entries,
        source_type="manual",
        source_filename=None,
        consent_confirmed=payload.consent_confirmed,
        idempotency_key=payload.idempotency_key or idempotency_key_header,
    )


@router.post("/jobs/upload", response_model=JobSummaryResponse, status_code=status.HTTP_201_CREATED)
async def create_job_upload(
    file: UploadFile = File(...),
    consent_confirmed: bool = Form(default=False),
    idempotency_key: Optional[str] = Form(default=None),
    idempotency_key_header: Optional[str] = Header(default=None, alias="Idempotency-Key"),
    current_user: User = Depends(get_current_user),
    db: Session = Depends(get_db),
) -> JobSummaryResponse:
    settings = get_settings()
    raw_filename = os.path.basename(file.filename or "upload.txt")
    _, ext = os.path.splitext(raw_filename.lower())
    if ext not in ALLOWED_EXTENSIONS:
        raise HTTPException(status_code=status.HTTP_400_BAD_REQUEST, detail="unsupported_file_extension")

    content_type = (file.content_type or "").split(";")[0].strip().lower()
    if content_type not in ALLOWED_MIME_TYPES:
        raise HTTPException(status_code=status.HTTP_400_BAD_REQUEST, detail="unsupported_mime_type")

    tmp_path: Optional[str] = None
    try:
        total_read = 0
        chunks: list[bytes] = []
        while True:
            chunk = await file.read(64 * 1024)
            if not chunk:
                break
            total_read += len(chunk)
            if total_read > settings.max_upload_bytes:
                raise HTTPException(
                    status_code=status.HTTP_413_REQUEST_ENTITY_TOO_LARGE,
                    detail=f"file_too_large_max_{settings.max_upload_size_mb}mb",
                )
            chunks.append(chunk)

        data = b"".join(chunks)
        if not data.strip():
            raise HTTPException(status_code=status.HTTP_400_BAD_REQUEST, detail="empty_file")

        # Validate XLSX ZIP magic signature before opening
        if ext == ".xlsx" and not data.startswith(b"PK\x03\x04"):
            raise HTTPException(status_code=status.HTTP_400_BAD_REQUEST, detail="invalid_xlsx_signature")

        with tempfile.NamedTemporaryFile(delete=False, suffix=ext) as tmp:
            tmp.write(data)
            tmp_path = tmp.name

        if ext == ".xlsx":
            try:
                report = parse_xlsx_bytes(data)
            except Exception as exc:
                raise HTTPException(status_code=status.HTTP_400_BAD_REQUEST, detail="corrupt_xlsx_file") from exc
            source_type = "xlsx"
        else:
            report = parse_txt_bytes(data)
            source_type = "txt"
    finally:
        await file.close()
        if tmp_path and os.path.exists(tmp_path):
            try:
                os.remove(tmp_path)
            except OSError:
                pass

    return _create_job_records(
        db=db,
        user=current_user,
        valid_numbers=report.valid_numbers,
        duplicate_count=report.duplicate_count,
        invalid_entries=report.invalid_entries,
        source_type=source_type,
        source_filename=raw_filename,
        consent_confirmed=consent_confirmed,
        idempotency_key=idempotency_key or idempotency_key_header,
    )


@router.get("/jobs/{job_id}", response_model=JobSummaryResponse)
def get_job(
    job_id: str,
    current_user: User = Depends(get_current_user),
    db: Session = Depends(get_db),
) -> JobSummaryResponse:
    uid = _parse_uuid_or_400(job_id)
    job = get_owned_job(db, current_user.id, uid)
    if job is None:
        raise HTTPException(status_code=status.HTTP_404_NOT_FOUND, detail="job_not_found")
    return _build_job_summary(db, job)


@router.post("/jobs/{job_id}/cancel", response_model=JobSummaryResponse)
def cancel_job(
    job_id: str,
    current_user: User = Depends(get_current_user),
    db: Session = Depends(get_db),
) -> JobSummaryResponse:
    uid = _parse_uuid_or_400(job_id)
    job = get_owned_job(db, current_user.id, uid)
    if job is None:
        raise HTTPException(status_code=status.HTTP_404_NOT_FOUND, detail="job_not_found")

    if job.job_status in ("completed", "failed", "cancelled"):
        return _build_job_summary(db, job)

    now = datetime.now(timezone.utc)
    job.job_status = "cancelled"
    job.completed_at = now

    pending_update = db.execute(
        update(JobItem)
        .where(JobItem.job_id == job.id, JobItem.processing_status == "pending")
        .values(processing_status="cancelled", result_code="cancelled_by_user", processed_at=now)
    )
    cancelled_items = int(pending_update.rowcount or 0)

    # Refund unused daily quota only if job was created on today's Asia/Dhaka date
    today_dhaka, _, _, _ = current_dhaka_date_and_reset()
    job_created_aware = (
        job.created_at if job.created_at.tzinfo is not None else job.created_at.replace(tzinfo=timezone.utc)
    )
    job_date_dhaka = job_created_aware.astimezone(get_settings().zone_info).date()
    if job_date_dhaka == today_dhaka and cancelled_items > 0:
        refund_daily_quota(db, current_user.id, today_dhaka, cancelled_items)

    record_audit_event(
        db,
        event_type="job_cancelled",
        user_id=current_user.id,
        metadata={"job_id": str(job.id), "refunded_items": cancelled_items},
    )
    db.commit()
    db.refresh(job)
    return _build_job_summary(db, job)


@router.get("/jobs/{job_id}/results", response_model=JobResultsPageResponse)
def get_job_results(
    job_id: str,
    page: int = Query(default=1, ge=1),
    page_size: int = Query(default=50, ge=1, le=200),
    status_filter: Optional[Literal["pending", "success", "failed", "error", "cancelled"]] = None,
    current_user: User = Depends(get_current_user),
    db: Session = Depends(get_db),
) -> JobResultsPageResponse:
    uid = _parse_uuid_or_400(job_id)
    job = get_owned_job(db, current_user.id, uid)
    if job is None:
        raise HTTPException(status_code=status.HTTP_404_NOT_FOUND, detail="job_not_found")

    base_stmt = select(JobItem).where(JobItem.job_id == job.id)
    count_stmt = select(func.count(JobItem.id)).where(JobItem.job_id == job.id)
    if status_filter:
        base_stmt = base_stmt.where(JobItem.processing_status == status_filter)
        count_stmt = count_stmt.where(JobItem.processing_status == status_filter)

    total_items = int(db.scalar(count_stmt) or 0)
    rows = db.scalars(
        base_stmt.order_by(JobItem.created_at.asc())
        .offset((page - 1) * page_size)
        .limit(page_size)
    ).all()

    items = [
        JobItemResultResponse(
            id=str(item.id),
            phone_number=decrypt_phone(item.phone_number_encrypted),
            processing_status=item.processing_status,
            result_code=item.result_code,
            result_detail=item.result_detail,
            processed_at=item.processed_at,
        )
        for item in rows
    ]
    return JobResultsPageResponse(
        job=_build_job_summary(db, job),
        items=items,
        total_items=total_items,
        page=page,
        page_size=page_size,
    )


@router.get("/jobs/{job_id}/export")
def export_job_results(
    job_id: str,
    format: Literal["txt", "xlsx"] = Query(default="txt"),
    current_user: User = Depends(get_current_user),
    db: Session = Depends(get_db),
) -> Response:
    uid = _parse_uuid_or_400(job_id)
    job = get_owned_job(db, current_user.id, uid)
    if job is None:
        raise HTTPException(status_code=status.HTTP_404_NOT_FOUND, detail="job_not_found")

    rows = db.scalars(
        select(JobItem).where(JobItem.job_id == job.id).order_by(JobItem.created_at.asc())
    ).all()
    if not rows:
        raise HTTPException(status_code=status.HTTP_404_NOT_FOUND, detail="no_results_to_export")

    export_tuples = [
        (
            decrypt_phone(item.phone_number_encrypted),
            item.processing_status,
            item.result_code or "",
            item.processed_at.isoformat() if item.processed_at else "",
        )
        for item in rows
    ]
    ts = datetime.now(timezone.utc).strftime("%Y%m%d_%H%M%S")
    record_audit_event(
        db,
        event_type="job_exported",
        user_id=current_user.id,
        metadata={"job_id": str(job.id), "format": format, "row_count": len(export_tuples)},
    )
    db.commit()

    if format == "xlsx":
        payload = build_xlsx_export(export_tuples)
        filename = f"whatsapp_utility_results_{ts}.xlsx"
        media_type = "application/vnd.openxmlformats-officedocument.spreadsheetml.sheet"
    else:
        payload = build_txt_export(export_tuples)
        filename = f"whatsapp_utility_results_{ts}.txt"
        media_type = "text/plain; charset=utf-8"

    return Response(
        content=payload,
        media_type=media_type,
        headers={
            "Content-Disposition": f'attachment; filename="{filename}"',
            "X-Content-Type-Options": "nosniff",
        },
    )

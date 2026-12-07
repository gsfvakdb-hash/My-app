"""Pydantic v2 request and response schemas for WhatsApp Utility User Panel API."""

from __future__ import annotations

from datetime import datetime
from typing import Literal, Optional

from pydantic import BaseModel, EmailStr, Field, field_validator


LanguageCode = Literal["bn", "en"]
ConnectionMethod = Literal["official_cloud_api", "qr_code", "phone_pairing"]


class RegisterRequest(BaseModel):
    email: EmailStr
    password: str = Field(min_length=8, max_length=128)
    display_name: str = Field(min_length=2, max_length=100)
    preferred_language: LanguageCode = "en"

    @field_validator("display_name")
    @classmethod
    def clean_name(cls, v: str) -> str:
        cleaned = v.strip()
        if len(cleaned) < 2:
            raise ValueError("Display name must be at least 2 characters.")
        return cleaned


class LoginRequest(BaseModel):
    email: EmailStr
    password: str = Field(min_length=1, max_length=128)


class RefreshRequest(BaseModel):
    refresh_token: str = Field(min_length=16, max_length=512)


class LogoutRequest(BaseModel):
    refresh_token: Optional[str] = Field(default=None, max_length=512)


class UserProfileResponse(BaseModel):
    id: str
    email: Optional[str]
    display_name: str
    preferred_language: LanguageCode
    timezone: str
    is_active: bool
    plan_name: str
    is_premium: bool
    premium_expires_at: Optional[datetime]
    created_at: datetime
    last_login_at: Optional[datetime]


class AuthTokenResponse(BaseModel):
    access_token: str
    refresh_token: str
    token_type: str = "bearer"
    expires_in_seconds: int
    user: UserProfileResponse


class UpdatePreferencesRequest(BaseModel):
    language: LanguageCode
    notification_preferences: Optional[dict] = None


class ConnectionMethodCapability(BaseModel):
    method: str
    supported: bool
    title_bn: str
    title_en: str
    description_bn: str
    description_en: str
    reason_code: Optional[str] = None


class WhatsAppStatusResponse(BaseModel):
    provider: str
    provider_configured: bool
    connection_status: str  # not_connected / connecting / connected / disconnected / error
    provider_reference: Optional[str]
    display_phone_masked: Optional[str]
    connected_at: Optional[datetime]
    disconnected_at: Optional[datetime]
    last_error_code: Optional[str]
    supported_methods: list[ConnectionMethodCapability]
    policy_notice_bn: str
    policy_notice_en: str
    server_time_utc: datetime


class WhatsAppConnectRequest(BaseModel):
    method: ConnectionMethod = "official_cloud_api"
    phone_number_id: Optional[str] = Field(default=None, max_length=64)
    business_account_id: Optional[str] = Field(default=None, max_length=64)
    phone_number: Optional[str] = Field(default=None, max_length=32)


class LimitStatusResponse(BaseModel):
    timezone: str
    usage_date: str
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
    support_fast_url: str
    support_second_url: str


class CreateJobRequest(BaseModel):
    raw_text: Optional[str] = Field(default=None, max_length=250_000)
    numbers: Optional[list[str]] = None
    consent_confirmed: bool = Field(
        default=False,
        description="User explicitly confirms numbers are own or opt-in permitted contacts.",
    )
    idempotency_key: Optional[str] = Field(default=None, max_length=120)


class InvalidEntry(BaseModel):
    raw_value: str
    reason: str


class JobSummaryResponse(BaseModel):
    id: str
    job_status: str  # queued / processing / completed / failed / cancelled
    source_type: str
    source_filename: Optional[str]
    input_count: int
    duplicate_count: int
    invalid_count: int
    processed_count: int
    success_count: int
    failed_count: int
    error_count: int
    remaining_count: int
    queue_position: Optional[int] = None
    created_at: datetime
    started_at: Optional[datetime]
    completed_at: Optional[datetime]
    invalid_samples: list[InvalidEntry] = Field(default_factory=list)
    limit_truncated_count: int = 0


class JobItemResultResponse(BaseModel):
    id: str
    phone_number: str
    processing_status: str
    result_code: Optional[str]
    result_detail: Optional[str]
    processed_at: Optional[datetime]


class JobResultsPageResponse(BaseModel):
    job: JobSummaryResponse
    items: list[JobItemResultResponse]
    total_items: int
    page: int
    page_size: int


class DashboardResponse(BaseModel):
    user: UserProfileResponse
    whatsapp: WhatsAppStatusResponse
    limits: LimitStatusResponse
    active_job: Optional[JobSummaryResponse]
    latest_job: Optional[JobSummaryResponse]
    queued_jobs_count: int
    channel_url: str
    server_time_utc: datetime


class HelpStep(BaseModel):
    step_number: int
    title_bn: str
    title_en: str
    bullets_bn: list[str]
    bullets_en: list[str]


class HelpResponse(BaseModel):
    steps: list[HelpStep]
    compliance_note_bn: str
    compliance_note_en: str
    reset_policy_bn: str
    reset_policy_en: str
    channel_url: str


class PublicConfigResponse(BaseModel):
    app_name: str
    app_version: str
    default_language: LanguageCode = "en"
    supported_languages: list[LanguageCode] = ["en", "bn"]
    timezone: str
    default_daily_limit: int
    max_upload_size_mb: int
    max_items_per_job: int
    channel_url: str
    support_fast_url: str
    support_second_url: str
    whatsapp_provider: str
    whatsapp_provider_configured: bool
    server_time_utc: datetime


class MessageResponse(BaseModel):
    status: str
    message_bn: str
    message_en: str

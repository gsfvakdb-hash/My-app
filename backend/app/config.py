"""Application configuration loaded exclusively from environment variables."""

from __future__ import annotations

import secrets
from functools import lru_cache
from typing import List
from zoneinfo import ZoneInfo

from pydantic import Field, field_validator
from pydantic_settings import BaseSettings, SettingsConfigDict


class Settings(BaseSettings):
    model_config = SettingsConfigDict(
        env_file=".env",
        env_file_encoding="utf-8",
        extra="ignore",
    )

    app_env: str = Field(default="development", alias="APP_ENV")
    app_name: str = Field(default="WhatsApp Utility", alias="APP_NAME")
    app_version: str = "1.0.0"

    database_url: str = Field(
        default="postgresql+psycopg://postgres:postgres@localhost:5432/whatsapp_utility",
        alias="DATABASE_URL",
    )

    jwt_secret_key: str = Field(default="", alias="JWT_SECRET_KEY")
    jwt_algorithm: str = "HS256"
    access_token_expire_minutes: int = Field(default=15, ge=1, le=120, alias="ACCESS_TOKEN_EXPIRE_MINUTES")
    refresh_token_expire_days: int = Field(default=30, ge=1, le=90, alias="REFRESH_TOKEN_EXPIRE_DAYS")

    data_encryption_key: str = Field(default="", alias="DATA_ENCRYPTION_KEY")

    default_daily_limit: int = Field(default=100, ge=1, le=100000, alias="DEFAULT_DAILY_LIMIT")
    app_timezone: str = Field(default="Asia/Dhaka", alias="APP_TIMEZONE")
    max_upload_size_mb: int = Field(default=10, ge=1, le=50, alias="MAX_UPLOAD_SIZE_MB")
    max_items_per_job: int = Field(default=1000, ge=1, le=50000, alias="MAX_ITEMS_PER_JOB")
    job_item_delay_seconds: float = Field(default=0.5, ge=0.0, le=30.0, alias="JOB_ITEM_DELAY_SECONDS")
    job_retention_days: int = Field(default=30, ge=1, le=365, alias="JOB_RETENTION_DAYS")
    max_concurrent_users: int = Field(default=4, ge=1, le=64, alias="MAX_CONCURRENT_USERS")
    stuck_job_timeout_minutes: int = Field(default=15, ge=1, le=180, alias="STUCK_JOB_TIMEOUT_MINUTES")
    rate_limit_requests_per_minute: int = Field(default=120, ge=10, le=5000, alias="RATE_LIMIT_REQUESTS_PER_MINUTE")

    cors_allowed_origins: str = Field(default="", alias="CORS_ALLOWED_ORIGINS")
    log_level: str = Field(default="INFO", alias="LOG_LEVEL")
    run_embedded_worker: bool = Field(default=True, alias="RUN_EMBEDDED_WORKER")

    # Official WhatsApp Business Platform (Cloud API) config — strictly server-side
    whatsapp_provider: str = Field(default="meta_cloud_api", alias="WHATSAPP_PROVIDER")
    whatsapp_graph_api_version: str = Field(default="v21.0", alias="WHATSAPP_GRAPH_API_VERSION")
    whatsapp_cloud_api_token: str = Field(default="", alias="WHATSAPP_CLOUD_API_TOKEN")
    whatsapp_default_waba_id: str = Field(default="", alias="WHATSAPP_DEFAULT_WABA_ID")

    channel_url: str = Field(default="https://t.me/SXNumberhub", alias="CHANNEL_URL")
    support_fast_url: str = Field(default="https://t.me/Limonff143", alias="SUPPORT_FAST_URL")
    support_second_url: str = Field(default="https://t.me/saikatff143", alias="SUPPORT_SECOND_URL")

    db_pool_size: int = Field(default=10, ge=1, le=50, alias="DB_POOL_SIZE")
    db_max_overflow: int = Field(default=20, ge=0, le=100, alias="DB_MAX_OVERFLOW")

    @field_validator("database_url")
    @classmethod
    def normalize_database_url(cls, value: str) -> str:
        """Convert Railway's postgres:// or postgresql:// URI to SQLAlchemy psycopg v3 driver URI."""
        if value.startswith("postgres://"):
            return "postgresql+psycopg://" + value[len("postgres://"):]
        if value.startswith("postgresql://") and "+psycopg" not in value:
            return "postgresql+psycopg://" + value[len("postgresql://"):]
        return value

    @field_validator("app_timezone")
    @classmethod
    def validate_timezone(cls, value: str) -> str:
        ZoneInfo(value)  # Raises ZoneInfoNotFoundError if invalid
        return value

    @property
    def zone_info(self) -> ZoneInfo:
        return ZoneInfo(self.app_timezone)

    @property
    def max_upload_bytes(self) -> int:
        return self.max_upload_size_mb * 1024 * 1024

    @property
    def cors_origin_list(self) -> List[str]:
        origins = [o.strip() for o in self.cors_allowed_origins.split(",") if o.strip()]
        # Never allow wildcard CORS on authenticated API endpoints
        return [o for o in origins if o != "*"]

    @property
    def is_production(self) -> bool:
        return self.app_env.lower() == "production"

    def resolve_jwt_secret(self) -> str:
        if self.jwt_secret_key and "REPLACE_WITH" not in self.jwt_secret_key and len(self.jwt_secret_key) >= 32:
            return self.jwt_secret_key
        if self.is_production:
            raise RuntimeError(
                "JWT_SECRET_KEY must be set to a random secret (>= 32 chars) in production Railway variables."
            )
        if not hasattr(self, "_ephemeral_jwt_secret"):
            object.__setattr__(self, "_ephemeral_jwt_secret", secrets.token_urlsafe(48))
        return getattr(self, "_ephemeral_jwt_secret")


@lru_cache
def get_settings() -> Settings:
    return Settings()

-- ============================================================================
-- WhatsApp Utility & Checker - Complete Railway PostgreSQL Schema
-- Total Tables: 10 (7 Core Requested Tables + 3 Operational Support Tables)
-- Safe to run directly in Railway Postgres -> Query tab (idempotent).
-- ============================================================================

-- 1. users: User & admin profiles, role, ban status, language, and check counters
CREATE TABLE IF NOT EXISTS users (
    id                  BIGSERIAL PRIMARY KEY,
    full_name           VARCHAR(120) NOT NULL,
    username            VARCHAR(64) NOT NULL UNIQUE,
    email               VARCHAR(255),
    password_hash       TEXT NOT NULL,
    role                VARCHAR(20) NOT NULL DEFAULT 'user'
                        CHECK (role IN ('user', 'admin', 'super_admin')),
    is_banned           BOOLEAN NOT NULL DEFAULT FALSE,
    ban_reason          TEXT,
    banned_at           TIMESTAMPTZ,
    language            VARCHAR(8) NOT NULL DEFAULT 'en'
                        CHECK (language IN ('en', 'bn')),
    daily_check_count   INTEGER NOT NULL DEFAULT 0 CHECK (daily_check_count >= 0),
    daily_check_date    DATE NOT NULL DEFAULT (CURRENT_TIMESTAMP AT TIME ZONE 'Asia/Dhaka')::DATE,
    total_check_count   BIGINT NOT NULL DEFAULT 0 CHECK (total_check_count >= 0),
    wa_connected        BOOLEAN NOT NULL DEFAULT FALSE,
    wa_phone            VARCHAR(32),
    last_login_at       TIMESTAMPTZ,
    created_at          TIMESTAMPTZ NOT NULL DEFAULT NOW(),
    updated_at          TIMESTAMPTZ NOT NULL DEFAULT NOW()
);

-- Idempotent upgrade for existing databases created prior to adding email
ALTER TABLE users ADD COLUMN IF NOT EXISTS email VARCHAR(255);
CREATE UNIQUE INDEX IF NOT EXISTS idx_users_email_lower ON users (LOWER(email)) WHERE email IS NOT NULL;

CREATE INDEX IF NOT EXISTS idx_users_role ON users (role);
CREATE INDEX IF NOT EXISTS idx_users_is_banned ON users (is_banned);
CREATE INDEX IF NOT EXISTS idx_users_total_check ON users (total_check_count DESC);
CREATE INDEX IF NOT EXISTS idx_users_created_at ON users (created_at DESC);

-- 2. premium_users: Premium subscription expiry, custom daily limit, and notification flags
CREATE TABLE IF NOT EXISTS premium_users (
    id                  BIGSERIAL PRIMARY KEY,
    user_id             BIGINT NOT NULL UNIQUE REFERENCES users(id) ON DELETE CASCADE,
    expires_at          TIMESTAMPTZ NOT NULL,
    daily_limit         INTEGER NOT NULL DEFAULT 0 CHECK (daily_limit >= 0), -- 0 = unlimited
    duration_label      VARCHAR(64),
    is_active           BOOLEAN NOT NULL DEFAULT TRUE,
    notified_expiring   BOOLEAN NOT NULL DEFAULT FALSE,
    notified_expired    BOOLEAN NOT NULL DEFAULT FALSE,
    granted_by          BIGINT REFERENCES users(id) ON DELETE SET NULL,
    created_at          TIMESTAMPTZ NOT NULL DEFAULT NOW(),
    updated_at          TIMESTAMPTZ NOT NULL DEFAULT NOW()
);

CREATE INDEX IF NOT EXISTS idx_premium_active_expiry ON premium_users (is_active, expires_at);

-- 3. check_history: Daily and total number check batch history
CREATE TABLE IF NOT EXISTS check_history (
    id                  BIGSERIAL PRIMARY KEY,
    user_id             BIGINT NOT NULL REFERENCES users(id) ON DELETE CASCADE,
    source_type         VARCHAR(16) NOT NULL DEFAULT 'manual'
                        CHECK (source_type IN ('manual', 'txt', 'xlsx', 'csv')),
    file_name           VARCHAR(255),
    total_count         INTEGER NOT NULL DEFAULT 0 CHECK (total_count >= 0),
    found_count         INTEGER NOT NULL DEFAULT 0 CHECK (found_count >= 0),
    not_found_count     INTEGER NOT NULL DEFAULT 0 CHECK (not_found_count >= 0),
    error_count         INTEGER NOT NULL DEFAULT 0 CHECK (error_count >= 0),
    status              VARCHAR(20) NOT NULL DEFAULT 'queued'
                        CHECK (status IN ('queued', 'running', 'completed', 'cancelled', 'failed')),
    check_date          DATE NOT NULL DEFAULT (CURRENT_TIMESTAMP AT TIME ZONE 'Asia/Dhaka')::DATE,
    started_at          TIMESTAMPTZ,
    finished_at         TIMESTAMPTZ,
    created_at          TIMESTAMPTZ NOT NULL DEFAULT NOW()
);

CREATE INDEX IF NOT EXISTS idx_check_history_user_created ON check_history (user_id, created_at DESC);
CREATE INDEX IF NOT EXISTS idx_check_history_date ON check_history (check_date DESC);

-- 4. last_results: Latest Has WhatsApp & No WhatsApp number lists per user
CREATE TABLE IF NOT EXISTS last_results (
    id                  BIGSERIAL PRIMARY KEY,
    user_id             BIGINT NOT NULL UNIQUE REFERENCES users(id) ON DELETE CASCADE,
    history_id          BIGINT REFERENCES check_history(id) ON DELETE SET NULL,
    has_whatsapp        JSONB NOT NULL DEFAULT '[]'::JSONB,
    no_whatsapp         JSONB NOT NULL DEFAULT '[]'::JSONB,
    error_numbers       JSONB NOT NULL DEFAULT '[]'::JSONB,
    invalid_numbers     JSONB NOT NULL DEFAULT '[]'::JSONB,
    duplicate_count     INTEGER NOT NULL DEFAULT 0,
    summary             JSONB NOT NULL DEFAULT '{}'::JSONB,
    updated_at          TIMESTAMPTZ NOT NULL DEFAULT NOW()
);

-- 5. app_settings: Delay, Daily Check Limit, Welcome Message, Pin Message,
--    User WA Mode, Maintenance Mode, Daily Report Hour
CREATE TABLE IF NOT EXISTS app_settings (
    key                 VARCHAR(64) PRIMARY KEY,
    value               TEXT NOT NULL DEFAULT '',
    updated_by          BIGINT REFERENCES users(id) ON DELETE SET NULL,
    updated_at          TIMESTAMPTZ NOT NULL DEFAULT NOW()
);

INSERT INTO app_settings (key, value) VALUES
    ('delay_seconds', '1.5'),
    ('daily_check_limit', '100'),
    ('welcome_message', 'Welcome to WhatsApp Utility! Check and export your contact lists seamlessly.'),
    ('pin_message', ''),
    ('user_wa_mode', 'true'),
    ('maintenance_mode', 'false'),
    ('daily_report_hour', '23'),
    ('last_daily_report_date', '')
ON CONFLICT (key) DO NOTHING;

-- 6. scheduled_broadcasts: Timed automatic broadcast messages (YYYY-MM-DD HH:MM)
CREATE TABLE IF NOT EXISTS scheduled_broadcasts (
    id                  BIGSERIAL PRIMARY KEY,
    created_by          BIGINT REFERENCES users(id) ON DELETE SET NULL,
    title               VARCHAR(160) NOT NULL DEFAULT 'Announcement',
    message             TEXT NOT NULL,
    media_url           TEXT,
    scheduled_for       TIMESTAMPTZ NOT NULL,
    status              VARCHAR(20) NOT NULL DEFAULT 'pending'
                        CHECK (status IN ('pending', 'sent', 'cancelled', 'failed')),
    recipient_count     INTEGER NOT NULL DEFAULT 0,
    error_message       TEXT,
    sent_at             TIMESTAMPTZ,
    created_at          TIMESTAMPTZ NOT NULL DEFAULT NOW()
);

CREATE INDEX IF NOT EXISTS idx_sched_broadcast_pending ON scheduled_broadcasts (status, scheduled_for);

-- 7. activity_logs: Admin activity audit history
CREATE TABLE IF NOT EXISTS activity_logs (
    id                  BIGSERIAL PRIMARY KEY,
    actor_id            BIGINT REFERENCES users(id) ON DELETE SET NULL,
    action              VARCHAR(64) NOT NULL,
    target_user_id      BIGINT REFERENCES users(id) ON DELETE SET NULL,
    details             JSONB NOT NULL DEFAULT '{}'::JSONB,
    created_at          TIMESTAMPTZ NOT NULL DEFAULT NOW()
);

CREATE INDEX IF NOT EXISTS idx_activity_logs_created ON activity_logs (created_at DESC);

-- 8. check_jobs (Operational): Persistent queued/running job progress for live polling
CREATE TABLE IF NOT EXISTS check_jobs (
    id                  BIGSERIAL PRIMARY KEY,
    history_id          BIGINT NOT NULL REFERENCES check_history(id) ON DELETE CASCADE,
    user_id             BIGINT NOT NULL REFERENCES users(id) ON DELETE CASCADE,
    source_type         VARCHAR(16) NOT NULL DEFAULT 'manual',
    file_name           VARCHAR(255),
    numbers             JSONB NOT NULL DEFAULT '[]'::JSONB,
    invalid_numbers     JSONB NOT NULL DEFAULT '[]'::JSONB,
    duplicate_count     INTEGER NOT NULL DEFAULT 0,
    total_count         INTEGER NOT NULL DEFAULT 0,
    done_count          INTEGER NOT NULL DEFAULT 0,
    found_count         INTEGER NOT NULL DEFAULT 0,
    not_found_count     INTEGER NOT NULL DEFAULT 0,
    error_count         INTEGER NOT NULL DEFAULT 0,
    has_whatsapp        JSONB NOT NULL DEFAULT '[]'::JSONB,
    no_whatsapp         JSONB NOT NULL DEFAULT '[]'::JSONB,
    error_numbers       JSONB NOT NULL DEFAULT '[]'::JSONB,
    status              VARCHAR(20) NOT NULL DEFAULT 'queued'
                        CHECK (status IN ('queued', 'running', 'completed', 'cancelled', 'failed')),
    error_message       TEXT,
    created_at          TIMESTAMPTZ NOT NULL DEFAULT NOW(),
    updated_at          TIMESTAMPTZ NOT NULL DEFAULT NOW()
);

CREATE INDEX IF NOT EXISTS idx_check_jobs_user_status ON check_jobs (user_id, status, created_at ASC);

-- 9. user_notifications (Operational): In-app inbox for broadcasts, direct admin messages & expiry alerts
CREATE TABLE IF NOT EXISTS user_notifications (
    id                  BIGSERIAL PRIMARY KEY,
    user_id             BIGINT NOT NULL REFERENCES users(id) ON DELETE CASCADE,
    sender_id           BIGINT REFERENCES users(id) ON DELETE SET NULL,
    category            VARCHAR(32) NOT NULL DEFAULT 'broadcast'
                        CHECK (category IN ('broadcast', 'scheduled_broadcast', 'direct', 'premium_expired', 'daily_report', 'system')),
    title               VARCHAR(160) NOT NULL,
    message             TEXT NOT NULL,
    media_url           TEXT,
    is_read             BOOLEAN NOT NULL DEFAULT FALSE,
    created_at          TIMESTAMPTZ NOT NULL DEFAULT NOW()
);

CREATE INDEX IF NOT EXISTS idx_notifications_user_read ON user_notifications (user_id, is_read, created_at DESC);

-- 10. refresh_tokens (Operational): Hashed JWT refresh tokens for secure session rotation & logout
CREATE TABLE IF NOT EXISTS refresh_tokens (
    id                  BIGSERIAL PRIMARY KEY,
    user_id             BIGINT NOT NULL REFERENCES users(id) ON DELETE CASCADE,
    token_hash          VARCHAR(128) NOT NULL UNIQUE,
    expires_at          TIMESTAMPTZ NOT NULL,
    revoked_at          TIMESTAMPTZ,
    created_at          TIMESTAMPTZ NOT NULL DEFAULT NOW()
);

CREATE INDEX IF NOT EXISTS idx_refresh_tokens_user ON refresh_tokens (user_id);

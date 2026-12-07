'use strict';

const { Pool } = require('pg');
const config = require('./config');
const { hashPassword } = require('./security');

const poolConfig = config.db.connectionString
  ? {
      connectionString: config.db.connectionString,
      ssl: config.db.ssl,
      max: 15,
      idleTimeoutMillis: 30000,
      connectionTimeoutMillis: 10000,
    }
  : {
      host: config.db.host,
      port: config.db.port,
      database: config.db.database,
      user: config.db.user,
      password: config.db.password,
      ssl: config.db.ssl,
      max: 15,
      idleTimeoutMillis: 30000,
      connectionTimeoutMillis: 10000,
    };

const pool = new Pool(poolConfig);

pool.on('error', (err) => {
  console.error('[db] Unexpected idle PostgreSQL client error:', err.message);
});

/**
 * Self-contained, idempotent auto-migration definitions.
 * Every server start verifies and creates all 10 tables, missing columns,
 * indexes, and default app_settings automatically — zero manual SQL needed.
 */
const AUTO_MIGRATIONS = [
  {
    name: 'users',
    sql: `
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
      ALTER TABLE users ADD COLUMN IF NOT EXISTS email VARCHAR(255);
      CREATE UNIQUE INDEX IF NOT EXISTS idx_users_email_lower
        ON users (LOWER(email)) WHERE email IS NOT NULL;
      CREATE INDEX IF NOT EXISTS idx_users_role ON users (role);
      CREATE INDEX IF NOT EXISTS idx_users_is_banned ON users (is_banned);
      CREATE INDEX IF NOT EXISTS idx_users_total_check ON users (total_check_count DESC);
      CREATE INDEX IF NOT EXISTS idx_users_created_at ON users (created_at DESC);
    `,
  },
  {
    name: 'premium_users',
    sql: `
      CREATE TABLE IF NOT EXISTS premium_users (
        id                  BIGSERIAL PRIMARY KEY,
        user_id             BIGINT NOT NULL UNIQUE REFERENCES users(id) ON DELETE CASCADE,
        expires_at          TIMESTAMPTZ NOT NULL,
        daily_limit         INTEGER NOT NULL DEFAULT 0 CHECK (daily_limit >= 0),
        duration_label      VARCHAR(64),
        is_active           BOOLEAN NOT NULL DEFAULT TRUE,
        notified_expiring   BOOLEAN NOT NULL DEFAULT FALSE,
        notified_expired    BOOLEAN NOT NULL DEFAULT FALSE,
        granted_by          BIGINT REFERENCES users(id) ON DELETE SET NULL,
        created_at          TIMESTAMPTZ NOT NULL DEFAULT NOW(),
        updated_at          TIMESTAMPTZ NOT NULL DEFAULT NOW()
      );
      CREATE INDEX IF NOT EXISTS idx_premium_active_expiry
        ON premium_users (is_active, expires_at);
    `,
  },
  {
    name: 'check_history',
    sql: `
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
      CREATE INDEX IF NOT EXISTS idx_check_history_user_created
        ON check_history (user_id, created_at DESC);
      CREATE INDEX IF NOT EXISTS idx_check_history_date
        ON check_history (check_date DESC);
    `,
  },
  {
    name: 'last_results',
    sql: `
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
    `,
  },
  {
    name: 'app_settings',
    sql: `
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
    `,
  },
  {
    name: 'scheduled_broadcasts',
    sql: `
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
      CREATE INDEX IF NOT EXISTS idx_sched_broadcast_pending
        ON scheduled_broadcasts (status, scheduled_for);
    `,
  },
  {
    name: 'activity_logs',
    sql: `
      CREATE TABLE IF NOT EXISTS activity_logs (
        id                  BIGSERIAL PRIMARY KEY,
        actor_id            BIGINT REFERENCES users(id) ON DELETE SET NULL,
        action              VARCHAR(64) NOT NULL,
        target_user_id      BIGINT REFERENCES users(id) ON DELETE SET NULL,
        details             JSONB NOT NULL DEFAULT '{}'::JSONB,
        created_at          TIMESTAMPTZ NOT NULL DEFAULT NOW()
      );
      CREATE INDEX IF NOT EXISTS idx_activity_logs_created
        ON activity_logs (created_at DESC);
    `,
  },
  {
    name: 'check_jobs',
    sql: `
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
      CREATE INDEX IF NOT EXISTS idx_check_jobs_user_status
        ON check_jobs (user_id, status, created_at ASC);
    `,
  },
  {
    name: 'user_notifications',
    sql: `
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
      CREATE INDEX IF NOT EXISTS idx_notifications_user_read
        ON user_notifications (user_id, is_read, created_at DESC);
    `,
  },
  {
    name: 'refresh_tokens',
    sql: `
      CREATE TABLE IF NOT EXISTS refresh_tokens (
        id                  BIGSERIAL PRIMARY KEY,
        user_id             BIGINT NOT NULL REFERENCES users(id) ON DELETE CASCADE,
        token_hash          VARCHAR(128) NOT NULL UNIQUE,
        expires_at          TIMESTAMPTZ NOT NULL,
        revoked_at          TIMESTAMPTZ,
        created_at          TIMESTAMPTZ NOT NULL DEFAULT NOW()
      );
      CREATE INDEX IF NOT EXISTS idx_refresh_tokens_user ON refresh_tokens (user_id);
    `,
  },
];

/**
 * Waits for Railway PostgreSQL to become reachable before running migrations.
 */
async function waitForDatabase(maxAttempts = 10, delayMs = 3000) {
  for (let attempt = 1; attempt <= maxAttempts; attempt++) {
    try {
      await pool.query('SELECT 1');
      return;
    } catch (err) {
      if (attempt === maxAttempts) {
        throw new Error(
          `Could not connect to PostgreSQL after ${maxAttempts} attempts: ${err.message}`
        );
      }
      console.warn(
        `[db] Waiting for PostgreSQL (attempt ${attempt}/${maxAttempts}): ${err.message}`
      );
      await new Promise((resolve) => setTimeout(resolve, delayMs));
    }
  }
}

/**
 * Returns today's date string (YYYY-MM-DD) in Asia/Dhaka timezone.
 */
function getDhakaDateString(date = new Date()) {
  const parts = new Intl.DateTimeFormat('en-CA', {
    timeZone: config.timezone,
    year: 'numeric',
    month: '2-digit',
    day: '2-digit',
  }).formatToParts(date);
  const y = parts.find((p) => p.type === 'year')?.value;
  const m = parts.find((p) => p.type === 'month')?.value;
  const d = parts.find((p) => p.type === 'day')?.value;
  return `${y}-${m}-${d}`;
}

function getDhakaHour(date = new Date()) {
  const hourStr = new Intl.DateTimeFormat('en-US', {
    timeZone: config.timezone,
    hour: '2-digit',
    hour12: false,
  }).format(date);
  return Number.parseInt(hourStr, 10) % 24;
}

/**
 * Automatically creates/upgrades all 10 tables + indexes + default settings
 * on server startup, and seeds super_admin if SUPER_ADMIN_PASSWORD is set.
 */
async function initDatabase() {
  await waitForDatabase();

  const client = await pool.connect();
  try {
    await client.query('BEGIN');
    for (const step of AUTO_MIGRATIONS) {
      await client.query(step.sql);
      console.log(`[db] Table ready: ${step.name}`);
    }
    await client.query('COMMIT');
    console.log(`[db] All ${AUTO_MIGRATIONS.length} PostgreSQL tables auto-initialized successfully.`);
  } catch (err) {
    await client.query('ROLLBACK');
    throw err;
  } finally {
    client.release();
  }

  // If SUPER_ADMIN_PASSWORD is provided via Railway environment variables, upsert super_admin safely.
  if (config.auth.superAdminPassword && config.auth.superAdminPassword.length >= 6) {
    const pwHash = await hashPassword(config.auth.superAdminPassword);
    await pool.query(
      `INSERT INTO users (full_name, username, password_hash, role, language)
       VALUES ($1, $2, $3, 'super_admin', 'en')
       ON CONFLICT (username) DO UPDATE
         SET password_hash = EXCLUDED.password_hash,
             role = 'super_admin',
             is_banned = FALSE,
             updated_at = NOW()`,
      [config.auth.superAdminFullName, config.auth.superAdminUsername, pwHash]
    );
    console.log(`[db] Super admin '${config.auth.superAdminUsername}' synced from environment variable.`);
  } else {
    const existing = await pool.query(
      `SELECT id, username FROM users WHERE role = 'super_admin' LIMIT 1`
    );
    if (existing.rowCount === 0) {
      console.warn(
        '[db] No super_admin exists yet and SUPER_ADMIN_PASSWORD env var is empty. ' +
          'Open the app Login screen to complete the one-time First-Run Super Admin Setup ' +
          'or set SUPER_ADMIN_PASSWORD in Railway Variables and restart.'
      );
    }
  }
}

async function needsAdminBootstrap() {
  if (config.auth.superAdminPassword && config.auth.superAdminPassword.length >= 6) {
    return false;
  }
  const { rowCount } = await pool.query(
    `SELECT 1 FROM users WHERE role = 'super_admin' LIMIT 1`
  );
  return rowCount === 0;
}

async function getAllSettings() {
  const { rows } = await pool.query(`SELECT key, value FROM app_settings`);
  const map = {};
  for (const r of rows) map[r.key] = r.value;
  return {
    delaySeconds: Math.min(
      config.limits.maxDelaySeconds,
      Math.max(config.limits.minDelaySeconds, Number.parseFloat(map.delay_seconds || '1.5') || 1.5)
    ),
    dailyCheckLimit: Math.max(0, Number.parseInt(map.daily_check_limit || '100', 10) || 0),
    welcomeMessage:
      map.welcome_message ??
      'Welcome to WhatsApp Utility! Check and export your contact lists seamlessly.',
    pinMessage: map.pin_message ?? '',
    userWaMode: (map.user_wa_mode ?? 'true') === 'true',
    maintenanceMode: (map.maintenance_mode ?? 'false') === 'true',
    dailyReportHour: Math.min(23, Math.max(0, Number.parseInt(map.daily_report_hour || '23', 10) || 0)),
    lastDailyReportDate: map.last_daily_report_date ?? '',
  };
}

async function setSetting(key, value, actorId = null) {
  await pool.query(
    `INSERT INTO app_settings (key, value, updated_by, updated_at)
     VALUES ($1, $2, $3, NOW())
     ON CONFLICT (key) DO UPDATE
       SET value = EXCLUDED.value,
           updated_by = EXCLUDED.updated_by,
           updated_at = NOW()`,
    [key, String(value), actorId]
  );
}

async function logActivity(actorId, action, targetUserId = null, details = {}) {
  await pool.query(
    `INSERT INTO activity_logs (actor_id, action, target_user_id, details)
     VALUES ($1, $2, $3, $4::jsonb)`,
    [actorId, action, targetUserId, JSON.stringify(details)]
  );
}

/**
 * Resets a user's daily_check_count if Asia/Dhaka date has rolled over,
 * and returns their active premium record (if any) + effective daily limit.
 */
async function getUserWithQuota(userId) {
  const today = getDhakaDateString();
  await pool.query(
    `UPDATE users
        SET daily_check_count = 0,
            daily_check_date = $2::date,
            updated_at = NOW()
      WHERE id = $1
        AND daily_check_date < $2::date`,
    [userId, today]
  );

  const userRes = await pool.query(
    `SELECT id, full_name, username, email, role, is_banned, ban_reason, banned_at,
            language, daily_check_count, daily_check_date, total_check_count,
            wa_connected, wa_phone, last_login_at, created_at
       FROM users
      WHERE id = $1`,
    [userId]
  );
  if (userRes.rowCount === 0) return null;
  const user = userRes.rows[0];

  const premRes = await pool.query(
    `SELECT id, expires_at, daily_limit, duration_label, is_active, created_at
       FROM premium_users
      WHERE user_id = $1
        AND is_active = TRUE
        AND expires_at > NOW()
      LIMIT 1`,
    [userId]
  );
  const premium = premRes.rowCount > 0 ? premRes.rows[0] : null;
  const settings = await getAllSettings();

  const isPrivileged = user.role === 'admin' || user.role === 'super_admin';
  const effectiveDailyLimit = isPrivileged
    ? 0
    : premium
      ? premium.daily_limit
      : settings.dailyCheckLimit;

  const isUnlimited = effectiveDailyLimit === 0;
  const usedToday = Number(user.daily_check_count || 0);
  const remainingToday = isUnlimited ? -1 : Math.max(0, effectiveDailyLimit - usedToday);

  return {
    user,
    premium,
    settings,
    effectiveDailyLimit,
    isUnlimited,
    usedToday,
    remainingToday,
    todayDhaka: today,
  };
}

module.exports = {
  pool,
  initDatabase,
  waitForDatabase,
  needsAdminBootstrap,
  getAllSettings,
  setSetting,
  logActivity,
  getUserWithQuota,
  getDhakaDateString,
  getDhakaHour,
};

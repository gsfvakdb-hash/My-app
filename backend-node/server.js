'use strict';

const express = require('express');
const cors = require('cors');
const helmet = require('helmet');
const rateLimit = require('express-rate-limit');
const multer = require('multer');
const ExcelJS = require('exceljs');

const config = require('./config');
const {
  pool,
  initDatabase,
  needsAdminBootstrap,
  getAllSettings,
  getUserWithQuota,
  getDhakaDateString,
  logActivity,
} = require('./db');
const {
  hashPassword,
  verifyPassword,
  hashToken,
  generateRefreshToken,
  signAccessToken,
  verifyAccessToken,
  sanitizeSpreadsheetCell,
  normalizeUsername,
  isValidUsername,
  normalizeEmail,
  isValidEmail,
} = require('./security');
const { parseTextNumbers, parseUploadedFile } = require('./phoneUtils');
const waService = require('./whatsappService');
const jobQueue = require('./jobQueue');
const { startSchedulers } = require('./scheduler');
const { createAdminRouter } = require('./adminRoutes');

const app = express();
app.set('trust proxy', 1);

app.use(helmet());
app.use(
  cors({
    origin(origin, callback) {
      // Allow native mobile clients (no Origin header) and explicitly allowed web origins
      if (!origin) return callback(null, true);
      if (config.allowedOrigins.includes(origin)) return callback(null, true);
      return callback(new Error('CORS origin not allowed'));
    },
    credentials: false,
  })
);
app.use(express.json({ limit: '2mb' }));

const authLimiter = rateLimit({
  windowMs: 15 * 60 * 1000,
  max: 60,
  standardHeaders: true,
  legacyHeaders: false,
  message: { code: 'RATE_LIMITED', message: 'Too many requests. Please wait a moment.' },
});

const apiLimiter = rateLimit({
  windowMs: 60 * 1000,
  max: 240,
  standardHeaders: true,
  legacyHeaders: false,
});
app.use('/api/', apiLimiter);

const upload = multer({
  storage: multer.memoryStorage(),
  limits: { fileSize: config.limits.maxUploadMb * 1024 * 1024 },
});

// ============================================================================
// Auth & Access-Control Middlewares
// ============================================================================
async function requireAuth(req, res, next) {
  try {
    const authHeader = req.headers.authorization || '';
    if (!authHeader.startsWith('Bearer ')) {
      return res.status(401).json({ code: 'UNAUTHORIZED', message: 'Missing bearer token.' });
    }
    const token = authHeader.slice(7).trim();
    let payload;
    try {
      payload = verifyAccessToken(token);
    } catch {
      return res.status(401).json({ code: 'TOKEN_EXPIRED', message: 'Invalid or expired token.' });
    }

    const userId = Number.parseInt(payload.sub, 10);
    if (!Number.isInteger(userId) || userId <= 0) {
      return res.status(401).json({ code: 'UNAUTHORIZED', message: 'Invalid token subject.' });
    }

    const { rows } = await pool.query(
      `SELECT id, full_name, username, role, is_banned, ban_reason, language
         FROM users WHERE id = $1`,
      [userId]
    );
    if (rows.length === 0) {
      return res.status(401).json({ code: 'UNAUTHORIZED', message: 'Account no longer exists.' });
    }
    const user = rows[0];
    if (user.is_banned) {
      return res.status(403).json({
        code: 'USER_BANNED',
        message: 'You are banned from using this app.',
        banReason: user.ban_reason || null,
      });
    }

    req.user = user;
    next();
  } catch (err) {
    res.status(500).json({ code: 'SERVER_ERROR', message: err.message });
  }
}

function requireAdmin(req, res, next) {
  if (!req.user || (req.user.role !== 'admin' && req.user.role !== 'super_admin')) {
    return res.status(403).json({ code: 'ADMIN_REQUIRED', message: 'Administrator access required.' });
  }
  next();
}

async function blockIfMaintenanceForUser(req, res, next) {
  if (req.user && (req.user.role === 'admin' || req.user.role === 'super_admin')) {
    return next();
  }
  const settings = await getAllSettings();
  if (settings.maintenanceMode) {
    return res.status(503).json({
      code: 'MAINTENANCE_MODE',
      message: 'The app is currently under maintenance. Please try again later.',
    });
  }
  next();
}

async function issueTokenPair(user) {
  const accessToken = signAccessToken(user);
  const refreshToken = generateRefreshToken();
  const refreshHash = hashToken(refreshToken);
  const expiresAt = new Date(Date.now() + config.auth.refreshExpiresDays * 24 * 60 * 60 * 1000);

  await pool.query(
    `INSERT INTO refresh_tokens (user_id, token_hash, expires_at)
     VALUES ($1, $2, $3)`,
    [user.id, refreshHash, expiresAt.toISOString()]
  );

  return { accessToken, refreshToken };
}

async function buildUserProfilePayload(userId) {
  const quota = await getUserWithQuota(userId);
  if (!quota) return null;
  const { user, premium, settings } = quota;
  const isAdmin = user.role === 'admin' || user.role === 'super_admin';
  const useAdminWa = isAdmin || !settings.userWaMode;
  const waSessionKey = waService.getSessionKeyForUser(user.id, useAdminWa);
  const waSnap = waService.getStatusSnapshot(waSessionKey);

  const unreadRes = await pool.query(
    `SELECT COUNT(*)::int AS unread_count FROM user_notifications WHERE user_id = $1 AND is_read = FALSE`,
    [user.id]
  );

  return {
    id: Number(user.id),
    fullName: user.full_name,
    username: user.username,
    email: user.email || null,
    role: user.role,
    isBanned: user.is_banned,
    language: user.language === 'bn' ? 'bn' : 'en',
    isPremium: Boolean(premium),
    premiumExpiresAt: premium ? premium.expires_at : null,
    premiumDurationLabel: premium ? premium.duration_label : null,
    dailyLimit: quota.effectiveDailyLimit,
    isUnlimited: quota.isUnlimited,
    usedToday: quota.usedToday,
    remainingToday: quota.remainingToday,
    totalChecks: Number(user.total_check_count || 0),
    todayDhaka: quota.todayDhaka,
    unreadNotifications: unreadRes.rows[0].unread_count,
    pinMessage: settings.pinMessage,
    welcomeMessage: settings.welcomeMessage,
    maintenanceMode: settings.maintenanceMode,
    userWaMode: settings.userWaMode,
    delaySeconds: settings.delaySeconds,
    whatsapp: {
      ...waSnap,
      usingSharedAdminWa: !isAdmin && !settings.userWaMode,
    },
    links: config.links,
    joinedAt: user.created_at,
  };
}

// ============================================================================
// Health & Public Config
// ============================================================================
app.get('/api/health', async (req, res) => {
  try {
    await pool.query('SELECT 1');
    res.json({
      status: 'ok',
      service: 'whatsapp-utility-backend',
      railwayProject: config.railway.projectName,
      environment: config.railway.environmentName,
      timezone: config.timezone,
      serverTime: new Date().toISOString(),
    });
  } catch (err) {
    res.status(503).json({ status: 'degraded', error: 'Database unreachable' });
  }
});

app.get('/api/config/public', async (req, res) => {
  try {
    const [settings, bootstrapNeeded] = await Promise.all([
      getAllSettings(),
      needsAdminBootstrap(),
    ]);
    res.json({
      defaultLanguage: 'en',
      supportedLanguages: ['en', 'bn'],
      maintenanceMode: settings.maintenanceMode,
      userWaMode: settings.userWaMode,
      welcomeMessage: settings.welcomeMessage,
      needsAdminBootstrap: bootstrapNeeded,
      links: config.links,
      maxUploadMb: config.limits.maxUploadMb,
      maxNumbersPerJob: config.limits.maxNumbersPerJob,
    });
  } catch (err) {
    res.status(500).json({ code: 'SERVER_ERROR', message: err.message });
  }
});

// ============================================================================
// Authentication Routes (Username + Password, plus One-Time Super Admin Bootstrap)
// ============================================================================
app.post('/api/auth/bootstrap-admin', authLimiter, async (req, res) => {
  try {
    const allowed = await needsAdminBootstrap();
    if (!allowed) {
      return res.status(409).json({
        code: 'BOOTSTRAP_LOCKED',
        message: 'Super admin is already configured.',
      });
    }

    const fullName = String(req.body.fullName || 'Super Admin').trim().slice(0, 120);
    const username = normalizeUsername(req.body.username || config.auth.superAdminUsername);
    const password = String(req.body.password || '');

    if (!isValidUsername(username)) {
      return res.status(400).json({
        code: 'INVALID_USERNAME',
        message: 'Username must be 3-32 characters (letters, numbers, underscore).',
      });
    }
    if (password.length < 8 || password.length > 128) {
      return res.status(400).json({
        code: 'INVALID_PASSWORD',
        message: 'Password must be at least 8 characters.',
      });
    }

    const pwHash = await hashPassword(password);
    const client = await pool.connect();
    let created;
    try {
      await client.query('BEGIN');
      await client.query(`LOCK TABLE users IN SHARE ROW EXCLUSIVE MODE`);
      const check = await client.query(`SELECT 1 FROM users WHERE role = 'super_admin' LIMIT 1`);
      if (check.rowCount > 0) {
        await client.query('ROLLBACK');
        return res.status(409).json({
          code: 'BOOTSTRAP_LOCKED',
          message: 'Super admin is already configured.',
        });
      }
      const ins = await client.query(
        `INSERT INTO users (full_name, username, password_hash, role, language)
         VALUES ($1, $2, $3, 'super_admin', 'en')
         RETURNING id, full_name, username, role, is_banned, language`,
        [fullName, username, pwHash]
      );
      created = ins.rows[0];
      await client.query('COMMIT');
    } catch (err) {
      await client.query('ROLLBACK');
      throw err;
    } finally {
      client.release();
    }

    await logActivity(created.id, 'BOOTSTRAP_SUPER_ADMIN', created.id, { username: created.username });
    const tokens = await issueTokenPair(created);
    const profile = await buildUserProfilePayload(created.id);
    res.status(201).json({ ...tokens, user: profile });
  } catch (err) {
    if (err.code === '23505') {
      return res.status(409).json({ code: 'USERNAME_EXISTS', message: 'Username already exists.' });
    }
    res.status(500).json({ code: 'SERVER_ERROR', message: err.message });
  }
});

app.post('/api/auth/register', authLimiter, async (req, res) => {
  try {
    const fullName = String(req.body.fullName || '').trim().slice(0, 120);
    const username = normalizeUsername(req.body.username || '');
    const email = normalizeEmail(req.body.email || '');
    const password = String(req.body.password || '');
    const language = req.body.language === 'bn' ? 'bn' : 'en';

    if (fullName.length < 2) {
      return res.status(400).json({ code: 'INVALID_NAME', message: 'Full name must be at least 2 characters.' });
    }
    if (!isValidUsername(username)) {
      return res.status(400).json({
        code: 'INVALID_USERNAME',
        message: 'Username must be 3-32 characters (letters, numbers, underscore).',
      });
    }
    if (!isValidEmail(email)) {
      return res.status(400).json({
        code: 'INVALID_EMAIL',
        message: 'Please enter a valid email address.',
      });
    }
    if (password.length < 6 || password.length > 128) {
      return res.status(400).json({
        code: 'INVALID_PASSWORD',
        message: 'Password must be at least 6 characters.',
      });
    }

    const pwHash = await hashPassword(password);
    const { rows } = await pool.query(
      `INSERT INTO users (full_name, username, email, password_hash, role, language, last_login_at)
       VALUES ($1, $2, $3, $4, 'user', $5, NOW())
       RETURNING id, full_name, username, email, role, is_banned, language`,
      [fullName, username, email, pwHash, language]
    );
    const user = rows[0];

    const settings = await getAllSettings();
    if (settings.welcomeMessage) {
      await pool.query(
        `INSERT INTO user_notifications (user_id, category, title, message)
         VALUES ($1, 'system', 'Welcome!', $2)`,
        [user.id, settings.welcomeMessage]
      );
    }

    const tokens = await issueTokenPair(user);
    const profile = await buildUserProfilePayload(user.id);
    res.status(201).json({ ...tokens, user: profile });
  } catch (err) {
    if (err.code === '23505') {
      const constraint = String(err.constraint || '').toLowerCase();
      if (constraint.includes('email')) {
        return res.status(409).json({ code: 'EMAIL_EXISTS', message: 'Email address is already registered.' });
      }
      return res.status(409).json({ code: 'USERNAME_EXISTS', message: 'Username is already taken.' });
    }
    res.status(500).json({ code: 'SERVER_ERROR', message: err.message });
  }
});

app.post('/api/auth/login', authLimiter, async (req, res) => {
  try {
    const rawIdentifier = String(req.body.identifier ?? req.body.username ?? req.body.email ?? '').trim().toLowerCase();
    const password = String(req.body.password || '');

    if (!rawIdentifier || !password) {
      return res.status(400).json({
        code: 'INVALID_INPUT',
        message: 'Username or email and password are required.',
      });
    }

    const { rows } = await pool.query(
      `SELECT id, full_name, username, email, password_hash, role, is_banned, ban_reason, language
         FROM users
        WHERE username = $1 OR LOWER(email) = $1
        LIMIT 1`,
      [rawIdentifier]
    );
    if (rows.length === 0) {
      return res.status(401).json({ code: 'INVALID_CREDENTIALS', message: 'Invalid username/email or password.' });
    }
    const user = rows[0];
    const valid = await verifyPassword(password, user.password_hash);
    if (!valid) {
      return res.status(401).json({ code: 'INVALID_CREDENTIALS', message: 'Invalid username/email or password.' });
    }
    if (user.is_banned) {
      return res.status(403).json({
        code: 'USER_BANNED',
        message: 'You are banned from using this app.',
        banReason: user.ban_reason || null,
      });
    }

    await pool.query(`UPDATE users SET last_login_at = NOW(), updated_at = NOW() WHERE id = $1`, [user.id]);
    const tokens = await issueTokenPair(user);
    const profile = await buildUserProfilePayload(user.id);
    res.json({ ...tokens, user: profile });
  } catch (err) {
    res.status(500).json({ code: 'SERVER_ERROR', message: err.message });
  }
});

app.post('/api/auth/refresh', authLimiter, async (req, res) => {
  try {
    const rawRefresh = String(req.body.refreshToken || '').trim();
    if (!rawRefresh) {
      return res.status(401).json({ code: 'UNAUTHORIZED', message: 'Refresh token missing.' });
    }
    const rHash = hashToken(rawRefresh);
    const tokRes = await pool.query(
      `SELECT rt.id, rt.user_id, rt.expires_at, rt.revoked_at,
              u.username, u.role, u.is_banned, u.ban_reason
         FROM refresh_tokens rt
         JOIN users u ON u.id = rt.user_id
        WHERE rt.token_hash = $1`,
      [rHash]
    );
    if (tokRes.rowCount === 0) {
      return res.status(401).json({ code: 'INVALID_REFRESH', message: 'Invalid refresh token.' });
    }
    const row = tokRes.rows[0];
    if (row.revoked_at || new Date(row.expires_at) <= new Date()) {
      return res.status(401).json({ code: 'REFRESH_EXPIRED', message: 'Session expired. Please log in again.' });
    }
    if (row.is_banned) {
      return res.status(403).json({
        code: 'USER_BANNED',
        message: 'You are banned from using this app.',
        banReason: row.ban_reason || null,
      });
    }

    await pool.query(`UPDATE refresh_tokens SET revoked_at = NOW() WHERE id = $1`, [row.id]);
    const tokens = await issueTokenPair({ id: row.user_id, username: row.username, role: row.role });
    res.json(tokens);
  } catch (err) {
    res.status(500).json({ code: 'SERVER_ERROR', message: err.message });
  }
});

app.post('/api/auth/logout', requireAuth, async (req, res) => {
  try {
    const rawRefresh = String(req.body?.refreshToken || '').trim();
    if (rawRefresh) {
      await pool.query(
        `UPDATE refresh_tokens SET revoked_at = NOW() WHERE token_hash = $1 AND user_id = $2`,
        [hashToken(rawRefresh), req.user.id]
      );
    }
    res.json({ ok: true });
  } catch (err) {
    res.status(500).json({ code: 'SERVER_ERROR', message: err.message });
  }
});

// ============================================================================
// User Profile, Language, Notifications & Limit
// ============================================================================
app.get('/api/user/me', requireAuth, async (req, res) => {
  try {
    const profile = await buildUserProfilePayload(req.user.id);
    res.json(profile);
  } catch (err) {
    res.status(500).json({ code: 'SERVER_ERROR', message: err.message });
  }
});

app.put('/api/user/language', requireAuth, async (req, res) => {
  try {
    const lang = req.body?.language === 'bn' ? 'bn' : 'en';
    await pool.query(`UPDATE users SET language = $2, updated_at = NOW() WHERE id = $1`, [req.user.id, lang]);
    res.json({ ok: true, language: lang });
  } catch (err) {
    res.status(500).json({ code: 'SERVER_ERROR', message: err.message });
  }
});

app.get('/api/user/notifications', requireAuth, async (req, res) => {
  try {
    const { rows } = await pool.query(
      `SELECT id, category, title, message, media_url, is_read, created_at
         FROM user_notifications
        WHERE user_id = $1
        ORDER BY created_at DESC
        LIMIT 50`,
      [req.user.id]
    );
    res.json({
      notifications: rows.map((r) => ({
        id: Number(r.id),
        category: r.category,
        title: r.title,
        message: r.message,
        mediaUrl: r.media_url,
        isRead: Boolean(r.is_read),
        createdAt: r.created_at,
      })),
    });
  } catch (err) {
    res.status(500).json({ code: 'SERVER_ERROR', message: err.message });
  }
});

app.post('/api/user/notifications/read-all', requireAuth, async (req, res) => {
  try {
    await pool.query(`UPDATE user_notifications SET is_read = TRUE WHERE user_id = $1 AND is_read = FALSE`, [
      req.user.id,
    ]);
    res.json({ ok: true });
  } catch (err) {
    res.status(500).json({ code: 'SERVER_ERROR', message: err.message });
  }
});

// ============================================================================
// User WhatsApp Connection (QR Code Scan + Phone Number Pairing Code)
// ============================================================================
app.get('/api/whatsapp/status', requireAuth, async (req, res) => {
  try {
    const settings = await getAllSettings();
    const isAdmin = req.user.role === 'admin' || req.user.role === 'super_admin';
    const useAdminSlot = isAdmin || !settings.userWaMode;
    const key = waService.getSessionKeyForUser(req.user.id, useAdminSlot);
    res.json({
      ...waService.getStatusSnapshot(key),
      userWaMode: settings.userWaMode,
      usingSharedAdminWa: !isAdmin && !settings.userWaMode,
    });
  } catch (err) {
    res.status(500).json({ code: 'SERVER_ERROR', message: err.message });
  }
});

app.post('/api/whatsapp/connect/qr', requireAuth, blockIfMaintenanceForUser, async (req, res) => {
  try {
    const settings = await getAllSettings();
    const isAdmin = req.user.role === 'admin' || req.user.role === 'super_admin';
    if (!isAdmin && !settings.userWaMode) {
      return res.status(403).json({
        code: 'USER_WA_MODE_OFF',
        message: 'Personal WhatsApp connection is disabled by admin. Shared admin session is active.',
      });
    }
    const key = waService.getSessionKeyForUser(req.user.id, isAdmin);
    const snap = await waService.startSession(key, {
      mode: 'qr',
      forceFresh: Boolean(req.body?.forceFresh),
    });
    res.json({ ...snap, userWaMode: settings.userWaMode, usingSharedAdminWa: false });
  } catch (err) {
    res.status(500).json({ code: 'WA_ERROR', message: err.message });
  }
});

app.post('/api/whatsapp/connect/pair', requireAuth, blockIfMaintenanceForUser, async (req, res) => {
  try {
    const settings = await getAllSettings();
    const isAdmin = req.user.role === 'admin' || req.user.role === 'super_admin';
    if (!isAdmin && !settings.userWaMode) {
      return res.status(403).json({
        code: 'USER_WA_MODE_OFF',
        message: 'Personal WhatsApp connection is disabled by admin. Shared admin session is active.',
      });
    }
    const phoneNumber = String(req.body?.phoneNumber || '').trim();
    if (!phoneNumber) {
      return res.status(400).json({
        code: 'INVALID_PHONE',
        message: 'Enter phone number with country code (e.g. 8801712345678).',
      });
    }
    const key = waService.getSessionKeyForUser(req.user.id, isAdmin);
    const snap = await waService.startSession(key, {
      mode: 'pairing',
      phoneNumber,
      forceFresh: true,
    });
    res.json({ ...snap, userWaMode: settings.userWaMode, usingSharedAdminWa: false });
  } catch (err) {
    res.status(400).json({ code: 'WA_PAIR_ERROR', message: err.message });
  }
});

app.post('/api/whatsapp/disconnect', requireAuth, async (req, res) => {
  try {
    const settings = await getAllSettings();
    const isAdmin = req.user.role === 'admin' || req.user.role === 'super_admin';
    if (!isAdmin && !settings.userWaMode) {
      return res.status(403).json({
        code: 'USER_WA_MODE_OFF',
        message: 'Cannot disconnect shared admin WhatsApp session.',
      });
    }
    const key = waService.getSessionKeyForUser(req.user.id, isAdmin);
    const snap = await waService.disconnectSession(key);
    res.json({ ...snap, userWaMode: settings.userWaMode, usingSharedAdminWa: false });
  } catch (err) {
    res.status(500).json({ code: 'WA_ERROR', message: err.message });
  }
});

// ============================================================================
// Number Checker Routes (Manual, File Upload, Live Queue, Cancel, Last Results, 3 Exports)
// ============================================================================
app.post('/api/checker/start', requireAuth, blockIfMaintenanceForUser, async (req, res) => {
  try {
    const rawText = String(req.body?.rawText || '').trim();
    const parsed = parseTextNumbers(rawText);
    if (parsed.valid.length === 0) {
      return res.status(400).json({
        code: 'NO_VALID_NUMBERS',
        message: 'No valid numbers with country code found.',
        invalidCount: parsed.invalid.length,
      });
    }
    if (parsed.valid.length > config.limits.maxNumbersPerJob) {
      return res.status(400).json({
        code: 'TOO_MANY_NUMBERS',
        message: `Maximum ${config.limits.maxNumbersPerJob} numbers allowed per batch.`,
      });
    }

    const result = await jobQueue.enqueueJob({
      userId: req.user.id,
      sourceType: 'manual',
      fileName: null,
      validNumbers: parsed.valid,
      invalidNumbers: parsed.invalid,
      duplicateCount: parsed.duplicates,
    });

    res.status(201).json({
      job: serializeJob(result.job),
      truncatedByLimit: result.truncatedByLimit,
      duplicateCount: parsed.duplicates,
      invalidCount: parsed.invalid.length,
    });
  } catch (err) {
    if (err.code === 'DAILY_LIMIT_EXCEEDED') {
      return res.status(429).json({
        code: 'DAILY_LIMIT_EXCEEDED',
        message: 'Your daily check limit has been reached. Contact an admin to upgrade.',
      });
    }
    res.status(500).json({ code: 'SERVER_ERROR', message: err.message });
  }
});

app.post(
  '/api/checker/upload',
  requireAuth,
  blockIfMaintenanceForUser,
  upload.single('file'),
  async (req, res) => {
    try {
      if (!req.file) {
        return res.status(400).json({ code: 'FILE_REQUIRED', message: 'Please upload a .txt, .xlsx, or .csv file.' });
      }
      const parsed = await parseUploadedFile(req.file.buffer, req.file.originalname);
      if (parsed.valid.length === 0) {
        return res.status(400).json({
          code: 'NO_VALID_NUMBERS',
          message: 'No valid phone numbers with country code found in file.',
          invalidCount: parsed.invalid.length,
        });
      }
      if (parsed.valid.length > config.limits.maxNumbersPerJob) {
        return res.status(400).json({
          code: 'TOO_MANY_NUMBERS',
          message: `Maximum ${config.limits.maxNumbersPerJob} numbers allowed per file.`,
        });
      }

      const safeFileName = String(req.file.originalname || 'upload').replace(/[^\w.\- ()]/g, '_').slice(0, 180);
      const result = await jobQueue.enqueueJob({
        userId: req.user.id,
        sourceType: parsed.sourceType,
        fileName: safeFileName,
        validNumbers: parsed.valid,
        invalidNumbers: parsed.invalid,
        duplicateCount: parsed.duplicates,
      });

      res.status(201).json({
        job: serializeJob(result.job),
        truncatedByLimit: result.truncatedByLimit,
        duplicateCount: parsed.duplicates,
        invalidCount: parsed.invalid.length,
      });
    } catch (err) {
      if (err.message === 'UNSUPPORTED_FILE_TYPE') {
        return res.status(400).json({
          code: 'UNSUPPORTED_FILE_TYPE',
          message: 'Only .txt, .xlsx, and .csv files are supported.',
        });
      }
      if (err.code === 'DAILY_LIMIT_EXCEEDED') {
        return res.status(429).json({
          code: 'DAILY_LIMIT_EXCEEDED',
          message: 'Your daily check limit has been reached. Contact an admin to upgrade.',
        });
      }
      res.status(500).json({ code: 'SERVER_ERROR', message: err.message });
    }
  }
);

app.get('/api/checker/jobs', requireAuth, async (req, res) => {
  try {
    const { rows } = await pool.query(
      `SELECT *
         FROM check_jobs
        WHERE user_id = $1
        ORDER BY created_at DESC
        LIMIT 15`,
      [req.user.id]
    );
    const queuedCount = rows.filter((r) => r.status === 'queued').length;
    const running = rows.find((r) => r.status === 'running') || null;
    const latest = running || rows[0] || null;
    res.json({
      activeJob: latest ? serializeJob(latest) : null,
      queuedCount,
      jobs: rows.map(serializeJob),
    });
  } catch (err) {
    res.status(500).json({ code: 'SERVER_ERROR', message: err.message });
  }
});

app.post('/api/checker/jobs/:id/cancel', requireAuth, async (req, res) => {
  try {
    const jobId = Number.parseInt(req.params.id, 10);
    if (!Number.isInteger(jobId)) return res.status(400).json({ code: 'INVALID_ID', message: 'Invalid job ID.' });
    const isAdmin = req.user.role === 'admin' || req.user.role === 'super_admin';
    const state = await jobQueue.cancelJob(jobId, req.user.id, isAdmin);
    if (!state) return res.status(404).json({ code: 'JOB_NOT_FOUND', message: 'Job not found.' });
    res.json({ ok: true, status: state });
  } catch (err) {
    if (err.code === 'FORBIDDEN') return res.status(403).json({ code: 'FORBIDDEN', message: 'Access denied.' });
    res.status(500).json({ code: 'SERVER_ERROR', message: err.message });
  }
});

app.get('/api/checker/last-results', requireAuth, async (req, res) => {
  try {
    const { rows } = await pool.query(`SELECT * FROM last_results WHERE user_id = $1 LIMIT 1`, [req.user.id]);
    if (rows.length === 0) {
      return res.json({
        hasResults: false,
        hasWhatsapp: [],
        noWhatsapp: [],
        errorNumbers: [],
        invalidCount: 0,
        duplicateCount: 0,
        updatedAt: null,
      });
    }
    const r = rows[0];
    const hasWa = Array.isArray(r.has_whatsapp) ? r.has_whatsapp : [];
    const noWa = Array.isArray(r.no_whatsapp) ? r.no_whatsapp : [];
    const errs = Array.isArray(r.error_numbers) ? r.error_numbers : [];
    const inv = Array.isArray(r.invalid_numbers) ? r.invalid_numbers : [];
    res.json({
      hasResults: true,
      historyId: r.history_id ? Number(r.history_id) : null,
      hasWhatsapp: hasWa,
      noWhatsapp: noWa,
      errorNumbers: errs,
      invalidCount: inv.length,
      duplicateCount: Number(r.duplicate_count || 0),
      updatedAt: r.updated_at,
    });
  } catch (err) {
    res.status(500).json({ code: 'SERVER_ERROR', message: err.message });
  }
});

// Export 1: Download Has WA (.txt)
app.get('/api/checker/export/has-wa', requireAuth, async (req, res) => {
  try {
    const { rows } = await pool.query(`SELECT has_whatsapp FROM last_results WHERE user_id = $1`, [req.user.id]);
    const list = Array.isArray(rows[0]?.has_whatsapp) ? rows[0].has_whatsapp : [];
    const stamp = getDhakaDateString();
    res.setHeader('Content-Type', 'text/plain; charset=utf-8');
    res.setHeader('Content-Disposition', `attachment; filename="has_whatsapp_${stamp}.txt"`);
    res.send(list.join('\n'));
  } catch (err) {
    res.status(500).json({ code: 'SERVER_ERROR', message: err.message });
  }
});

// Export 2: Download No WA (.txt)
app.get('/api/checker/export/no-wa', requireAuth, async (req, res) => {
  try {
    const { rows } = await pool.query(`SELECT no_whatsapp FROM last_results WHERE user_id = $1`, [req.user.id]);
    const list = Array.isArray(rows[0]?.no_whatsapp) ? rows[0].no_whatsapp : [];
    const stamp = getDhakaDateString();
    res.setHeader('Content-Type', 'text/plain; charset=utf-8');
    res.setHeader('Content-Disposition', `attachment; filename="no_whatsapp_${stamp}.txt"`);
    res.send(list.join('\n'));
  } catch (err) {
    res.status(500).json({ code: 'SERVER_ERROR', message: err.message });
  }
});

// Export 3: Download Full Report (.xlsx)
app.get('/api/checker/export/report', requireAuth, async (req, res) => {
  try {
    const { rows } = await pool.query(`SELECT * FROM last_results WHERE user_id = $1`, [req.user.id]);
    const r = rows[0];
    const hasWa = Array.isArray(r?.has_whatsapp) ? r.has_whatsapp : [];
    const noWa = Array.isArray(r?.no_whatsapp) ? r.no_whatsapp : [];
    const errs = Array.isArray(r?.error_numbers) ? r.error_numbers : [];
    const stamp = getDhakaDateString();

    const wb = new ExcelJS.Workbook();

    const summary = wb.addWorksheet('Summary');
    summary.columns = [
      { header: 'Metric', key: 'metric', width: 28 },
      { header: 'Value', key: 'value', width: 28 },
    ];
    summary.getRow(1).font = { bold: true };
    summary.addRow({ metric: 'Username', value: sanitizeSpreadsheetCell(req.user.username) });
    summary.addRow({ metric: 'Export Date (BDT)', value: stamp });
    summary.addRow({ metric: 'Total Checked', value: hasWa.length + noWa.length + errs.length });
    summary.addRow({ metric: 'Has WhatsApp (Found)', value: hasWa.length });
    summary.addRow({ metric: 'No WhatsApp (Not Found)', value: noWa.length });
    summary.addRow({ metric: 'Errors', value: errs.length });
    summary.addRow({ metric: 'Duplicates Skipped', value: Number(r?.duplicate_count || 0) });

    const sHas = wb.addWorksheet('Has WhatsApp');
    sHas.columns = [
      { header: '#', key: 'idx', width: 8 },
      { header: 'Phone Number', key: 'num', width: 24 },
      { header: 'Status', key: 'status', width: 16 },
    ];
    sHas.getRow(1).font = { bold: true };
    hasWa.forEach((n, i) => sHas.addRow({ idx: i + 1, num: sanitizeSpreadsheetCell(n), status: 'Has WhatsApp' }));

    const sNo = wb.addWorksheet('No WhatsApp');
    sNo.columns = [
      { header: '#', key: 'idx', width: 8 },
      { header: 'Phone Number', key: 'num', width: 24 },
      { header: 'Status', key: 'status', width: 16 },
    ];
    sNo.getRow(1).font = { bold: true };
    noWa.forEach((n, i) => sNo.addRow({ idx: i + 1, num: sanitizeSpreadsheetCell(n), status: 'No WhatsApp' }));

    if (errs.length > 0) {
      const sErr = wb.addWorksheet('Errors');
      sErr.columns = [
        { header: '#', key: 'idx', width: 8 },
        { header: 'Phone Number', key: 'num', width: 24 },
        { header: 'Reason', key: 'reason', width: 38 },
      ];
      sErr.getRow(1).font = { bold: true };
      errs.forEach((e, i) =>
        sErr.addRow({
          idx: i + 1,
          num: sanitizeSpreadsheetCell(e.number || ''),
          reason: sanitizeSpreadsheetCell(e.reason || ''),
        })
      );
    }

    res.setHeader(
      'Content-Type',
      'application/vnd.openxmlformats-officedocument.spreadsheetml.sheet'
    );
    res.setHeader('Content-Disposition', `attachment; filename="full_report_${stamp}.xlsx"`);
    await wb.xlsx.write(res);
    res.end();
  } catch (err) {
    res.status(500).json({ code: 'SERVER_ERROR', message: err.message });
  }
});

// Mount Admin Panel routes
app.use('/api/admin', createAdminRouter({ requireAuth, requireAdmin }));

// Multer & global error handler
app.use((err, req, res, next) => {
  if (err && err.code === 'LIMIT_FILE_SIZE') {
    return res.status(400).json({
      code: 'FILE_TOO_LARGE',
      message: `Maximum file size is ${config.limits.maxUploadMb} MB.`,
    });
  }
  if (err && err.message === 'CORS origin not allowed') {
    return res.status(403).json({ code: 'CORS_DENIED', message: 'Origin not allowed.' });
  }
  res.status(500).json({ code: 'SERVER_ERROR', message: err?.message || 'Unexpected error.' });
});

function serializeJob(row) {
  return {
    id: Number(row.id),
    historyId: Number(row.history_id),
    sourceType: row.source_type,
    fileName: row.file_name,
    totalCount: Number(row.total_count || 0),
    doneCount: Number(row.done_count || 0),
    foundCount: Number(row.found_count || 0),
    notFoundCount: Number(row.not_found_count || 0),
    errorCount: Number(row.error_count || 0),
    duplicateCount: Number(row.duplicate_count || 0),
    invalidCount: Array.isArray(row.invalid_numbers) ? row.invalid_numbers.length : 0,
    hasWhatsapp: Array.isArray(row.has_whatsapp) ? row.has_whatsapp : [],
    noWhatsapp: Array.isArray(row.no_whatsapp) ? row.no_whatsapp : [],
    status: row.status,
    errorMessage: row.error_message,
    createdAt: row.created_at,
    updatedAt: row.updated_at,
  };
}

// ============================================================================
// Server Boot
// ============================================================================
async function boot() {
  await initDatabase();
  await waService.restoreSavedSessions();
  startSchedulers();

  // Resume any jobs left queued across restart
  const queuedUsers = await pool.query(`SELECT DISTINCT user_id FROM check_jobs WHERE status = 'queued'`);
  for (const r of queuedUsers.rows) {
    jobQueue.triggerUserWorker(Number(r.user_id));
  }

  app.listen(config.port, '0.0.0.0', () => {
    console.log(`[server] WhatsApp Utility Node.js API listening on port ${config.port}`);
  });
}

boot().catch((err) => {
  console.error('[server] Fatal startup error:', err);
  process.exit(1);
});

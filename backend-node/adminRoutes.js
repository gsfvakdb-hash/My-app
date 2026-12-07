'use strict';

const express = require('express');
const ExcelJS = require('exceljs');
const { pool, getAllSettings, setSetting, logActivity, getDhakaDateString } = require('./db');
const { sanitizeSpreadsheetCell, isSafeExternalUrl, normalizeUsername } = require('./security');
const { parseDurationToMs } = require('./durationParser');
const waService = require('./whatsappService');
const config = require('./config');

function createAdminRouter({ requireAuth, requireAdmin }) {
  const router = express.Router();
  router.use(requireAuth, requireAdmin);

  // 1. Dashboard summary cards + Admin WhatsApp status
  router.get('/dashboard', async (req, res) => {
    try {
      const today = getDhakaDateString();
      const [statsRes, premRes, histRes, settings] = await Promise.all([
        pool.query(
          `SELECT
             COUNT(*)::int AS total_users,
             COUNT(*) FILTER (WHERE is_banned = FALSE)::int AS active_users,
             COUNT(*) FILTER (WHERE is_banned = TRUE)::int AS banned_users,
             COUNT(*) FILTER (WHERE role IN ('admin', 'super_admin'))::int AS admin_count,
             COUNT(*) FILTER (WHERE (created_at AT TIME ZONE 'Asia/Dhaka')::date = $1::date)::int AS joined_today,
             COALESCE(SUM(CASE WHEN daily_check_date = $1::date THEN daily_check_count ELSE 0 END), 0)::int AS checks_today,
             COALESCE(SUM(total_check_count), 0)::bigint AS total_checks_all_time
           FROM users`,
          [today]
        ),
        pool.query(
          `SELECT COUNT(*)::int AS active_premium
             FROM premium_users
            WHERE is_active = TRUE AND expires_at > NOW()`
        ),
        pool.query(
          `SELECT COUNT(*)::int AS active_jobs
             FROM check_jobs
            WHERE status IN ('queued', 'running')`
        ),
        getAllSettings(),
      ]);

      const s = statsRes.rows[0];
      const adminWa = waService.getStatusSnapshot('admin');
      res.json({
        totalUsers: s.total_users,
        activeUsers: s.active_users,
        bannedUsers: s.banned_users,
        adminCount: s.admin_count,
        joinedToday: s.joined_today,
        checksToday: s.checks_today,
        totalChecksAllTime: Number(s.total_checks_all_time),
        activePremiumCount: premRes.rows[0].active_premium,
        activeJobsCount: histRes.rows[0].active_jobs,
        maintenanceMode: settings.maintenanceMode,
        appStatus: settings.maintenanceMode ? 'maintenance' : 'online',
        userWaMode: settings.userWaMode,
        pinMessage: settings.pinMessage,
        adminWhatsapp: adminWa,
        todayDhaka: today,
      });
    } catch (err) {
      res.status(500).json({ code: 'SERVER_ERROR', message: err.message });
    }
  });

  // 2. Detailed statistics (alias with extra breakdown)
  router.get('/statistics', async (req, res) => {
    try {
      const today = getDhakaDateString();
      const [statsRes, premRes, todayJobsRes, settings] = await Promise.all([
        pool.query(
          `SELECT
             COUNT(*)::int AS total_users,
             COUNT(*) FILTER (WHERE is_banned = FALSE)::int AS active_users,
             COUNT(*) FILTER (WHERE is_banned = TRUE)::int AS banned_users,
             COUNT(*) FILTER (WHERE (created_at AT TIME ZONE 'Asia/Dhaka')::date = $1::date)::int AS joined_today,
             COALESCE(SUM(CASE WHEN daily_check_date = $1::date THEN daily_check_count ELSE 0 END), 0)::int AS checks_today,
             COALESCE(SUM(total_check_count), 0)::bigint AS total_checks
           FROM users`,
          [today]
        ),
        pool.query(
          `SELECT COUNT(*)::int AS active_premium
             FROM premium_users
            WHERE is_active = TRUE AND expires_at > NOW()`
        ),
        pool.query(
          `SELECT
             COUNT(*)::int AS batches_today,
             COALESCE(SUM(found_count), 0)::int AS found_today,
             COALESCE(SUM(not_found_count), 0)::int AS not_found_today,
             COALESCE(SUM(error_count), 0)::int AS errors_today
           FROM check_history
          WHERE check_date = $1::date`,
          [today]
        ),
        getAllSettings(),
      ]);

      const s = statsRes.rows[0];
      const tj = todayJobsRes.rows[0];
      res.json({
        totalUsers: s.total_users,
        activeUsers: s.active_users,
        bannedUsers: s.banned_users,
        joinedToday: s.joined_today,
        checksToday: s.checks_today,
        totalChecksAllTime: Number(s.total_checks),
        activePremiumCount: premRes.rows[0].active_premium,
        batchesToday: tj.batches_today,
        foundToday: tj.found_today,
        notFoundToday: tj.not_found_today,
        errorsToday: tj.errors_today,
        maintenanceMode: settings.maintenanceMode,
        userWaMode: settings.userWaMode,
        adminWhatsapp: waService.getStatusSnapshot('admin'),
        todayDhaka: today,
      });
    } catch (err) {
      res.status(500).json({ code: 'SERVER_ERROR', message: err.message });
    }
  });

  // 3. All users (with optional filter & search)
  router.get('/users', async (req, res) => {
    try {
      const q = String(req.query.q || '').trim();
      const filter = String(req.query.filter || 'all').trim().toLowerCase();
      const today = getDhakaDateString();

      const conditions = [];
      const params = [today];
      let idx = 2;

      if (filter === 'banned') {
        conditions.push('u.is_banned = TRUE');
      } else if (filter === 'active') {
        conditions.push('u.is_banned = FALSE');
      } else if (filter === 'admin') {
        conditions.push(`u.role IN ('admin', 'super_admin')`);
      }

      if (q) {
        const numericId = /^\d+$/.test(q) ? Number.parseInt(q, 10) : -1;
        conditions.push(
          `(u.id = $${idx} OR LOWER(u.username) LIKE $${idx + 1} OR LOWER(COALESCE(u.email, '')) LIKE $${idx + 1} OR LOWER(u.full_name) LIKE $${idx + 1})`
        );
        params.push(numericId, `%${q.toLowerCase()}%`);
        idx += 2;
      }

      const whereSql = conditions.length > 0 ? `WHERE ${conditions.join(' AND ')}` : '';
      const { rows } = await pool.query(
        `SELECT u.id, u.full_name, u.username, u.email, u.role, u.is_banned, u.ban_reason,
                u.language, u.total_check_count,
                CASE WHEN u.daily_check_date = $1::date THEN u.daily_check_count ELSE 0 END AS checks_today,
                u.wa_connected, u.wa_phone, u.created_at, u.last_login_at,
                (p.id IS NOT NULL AND p.is_active = TRUE AND p.expires_at > NOW()) AS is_premium,
                p.expires_at AS premium_expires_at,
                p.daily_limit AS premium_daily_limit
           FROM users u
           LEFT JOIN premium_users p ON p.user_id = u.id
           ${whereSql}
          ORDER BY u.id DESC
          LIMIT 500`,
        params
      );

      res.json({
        users: rows.map((r) => ({
          id: Number(r.id),
          fullName: r.full_name,
          username: r.username,
          email: r.email || null,
          role: r.role,
          isBanned: r.is_banned,
          banReason: r.ban_reason,
          status: r.is_banned ? 'banned' : 'active',
          language: r.language,
          checksToday: Number(r.checks_today || 0),
          totalChecks: Number(r.total_check_count || 0),
          waConnected: r.wa_connected,
          waPhone: r.wa_phone,
          isPremium: Boolean(r.is_premium),
          premiumExpiresAt: r.is_premium ? r.premium_expires_at : null,
          premiumDailyLimit: r.is_premium ? Number(r.premium_daily_limit) : null,
          joinedAt: r.created_at,
          lastLoginAt: r.last_login_at,
        })),
      });
    } catch (err) {
      res.status(500).json({ code: 'SERVER_ERROR', message: err.message });
    }
  });

  // 4. Export all users to Excel (.xlsx)
  router.get('/users/export', async (req, res) => {
    try {
      const today = getDhakaDateString();
      const { rows } = await pool.query(
        `SELECT u.id, u.full_name, u.username, u.email, u.role, u.is_banned, u.language,
                CASE WHEN u.daily_check_date = $1::date THEN u.daily_check_count ELSE 0 END AS checks_today,
                u.total_check_count, u.wa_connected, u.wa_phone, u.created_at,
                (p.id IS NOT NULL AND p.is_active = TRUE AND p.expires_at > NOW()) AS is_premium,
                p.expires_at AS premium_expires_at,
                p.daily_limit AS premium_daily_limit
           FROM users u
           LEFT JOIN premium_users p ON p.user_id = u.id
          ORDER BY u.id ASC`,
        [today]
      );

      const wb = new ExcelJS.Workbook();
      const sheet = wb.addWorksheet('Users');
      sheet.columns = [
        { header: 'ID', key: 'id', width: 10 },
        { header: 'Full Name', key: 'fullName', width: 24 },
        { header: 'Username', key: 'username', width: 20 },
        { header: 'Email', key: 'email', width: 28 },
        { header: 'Role', key: 'role', width: 14 },
        { header: 'Status', key: 'status', width: 12 },
        { header: 'Premium', key: 'premium', width: 12 },
        { header: 'Premium Expires', key: 'expires', width: 24 },
        { header: 'Premium Limit', key: 'premLimit', width: 15 },
        { header: 'Checks Today', key: 'today', width: 14 },
        { header: 'Total Checks', key: 'total', width: 14 },
        { header: 'WA Connected', key: 'wa', width: 14 },
        { header: 'Language', key: 'lang', width: 10 },
        { header: 'Joined At (UTC)', key: 'joined', width: 24 },
      ];
      sheet.getRow(1).font = { bold: true };

      for (const r of rows) {
        sheet.addRow({
          id: Number(r.id),
          fullName: sanitizeSpreadsheetCell(r.full_name),
          username: sanitizeSpreadsheetCell(r.username),
          email: sanitizeSpreadsheetCell(r.email || ''),
          role: r.role,
          status: r.is_banned ? 'Banned' : 'Active',
          premium: r.is_premium ? 'Yes' : 'No',
          expires: r.is_premium && r.premium_expires_at ? new Date(r.premium_expires_at).toISOString() : '',
          premLimit: r.is_premium ? (r.premium_daily_limit === 0 ? 'Unlimited' : Number(r.premium_daily_limit)) : '',
          today: Number(r.checks_today || 0),
          total: Number(r.total_check_count || 0),
          wa: r.wa_connected ? 'Yes' : 'No',
          lang: r.language,
          joined: r.created_at ? new Date(r.created_at).toISOString() : '',
        });
      }

      await logActivity(req.user.id, 'EXPORT_USERS_XLSX', null, { count: rows.length });

      res.setHeader(
        'Content-Type',
        'application/vnd.openxmlformats-officedocument.spreadsheetml.sheet'
      );
      res.setHeader(
        'Content-Disposition',
        `attachment; filename="users_export_${today}.xlsx"`
      );
      await wb.xlsx.write(res);
      res.end();
    } catch (err) {
      res.status(500).json({ code: 'SERVER_ERROR', message: err.message });
    }
  });

  // 5. Full User Detail (profile, premium status, today & total checks, last 5 history)
  router.get('/users/:id', async (req, res) => {
    try {
      const targetId = Number.parseInt(req.params.id, 10);
      if (!Number.isInteger(targetId) || targetId <= 0) {
        return res.status(400).json({ code: 'INVALID_ID', message: 'Invalid user ID.' });
      }
      const today = getDhakaDateString();
      const [userRes, premRes, histRes] = await Promise.all([
        pool.query(
          `SELECT id, full_name, username, email, role, is_banned, ban_reason, banned_at,
                  language, total_check_count, wa_connected, wa_phone, created_at, last_login_at,
                  CASE WHEN daily_check_date = $2::date THEN daily_check_count ELSE 0 END AS checks_today
             FROM users WHERE id = $1`,
          [targetId, today]
        ),
        pool.query(
          `SELECT expires_at, daily_limit, duration_label, is_active, created_at
             FROM premium_users WHERE user_id = $1 LIMIT 1`,
          [targetId]
        ),
        pool.query(
          `SELECT id, source_type, file_name, total_count, found_count, not_found_count,
                  error_count, status, check_date, created_at, finished_at
             FROM check_history
            WHERE user_id = $1
            ORDER BY created_at DESC
            LIMIT 5`,
          [targetId]
        ),
      ]);

      if (userRes.rowCount === 0) {
        return res.status(404).json({ code: 'USER_NOT_FOUND', message: 'User not found.' });
      }
      const u = userRes.rows[0];
      const p = premRes.rows[0] || null;
      const isPremActive = Boolean(p && p.is_active && new Date(p.expires_at) > new Date());

      res.json({
        user: {
          id: Number(u.id),
          fullName: u.full_name,
          username: u.username,
          email: u.email || null,
          role: u.role,
          isBanned: u.is_banned,
          banReason: u.ban_reason,
          bannedAt: u.banned_at,
          status: u.is_banned ? 'banned' : 'active',
          language: u.language,
          checksToday: Number(u.checks_today || 0),
          totalChecks: Number(u.total_check_count || 0),
          waConnected: u.wa_connected,
          waPhone: u.wa_phone,
          isPremium: isPremActive,
          premiumExpiresAt: isPremActive ? p.expires_at : null,
          premiumDailyLimit: isPremActive ? Number(p.daily_limit) : null,
          premiumDurationLabel: isPremActive ? p.duration_label : null,
          joinedAt: u.created_at,
          lastLoginAt: u.last_login_at,
        },
        recentHistory: histRes.rows.map((h) => ({
          id: Number(h.id),
          sourceType: h.source_type,
          fileName: h.file_name,
          totalCount: Number(h.total_count),
          foundCount: Number(h.found_count),
          notFoundCount: Number(h.not_found_count),
          errorCount: Number(h.error_count),
          status: h.status,
          checkDate: h.check_date,
          createdAt: h.created_at,
          finishedAt: h.finished_at,
        })),
      });
    } catch (err) {
      res.status(500).json({ code: 'SERVER_ERROR', message: err.message });
    }
  });

  // 6. Top 10 users leaderboard
  router.get('/top-users', async (req, res) => {
    try {
      const today = getDhakaDateString();
      const { rows } = await pool.query(
        `SELECT u.id, u.full_name, u.username, u.role, u.total_check_count,
                CASE WHEN u.daily_check_date = $1::date THEN u.daily_check_count ELSE 0 END AS checks_today,
                (p.id IS NOT NULL AND p.is_active = TRUE AND p.expires_at > NOW()) AS is_premium
           FROM users u
           LEFT JOIN premium_users p ON p.user_id = u.id
          ORDER BY u.total_check_count DESC, checks_today DESC, u.id ASC
          LIMIT 10`,
        [today]
      );
      res.json({
        topUsers: rows.map((r, index) => ({
          rank: index + 1,
          id: Number(r.id),
          fullName: r.full_name,
          username: r.username,
          role: r.role,
          checksToday: Number(r.checks_today || 0),
          totalChecks: Number(r.total_check_count || 0),
          isPremium: Boolean(r.is_premium),
        })),
      });
    } catch (err) {
      res.status(500).json({ code: 'SERVER_ERROR', message: err.message });
    }
  });

  // 7. Recent 20 check history
  router.get('/check-history', async (req, res) => {
    try {
      const { rows } = await pool.query(
        `SELECT h.id, h.user_id, u.full_name, u.username, h.source_type, h.file_name,
                h.total_count, h.found_count, h.not_found_count, h.error_count,
                h.status, h.check_date, h.created_at, h.finished_at
           FROM check_history h
           JOIN users u ON u.id = h.user_id
          ORDER BY h.created_at DESC
          LIMIT 20`
      );
      res.json({
        history: rows.map((h) => ({
          id: Number(h.id),
          userId: Number(h.user_id),
          fullName: h.full_name,
          username: h.username,
          sourceType: h.source_type,
          fileName: h.file_name,
          totalCount: Number(h.total_count),
          foundCount: Number(h.found_count),
          notFoundCount: Number(h.not_found_count),
          errorCount: Number(h.error_count),
          status: h.status,
          checkDate: h.check_date,
          createdAt: h.created_at,
          finishedAt: h.finished_at,
        })),
      });
    } catch (err) {
      res.status(500).json({ code: 'SERVER_ERROR', message: err.message });
    }
  });

  // 8. Ban / Unban user
  router.post('/users/ban', async (req, res) => {
    try {
      const identifier = String(req.body.userId ?? req.body.username ?? '').trim();
      const reason = String(req.body.reason || 'Banned by administrator').trim().slice(0, 300);
      if (!identifier) {
        return res.status(400).json({ code: 'INVALID_INPUT', message: 'Provide user ID or username.' });
      }
      const target = await findUserByIdOrUsername(identifier);
      if (!target) return res.status(404).json({ code: 'USER_NOT_FOUND', message: 'User not found.' });
      if (target.role === 'super_admin') {
        return res.status(403).json({ code: 'PROTECTED_ROLE', message: 'Cannot ban super_admin.' });
      }
      if (target.role === 'admin' && req.user.role !== 'super_admin') {
        return res.status(403).json({ code: 'FORBIDDEN', message: 'Only super_admin can ban an admin.' });
      }
      await pool.query(
        `UPDATE users SET is_banned = TRUE, ban_reason = $2, banned_at = NOW(), updated_at = NOW() WHERE id = $1`,
        [target.id, reason]
      );
      await pool.query(`UPDATE refresh_tokens SET revoked_at = NOW() WHERE user_id = $1 AND revoked_at IS NULL`, [
        target.id,
      ]);
      await logActivity(req.user.id, 'BAN_USER', target.id, { username: target.username, reason });
      res.json({ ok: true, message: `User @${target.username} banned.` });
    } catch (err) {
      res.status(500).json({ code: 'SERVER_ERROR', message: err.message });
    }
  });

  router.post('/users/unban', async (req, res) => {
    try {
      const identifier = String(req.body.userId ?? req.body.username ?? '').trim();
      if (!identifier) {
        return res.status(400).json({ code: 'INVALID_INPUT', message: 'Provide user ID or username.' });
      }
      const target = await findUserByIdOrUsername(identifier);
      if (!target) return res.status(404).json({ code: 'USER_NOT_FOUND', message: 'User not found.' });
      await pool.query(
        `UPDATE users SET is_banned = FALSE, ban_reason = NULL, banned_at = NULL, updated_at = NOW() WHERE id = $1`,
        [target.id]
      );
      await logActivity(req.user.id, 'UNBAN_USER', target.id, { username: target.username });
      res.json({ ok: true, message: `User @${target.username} unbanned.` });
    } catch (err) {
      res.status(500).json({ code: 'SERVER_ERROR', message: err.message });
    }
  });

  // 9. Message to specific user
  router.post('/users/message', async (req, res) => {
    try {
      const identifier = String(req.body.userId ?? req.body.username ?? '').trim();
      const title = String(req.body.title || 'Message from Admin').trim().slice(0, 160);
      const message = String(req.body.message || '').trim().slice(0, 2000);
      if (!identifier || !message) {
        return res.status(400).json({ code: 'INVALID_INPUT', message: 'User and message are required.' });
      }
      const target = await findUserByIdOrUsername(identifier);
      if (!target) return res.status(404).json({ code: 'USER_NOT_FOUND', message: 'User not found.' });
      await pool.query(
        `INSERT INTO user_notifications (user_id, sender_id, category, title, message)
         VALUES ($1, $2, 'direct', $3, $4)`,
        [target.id, req.user.id, title, message]
      );
      await logActivity(req.user.id, 'DIRECT_MESSAGE', target.id, { username: target.username, title });
      res.json({ ok: true, message: `Message delivered to @${target.username}.` });
    } catch (err) {
      res.status(500).json({ code: 'SERVER_ERROR', message: err.message });
    }
  });

  // 10. Instant broadcast (text + optional safe mediaUrl)
  router.post('/broadcast', async (req, res) => {
    try {
      const title = String(req.body.title || 'Announcement').trim().slice(0, 160);
      const message = String(req.body.message || '').trim().slice(0, 3000);
      const mediaUrl = String(req.body.mediaUrl || '').trim();
      if (!message) {
        return res.status(400).json({ code: 'INVALID_INPUT', message: 'Broadcast message is required.' });
      }
      if (mediaUrl && !isSafeExternalUrl(mediaUrl)) {
        return res.status(400).json({ code: 'INVALID_URL', message: 'Media URL must be a valid public http/https URL.' });
      }

      const usersRes = await pool.query(`SELECT id FROM users WHERE is_banned = FALSE`);
      const client = await pool.connect();
      try {
        await client.query('BEGIN');
        for (const u of usersRes.rows) {
          await client.query(
            `INSERT INTO user_notifications (user_id, sender_id, category, title, message, media_url)
             VALUES ($1, $2, 'broadcast', $3, $4, $5)`,
            [u.id, req.user.id, title, message, mediaUrl || null]
          );
        }
        await client.query('COMMIT');
      } catch (err) {
        await client.query('ROLLBACK');
        throw err;
      } finally {
        client.release();
      }

      await logActivity(req.user.id, 'INSTANT_BROADCAST', null, {
        title,
        recipients: usersRes.rowCount,
      });
      res.json({
        ok: true,
        recipientCount: usersRes.rowCount,
        message: `Broadcast sent to ${usersRes.rowCount} active user(s).`,
      });
    } catch (err) {
      res.status(500).json({ code: 'SERVER_ERROR', message: err.message });
    }
  });

  // 11. Scheduled Broadcasts (list, create, cancel)
  router.get('/scheduled-broadcasts', async (req, res) => {
    try {
      const { rows } = await pool.query(
        `SELECT s.*, u.username AS creator_username
           FROM scheduled_broadcasts s
           LEFT JOIN users u ON u.id = s.created_by
          ORDER BY s.scheduled_for DESC
          LIMIT 50`
      );
      res.json({
        broadcasts: rows.map((r) => ({
          id: Number(r.id),
          title: r.title,
          message: r.message,
          mediaUrl: r.media_url,
          scheduledFor: r.scheduled_for,
          status: r.status,
          recipientCount: Number(r.recipient_count || 0),
          creatorUsername: r.creator_username,
          sentAt: r.sent_at,
          createdAt: r.created_at,
        })),
      });
    } catch (err) {
      res.status(500).json({ code: 'SERVER_ERROR', message: err.message });
    }
  });

  router.post('/scheduled-broadcasts', async (req, res) => {
    try {
      const title = String(req.body.title || 'Scheduled Announcement').trim().slice(0, 160);
      const message = String(req.body.message || '').trim().slice(0, 3000);
      const mediaUrl = String(req.body.mediaUrl || '').trim();
      const rawTime = String(req.body.scheduledFor || '').trim();

      if (!message || !rawTime) {
        return res.status(400).json({
          code: 'INVALID_INPUT',
          message: 'Message and scheduled time (YYYY-MM-DD HH:MM) are required.',
        });
      }
      if (mediaUrl && !isSafeExternalUrl(mediaUrl)) {
        return res.status(400).json({ code: 'INVALID_URL', message: 'Invalid public media URL.' });
      }

      // Accept "YYYY-MM-DD HH:MM" interpreted in Asia/Dhaka (+06:00) or full ISO string
      let parsedDate;
      if (/^\d{4}-\d{2}-\d{2}\s+\d{2}:\d{2}(:\d{2})?$/.test(rawTime)) {
        const normalized = rawTime.replace(/\s+/, 'T');
        const withSec = normalized.length === 16 ? `${normalized}:00` : normalized;
        parsedDate = new Date(`${withSec}+06:00`);
      } else {
        parsedDate = new Date(rawTime);
      }

      if (Number.isNaN(parsedDate.getTime())) {
        return res.status(400).json({
          code: 'INVALID_TIME',
          message: 'Use format YYYY-MM-DD HH:MM (Asia/Dhaka time).',
        });
      }

      const { rows } = await pool.query(
        `INSERT INTO scheduled_broadcasts (created_by, title, message, media_url, scheduled_for)
         VALUES ($1, $2, $3, $4, $5)
         RETURNING *`,
        [req.user.id, title, message, mediaUrl || null, parsedDate.toISOString()]
      );
      await logActivity(req.user.id, 'SCHEDULE_BROADCAST', null, {
        broadcastId: Number(rows[0].id),
        scheduledFor: parsedDate.toISOString(),
      });
      res.status(201).json({ ok: true, id: Number(rows[0].id), scheduledFor: parsedDate.toISOString() });
    } catch (err) {
      res.status(500).json({ code: 'SERVER_ERROR', message: err.message });
    }
  });

  router.post('/scheduled-broadcasts/:id/cancel', async (req, res) => {
    try {
      const id = Number.parseInt(req.params.id, 10);
      if (!Number.isInteger(id)) return res.status(400).json({ code: 'INVALID_ID', message: 'Invalid ID.' });
      await pool.query(
        `UPDATE scheduled_broadcasts SET status = 'cancelled' WHERE id = $1 AND status = 'pending'`,
        [id]
      );
      await logActivity(req.user.id, 'CANCEL_SCHEDULED_BROADCAST', null, { broadcastId: id });
      res.json({ ok: true });
    } catch (err) {
      res.status(500).json({ code: 'SERVER_ERROR', message: err.message });
    }
  });

  // 12. App Settings (get + update all or partial)
  router.get('/settings', async (req, res) => {
    try {
      const settings = await getAllSettings();
      res.json(settings);
    } catch (err) {
      res.status(500).json({ code: 'SERVER_ERROR', message: err.message });
    }
  });

  router.put('/settings', async (req, res) => {
    try {
      const body = req.body || {};
      const updated = {};

      if (body.delaySeconds !== undefined) {
        const d = Number.parseFloat(String(body.delaySeconds));
        if (!Number.isFinite(d) || d < config.limits.minDelaySeconds || d > config.limits.maxDelaySeconds) {
          return res.status(400).json({
            code: 'INVALID_DELAY',
            message: 'Delay must be between 0.5 and 30 seconds.',
          });
        }
        await setSetting('delay_seconds', d.toFixed(1), req.user.id);
        updated.delaySeconds = d;
      }

      if (body.dailyCheckLimit !== undefined) {
        const lim = Number.parseInt(String(body.dailyCheckLimit), 10);
        if (!Number.isInteger(lim) || lim < 0 || lim > 1000000) {
          return res.status(400).json({
            code: 'INVALID_LIMIT',
            message: 'Daily check limit must be 0 (unlimited) or a positive integer.',
          });
        }
        await setSetting('daily_check_limit', String(lim), req.user.id);
        updated.dailyCheckLimit = lim;
      }

      if (body.welcomeMessage !== undefined) {
        const msg = String(body.welcomeMessage).trim().slice(0, 1000);
        await setSetting('welcome_message', msg, req.user.id);
        updated.welcomeMessage = msg;
      }

      if (body.pinMessage !== undefined) {
        const pin = String(body.pinMessage).trim().slice(0, 600);
        await setSetting('pin_message', pin, req.user.id);
        updated.pinMessage = pin;
      }

      if (body.userWaMode !== undefined) {
        const mode = Boolean(body.userWaMode);
        await setSetting('user_wa_mode', String(mode), req.user.id);
        updated.userWaMode = mode;
      }

      if (body.maintenanceMode !== undefined) {
        const maint = Boolean(body.maintenanceMode);
        await setSetting('maintenance_mode', String(maint), req.user.id);
        updated.maintenanceMode = maint;
      }

      if (body.dailyReportHour !== undefined) {
        const hr = Number.parseInt(String(body.dailyReportHour), 10);
        if (!Number.isInteger(hr) || hr < 0 || hr > 23) {
          return res.status(400).json({
            code: 'INVALID_HOUR',
            message: 'Daily report hour must be between 0 and 23.',
          });
        }
        await setSetting('daily_report_hour', String(hr), req.user.id);
        updated.dailyReportHour = hr;
      }

      await logActivity(req.user.id, 'UPDATE_SETTINGS', null, updated);
      const fresh = await getAllSettings();
      res.json(fresh);
    } catch (err) {
      res.status(500).json({ code: 'SERVER_ERROR', message: err.message });
    }
  });

  // 13. Admin Management (add / remove — super_admin protected!)
  router.get('/admins', async (req, res) => {
    try {
      const { rows } = await pool.query(
        `SELECT id, full_name, username, role, is_banned, created_at, last_login_at
           FROM users
          WHERE role IN ('admin', 'super_admin')
          ORDER BY CASE WHEN role = 'super_admin' THEN 0 ELSE 1 END, id ASC`
      );
      res.json({
        admins: rows.map((r) => ({
          id: Number(r.id),
          fullName: r.full_name,
          username: r.username,
          role: r.role,
          isBanned: r.is_banned,
          joinedAt: r.created_at,
          lastLoginAt: r.last_login_at,
        })),
      });
    } catch (err) {
      res.status(500).json({ code: 'SERVER_ERROR', message: err.message });
    }
  });

  router.post('/admins/add', async (req, res) => {
    try {
      const identifier = String(req.body.userId ?? req.body.username ?? '').trim();
      if (!identifier) {
        return res.status(400).json({ code: 'INVALID_INPUT', message: 'Provide user ID or username.' });
      }
      const target = await findUserByIdOrUsername(identifier);
      if (!target) return res.status(404).json({ code: 'USER_NOT_FOUND', message: 'User not found.' });
      if (target.role === 'super_admin') {
        return res.json({ ok: true, message: `@${target.username} is already super_admin.` });
      }
      await pool.query(
        `UPDATE users SET role = 'admin', is_banned = FALSE, updated_at = NOW() WHERE id = $1`,
        [target.id]
      );
      await logActivity(req.user.id, 'ADD_ADMIN', target.id, { username: target.username });
      res.json({ ok: true, message: `@${target.username} promoted to admin.` });
    } catch (err) {
      res.status(500).json({ code: 'SERVER_ERROR', message: err.message });
    }
  });

  router.post('/admins/remove', async (req, res) => {
    try {
      const identifier = String(req.body.userId ?? req.body.username ?? '').trim();
      if (!identifier) {
        return res.status(400).json({ code: 'INVALID_INPUT', message: 'Provide user ID or username.' });
      }
      const target = await findUserByIdOrUsername(identifier);
      if (!target) return res.status(404).json({ code: 'USER_NOT_FOUND', message: 'User not found.' });
      if (target.role === 'super_admin') {
        return res.status(403).json({
          code: 'SUPER_ADMIN_PROTECTED',
          message: 'super_admin cannot be removed.',
        });
      }
      await pool.query(`UPDATE users SET role = 'user', updated_at = NOW() WHERE id = $1`, [target.id]);
      await logActivity(req.user.id, 'REMOVE_ADMIN', target.id, { username: target.username });
      res.json({ ok: true, message: `@${target.username} demoted to regular user.` });
    } catch (err) {
      res.status(500).json({ code: 'SERVER_ERROR', message: err.message });
    }
  });

  // 14. Premium Users (list, add with duration string, remove)
  router.get('/premium', async (req, res) => {
    try {
      const { rows } = await pool.query(
        `SELECT p.id, p.user_id, u.full_name, u.username, p.expires_at, p.daily_limit,
                p.duration_label, p.is_active, p.notified_expired, p.created_at
           FROM premium_users p
           JOIN users u ON u.id = p.user_id
          ORDER BY p.is_active DESC, p.expires_at DESC
          LIMIT 200`
      );
      res.json({
        premiumUsers: rows.map((r) => ({
          id: Number(r.id),
          userId: Number(r.user_id),
          fullName: r.full_name,
          username: r.username,
          expiresAt: r.expires_at,
          dailyLimit: Number(r.daily_limit),
          durationLabel: r.duration_label,
          isActive: Boolean(r.is_active && new Date(r.expires_at) > new Date()),
          notifiedExpired: Boolean(r.notified_expired),
          createdAt: r.created_at,
        })),
      });
    } catch (err) {
      res.status(500).json({ code: 'SERVER_ERROR', message: err.message });
    }
  });

  router.post('/premium/add', async (req, res) => {
    try {
      const identifier = String(req.body.userId ?? req.body.username ?? '').trim();
      const duration = String(req.body.duration || '').trim();
      const dailyLimit = Number.parseInt(String(req.body.dailyLimit ?? 0), 10);

      if (!identifier || !duration) {
        return res.status(400).json({
          code: 'INVALID_INPUT',
          message: 'User ID/username and duration (e.g. 1m, 30d, 1m 15d, 2h 30s) are required.',
        });
      }
      if (!Number.isInteger(dailyLimit) || dailyLimit < 0) {
        return res.status(400).json({
          code: 'INVALID_LIMIT',
          message: 'Daily limit must be 0 (unlimited) or a positive integer.',
        });
      }
      const durationMs = parseDurationToMs(duration);
      if (!durationMs) {
        return res.status(400).json({
          code: 'INVALID_DURATION',
          message: 'Invalid duration format. Examples: 1m, 30d, 1m 15d, 2h 30s.',
        });
      }

      const target = await findUserByIdOrUsername(identifier);
      if (!target) return res.status(404).json({ code: 'USER_NOT_FOUND', message: 'User not found.' });

      const expiresAt = new Date(Date.now() + durationMs);
      await pool.query(
        `INSERT INTO premium_users
           (user_id, expires_at, daily_limit, duration_label, is_active, notified_expiring, notified_expired, granted_by, updated_at)
         VALUES ($1, $2, $3, $4, TRUE, FALSE, FALSE, $5, NOW())
         ON CONFLICT (user_id) DO UPDATE
           SET expires_at = EXCLUDED.expires_at,
               daily_limit = EXCLUDED.daily_limit,
               duration_label = EXCLUDED.duration_label,
               is_active = TRUE,
               notified_expiring = FALSE,
               notified_expired = FALSE,
               granted_by = EXCLUDED.granted_by,
               updated_at = NOW()`,
        [target.id, expiresAt.toISOString(), dailyLimit, duration.slice(0, 64), req.user.id]
      );

      await pool.query(
        `INSERT INTO user_notifications (user_id, sender_id, category, title, message)
         VALUES ($1, $2, 'system', $3, $4)`,
        [
          target.id,
          req.user.id,
          'Premium Activated',
          `You have been upgraded to Premium (${duration}) with daily limit: ${
            dailyLimit === 0 ? 'Unlimited' : dailyLimit
          }.`,
        ]
      );

      await logActivity(req.user.id, 'ADD_PREMIUM', target.id, {
        username: target.username,
        duration,
        dailyLimit,
        expiresAt: expiresAt.toISOString(),
      });

      res.json({
        ok: true,
        expiresAt: expiresAt.toISOString(),
        message: `Premium granted to @${target.username} for ${duration}.`,
      });
    } catch (err) {
      res.status(500).json({ code: 'SERVER_ERROR', message: err.message });
    }
  });

  router.post('/premium/remove', async (req, res) => {
    try {
      const identifier = String(req.body.userId ?? req.body.username ?? '').trim();
      if (!identifier) {
        return res.status(400).json({ code: 'INVALID_INPUT', message: 'Provide user ID or username.' });
      }
      const target = await findUserByIdOrUsername(identifier);
      if (!target) return res.status(404).json({ code: 'USER_NOT_FOUND', message: 'User not found.' });

      await pool.query(`DELETE FROM premium_users WHERE user_id = $1`, [target.id]);
      await logActivity(req.user.id, 'REMOVE_PREMIUM', target.id, { username: target.username });
      res.json({ ok: true, message: `Premium removed from @${target.username}.` });
    } catch (err) {
      res.status(500).json({ code: 'SERVER_ERROR', message: err.message });
    }
  });

  // 15. Admin Activity Logs
  router.get('/activity-logs', async (req, res) => {
    try {
      const { rows } = await pool.query(
        `SELECT l.id, l.action, l.details, l.created_at,
                a.username AS actor_username,
                t.username AS target_username
           FROM activity_logs l
           LEFT JOIN users a ON a.id = l.actor_id
           LEFT JOIN users t ON t.id = l.target_user_id
          ORDER BY l.created_at DESC
          LIMIT 50`
      );
      res.json({
        logs: rows.map((r) => ({
          id: Number(r.id),
          action: r.action,
          actorUsername: r.actor_username || 'system',
          targetUsername: r.target_username || null,
          details: r.details || {},
          createdAt: r.created_at,
        })),
      });
    } catch (err) {
      res.status(500).json({ code: 'SERVER_ERROR', message: err.message });
    }
  });

  // 16. Admin's own WhatsApp session controls
  router.get('/whatsapp/status', (req, res) => {
    res.json(waService.getStatusSnapshot('admin'));
  });

  router.post('/whatsapp/connect/qr', async (req, res) => {
    try {
      const forceFresh = Boolean(req.body?.forceFresh);
      const snapshot = await waService.startSession('admin', { mode: 'qr', forceFresh });
      await logActivity(req.user.id, 'ADMIN_WA_QR_REQUEST', null, {});
      res.json(snapshot);
    } catch (err) {
      res.status(500).json({ code: 'WA_ERROR', message: err.message });
    }
  });

  router.post('/whatsapp/connect/pair', async (req, res) => {
    try {
      const phoneNumber = String(req.body?.phoneNumber || '').trim();
      if (!phoneNumber) {
        return res.status(400).json({ code: 'INVALID_PHONE', message: 'Phone number with country code is required.' });
      }
      const snapshot = await waService.startSession('admin', {
        mode: 'pairing',
        phoneNumber,
        forceFresh: true,
      });
      await logActivity(req.user.id, 'ADMIN_WA_PAIR_REQUEST', null, {});
      res.json(snapshot);
    } catch (err) {
      res.status(400).json({ code: 'WA_PAIR_ERROR', message: err.message });
    }
  });

  router.post('/whatsapp/disconnect', async (req, res) => {
    try {
      const snapshot = await waService.disconnectSession('admin');
      await logActivity(req.user.id, 'ADMIN_WA_DISCONNECT', null, {});
      res.json(snapshot);
    } catch (err) {
      res.status(500).json({ code: 'WA_ERROR', message: err.message });
    }
  });

  return router;
}

async function findUserByIdOrUsername(identifier) {
  if (/^\d+$/.test(identifier)) {
    const id = Number.parseInt(identifier, 10);
    const r = await pool.query(`SELECT id, full_name, username, email, role, is_banned FROM users WHERE id = $1`, [id]);
    if (r.rowCount > 0) return r.rows[0];
  }
  const lowered = identifier.trim().toLowerCase();
  if (lowered.includes('@') && !lowered.startsWith('@')) {
    const r = await pool.query(
      `SELECT id, full_name, username, email, role, is_banned FROM users WHERE LOWER(email) = $1 LIMIT 1`,
      [lowered]
    );
    if (r.rowCount > 0) return r.rows[0];
  }
  const uname = normalizeUsername(identifier.replace(/^@/, ''));
  const r = await pool.query(`SELECT id, full_name, username, email, role, is_banned FROM users WHERE username = $1`, [
    uname,
  ]);
  return r.rows[0] || null;
}

module.exports = { createAdminRouter };

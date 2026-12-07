'use strict';

const { pool, getAllSettings, setSetting, logActivity, getDhakaDateString, getDhakaHour } = require('./db');
const waService = require('./whatsappService');

/**
 * Checks expired premium subscriptions every 10 minutes and notifies
 * both the affected user and all admins via user_notifications.
 */
async function checkExpiredPremiumUsers() {
  try {
    const expiredRes = await pool.query(
      `SELECT p.id, p.user_id, p.expires_at, p.daily_limit, u.full_name, u.username
         FROM premium_users p
         JOIN users u ON u.id = p.user_id
        WHERE p.is_active = TRUE
          AND p.expires_at <= NOW()
          AND p.notified_expired = FALSE`
    );

    if (expiredRes.rowCount === 0) return;

    const adminsRes = await pool.query(
      `SELECT id FROM users WHERE role IN ('admin', 'super_admin') AND is_banned = FALSE`
    );
    const adminIds = adminsRes.rows.map((r) => r.id);

    for (const row of expiredRes.rows) {
      await pool.query(
        `UPDATE premium_users
            SET is_active = FALSE,
                notified_expired = TRUE,
                updated_at = NOW()
          WHERE id = $1`,
        [row.id]
      );

      // Notify the user
      await pool.query(
        `INSERT INTO user_notifications (user_id, category, title, message)
         VALUES ($1, 'premium_expired', $2, $3)`,
        [
          row.user_id,
          'Premium Plan Expired',
          'Your Premium subscription has expired and your account returned to the standard daily limit. Contact an admin to renew.',
        ]
      );

      // Notify every admin
      for (const adminId of adminIds) {
        await pool.query(
          `INSERT INTO user_notifications (user_id, category, title, message)
           VALUES ($1, 'premium_expired', $2, $3)`,
          [
            adminId,
            'User Premium Expired',
            `Premium plan expired for ${row.full_name} (@${row.username}, ID: ${row.user_id}).`,
          ]
        );
      }

      await logActivity(null, 'PREMIUM_AUTO_EXPIRED', row.user_id, {
        username: row.username,
        expiredAt: row.expires_at,
      });
    }

    console.log(`[scheduler] Processed ${expiredRes.rowCount} expired premium subscription(s).`);
  } catch (err) {
    console.error('[scheduler] Premium expiry check error:', err.message);
  }
}

/**
 * Checks pending scheduled broadcasts every 60 seconds and delivers due messages.
 */
async function dispatchScheduledBroadcasts() {
  try {
    const dueRes = await pool.query(
      `SELECT *
         FROM scheduled_broadcasts
        WHERE status = 'pending'
          AND scheduled_for <= NOW()
        ORDER BY scheduled_for ASC`
    );
    if (dueRes.rowCount === 0) return;

    const usersRes = await pool.query(`SELECT id FROM users WHERE is_banned = FALSE`);
    const userIds = usersRes.rows.map((r) => r.id);

    for (const bc of dueRes.rows) {
      const client = await pool.connect();
      try {
        await client.query('BEGIN');
        for (const uid of userIds) {
          await client.query(
            `INSERT INTO user_notifications (user_id, sender_id, category, title, message, media_url)
             VALUES ($1, $2, 'scheduled_broadcast', $3, $4, $5)`,
            [uid, bc.created_by, bc.title || 'Announcement', bc.message, bc.media_url || null]
          );
        }
        await client.query(
          `UPDATE scheduled_broadcasts
              SET status = 'sent',
                  recipient_count = $2,
                  sent_at = NOW()
            WHERE id = $1`,
          [bc.id, userIds.length]
        );
        await client.query('COMMIT');
        await logActivity(bc.created_by, 'SCHEDULED_BROADCAST_SENT', null, {
          broadcastId: bc.id,
          recipients: userIds.length,
        });
        console.log(`[scheduler] Sent scheduled broadcast #${bc.id} to ${userIds.length} user(s).`);
      } catch (err) {
        await client.query('ROLLBACK');
        await pool.query(
          `UPDATE scheduled_broadcasts SET status = 'failed', error_message = $2 WHERE id = $1`,
          [bc.id, err.message]
        );
      } finally {
        client.release();
      }
    }
  } catch (err) {
    console.error('[scheduler] Broadcast dispatch error:', err.message);
  }
}

/**
 * Generates an automated daily summary report to admins at the configured BDT hour (0-23).
 */
async function maybeGenerateDailyReport() {
  try {
    const settings = await getAllSettings();
    const today = getDhakaDateString();
    const hour = getDhakaHour();

    if (settings.lastDailyReportDate === today) return;
    if (hour !== settings.dailyReportHour) return;

    const statsRes = await pool.query(
      `SELECT
         COUNT(*)::int AS total_users,
         COUNT(*) FILTER (WHERE is_banned = FALSE)::int AS active_users,
         COUNT(*) FILTER (WHERE is_banned = TRUE)::int AS banned_users,
         COUNT(*) FILTER (WHERE (created_at AT TIME ZONE 'Asia/Dhaka')::date = $1::date)::int AS joined_today,
         COALESCE(SUM(CASE WHEN daily_check_date = $1::date THEN daily_check_count ELSE 0 END), 0)::int AS checks_today
       FROM users`,
      [today]
    );
    const premRes = await pool.query(
      `SELECT COUNT(*)::int AS active_premium FROM premium_users WHERE is_active = TRUE AND expires_at > NOW()`
    );
    const s = statsRes.rows[0];
    const activePrem = premRes.rows[0].active_premium;
    const adminWa = waService.getStatusSnapshot('admin').connected ? 'Connected' : 'Disconnected';

    const body =
      `Daily Report (${today} BDT)\n` +
      `• Total Users: ${s.total_users} (Active: ${s.active_users}, Banned: ${s.banned_users})\n` +
      `• Joined Today: ${s.joined_today}\n` +
      `• Checks Today: ${s.checks_today}\n` +
      `• Active Premium: ${activePrem}\n` +
      `• Admin WhatsApp: ${adminWa}`;

    const adminsRes = await pool.query(
      `SELECT id FROM users WHERE role IN ('admin', 'super_admin') AND is_banned = FALSE`
    );
    for (const a of adminsRes.rows) {
      await pool.query(
        `INSERT INTO user_notifications (user_id, category, title, message)
         VALUES ($1, 'daily_report', $2, $3)`,
        [a.id, `Daily Report — ${today}`, body]
      );
    }

    await setSetting('last_daily_report_date', today, null);
    console.log(`[scheduler] Sent daily report for ${today}.`);
  } catch (err) {
    console.error('[scheduler] Daily report error:', err.message);
  }
}

function startSchedulers() {
  // Run initial check shortly after startup
  setTimeout(() => {
    checkExpiredPremiumUsers();
    dispatchScheduledBroadcasts();
    maybeGenerateDailyReport();
  }, 5000);

  // Every 10 minutes: check expired premium subscriptions
  setInterval(checkExpiredPremiumUsers, 10 * 60 * 1000);
  // Every 60 seconds: send due scheduled broadcasts
  setInterval(dispatchScheduledBroadcasts, 60 * 1000);
  // Every 15 minutes: check daily report schedule
  setInterval(maybeGenerateDailyReport, 15 * 60 * 1000);
}

module.exports = {
  startSchedulers,
  checkExpiredPremiumUsers,
  dispatchScheduledBroadcasts,
};

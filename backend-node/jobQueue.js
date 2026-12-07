'use strict';

const { pool, getAllSettings, getUserWithQuota, getDhakaDateString } = require('./db');
const waService = require('./whatsappService');

// Per-user processing lock so jobs execute sequentially in FIFO order
const activeWorkers = new Set();
const cancelledJobIds = new Set();

function sleep(ms) {
  return new Promise((resolve) => setTimeout(resolve, ms));
}

async function enqueueJob({ userId, sourceType, fileName, validNumbers, invalidNumbers, duplicateCount }) {
  const quota = await getUserWithQuota(userId);
  if (!quota) throw new Error('USER_NOT_FOUND');

  if (!quota.isUnlimited && quota.remainingToday <= 0) {
    const err = new Error('DAILY_LIMIT_EXCEEDED');
    err.code = 'DAILY_LIMIT_EXCEEDED';
    err.quota = quota;
    throw err;
  }

  let numbersToQueue = validNumbers;
  let truncatedByLimit = false;
  if (!quota.isUnlimited && numbersToQueue.length > quota.remainingToday) {
    numbersToQueue = numbersToQueue.slice(0, quota.remainingToday);
    truncatedByLimit = true;
  }

  const today = getDhakaDateString();
  const client = await pool.connect();
  let historyRow;
  let jobRow;

  try {
    await client.query('BEGIN');
    const histRes = await client.query(
      `INSERT INTO check_history
         (user_id, source_type, file_name, total_count, status, check_date)
       VALUES ($1, $2, $3, $4, 'queued', $5::date)
       RETURNING *`,
      [userId, sourceType, fileName || null, numbersToQueue.length, today]
    );
    historyRow = histRes.rows[0];

    const jobRes = await client.query(
      `INSERT INTO check_jobs
         (history_id, user_id, source_type, file_name, numbers, invalid_numbers, duplicate_count, total_count, status)
       VALUES ($1, $2, $3, $4, $5::jsonb, $6::jsonb, $7, $8, 'queued')
       RETURNING *`,
      [
        historyRow.id,
        userId,
        sourceType,
        fileName || null,
        JSON.stringify(numbersToQueue),
        JSON.stringify(invalidNumbers || []),
        duplicateCount || 0,
        numbersToQueue.length,
      ]
    );
    jobRow = jobRes.rows[0];
    await client.query('COMMIT');
  } catch (err) {
    await client.query('ROLLBACK');
    throw err;
  } finally {
    client.release();
  }

  // Kick off background worker for this user (sequential FIFO)
  triggerUserWorker(userId);

  return { job: jobRow, history: historyRow, truncatedByLimit };
}

function triggerUserWorker(userId) {
  const key = String(userId);
  if (activeWorkers.has(key)) return;
  activeWorkers.add(key);

  processUserQueue(userId)
    .catch((err) => console.error(`[queue:user_${userId}] Worker error:`, err.message))
    .finally(() => {
      activeWorkers.delete(key);
    });
}

async function processUserQueue(userId) {
  while (true) {
    const nextRes = await pool.query(
      `SELECT *
         FROM check_jobs
        WHERE user_id = $1
          AND status = 'queued'
        ORDER BY created_at ASC, id ASC
        LIMIT 1`,
      [userId]
    );
    if (nextRes.rowCount === 0) break;

    const job = nextRes.rows[0];
    await executeSingleJob(job);
  }
}

async function executeSingleJob(job) {
  const jobId = Number(job.id);
  const userId = Number(job.user_id);
  const historyId = Number(job.history_id);
  const numbers = Array.isArray(job.numbers) ? job.numbers : [];
  const invalidNumbers = Array.isArray(job.invalid_numbers) ? job.invalid_numbers : [];

  await pool.query(
    `UPDATE check_jobs SET status = 'running', updated_at = NOW() WHERE id = $1`,
    [jobId]
  );
  await pool.query(
    `UPDATE check_history SET status = 'running', started_at = NOW() WHERE id = $1`,
    [historyId]
  );

  const settings = await getAllSettings();
  const userRes = await pool.query(`SELECT role FROM users WHERE id = $1`, [userId]);
  const role = userRes.rows[0]?.role || 'user';
  const useAdminSlot = role === 'admin' || role === 'super_admin' || !settings.userWaMode;
  const sessionKey = waService.getSessionKeyForUser(userId, useAdminSlot);

  if (!waService.getActiveSocket(sessionKey)) {
    const errMsg = useAdminSlot
      ? 'Admin WhatsApp session is not connected.'
      : 'Your WhatsApp session is not connected. Open Connect WhatsApp first.';
    await pool.query(
      `UPDATE check_jobs SET status = 'failed', error_message = $2, updated_at = NOW() WHERE id = $1`,
      [jobId, errMsg]
    );
    await pool.query(
      `UPDATE check_history SET status = 'failed', finished_at = NOW() WHERE id = $1`,
      [historyId]
    );
    return;
  }

  const hasWa = [];
  const noWa = [];
  const errors = [];
  let doneCount = 0;
  let cancelled = false;
  let quotaStopped = false;

  for (let i = 0; i < numbers.length; i++) {
    if (cancelledJobIds.has(jobId)) {
      cancelledJobIds.delete(jobId);
      cancelled = true;
      break;
    }

    // Re-check quota safely before each number
    const quota = await getUserWithQuota(userId);
    if (!quota || quota.user.is_banned) {
      cancelled = true;
      break;
    }
    if (!quota.isUnlimited && quota.remainingToday <= 0) {
      quotaStopped = true;
      break;
    }

    const num = numbers[i];
    try {
      const exists = await waService.checkNumberOnWhatsApp(sessionKey, num);
      if (exists) {
        hasWa.push(num);
      } else {
        noWa.push(num);
      }
      // Increment daily & total check count for checked number
      const today = getDhakaDateString();
      await pool.query(
        `UPDATE users
            SET daily_check_count = CASE
                  WHEN daily_check_date < $2::date THEN 1
                  ELSE daily_check_count + 1
                END,
                daily_check_date = $2::date,
                total_check_count = total_check_count + 1,
                updated_at = NOW()
          WHERE id = $1`,
        [userId, today]
      );
    } catch (err) {
      if (err.message === 'WA_NOT_CONNECTED') {
        errors.push({ number: num, reason: 'WhatsApp disconnected mid-job' });
        await pool.query(
          `UPDATE check_jobs
              SET done_count = $2, found_count = $3, not_found_count = $4, error_count = $5,
                  has_whatsapp = $6::jsonb, no_whatsapp = $7::jsonb, error_numbers = $8::jsonb,
                  status = 'failed', error_message = 'WhatsApp disconnected during checking.', updated_at = NOW()
            WHERE id = $1`,
          [
            jobId,
            doneCount + 1,
            hasWa.length,
            noWa.length,
            errors.length,
            JSON.stringify(hasWa),
            JSON.stringify(noWa),
            JSON.stringify(errors),
          ]
        );
        await pool.query(
          `UPDATE check_history
              SET found_count = $2, not_found_count = $3, error_count = $4, status = 'failed', finished_at = NOW()
            WHERE id = $1`,
          [historyId, hasWa.length, noWa.length, errors.length]
        );
        await saveLastResults(userId, historyId, hasWa, noWa, errors, invalidNumbers, job.duplicate_count);
        return;
      }
      errors.push({ number: num, reason: err.message || 'Lookup error' });
    }

    doneCount += 1;

    // Persist live progress snapshot every number (fast JSONB update for smooth polling)
    await pool.query(
      `UPDATE check_jobs
          SET done_count = $2,
              found_count = $3,
              not_found_count = $4,
              error_count = $5,
              has_whatsapp = $6::jsonb,
              no_whatsapp = $7::jsonb,
              error_numbers = $8::jsonb,
              updated_at = NOW()
        WHERE id = $1`,
      [
        jobId,
        doneCount,
        hasWa.length,
        noWa.length,
        errors.length,
        JSON.stringify(hasWa),
        JSON.stringify(noWa),
        JSON.stringify(errors),
      ]
    );

    if (i < numbers.length - 1) {
      const freshSettings = await getAllSettings();
      const delayMs = Math.round(freshSettings.delaySeconds * 1000);
      await sleep(delayMs);
    }
  }

  const finalStatus = cancelled ? 'cancelled' : 'completed';
  const note = quotaStopped ? 'Stopped after reaching daily check limit.' : null;

  await pool.query(
    `UPDATE check_jobs
        SET status = $2,
            error_message = $3,
            done_count = $4,
            found_count = $5,
            not_found_count = $6,
            error_count = $7,
            has_whatsapp = $8::jsonb,
            no_whatsapp = $9::jsonb,
            error_numbers = $10::jsonb,
            updated_at = NOW()
      WHERE id = $1`,
    [
      jobId,
      finalStatus,
      note,
      doneCount,
      hasWa.length,
      noWa.length,
      errors.length,
      JSON.stringify(hasWa),
      JSON.stringify(noWa),
      JSON.stringify(errors),
    ]
  );

  await pool.query(
    `UPDATE check_history
        SET total_count = $2,
            found_count = $3,
            not_found_count = $4,
            error_count = $5,
            status = $6,
            finished_at = NOW()
      WHERE id = $1`,
    [historyId, doneCount, hasWa.length, noWa.length, errors.length, finalStatus]
  );

  await saveLastResults(userId, historyId, hasWa, noWa, errors, invalidNumbers, job.duplicate_count);
}

async function saveLastResults(userId, historyId, hasWa, noWa, errors, invalidNumbers, duplicateCount) {
  const summary = {
    totalChecked: hasWa.length + noWa.length + errors.length,
    found: hasWa.length,
    notFound: noWa.length,
    errors: errors.length,
    invalid: invalidNumbers.length,
    duplicates: duplicateCount || 0,
    savedAt: new Date().toISOString(),
  };

  await pool.query(
    `INSERT INTO last_results
       (user_id, history_id, has_whatsapp, no_whatsapp, error_numbers, invalid_numbers, duplicate_count, summary, updated_at)
     VALUES ($1, $2, $3::jsonb, $4::jsonb, $5::jsonb, $6::jsonb, $7, $8::jsonb, NOW())
     ON CONFLICT (user_id) DO UPDATE
       SET history_id = EXCLUDED.history_id,
           has_whatsapp = EXCLUDED.has_whatsapp,
           no_whatsapp = EXCLUDED.no_whatsapp,
           error_numbers = EXCLUDED.error_numbers,
           invalid_numbers = EXCLUDED.invalid_numbers,
           duplicate_count = EXCLUDED.duplicate_count,
           summary = EXCLUDED.summary,
           updated_at = NOW()`,
    [
      userId,
      historyId,
      JSON.stringify(hasWa),
      JSON.stringify(noWa),
      JSON.stringify(errors),
      JSON.stringify(invalidNumbers),
      duplicateCount || 0,
      JSON.stringify(summary),
    ]
  );
}

async function cancelJob(jobId, userId, isAdmin = false) {
  const res = await pool.query(`SELECT id, user_id, history_id, status FROM check_jobs WHERE id = $1`, [jobId]);
  if (res.rowCount === 0) return null;
  const row = res.rows[0];
  if (!isAdmin && Number(row.user_id) !== Number(userId)) {
    const err = new Error('FORBIDDEN');
    err.code = 'FORBIDDEN';
    throw err;
  }
  if (row.status === 'queued') {
    await pool.query(`UPDATE check_jobs SET status = 'cancelled', updated_at = NOW() WHERE id = $1`, [jobId]);
    await pool.query(
      `UPDATE check_history SET status = 'cancelled', finished_at = NOW() WHERE id = $1`,
      [row.history_id]
    );
    return 'cancelled';
  }
  if (row.status === 'running') {
    cancelledJobIds.add(Number(jobId));
    return 'cancelling';
  }
  return row.status;
}

module.exports = {
  enqueueJob,
  cancelJob,
  triggerUserWorker,
};

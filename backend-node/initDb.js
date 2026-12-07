'use strict';

/**
 * Optional standalone script to auto-create/verify all 10 PostgreSQL tables.
 * Note: server.js already runs initDatabase() automatically on every startup,
 * so you do NOT need to run this script manually when deploying on Railway.
 */
const { initDatabase, pool } = require('./db');

(async () => {
  try {
    await initDatabase();
    console.log('[initDb] Done. Closing connection pool.');
    await pool.end();
    process.exit(0);
  } catch (err) {
    console.error('[initDb] Failed:', err.message);
    await pool.end().catch(() => {});
    process.exit(1);
  }
})();

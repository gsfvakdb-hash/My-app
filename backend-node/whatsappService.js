'use strict';

const fs = require('fs');
const path = require('path');
const pino = require('pino');
const QRCode = require('qrcode');
const {
  default: makeWASocket,
  DisconnectReason,
  useMultiFileAuthState,
  fetchLatestBaileysVersion,
  Browsers,
} = require('@whiskeysockets/baileys');
const config = require('./config');
const { pool } = require('./db');

const logger = pino({ level: 'silent' });

/**
 * Active WhatsApp sessions keyed by safe session key:
 *   "admin" or "user_<integerId>"
 */
const sessions = new Map();

function ensureBaseDir() {
  if (!fs.existsSync(config.waSessionsDir)) {
    fs.mkdirSync(config.waSessionsDir, { recursive: true });
  }
}

function resolveSafeSessionDir(sessionKey) {
  if (sessionKey !== 'admin' && !/^user_\d+$/.test(sessionKey)) {
    throw new Error('INVALID_SESSION_KEY');
  }
  ensureBaseDir();
  const resolved = path.resolve(config.waSessionsDir, sessionKey);
  if (!resolved.startsWith(config.waSessionsDir + path.sep)) {
    throw new Error('PATH_TRAVERSAL_BLOCKED');
  }
  return resolved;
}

function getSessionKeyForUser(userId, isAdminSlot = false) {
  if (isAdminSlot) return 'admin';
  const idNum = Number.parseInt(String(userId), 10);
  if (!Number.isInteger(idNum) || idNum <= 0) throw new Error('INVALID_USER_ID');
  return `user_${idNum}`;
}

async function persistWaDbStatus(sessionKey, connected, phone) {
  try {
    if (sessionKey === 'admin') {
      await pool.query(
        `UPDATE users
            SET wa_connected = $1,
                wa_phone = $2,
                updated_at = NOW()
          WHERE role = 'super_admin'`,
        [connected, phone || null]
      );
    } else if (sessionKey.startsWith('user_')) {
      const uid = Number.parseInt(sessionKey.slice(5), 10);
      await pool.query(
        `UPDATE users
            SET wa_connected = $1,
                wa_phone = $2,
                updated_at = NOW()
          WHERE id = $3`,
        [connected, phone || null, uid]
      );
    }
  } catch (err) {
    console.error(`[wa:${sessionKey}] Failed persisting status:`, err.message);
  }
}

function getStatusSnapshot(sessionKey) {
  const entry = sessions.get(sessionKey);
  if (!entry) {
    return {
      sessionKey,
      status: 'disconnected',
      connected: false,
      phone: null,
      qrDataUrl: null,
      pairingCode: null,
      lastError: null,
      updatedAt: null,
    };
  }
  return {
    sessionKey,
    status: entry.status,
    connected: entry.status === 'connected',
    phone: entry.phone,
    qrDataUrl: entry.status === 'connected' ? null : entry.qrDataUrl,
    pairingCode: entry.status === 'connected' ? null : entry.pairingCode,
    lastError: entry.lastError,
    updatedAt: entry.updatedAt,
  };
}

async function startSession(sessionKey, { mode = 'qr', phoneNumber = null, forceFresh = false } = {}) {
  const sessionDir = resolveSafeSessionDir(sessionKey);

  // If already connected and not forcing fresh, return active status immediately
  const existing = sessions.get(sessionKey);
  if (existing && existing.status === 'connected' && !forceFresh) {
    return getStatusSnapshot(sessionKey);
  }

  // Clean up any stale socket
  if (existing && existing.sock) {
    try {
      existing.manualClose = true;
      existing.sock.end(new Error('Reinitializing session'));
    } catch {
      // ignore
    }
    sessions.delete(sessionKey);
  }

  if (forceFresh && fs.existsSync(sessionDir)) {
    fs.rmSync(sessionDir, { recursive: true, force: true });
  }
  fs.mkdirSync(sessionDir, { recursive: true });

  const { state, saveCreds } = await useMultiFileAuthState(sessionDir);
  let version;
  try {
    const latest = await fetchLatestBaileysVersion();
    version = latest.version;
  } catch {
    version = [2, 3000, 1015901307];
  }

  const entry = {
    sock: null,
    status: 'connecting',
    phone: null,
    qrDataUrl: null,
    pairingCode: null,
    lastError: null,
    manualClose: false,
    updatedAt: new Date().toISOString(),
  };
  sessions.set(sessionKey, entry);

  const sock = makeWASocket({
    version,
    logger,
    auth: state,
    printQRInTerminal: false,
    browser: Browsers.ubuntu('Chrome'),
    syncFullHistory: false,
    markOnlineOnConnect: false,
    connectTimeoutMs: 30000,
    defaultQueryTimeoutMs: 25000,
  });
  entry.sock = sock;

  sock.ev.on('creds.update', saveCreds);

  sock.ev.on('connection.update', async (update) => {
    const { connection, lastDisconnect, qr } = update;
    entry.updatedAt = new Date().toISOString();

    if (qr && mode === 'qr') {
      try {
        entry.qrDataUrl = await QRCode.toDataURL(qr, { width: 320, margin: 2 });
        entry.status = 'qr_ready';
        entry.lastError = null;
      } catch (err) {
        entry.lastError = err.message;
      }
    }

    if (connection === 'open') {
      const rawJid = sock.user?.id || '';
      const digits = rawJid.split(':')[0].split('@')[0].replace(/\D+/g, '');
      entry.status = 'connected';
      entry.phone = digits ? `+${digits}` : null;
      entry.qrDataUrl = null;
      entry.pairingCode = null;
      entry.lastError = null;
      await persistWaDbStatus(sessionKey, true, entry.phone);
      console.log(`[wa:${sessionKey}] Connected (${entry.phone || 'unknown'}).`);
    } else if (connection === 'close') {
      const statusCode = lastDisconnect?.error?.output?.statusCode;
      const loggedOut = statusCode === DisconnectReason.loggedOut;

      if (entry.manualClose) {
        return;
      }

      if (loggedOut) {
        entry.status = 'disconnected';
        entry.phone = null;
        entry.qrDataUrl = null;
        entry.pairingCode = null;
        entry.lastError = 'Logged out from WhatsApp device.';
        sessions.delete(sessionKey);
        if (fs.existsSync(sessionDir)) {
          fs.rmSync(sessionDir, { recursive: true, force: true });
        }
        await persistWaDbStatus(sessionKey, false, null);
      } else if (statusCode === DisconnectReason.restartRequired) {
        entry.status = 'reconnecting';
        setTimeout(() => {
          startSession(sessionKey, { mode: 'qr', forceFresh: false }).catch((err) => {
            console.error(`[wa:${sessionKey}] Restart error:`, err.message);
          });
        }, 1500);
      } else {
        entry.status = 'disconnected';
        entry.phone = null;
        entry.qrDataUrl = null;
        entry.lastError = lastDisconnect?.error?.message || 'Connection closed.';
        await persistWaDbStatus(sessionKey, false, null);
      }
    }
  });

  if (mode === 'pairing' && phoneNumber && !state.creds.registered) {
    const cleanDigits = String(phoneNumber).replace(/\D+/g, '');
    if (cleanDigits.length < 7 || cleanDigits.length > 15) {
      throw new Error('INVALID_PAIRING_PHONE');
    }
    // Wait briefly for socket handshake before requesting pairing code
    await new Promise((r) => setTimeout(r, 2000));
    try {
      const rawCode = await sock.requestPairingCode(cleanDigits);
      entry.pairingCode =
        rawCode && rawCode.length === 8
          ? `${rawCode.slice(0, 4)}-${rawCode.slice(4)}`
          : rawCode;
      entry.status = 'pairing_ready';
      entry.lastError = null;
      entry.updatedAt = new Date().toISOString();
    } catch (err) {
      entry.lastError = err.message || 'Failed to request pairing code.';
      entry.status = 'disconnected';
      throw err;
    }
  } else if (mode === 'qr') {
    // Wait up to 6s so QR is ready in the first response when possible
    const started = Date.now();
    while (
      Date.now() - started < 6000 &&
      entry.status === 'connecting' &&
      !entry.qrDataUrl &&
      !entry.lastError
    ) {
      await new Promise((r) => setTimeout(r, 300));
    }
  }

  return getStatusSnapshot(sessionKey);
}

async function disconnectSession(sessionKey) {
  const sessionDir = resolveSafeSessionDir(sessionKey);
  const entry = sessions.get(sessionKey);
  if (entry) {
    entry.manualClose = true;
    try {
      if (entry.sock && entry.status === 'connected') {
        await entry.sock.logout();
      } else if (entry.sock) {
        entry.sock.end(new Error('Disconnected by user'));
      }
    } catch {
      // ignore socket logout errors
    }
    sessions.delete(sessionKey);
  }
  if (fs.existsSync(sessionDir)) {
    fs.rmSync(sessionDir, { recursive: true, force: true });
  }
  await persistWaDbStatus(sessionKey, false, null);
  return getStatusSnapshot(sessionKey);
}

function getActiveSocket(sessionKey) {
  const entry = sessions.get(sessionKey);
  if (entry && entry.status === 'connected' && entry.sock) {
    return entry.sock;
  }
  return null;
}

/**
 * Checks a single E.164 phone number ("+88017...") using Baileys onWhatsApp.
 */
async function checkNumberOnWhatsApp(sessionKey, e164Number) {
  const sock = getActiveSocket(sessionKey);
  if (!sock) {
    throw new Error('WA_NOT_CONNECTED');
  }
  const digits = String(e164Number).replace(/\D+/g, '');
  const results = await sock.onWhatsApp(`${digits}@s.whatsapp.net`);
  const match = Array.isArray(results) && results.length > 0 ? results[0] : null;
  return Boolean(match && match.exists);
}

/**
 * Restores previously saved credential folders on server startup.
 */
async function restoreSavedSessions() {
  ensureBaseDir();
  const entries = fs.readdirSync(config.waSessionsDir, { withFileTypes: true });
  for (const dir of entries) {
    if (!dir.isDirectory()) continue;
    const key = dir.name;
    if (key !== 'admin' && !/^user_\d+$/.test(key)) continue;
    const credsFile = path.join(resolveSafeSessionDir(key), 'creds.json');
    if (fs.existsSync(credsFile)) {
      console.log(`[wa] Restoring saved session: ${key}`);
      startSession(key, { mode: 'qr', forceFresh: false }).catch((err) => {
        console.error(`[wa:${key}] Restore failed:`, err.message);
      });
    }
  }
}

module.exports = {
  getSessionKeyForUser,
  getStatusSnapshot,
  startSession,
  disconnectSession,
  getActiveSocket,
  checkNumberOnWhatsApp,
  restoreSavedSessions,
};

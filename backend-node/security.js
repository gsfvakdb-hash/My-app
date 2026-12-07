'use strict';

const crypto = require('crypto');
const jwt = require('jsonwebtoken');
const config = require('./config');

const SCRYPT_KEYLEN = 64;
const SCRYPT_COST = 16384;

function hashPassword(password) {
  return new Promise((resolve, reject) => {
    const salt = crypto.randomBytes(16).toString('hex');
    crypto.scrypt(password, salt, SCRYPT_KEYLEN, { N: SCRYPT_COST }, (err, derivedKey) => {
      if (err) return reject(err);
      resolve(`scrypt$${SCRYPT_COST}$${salt}$${derivedKey.toString('hex')}`);
    });
  });
}

function verifyPassword(password, storedHash) {
  return new Promise((resolve) => {
    if (!storedHash || typeof storedHash !== 'string') return resolve(false);
    const parts = storedHash.split('$');
    if (parts.length !== 4 || parts[0] !== 'scrypt') return resolve(false);
    const cost = Number.parseInt(parts[1], 10);
    const salt = parts[2];
    const expectedHex = parts[3];
    if (!cost || !salt || !expectedHex) return resolve(false);
    crypto.scrypt(password, salt, SCRYPT_KEYLEN, { N: cost }, (err, derivedKey) => {
      if (err) return resolve(false);
      const expected = Buffer.from(expectedHex, 'hex');
      if (expected.length !== derivedKey.length) return resolve(false);
      resolve(crypto.timingSafeEqual(expected, derivedKey));
    });
  });
}

function hashToken(rawToken) {
  return crypto.createHash('sha256').update(rawToken).digest('hex');
}

function generateRefreshToken() {
  return crypto.randomBytes(48).toString('base64url');
}

function signAccessToken(user) {
  return jwt.sign(
    {
      sub: String(user.id),
      username: user.username,
      role: user.role,
    },
    config.auth.jwtSecret,
    { expiresIn: config.auth.accessExpiresIn }
  );
}

function verifyAccessToken(token) {
  return jwt.verify(token, config.auth.jwtSecret);
}

/**
 * Neutralize Excel formula injection (CSV/XLSX cells starting with =, +, -, @, tab, CR).
 */
function sanitizeSpreadsheetCell(value) {
  if (value === null || value === undefined) return '';
  const str = String(value);
  if (/^[=+\-@\t\r]/.test(str)) {
    return `'${str}`;
  }
  return str;
}

/**
 * Validate optional external media URL (prevents javascript:, data:, and SSRF to private ranges).
 */
function isSafeExternalUrl(rawUrl) {
  if (!rawUrl || typeof rawUrl !== 'string') return false;
  try {
    const parsed = new URL(rawUrl.trim());
    if (parsed.protocol !== 'https:' && parsed.protocol !== 'http:') return false;
    const host = parsed.hostname.toLowerCase();
    if (
      host === 'localhost' ||
      host === '127.0.0.1' ||
      host === '::1' ||
      host === '0.0.0.0' ||
      host === '169.254.169.254' ||
      host.endsWith('.internal') ||
      host.endsWith('.local') ||
      /^10\./.test(host) ||
      /^192\.168\./.test(host) ||
      /^172\.(1[6-9]|2\d|3[0-1])\./.test(host)
    ) {
      return false;
    }
    return true;
  } catch {
    return false;
  }
}

/**
 * Normalize username strictly (3-32 chars, lowercase alphanumeric + underscore).
 */
function normalizeUsername(raw) {
  if (typeof raw !== 'string') return '';
  return raw.trim().toLowerCase();
}

function isValidUsername(username) {
  return /^[a-z0-9_]{3,32}$/.test(username);
}

function normalizeEmail(raw) {
  if (typeof raw !== 'string') return '';
  return raw.trim().toLowerCase();
}

function isValidEmail(email) {
  if (!email || email.length > 254) return false;
  return /^[^\s@]+@[^\s@]+\.[^\s@]{2,}$/.test(email);
}

module.exports = {
  hashPassword,
  verifyPassword,
  hashToken,
  generateRefreshToken,
  signAccessToken,
  verifyAccessToken,
  sanitizeSpreadsheetCell,
  isSafeExternalUrl,
  normalizeUsername,
  isValidUsername,
  normalizeEmail,
  isValidEmail,
};

'use strict';

require('dotenv').config();
const crypto = require('crypto');
const path = require('path');

// Ephemeral in-memory fallback when JWT_SECRET_KEY is not yet configured in Railway Variables.
// Always configure JWT_SECRET_KEY in Railway so user sessions survive container restarts.
const ephemeralJwtSecret = crypto.randomBytes(32).toString('hex');
const jwtSecretFromEnv = (process.env.JWT_SECRET_KEY || '').trim();

if (!jwtSecretFromEnv) {
  console.warn(
    '[config] WARNING: JWT_SECRET_KEY is not set in environment variables. ' +
      'Using an ephemeral in-memory secret (tokens will reset on server restart).'
  );
}

const pgHost = process.env.PGHOST || process.env.RAILWAY_PRIVATE_DOMAIN || 'postgres.railway.internal';
const pgPort = Number.parseInt(process.env.PGPORT || '5432', 10) || 5432;
const pgDatabase = process.env.PGDATABASE || process.env.POSTGRES_DB || 'railway';
const pgUser = process.env.PGUSER || process.env.POSTGRES_USER || 'postgres';
const pgPassword = process.env.PGPASSWORD || process.env.POSTGRES_PASSWORD || '';

const databaseUrl = (process.env.DATABASE_URL || process.env.RAILWAY_DATABASE_URL || '').trim();

const allowedOrigins = (process.env.ALLOWED_ORIGINS || '')
  .split(',')
  .map((s) => s.trim())
  .filter(Boolean);

const config = {
  port: Number.parseInt(process.env.PORT || '8080', 10) || 8080,
  nodeEnv: process.env.NODE_ENV || 'development',
  timezone: process.env.TIMEZONE || 'Asia/Dhaka',

  db: {
    connectionString: databaseUrl || undefined,
    host: pgHost,
    port: pgPort,
    database: pgDatabase,
    user: pgUser,
    password: pgPassword || undefined,
    ssl: process.env.PGSSL === 'true' ? { rejectUnauthorized: false } : false,
  },

  railway: {
    projectName: process.env.RAILWAY_PROJECT_NAME || 'zippy-liberation',
    environmentName: process.env.RAILWAY_ENVIRONMENT_NAME || 'production',
    serviceName: process.env.RAILWAY_SERVICE_NAME || 'Postgres',
    projectId: process.env.RAILWAY_PROJECT_ID || '0cfd9634-6c73-40d9-9698-5e9b9c874431',
    environmentId: process.env.RAILWAY_ENVIRONMENT_ID || 'b1f1b2d4-f890-4395-80cc-6d087dbb2291',
    serviceId: process.env.RAILWAY_SERVICE_ID || '1042c609-2d64-48d2-b662-edd7d1f53060',
  },

  auth: {
    jwtSecret: jwtSecretFromEnv || ephemeralJwtSecret,
    hasConfiguredJwtSecret: Boolean(jwtSecretFromEnv),
    accessExpiresIn: process.env.JWT_ACCESS_EXPIRES_IN || '30m',
    refreshExpiresDays: Number.parseInt(process.env.JWT_REFRESH_EXPIRES_DAYS || '30', 10) || 30,
    superAdminUsername: (process.env.SUPER_ADMIN_USERNAME || 'admin').trim().toLowerCase(),
    superAdminPassword: process.env.SUPER_ADMIN_PASSWORD || '',
    superAdminFullName: (process.env.SUPER_ADMIN_FULL_NAME || 'Super Admin').trim(),
  },

  links: {
    fastAdmin: process.env.FAST_ADMIN_CONTACT_LINK || 'https://t.me/Limonff143',
    secondAdmin: process.env.SECOND_ADMIN_CONTACT_LINK || 'https://t.me/saikatff143',
    allNumberFileChannel: process.env.ALL_NUMBER_FILE_CHANNEL_LINK || 'https://t.me/SXNumberhub',
  },

  limits: {
    maxUploadMb: Number.parseInt(process.env.MAX_UPLOAD_MB || '5', 10) || 5,
    maxNumbersPerJob: Number.parseInt(process.env.MAX_NUMBERS_PER_JOB || '5000', 10) || 5000,
    minDelaySeconds: 0.5,
    maxDelaySeconds: 30.0,
  },

  waSessionsDir: path.resolve(process.env.WA_SESSIONS_DIR || path.join(__dirname, 'wa_sessions')),
  allowedOrigins,
};

module.exports = config;

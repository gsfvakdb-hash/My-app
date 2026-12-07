# WhatsApp Utility — Android App (User + Admin Panel) & Node.js Backend

Role-based native Android application (Kotlin + Jetpack Compose + Material 3) paired with a **Node.js + Express + PostgreSQL + `@whiskeysockets/baileys`** backend API (`/backend-node/`).

## Repository Layout
- `app/` — Native Android APK (`namespace = "com.example"`, English default with optional `EN/BN` toggle)
  - `config/AppConfig.kt` — Default public backend URL (`BACKEND_API_BASE_URL`), non-sensitive Railway metadata (`zippy-liberation` / `production`), and Telegram links (`FAST_ADMIN_CONTACT_LINK`, `SECOND_ADMIN_CONTACT_LINK`, `ALL_NUMBER_FILE_CHANNEL_LINK`)
- `backend-node/` — Production Node.js 20 + Express + PostgreSQL + Baileys API
  - `schema.sql` — Complete idempotent PostgreSQL schema (**10 tables**: 7 core + 3 operational)
  - `config.js`, `db.js`, `security.js`, `phoneUtils.js`, `durationParser.js`
  - `whatsappService.js`, `jobQueue.js`, `scheduler.js`, `adminRoutes.js`, `server.js`
  - `Dockerfile`, `railway.json`, `package.json`, `.env.example`

## Security Safeguards
- Private credentials (**Railway PostgreSQL password / `DATABASE_URL`**, **`JWT_SECRET_KEY`**, and **`SUPER_ADMIN_PASSWORD`**) are **never hardcoded** into `AppConfig.kt`, `config.js`, or the APK.
- Set them inside **Railway Service → Variables** (`backend-node/.env.example`).
- If you previously pasted a database password in chat or logs, **rotate `POSTGRES_PASSWORD`** in Railway Postgres immediately.
- If `SUPER_ADMIN_PASSWORD` is left blank on first run, the app shows a **one-time First-Run Super Admin Setup** card (`POST /api/auth/bootstrap-admin`) that locks itself immediately once claimed.
- All PostgreSQL queries use `$1, $2...` parameterized bindings; passwords use Node `crypto.scrypt` with random per-user salts; JWT refresh tokens are SHA-256 hashed; Excel exports neutralize formula injection (`=`, `+`, `-`, `@`).

## Deploy `backend-node` to Railway
1. Add a new service in Railway project **zippy-liberation** (`production`) pointing its Root Directory to `backend-node`.
2. In **Service → Variables**, add:
   - `DATABASE_URL=${{Postgres.DATABASE_URL}}` (auto-linked private Railway Postgres URL)
   - `JWT_SECRET_KEY=<generate 48+ byte random hex>`
   - `SUPER_ADMIN_USERNAME=admin`
   - `SUPER_ADMIN_PASSWORD=<strong password>` (optional; or use in-app first-run setup)
3. Attach a persistent **Railway Volume** mounted at `/app/wa_sessions` so linked WhatsApp sessions survive deploys.
4. Generate a Public Domain under **Service → Settings → Networking**.
5. On startup `server.js` automatically runs `schema.sql` (`CREATE TABLE IF NOT EXISTS`) and syncs `super_admin` if `SUPER_ADMIN_PASSWORD` is set.
6. Optionally run `backend-node/schema.sql` directly inside **Railway Postgres → Query**.
7. Update `API_BASE_URL` in `app/build.gradle.kts` (or change it live inside the Android app using the **Settings (gear) icon** on the Login screen).

## Database Tables (`backend-node/schema.sql`)
1. `users` — user/admin profiles, role (`user`/`admin`/`super_admin`), ban status, language, daily & total counters
2. `premium_users` — expiry, custom daily limit (`0` = unlimited), notification flags (auto-checked every 10 minutes)
3. `check_history` — per-batch daily & total check stats (`Asia/Dhaka` date rollover)
4. `last_results` — latest `has_whatsapp`, `no_whatsapp`, and error lists per user
5. `app_settings` — `delay_seconds`, `daily_check_limit`, `welcome_message`, `pin_message`, `user_wa_mode`, `maintenance_mode`, `daily_report_hour`
6. `scheduled_broadcasts` — timed auto-broadcast queue (`YYYY-MM-DD HH:MM`)
7. `activity_logs` — admin audit trail
8. `check_jobs` — persistent queued/running live progress snapshots
9. `user_notifications` — inbox for broadcasts, direct admin messages, daily reports, and premium expiry alerts
10. `refresh_tokens` — hashed JWT refresh tokens for rotation & logout

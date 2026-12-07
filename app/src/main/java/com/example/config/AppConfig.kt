package com.example.config

import com.example.BuildConfig

/**
 * Centralized public client configuration for WhatsApp Utility.
 *
 * SECURITY NOTE:
 * Private server credentials (PostgreSQL password / RAILWAY_DATABASE_URL, JWT_SECRET_KEY,
 * and SUPER_ADMIN_PASSWORD) MUST NEVER be compiled into an Android APK. Configure them
 * exclusively inside Railway -> Service -> Variables on the Node.js backend (`backend-node/.env.example`).
 * Users can also switch [BACKEND_API_BASE_URL] at runtime from the Server Settings dialog.
 */
object AppConfig {
    // Public Railway Backend API URL (update here after deploying backend-node or via in-app Server Settings)
    const val BACKEND_API_BASE_URL: String = BuildConfig.API_BASE_URL

    // Non-sensitive Railway project metadata (for operator diagnostics / setup reference only)
    const val RAILWAY_PROJECT_NAME: String = "zippy-liberation"
    const val RAILWAY_ENVIRONMENT_NAME: String = "production"
    const val RAILWAY_SERVICE_NAME: String = "Postgres"
    const val RAILWAY_PROJECT_ID: String = "0cfd9634-6c73-40d9-9698-5e9b9c874431"
    const val RAILWAY_ENVIRONMENT_ID: String = "b1f1b2d4-f890-4395-80cc-6d087dbb2291"
    const val RAILWAY_SERVICE_ID: String = "1042c609-2d64-48d2-b662-edd7d1f53060"
    const val RAILWAY_PRIVATE_PGHOST: String = "postgres.railway.internal"
    const val RAILWAY_PGPORT: Int = 5432
    const val RAILWAY_PGDATABASE: String = "railway"

    // Default initial language ("en" = English default, optional "bn" toggle)
    const val DEFAULT_LANGUAGE: String = "en"

    // Public admin support & channel links
    const val FAST_ADMIN_CONTACT_LINK: String = BuildConfig.SUPPORT_FAST_URL
    const val SECOND_ADMIN_CONTACT_LINK: String = BuildConfig.SUPPORT_SECOND_URL
    const val ALL_NUMBER_FILE_CHANNEL_LINK: String = BuildConfig.CHANNEL_URL

    // Client polling & upload guardrails
    const val JOB_POLL_INTERVAL_MS: Long = 2000L
    const val WA_POLL_INTERVAL_MS: Long = 2500L
    const val MAX_UPLOAD_BYTES: Long = 5L * 1024L * 1024L

    /**
     * Normalizes any backend URL entered by the user (e.g.
     * "https://my-api.up.railway.app" or "https://my-api.up.railway.app/api")
     * into a Retrofit-compatible base URL ending with "/api/".
     */
    fun normalizeApiBaseUrl(raw: String): String {
        val trimmed = raw.trim().trimEnd('/')
        if (trimmed.isEmpty()) return "https://your-backend-service.up.railway.app/api/"
        return if (trimmed.endsWith("/api", ignoreCase = true)) {
            "$trimmed/"
        } else {
            "$trimmed/api/"
        }
    }
}

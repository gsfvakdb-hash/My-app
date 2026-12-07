package com.example.data.local

import android.content.Context
import androidx.datastore.core.DataStore
import androidx.datastore.preferences.core.Preferences
import androidx.datastore.preferences.core.edit
import androidx.datastore.preferences.core.longPreferencesKey
import androidx.datastore.preferences.core.stringPreferencesKey
import androidx.datastore.preferences.preferencesDataStore
import com.example.BuildConfig
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.map

private val Context.secureDataStore: DataStore<Preferences> by preferencesDataStore(
    name = "secure_prefs",
)

data class CachedSnapshot(
    val json: String,
    val savedAtEpochMs: Long,
)

/**
 * Keystore-encrypted Jetpack DataStore Preferences wrapper.
 * Stores JWT access/refresh tokens encrypted with AES-256-GCM, plus
 * language preference (default "en"), backend HTTPS URL, and timestamped offline cache.
 */
class SecurePreferencesStore(private val context: Context) {

    private object Keys {
        val ACCESS_TOKEN_ENC = stringPreferencesKey("access_token_enc")
        val REFRESH_TOKEN_ENC = stringPreferencesKey("refresh_token_enc")
        val LANGUAGE = stringPreferencesKey("preferred_language")
        val SERVER_URL = stringPreferencesKey("server_base_url")
        val DASHBOARD_CACHE_ENC = stringPreferencesKey("dashboard_cache_enc")
        val DASHBOARD_CACHE_TS = longPreferencesKey("dashboard_cache_ts")
    }

    val languageFlow: Flow<String> = context.secureDataStore.data.map { prefs ->
        val saved = prefs[Keys.LANGUAGE]
        if (saved == "bn") "bn" else "en"
    }

    val serverUrlFlow: Flow<String> = context.secureDataStore.data.map { prefs ->
        prefs[Keys.SERVER_URL]?.takeIf { it.isNotBlank() } ?: BuildConfig.API_BASE_URL
    }

    suspend fun getAccessToken(): String? {
        val enc = context.secureDataStore.data.first()[Keys.ACCESS_TOKEN_ENC] ?: return null
        return KeystoreCrypto.decrypt(enc)
    }

    suspend fun getRefreshToken(): String? {
        val enc = context.secureDataStore.data.first()[Keys.REFRESH_TOKEN_ENC] ?: return null
        return KeystoreCrypto.decrypt(enc)
    }

    suspend fun hasSession(): Boolean {
        val prefs = context.secureDataStore.data.first()
        val access = prefs[Keys.ACCESS_TOKEN_ENC]?.let { KeystoreCrypto.decrypt(it) }
        val refresh = prefs[Keys.REFRESH_TOKEN_ENC]?.let { KeystoreCrypto.decrypt(it) }
        return !access.isNullOrBlank() || !refresh.isNullOrBlank()
    }

    suspend fun saveTokens(accessToken: String, refreshToken: String) {
        val accessEnc = KeystoreCrypto.encrypt(accessToken)
        val refreshEnc = KeystoreCrypto.encrypt(refreshToken)
        context.secureDataStore.edit { prefs ->
            prefs[Keys.ACCESS_TOKEN_ENC] = accessEnc
            prefs[Keys.REFRESH_TOKEN_ENC] = refreshEnc
        }
    }

    suspend fun clearSession() {
        context.secureDataStore.edit { prefs ->
            prefs.remove(Keys.ACCESS_TOKEN_ENC)
            prefs.remove(Keys.REFRESH_TOKEN_ENC)
            prefs.remove(Keys.DASHBOARD_CACHE_ENC)
            prefs.remove(Keys.DASHBOARD_CACHE_TS)
        }
    }

    suspend fun getLanguage(): String {
        val saved = context.secureDataStore.data.first()[Keys.LANGUAGE]
        return if (saved == "bn") "bn" else "en"
    }

    suspend fun setLanguage(language: String) {
        val normalized = if (language == "bn") "bn" else "en"
        context.secureDataStore.edit { prefs ->
            prefs[Keys.LANGUAGE] = normalized
        }
    }

    suspend fun getServerUrl(): String {
        return context.secureDataStore.data.first()[Keys.SERVER_URL]
            ?.takeIf { it.isNotBlank() }
            ?: BuildConfig.API_BASE_URL
    }

    suspend fun setServerUrl(url: String) {
        val cleaned = url.trim().trimEnd('/')
        context.secureDataStore.edit { prefs ->
            if (cleaned.isEmpty()) {
                prefs.remove(Keys.SERVER_URL)
            } else {
                prefs[Keys.SERVER_URL] = cleaned
            }
        }
    }

    suspend fun saveDashboardCache(json: String, savedAtEpochMs: Long = System.currentTimeMillis()) {
        val encrypted = KeystoreCrypto.encrypt(json)
        context.secureDataStore.edit { prefs ->
            prefs[Keys.DASHBOARD_CACHE_ENC] = encrypted
            prefs[Keys.DASHBOARD_CACHE_TS] = savedAtEpochMs
        }
    }

    suspend fun loadDashboardCache(): CachedSnapshot? {
        val prefs = context.secureDataStore.data.first()
        val enc = prefs[Keys.DASHBOARD_CACHE_ENC] ?: return null
        val ts = prefs[Keys.DASHBOARD_CACHE_TS] ?: return null
        val plain = KeystoreCrypto.decrypt(enc) ?: return null
        return CachedSnapshot(json = plain, savedAtEpochMs = ts)
    }
}

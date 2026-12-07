package com.example.data.remote

import com.example.BuildConfig
import com.example.config.AppConfig
import com.example.data.local.SecurePreferencesStore
import com.squareup.moshi.Moshi
import com.squareup.moshi.kotlin.reflect.KotlinJsonAdapterFactory
import kotlinx.coroutines.runBlocking
import okhttp3.Authenticator
import okhttp3.Interceptor
import okhttp3.OkHttpClient
import okhttp3.Request
import okhttp3.Response
import okhttp3.Route
import okhttp3.logging.HttpLoggingInterceptor
import retrofit2.Retrofit
import retrofit2.converter.moshi.MoshiConverterFactory
import java.util.concurrent.TimeUnit

class ApiClientFactory(private val prefs: SecurePreferencesStore) {

    val moshi: Moshi = Moshi.Builder()
        .addLast(KotlinJsonAdapterFactory())
        .build()

    private val refreshLock = Any()

    @Volatile
    private var cachedUrl: String? = null

    @Volatile
    private var cachedApi: WhatsAppUtilityApi? = null

    fun invalidate() {
        cachedUrl = null
        cachedApi = null
    }

    suspend fun getApi(): WhatsAppUtilityApi {
        val normalized = AppConfig.normalizeApiBaseUrl(prefs.getServerUrl())
        val existing = cachedApi
        if (existing != null && cachedUrl == normalized) return existing

        return synchronized(this) {
            val again = cachedApi
            if (again != null && cachedUrl == normalized) {
                again
            } else {
                val created = buildRetrofit(normalized).create(WhatsAppUtilityApi::class.java)
                cachedUrl = normalized
                cachedApi = created
                created
            }
        }
    }

    private fun buildRetrofit(baseUrl: String): Retrofit {
        val logging = HttpLoggingInterceptor().apply {
            level = if (BuildConfig.DEBUG) {
                HttpLoggingInterceptor.Level.BASIC
            } else {
                HttpLoggingInterceptor.Level.NONE
            }
            redactHeader("Authorization")
            redactHeader("Cookie")
        }

        val authInterceptor = Interceptor { chain ->
            val orig = chain.request()
            val path = orig.url.encodedPath
            val isPublic = path.endsWith("/auth/login") ||
                path.endsWith("/auth/register") ||
                path.endsWith("/auth/refresh") ||
                path.endsWith("/auth/bootstrap-admin") ||
                path.endsWith("/config/public")
            val token = if (isPublic) null else runBlocking { prefs.getAccessToken() }
            val next = if (!token.isNullOrBlank()) {
                orig.newBuilder()
                    .header("Authorization", "Bearer $token")
                    .build()
            } else {
                orig
            }
            chain.proceed(next)
        }

        val refreshClient = OkHttpClient.Builder()
            .connectTimeout(15, TimeUnit.SECONDS)
            .readTimeout(20, TimeUnit.SECONDS)
            .build()
        val refreshApi = Retrofit.Builder()
            .baseUrl(baseUrl)
            .client(refreshClient)
            .addConverterFactory(MoshiConverterFactory.create(moshi))
            .build()
            .create(WhatsAppUtilityApi::class.java)

        val authenticator = Authenticator { _: Route?, response: Response ->
            if (responseCount(response) >= 2) return@Authenticator null
            val path = response.request.url.encodedPath
            if (path.contains("/auth/login") || path.contains("/auth/refresh") || path.contains("/auth/register")) {
                return@Authenticator null
            }

            synchronized(refreshLock) {
                runBlocking {
                    val sentAuth = response.request.header("Authorization")
                    val currentAccess = prefs.getAccessToken()
                    if (!currentAccess.isNullOrBlank() && "Bearer $currentAccess" != sentAuth) {
                        return@runBlocking response.request.newBuilder()
                            .header("Authorization", "Bearer $currentAccess")
                            .build()
                    }
                    val refreshTok = prefs.getRefreshToken() ?: return@runBlocking null
                    try {
                        val res = refreshApi.refresh(RefreshRequestDto(refreshTok))
                        if (res.isSuccessful && res.body() != null) {
                            val pair = res.body()!!
                            prefs.saveTokens(pair.accessToken, pair.refreshToken)
                            response.request.newBuilder()
                                .header("Authorization", "Bearer ${pair.accessToken}")
                                .build()
                        } else {
                            if (res.code() == 401 || res.code() == 403) {
                                prefs.clearSession()
                            }
                            null
                        }
                    } catch (_: Exception) {
                        null
                    }
                }
            }
        }

        val okHttp = OkHttpClient.Builder()
            .connectTimeout(20, TimeUnit.SECONDS)
            .readTimeout(60, TimeUnit.SECONDS)
            .writeTimeout(60, TimeUnit.SECONDS)
            .addInterceptor(authInterceptor)
            .addInterceptor(logging)
            .authenticator(authenticator)
            .build()

        return Retrofit.Builder()
            .baseUrl(baseUrl)
            .client(okHttp)
            .addConverterFactory(MoshiConverterFactory.create(moshi))
            .build()
    }

    private fun responseCount(response: Response): Int {
        var r: Response? = response
        var count = 1
        while (r?.priorResponse != null) {
            count++
            r = r.priorResponse
        }
        return count
    }
}

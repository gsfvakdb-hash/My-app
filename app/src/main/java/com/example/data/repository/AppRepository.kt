package com.example.data.repository

import android.content.Context
import android.net.Uri
import android.provider.OpenableColumns
import com.example.config.AppConfig
import com.example.data.local.SecurePreferencesStore
import com.example.data.remote.*
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.withContext
import okhttp3.MediaType.Companion.toMediaTypeOrNull
import okhttp3.MultipartBody
import okhttp3.RequestBody.Companion.toRequestBody
import okhttp3.ResponseBody
import retrofit2.Response
import java.io.IOException

sealed class ApiResult<out T> {
    data class Success<T>(val data: T) : ApiResult<T>()
    data class Error(
        val code: String,
        val message: String,
        val httpCode: Int = 0,
        val isNetworkError: Boolean = false,
        val banReason: String? = null,
    ) : ApiResult<Nothing>()
}

class AppRepository(
    private val context: Context,
    private val prefs: SecurePreferencesStore,
    private val clientFactory: ApiClientFactory,
) {
    private val errorAdapter = clientFactory.moshi.adapter(ApiErrorDto::class.java)

    val languageFlow: Flow<String> = prefs.languageFlow
    val serverUrlFlow: Flow<String> = prefs.serverUrlFlow

    suspend fun getLanguage(): String = prefs.getLanguage()
    suspend fun setLanguageLocal(lang: String) = prefs.setLanguage(lang)
    suspend fun getServerUrl(): String = prefs.getServerUrl()
    suspend fun hasSession(): Boolean = prefs.hasSession()

    suspend fun setServerUrl(url: String) {
        prefs.setServerUrl(url)
        clientFactory.invalidate()
    }

    suspend fun clearSession() = prefs.clearSession()

    private suspend fun <T> safeCall(block: suspend (WhatsAppUtilityApi) -> Response<T>): ApiResult<T> {
        return withContext(Dispatchers.IO) {
            try {
                val api = clientFactory.getApi()
                val response = block(api)
                if (response.isSuccessful) {
                    val body = response.body()
                    if (body != null) {
                        ApiResult.Success(body)
                    } else {
                        ApiResult.Error("EMPTY_BODY", "Empty response from server.", response.code())
                    }
                } else {
                    parseError(response)
                }
            } catch (e: IOException) {
                ApiResult.Error(
                    code = "NETWORK_ERROR",
                    message = "Unable to reach server. Check internet or Railway backend URL.",
                    isNetworkError = true,
                )
            } catch (e: Exception) {
                ApiResult.Error(
                    code = "CLIENT_ERROR",
                    message = e.message ?: "Unexpected error occurred.",
                )
            }
        }
    }

    private fun parseError(response: Response<*>): ApiResult.Error {
        val raw = try {
            response.errorBody()?.string()
        } catch (_: Exception) {
            null
        }
        val dto = try {
            if (!raw.isNullOrBlank()) errorAdapter.fromJson(raw) else null
        } catch (_: Exception) {
            null
        }
        val code = dto?.code ?: when (response.code()) {
            401 -> "UNAUTHORIZED"
            403 -> "FORBIDDEN"
            404 -> "NOT_FOUND"
            429 -> "RATE_LIMITED"
            503 -> "MAINTENANCE_MODE"
            else -> "HTTP_${response.code()}"
        }
        val msg = dto?.message ?: response.message().ifBlank { "Server returned HTTP ${response.code()}." }
        return ApiResult.Error(
            code = code,
            message = msg,
            httpCode = response.code(),
            banReason = dto?.banReason,
        )
    }

    // Public & Auth
    suspend fun getPublicConfig(): ApiResult<PublicConfigDto> = safeCall { it.getPublicConfig() }

    suspend fun bootstrapAdmin(fullName: String, username: String, password: String): ApiResult<UserProfileDto> {
        return when (val r = safeCall { it.bootstrapAdmin(BootstrapAdminRequestDto(fullName, username, password)) }) {
            is ApiResult.Success -> {
                prefs.saveTokens(r.data.accessToken, r.data.refreshToken)
                ApiResult.Success(r.data.user)
            }
            is ApiResult.Error -> r
        }
    }

    suspend fun login(identifier: String, password: String): ApiResult<UserProfileDto> {
        return when (val r = safeCall {
            it.login(LoginRequestDto(username = identifier, identifier = identifier, password = password))
        }) {
            is ApiResult.Success -> {
                prefs.saveTokens(r.data.accessToken, r.data.refreshToken)
                ApiResult.Success(r.data.user)
            }
            is ApiResult.Error -> r
        }
    }

    suspend fun register(
        fullName: String,
        username: String,
        email: String,
        password: String,
        language: String,
    ): ApiResult<UserProfileDto> {
        return when (val r = safeCall {
            it.register(RegisterRequestDto(fullName, username, email, password, language))
        }) {
            is ApiResult.Success -> {
                prefs.saveTokens(r.data.accessToken, r.data.refreshToken)
                ApiResult.Success(r.data.user)
            }
            is ApiResult.Error -> r
        }
    }

    suspend fun logout() {
        val refresh = prefs.getRefreshToken()
        if (!refresh.isNullOrBlank()) {
            safeCall { it.logout(RefreshRequestDto(refresh)) }
        }
        prefs.clearSession()
    }

    // User profile & inbox
    suspend fun getMe(): ApiResult<UserProfileDto> = safeCall { it.getMe() }
    suspend fun syncLanguage(lang: String): ApiResult<OkMessageDto> = safeCall { it.updateLanguage(LanguageRequestDto(lang)) }
    suspend fun getNotifications(): ApiResult<NotificationsResponseDto> = safeCall { it.getNotifications() }
    suspend fun markAllNotificationsRead(): ApiResult<OkMessageDto> = safeCall { it.markAllNotificationsRead() }

    // WhatsApp (User or Admin slot)
    suspend fun getWaStatus(adminSlot: Boolean = false): ApiResult<WaStatusDto> = safeCall {
        if (adminSlot) it.getAdminWhatsappStatus() else it.getWhatsappStatus()
    }

    suspend fun connectWaQr(forceFresh: Boolean = false, adminSlot: Boolean = false): ApiResult<WaStatusDto> = safeCall {
        if (adminSlot) it.connectAdminWhatsappQr(WaQrRequestDto(forceFresh))
        else it.connectWhatsappQr(WaQrRequestDto(forceFresh))
    }

    suspend fun connectWaPair(phoneNumber: String, adminSlot: Boolean = false): ApiResult<WaStatusDto> = safeCall {
        if (adminSlot) it.connectAdminWhatsappPair(WaPairRequestDto(phoneNumber))
        else it.connectWhatsappPair(WaPairRequestDto(phoneNumber))
    }

    suspend fun disconnectWa(adminSlot: Boolean = false): ApiResult<WaStatusDto> = safeCall {
        if (adminSlot) it.disconnectAdminWhatsapp() else it.disconnectWhatsapp()
    }

    // Checker & Queue
    suspend fun startManualCheck(rawText: String): ApiResult<EnqueueJobResponseDto> = safeCall {
        it.startManualCheck(StartCheckRequestDto(rawText))
    }

    suspend fun uploadCheckFile(uri: Uri): ApiResult<EnqueueJobResponseDto> = withContext(Dispatchers.IO) {
        try {
            val fileName = resolveFileName(uri) ?: "numbers.txt"
            val lower = fileName.lowercase()
            if (!lower.endsWith(".txt") && !lower.endsWith(".xlsx") && !lower.endsWith(".csv")) {
                return@withContext ApiResult.Error(
                    "UNSUPPORTED_FILE_TYPE",
                    "Only .txt, .xlsx, and .csv files are supported.",
                )
            }
            val bytes = context.contentResolver.openInputStream(uri)?.use { input ->
                val data = input.readBytes()
                if (data.size > AppConfig.MAX_UPLOAD_BYTES) {
                    return@withContext ApiResult.Error(
                        "FILE_TOO_LARGE",
                        "Maximum allowed file size is 5 MB.",
                    )
                }
                data
            } ?: return@withContext ApiResult.Error("FILE_READ_ERROR", "Unable to read selected file.")

            val mime = when {
                lower.endsWith(".xlsx") -> "application/vnd.openxmlformats-officedocument.spreadsheetml.sheet"
                lower.endsWith(".csv") -> "text/csv"
                else -> "text/plain"
            }
            val part = MultipartBody.Part.createFormData(
                name = "file",
                filename = fileName,
                body = bytes.toRequestBody(mime.toMediaTypeOrNull()),
            )
            safeCall { it.uploadCheckFile(part) }
        } catch (e: Exception) {
            ApiResult.Error("FILE_READ_ERROR", e.message ?: "Failed reading file.")
        }
    }

    suspend fun getCheckerJobs(): ApiResult<JobsListResponseDto> = safeCall { it.getCheckerJobs() }
    suspend fun cancelCheckerJob(jobId: Long): ApiResult<OkMessageDto> = safeCall { it.cancelCheckerJob(jobId) }
    suspend fun getLastResults(): ApiResult<LastResultsDto> = safeCall { it.getLastResults() }

    // SAF streaming downloads
    suspend fun downloadToUri(targetUri: Uri, fetcher: suspend (WhatsAppUtilityApi) -> Response<ResponseBody>): ApiResult<Long> {
        return withContext(Dispatchers.IO) {
            try {
                val api = clientFactory.getApi()
                val res = fetcher(api)
                if (!res.isSuccessful) return@withContext parseError(res)
                val body = res.body() ?: return@withContext ApiResult.Error("EMPTY_BODY", "Empty download.")
                var totalBytes = 0L
                context.contentResolver.openOutputStream(targetUri)?.use { out ->
                    body.byteStream().use { input ->
                        val buffer = ByteArray(8192)
                        while (true) {
                            val read = input.read(buffer)
                            if (read == -1) break
                            out.write(buffer, 0, read)
                            totalBytes += read
                        }
                        out.flush()
                    }
                } ?: return@withContext ApiResult.Error("WRITE_ERROR", "Unable to open destination file.")
                ApiResult.Success(totalBytes)
            } catch (e: IOException) {
                ApiResult.Error("NETWORK_ERROR", "Download failed. Check server connection.", isNetworkError = true)
            } catch (e: Exception) {
                ApiResult.Error("WRITE_ERROR", e.message ?: "Failed saving file.")
            }
        }
    }

    fun resolveFileName(uri: Uri): String? {
        return try {
            context.contentResolver.query(uri, arrayOf(OpenableColumns.DISPLAY_NAME), null, null, null)?.use { c ->
                if (c.moveToFirst()) c.getString(0) else null
            }
        } catch (_: Exception) {
            null
        }
    }

    // Admin Panel APIs
    suspend fun getAdminDashboard(): ApiResult<AdminDashboardDto> = safeCall { it.getAdminDashboard() }
    suspend fun getAdminStatistics(): ApiResult<AdminStatisticsDto> = safeCall { it.getAdminStatistics() }
    suspend fun getAdminUsers(query: String? = null, filter: String? = null): ApiResult<AdminUsersResponseDto> =
        safeCall { it.getAdminUsers(query = query?.ifBlank { null }, filter = filter) }
    suspend fun getAdminUserDetail(userId: Long): ApiResult<AdminUserDetailDto> = safeCall { it.getAdminUserDetail(userId) }
    suspend fun getAdminTopUsers(): ApiResult<TopUsersResponseDto> = safeCall { it.getAdminTopUsers() }
    suspend fun getAdminCheckHistory(): ApiResult<CheckHistoryResponseDto> = safeCall { it.getAdminCheckHistory() }
    suspend fun banUser(identifier: String, reason: String?): ApiResult<OkMessageDto> =
        safeCall { it.banUser(BanUserRequestDto(identifier, reason?.ifBlank { null })) }
    suspend fun unbanUser(identifier: String): ApiResult<OkMessageDto> =
        safeCall { it.unbanUser(IdentifierRequestDto(identifier)) }
    suspend fun sendDirectMessage(identifier: String, title: String, message: String): ApiResult<OkMessageDto> =
        safeCall { it.sendDirectMessage(DirectMessageRequestDto(identifier, title, message)) }
    suspend fun sendBroadcast(title: String, message: String, mediaUrl: String?): ApiResult<OkMessageDto> =
        safeCall { it.sendBroadcast(BroadcastRequestDto(title, message, mediaUrl?.ifBlank { null })) }
    suspend fun getScheduledBroadcasts(): ApiResult<ScheduledBroadcastsResponseDto> =
        safeCall { it.getScheduledBroadcasts() }
    suspend fun createScheduledBroadcast(
        title: String,
        message: String,
        mediaUrl: String?,
        scheduledFor: String,
    ): ApiResult<OkMessageDto> = safeCall {
        it.createScheduledBroadcast(ScheduledBroadcastRequestDto(title, message, mediaUrl?.ifBlank { null }, scheduledFor))
    }
    suspend fun cancelScheduledBroadcast(id: Long): ApiResult<OkMessageDto> =
        safeCall { it.cancelScheduledBroadcast(id) }
    suspend fun getAdminSettings(): ApiResult<AppSettingsDto> = safeCall { it.getAdminSettings() }
    suspend fun updateAdminSettings(req: UpdateSettingsRequestDto): ApiResult<AppSettingsDto> =
        safeCall { it.updateAdminSettings(req) }
    suspend fun getAdminsList(): ApiResult<AdminsListResponseDto> = safeCall { it.getAdminsList() }
    suspend fun addAdmin(identifier: String): ApiResult<OkMessageDto> =
        safeCall { it.addAdmin(IdentifierRequestDto(identifier)) }
    suspend fun removeAdmin(identifier: String): ApiResult<OkMessageDto> =
        safeCall { it.removeAdmin(IdentifierRequestDto(identifier)) }
    suspend fun getPremiumUsers(): ApiResult<PremiumListResponseDto> = safeCall { it.getPremiumUsers() }
    suspend fun addPremiumUser(identifier: String, duration: String, dailyLimit: Int): ApiResult<OkMessageDto> =
        safeCall { it.addPremiumUser(AddPremiumRequestDto(identifier, duration, dailyLimit)) }
    suspend fun removePremiumUser(identifier: String): ApiResult<OkMessageDto> =
        safeCall { it.removePremiumUser(IdentifierRequestDto(identifier)) }
    suspend fun getActivityLogs(): ApiResult<ActivityLogsResponseDto> = safeCall { it.getActivityLogs() }
}

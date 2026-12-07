package com.example.data.remote

import okhttp3.MultipartBody
import okhttp3.ResponseBody
import retrofit2.Response
import retrofit2.http.Body
import retrofit2.http.GET
import retrofit2.http.Multipart
import retrofit2.http.POST
import retrofit2.http.PUT
import retrofit2.http.Part
import retrofit2.http.Path
import retrofit2.http.Query
import retrofit2.http.Streaming

interface WhatsAppUtilityApi {

    // Public
    @GET("config/public")
    suspend fun getPublicConfig(): Response<PublicConfigDto>

    // Auth
    @POST("auth/bootstrap-admin")
    suspend fun bootstrapAdmin(@Body body: BootstrapAdminRequestDto): Response<AuthResponseDto>

    @POST("auth/register")
    suspend fun register(@Body body: RegisterRequestDto): Response<AuthResponseDto>

    @POST("auth/login")
    suspend fun login(@Body body: LoginRequestDto): Response<AuthResponseDto>

    @POST("auth/refresh")
    suspend fun refresh(@Body body: RefreshRequestDto): Response<TokenPairDto>

    @POST("auth/logout")
    suspend fun logout(@Body body: RefreshRequestDto): Response<OkMessageDto>

    // User profile, language & inbox
    @GET("user/me")
    suspend fun getMe(): Response<UserProfileDto>

    @PUT("user/language")
    suspend fun updateLanguage(@Body body: LanguageRequestDto): Response<OkMessageDto>

    @GET("user/notifications")
    suspend fun getNotifications(): Response<NotificationsResponseDto>

    @POST("user/notifications/read-all")
    suspend fun markAllNotificationsRead(): Response<OkMessageDto>

    // User WhatsApp (Baileys QR & Pairing Code)
    @GET("whatsapp/status")
    suspend fun getWhatsappStatus(): Response<WaStatusDto>

    @POST("whatsapp/connect/qr")
    suspend fun connectWhatsappQr(@Body body: WaQrRequestDto): Response<WaStatusDto>

    @POST("whatsapp/connect/pair")
    suspend fun connectWhatsappPair(@Body body: WaPairRequestDto): Response<WaStatusDto>

    @POST("whatsapp/disconnect")
    suspend fun disconnectWhatsapp(): Response<WaStatusDto>

    // Checker & Queue & Exports
    @POST("checker/start")
    suspend fun startManualCheck(@Body body: StartCheckRequestDto): Response<EnqueueJobResponseDto>

    @Multipart
    @POST("checker/upload")
    suspend fun uploadCheckFile(@Part file: MultipartBody.Part): Response<EnqueueJobResponseDto>

    @GET("checker/jobs")
    suspend fun getCheckerJobs(): Response<JobsListResponseDto>

    @POST("checker/jobs/{id}/cancel")
    suspend fun cancelCheckerJob(@Path("id") jobId: Long): Response<OkMessageDto>

    @GET("checker/last-results")
    suspend fun getLastResults(): Response<LastResultsDto>

    @Streaming
    @GET("checker/export/has-wa")
    suspend fun exportHasWaTxt(): Response<ResponseBody>

    @Streaming
    @GET("checker/export/no-wa")
    suspend fun exportNoWaTxt(): Response<ResponseBody>

    @Streaming
    @GET("checker/export/report")
    suspend fun exportFullReportXlsx(): Response<ResponseBody>

    // Admin Panel
    @GET("admin/dashboard")
    suspend fun getAdminDashboard(): Response<AdminDashboardDto>

    @GET("admin/statistics")
    suspend fun getAdminStatistics(): Response<AdminStatisticsDto>

    @GET("admin/users")
    suspend fun getAdminUsers(
        @Query("q") query: String? = null,
        @Query("filter") filter: String? = null,
    ): Response<AdminUsersResponseDto>

    @Streaming
    @GET("admin/users/export")
    suspend fun exportAdminUsersXlsx(): Response<ResponseBody>

    @GET("admin/users/{id}")
    suspend fun getAdminUserDetail(@Path("id") userId: Long): Response<AdminUserDetailDto>

    @GET("admin/top-users")
    suspend fun getAdminTopUsers(): Response<TopUsersResponseDto>

    @GET("admin/check-history")
    suspend fun getAdminCheckHistory(): Response<CheckHistoryResponseDto>

    @POST("admin/users/ban")
    suspend fun banUser(@Body body: BanUserRequestDto): Response<OkMessageDto>

    @POST("admin/users/unban")
    suspend fun unbanUser(@Body body: IdentifierRequestDto): Response<OkMessageDto>

    @POST("admin/users/message")
    suspend fun sendDirectMessage(@Body body: DirectMessageRequestDto): Response<OkMessageDto>

    @POST("admin/broadcast")
    suspend fun sendBroadcast(@Body body: BroadcastRequestDto): Response<OkMessageDto>

    @GET("admin/scheduled-broadcasts")
    suspend fun getScheduledBroadcasts(): Response<ScheduledBroadcastsResponseDto>

    @POST("admin/scheduled-broadcasts")
    suspend fun createScheduledBroadcast(@Body body: ScheduledBroadcastRequestDto): Response<OkMessageDto>

    @POST("admin/scheduled-broadcasts/{id}/cancel")
    suspend fun cancelScheduledBroadcast(@Path("id") id: Long): Response<OkMessageDto>

    @GET("admin/settings")
    suspend fun getAdminSettings(): Response<AppSettingsDto>

    @PUT("admin/settings")
    suspend fun updateAdminSettings(@Body body: UpdateSettingsRequestDto): Response<AppSettingsDto>

    @GET("admin/admins")
    suspend fun getAdminsList(): Response<AdminsListResponseDto>

    @POST("admin/admins/add")
    suspend fun addAdmin(@Body body: IdentifierRequestDto): Response<OkMessageDto>

    @POST("admin/admins/remove")
    suspend fun removeAdmin(@Body body: IdentifierRequestDto): Response<OkMessageDto>

    @GET("admin/premium")
    suspend fun getPremiumUsers(): Response<PremiumListResponseDto>

    @POST("admin/premium/add")
    suspend fun addPremiumUser(@Body body: AddPremiumRequestDto): Response<OkMessageDto>

    @POST("admin/premium/remove")
    suspend fun removePremiumUser(@Body body: IdentifierRequestDto): Response<OkMessageDto>

    @GET("admin/activity-logs")
    suspend fun getActivityLogs(): Response<ActivityLogsResponseDto>

    // Admin's own WhatsApp session controls
    @GET("admin/whatsapp/status")
    suspend fun getAdminWhatsappStatus(): Response<WaStatusDto>

    @POST("admin/whatsapp/connect/qr")
    suspend fun connectAdminWhatsappQr(@Body body: WaQrRequestDto): Response<WaStatusDto>

    @POST("admin/whatsapp/connect/pair")
    suspend fun connectAdminWhatsappPair(@Body body: WaPairRequestDto): Response<WaStatusDto>

    @POST("admin/whatsapp/disconnect")
    suspend fun disconnectAdminWhatsapp(): Response<WaStatusDto>
}

package com.example.data.remote

import com.squareup.moshi.JsonClass

@JsonClass(generateAdapter = true)
data class ApiErrorDto(
    val code: String? = null,
    val message: String? = null,
    val banReason: String? = null,
)

@JsonClass(generateAdapter = true)
data class OkMessageDto(
    val ok: Boolean = true,
    val message: String? = null,
    val status: String? = null,
    val recipientCount: Int? = null,
    val expiresAt: String? = null,
)

@JsonClass(generateAdapter = true)
data class LinksDto(
    val fastAdmin: String = "https://t.me/Limonff143",
    val secondAdmin: String = "https://t.me/saikatff143",
    val allNumberFileChannel: String = "https://t.me/SXNumberhub",
)

@JsonClass(generateAdapter = true)
data class PublicConfigDto(
    val defaultLanguage: String = "en",
    val supportedLanguages: List<String> = listOf("en", "bn"),
    val maintenanceMode: Boolean = false,
    val userWaMode: Boolean = true,
    val welcomeMessage: String = "",
    val needsAdminBootstrap: Boolean = false,
    val links: LinksDto = LinksDto(),
    val maxUploadMb: Int = 5,
    val maxNumbersPerJob: Int = 5000,
)

@JsonClass(generateAdapter = true)
data class LoginRequestDto(
    val username: String,
    val identifier: String = username,
    val password: String,
)

@JsonClass(generateAdapter = true)
data class RegisterRequestDto(
    val fullName: String,
    val username: String,
    val email: String,
    val password: String,
    val language: String = "en",
)

@JsonClass(generateAdapter = true)
data class BootstrapAdminRequestDto(
    val fullName: String,
    val username: String,
    val password: String,
)

@JsonClass(generateAdapter = true)
data class RefreshRequestDto(
    val refreshToken: String,
)

@JsonClass(generateAdapter = true)
data class LanguageRequestDto(
    val language: String,
)

@JsonClass(generateAdapter = true)
data class WaStatusDto(
    val sessionKey: String = "",
    val status: String = "disconnected",
    val connected: Boolean = false,
    val phone: String? = null,
    val qrDataUrl: String? = null,
    val pairingCode: String? = null,
    val lastError: String? = null,
    val updatedAt: String? = null,
    val userWaMode: Boolean? = null,
    val usingSharedAdminWa: Boolean = false,
)

@JsonClass(generateAdapter = true)
data class WaQrRequestDto(
    val forceFresh: Boolean = false,
)

@JsonClass(generateAdapter = true)
data class WaPairRequestDto(
    val phoneNumber: String,
)

@JsonClass(generateAdapter = true)
data class UserProfileDto(
    val id: Long,
    val fullName: String,
    val username: String,
    val email: String? = null,
    val role: String,
    val isBanned: Boolean = false,
    val language: String = "en",
    val isPremium: Boolean = false,
    val premiumExpiresAt: String? = null,
    val premiumDurationLabel: String? = null,
    val dailyLimit: Int = 100,
    val isUnlimited: Boolean = false,
    val usedToday: Int = 0,
    val remainingToday: Int = 100,
    val totalChecks: Long = 0,
    val todayDhaka: String = "",
    val unreadNotifications: Int = 0,
    val pinMessage: String = "",
    val welcomeMessage: String = "",
    val maintenanceMode: Boolean = false,
    val userWaMode: Boolean = true,
    val delaySeconds: Double = 1.5,
    val whatsapp: WaStatusDto = WaStatusDto(),
    val links: LinksDto = LinksDto(),
    val joinedAt: String? = null,
) {
    val isAdminRole: Boolean get() = role == "admin" || role == "super_admin"
    val isSuperAdmin: Boolean get() = role == "super_admin"
}

@JsonClass(generateAdapter = true)
data class AuthResponseDto(
    val accessToken: String,
    val refreshToken: String,
    val user: UserProfileDto,
)

@JsonClass(generateAdapter = true)
data class TokenPairDto(
    val accessToken: String,
    val refreshToken: String,
)

@JsonClass(generateAdapter = true)
data class StartCheckRequestDto(
    val rawText: String,
)

@JsonClass(generateAdapter = true)
data class CheckerJobDto(
    val id: Long,
    val historyId: Long,
    val sourceType: String = "manual",
    val fileName: String? = null,
    val totalCount: Int = 0,
    val doneCount: Int = 0,
    val foundCount: Int = 0,
    val notFoundCount: Int = 0,
    val errorCount: Int = 0,
    val duplicateCount: Int = 0,
    val invalidCount: Int = 0,
    val hasWhatsapp: List<String> = emptyList(),
    val noWhatsapp: List<String> = emptyList(),
    val status: String = "queued",
    val errorMessage: String? = null,
    val createdAt: String? = null,
    val updatedAt: String? = null,
) {
    val isInFlight: Boolean get() = status == "queued" || status == "running"
    val progressFraction: Float
        get() = if (totalCount <= 0) 0f else (doneCount.toFloat() / totalCount.toFloat()).coerceIn(0f, 1f)
}

@JsonClass(generateAdapter = true)
data class EnqueueJobResponseDto(
    val job: CheckerJobDto,
    val truncatedByLimit: Boolean = false,
    val duplicateCount: Int = 0,
    val invalidCount: Int = 0,
)

@JsonClass(generateAdapter = true)
data class JobsListResponseDto(
    val activeJob: CheckerJobDto? = null,
    val queuedCount: Int = 0,
    val jobs: List<CheckerJobDto> = emptyList(),
)

@JsonClass(generateAdapter = true)
data class ErrorNumberItemDto(
    val number: String = "",
    val reason: String = "",
)

@JsonClass(generateAdapter = true)
data class LastResultsDto(
    val hasResults: Boolean = false,
    val historyId: Long? = null,
    val hasWhatsapp: List<String> = emptyList(),
    val noWhatsapp: List<String> = emptyList(),
    val errorNumbers: List<ErrorNumberItemDto> = emptyList(),
    val invalidCount: Int = 0,
    val duplicateCount: Int = 0,
    val updatedAt: String? = null,
)

@JsonClass(generateAdapter = true)
data class UserNotificationDto(
    val id: Long,
    val category: String = "broadcast",
    val title: String,
    val message: String,
    val mediaUrl: String? = null,
    val isRead: Boolean = false,
    val createdAt: String? = null,
)

@JsonClass(generateAdapter = true)
data class NotificationsResponseDto(
    val notifications: List<UserNotificationDto> = emptyList(),
)

// ============================================================================
// Admin DTOs
// ============================================================================

@JsonClass(generateAdapter = true)
data class AdminDashboardDto(
    val totalUsers: Int = 0,
    val activeUsers: Int = 0,
    val bannedUsers: Int = 0,
    val adminCount: Int = 0,
    val joinedToday: Int = 0,
    val checksToday: Int = 0,
    val totalChecksAllTime: Long = 0,
    val activePremiumCount: Int = 0,
    val activeJobsCount: Int = 0,
    val maintenanceMode: Boolean = false,
    val appStatus: String = "online",
    val userWaMode: Boolean = true,
    val pinMessage: String = "",
    val adminWhatsapp: WaStatusDto = WaStatusDto(),
    val todayDhaka: String = "",
)

@JsonClass(generateAdapter = true)
data class AdminStatisticsDto(
    val totalUsers: Int = 0,
    val activeUsers: Int = 0,
    val bannedUsers: Int = 0,
    val joinedToday: Int = 0,
    val checksToday: Int = 0,
    val totalChecksAllTime: Long = 0,
    val activePremiumCount: Int = 0,
    val batchesToday: Int = 0,
    val foundToday: Int = 0,
    val notFoundToday: Int = 0,
    val errorsToday: Int = 0,
    val maintenanceMode: Boolean = false,
    val userWaMode: Boolean = true,
    val adminWhatsapp: WaStatusDto = WaStatusDto(),
    val todayDhaka: String = "",
)

@JsonClass(generateAdapter = true)
data class AdminUserItemDto(
    val id: Long,
    val fullName: String,
    val username: String,
    val email: String? = null,
    val role: String,
    val isBanned: Boolean = false,
    val banReason: String? = null,
    val bannedAt: String? = null,
    val status: String = "active",
    val language: String = "en",
    val checksToday: Int = 0,
    val totalChecks: Long = 0,
    val waConnected: Boolean = false,
    val waPhone: String? = null,
    val isPremium: Boolean = false,
    val premiumExpiresAt: String? = null,
    val premiumDailyLimit: Int? = null,
    val premiumDurationLabel: String? = null,
    val joinedAt: String? = null,
    val lastLoginAt: String? = null,
)

@JsonClass(generateAdapter = true)
data class AdminUsersResponseDto(
    val users: List<AdminUserItemDto> = emptyList(),
)

@JsonClass(generateAdapter = true)
data class CheckHistoryItemDto(
    val id: Long,
    val userId: Long? = null,
    val fullName: String? = null,
    val username: String? = null,
    val sourceType: String = "manual",
    val fileName: String? = null,
    val totalCount: Int = 0,
    val foundCount: Int = 0,
    val notFoundCount: Int = 0,
    val errorCount: Int = 0,
    val status: String = "completed",
    val checkDate: String? = null,
    val createdAt: String? = null,
    val finishedAt: String? = null,
)

@JsonClass(generateAdapter = true)
data class AdminUserDetailDto(
    val user: AdminUserItemDto,
    val recentHistory: List<CheckHistoryItemDto> = emptyList(),
)

@JsonClass(generateAdapter = true)
data class TopUserItemDto(
    val rank: Int,
    val id: Long,
    val fullName: String,
    val username: String,
    val role: String = "user",
    val checksToday: Int = 0,
    val totalChecks: Long = 0,
    val isPremium: Boolean = false,
)

@JsonClass(generateAdapter = true)
data class TopUsersResponseDto(
    val topUsers: List<TopUserItemDto> = emptyList(),
)

@JsonClass(generateAdapter = true)
data class CheckHistoryResponseDto(
    val history: List<CheckHistoryItemDto> = emptyList(),
)

@JsonClass(generateAdapter = true)
data class AppSettingsDto(
    val delaySeconds: Double = 1.5,
    val dailyCheckLimit: Int = 100,
    val welcomeMessage: String = "",
    val pinMessage: String = "",
    val userWaMode: Boolean = true,
    val maintenanceMode: Boolean = false,
    val dailyReportHour: Int = 23,
    val lastDailyReportDate: String = "",
)

@JsonClass(generateAdapter = true)
data class UpdateSettingsRequestDto(
    val delaySeconds: Double? = null,
    val dailyCheckLimit: Int? = null,
    val welcomeMessage: String? = null,
    val pinMessage: String? = null,
    val userWaMode: Boolean? = null,
    val maintenanceMode: Boolean? = null,
    val dailyReportHour: Int? = null,
)

@JsonClass(generateAdapter = true)
data class BanUserRequestDto(
    val username: String,
    val reason: String? = null,
)

@JsonClass(generateAdapter = true)
data class IdentifierRequestDto(
    val username: String,
)

@JsonClass(generateAdapter = true)
data class DirectMessageRequestDto(
    val username: String,
    val title: String,
    val message: String,
)

@JsonClass(generateAdapter = true)
data class BroadcastRequestDto(
    val title: String,
    val message: String,
    val mediaUrl: String? = null,
)

@JsonClass(generateAdapter = true)
data class ScheduledBroadcastRequestDto(
    val title: String,
    val message: String,
    val mediaUrl: String? = null,
    val scheduledFor: String,
)

@JsonClass(generateAdapter = true)
data class ScheduledBroadcastItemDto(
    val id: Long,
    val title: String,
    val message: String,
    val mediaUrl: String? = null,
    val scheduledFor: String,
    val status: String,
    val recipientCount: Int = 0,
    val creatorUsername: String? = null,
    val sentAt: String? = null,
    val createdAt: String? = null,
)

@JsonClass(generateAdapter = true)
data class ScheduledBroadcastsResponseDto(
    val broadcasts: List<ScheduledBroadcastItemDto> = emptyList(),
)

@JsonClass(generateAdapter = true)
data class AdminsListResponseDto(
    val admins: List<AdminUserItemDto> = emptyList(),
)

@JsonClass(generateAdapter = true)
data class AddPremiumRequestDto(
    val username: String,
    val duration: String,
    val dailyLimit: Int,
)

@JsonClass(generateAdapter = true)
data class PremiumUserItemDto(
    val id: Long,
    val userId: Long,
    val fullName: String,
    val username: String,
    val expiresAt: String,
    val dailyLimit: Int,
    val durationLabel: String? = null,
    val isActive: Boolean = true,
    val notifiedExpired: Boolean = false,
    val createdAt: String? = null,
)

@JsonClass(generateAdapter = true)
data class PremiumListResponseDto(
    val premiumUsers: List<PremiumUserItemDto> = emptyList(),
)

@JsonClass(generateAdapter = true)
data class ActivityLogItemDto(
    val id: Long,
    val action: String,
    val actorUsername: String = "system",
    val targetUsername: String? = null,
    val createdAt: String? = null,
)

@JsonClass(generateAdapter = true)
data class ActivityLogsResponseDto(
    val logs: List<ActivityLogItemDto> = emptyList(),
)

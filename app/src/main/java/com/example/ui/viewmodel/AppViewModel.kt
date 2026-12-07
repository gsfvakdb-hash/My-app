package com.example.ui.viewmodel

import android.app.Application
import android.net.Uri
import androidx.lifecycle.AndroidViewModel
import androidx.lifecycle.viewModelScope
import com.example.config.AppConfig
import com.example.data.local.SecurePreferencesStore
import com.example.data.remote.*
import com.example.data.repository.ApiResult
import com.example.data.repository.AppRepository
import com.example.util.PhoneParsePreview
import com.example.util.PhoneValidator
import kotlinx.coroutines.Job
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.*
import kotlinx.coroutines.launch

enum class ActivePanel { USER, ADMIN }

enum class UserTab { CHECKER, CONNECT_WA, MY_LIMIT, HOW_TO_USE, LAST_RESULTS, NOTIFICATIONS }

enum class AdminDestination {
    DASHBOARD,
    CONNECT_WA,
    ALL_USERS,
    STATISTICS,
    TOP_USERS,
    CHECK_HISTORY,
    APP_ON_OFF,
    PIN_MESSAGE,
    BAN_TOOLS,
    BANNED_LIST,
    BROADCAST,
    SCHEDULED_BROADCAST,
    USER_SEARCH,
    MESSAGE_USER,
    USER_DETAIL,
    APP_SETTINGS,
    ADMIN_MANAGEMENT,
    PREMIUM_USERS,
    ACTIVITY_LOGS,
}

sealed class UiEvent {
    data class Snackbar(val message: String) : UiEvent()
    data class OpenExternalUrl(val url: String) : UiEvent()
}

data class AppUiState(
    val isBooting: Boolean = true,
    val isAuthenticated: Boolean = false,
    val isBannedBlocked: Boolean = false,
    val bannedReason: String? = null,
    val isMaintenanceBlocked: Boolean = false,
    val language: String = AppConfig.DEFAULT_LANGUAGE,
    val serverUrl: String = AppConfig.BACKEND_API_BASE_URL,
    val showServerDialog: Boolean = false,
    val publicConfig: PublicConfigDto? = null,
    val activePanel: ActivePanel = ActivePanel.USER,
    val userTab: UserTab = UserTab.CHECKER,
    val adminDest: AdminDestination = AdminDestination.DASHBOARD,
    // Auth
    val authLoading: Boolean = false,
    val authError: String? = null,
    // User profile & dashboard
    val user: UserProfileDto? = null,
    val refreshing: Boolean = false,
    // WhatsApp (user & admin slots)
    val userWa: WaStatusDto = WaStatusDto(),
    val adminWa: WaStatusDto = WaStatusDto(),
    val waLoading: Boolean = false,
    val waError: String? = null,
    // Checker
    val rawNumbersInput: String = "",
    val inputPreview: PhoneParsePreview = PhoneParsePreview(emptyList(), 0, emptyList(), 0),
    val checkerSubmitting: Boolean = false,
    val checkerError: String? = null,
    val activeJob: CheckerJobDto? = null,
    val queuedCount: Int = 0,
    val recentJobs: List<CheckerJobDto> = emptyList(),
    val lastResults: LastResultsDto = LastResultsDto(),
    val exportBusy: Boolean = false,
    // Notifications
    val notifications: List<UserNotificationDto> = emptyList(),
    // Admin data
    val adminLoading: Boolean = false,
    val adminDashboard: AdminDashboardDto? = null,
    val adminStats: AdminStatisticsDto? = null,
    val adminUsers: List<AdminUserItemDto> = emptyList(),
    val bannedUsers: List<AdminUserItemDto> = emptyList(),
    val searchResults: List<AdminUserItemDto> = emptyList(),
    val selectedUserDetail: AdminUserDetailDto? = null,
    val topUsers: List<TopUserItemDto> = emptyList(),
    val checkHistory: List<CheckHistoryItemDto> = emptyList(),
    val appSettings: AppSettingsDto = AppSettingsDto(),
    val scheduledBroadcasts: List<ScheduledBroadcastItemDto> = emptyList(),
    val adminsList: List<AdminUserItemDto> = emptyList(),
    val premiumUsers: List<PremiumUserItemDto> = emptyList(),
    val activityLogs: List<ActivityLogItemDto> = emptyList(),
    val adminActionBusy: Boolean = false,
)

class AppViewModel(application: Application) : AndroidViewModel(application) {
    private val prefs = SecurePreferencesStore(application.applicationContext)
    private val clientFactory = ApiClientFactory(prefs)
    private val repo = AppRepository(application.applicationContext, prefs, clientFactory)

    private val _uiState = MutableStateFlow(AppUiState())
    val uiState: StateFlow<AppUiState> = _uiState.asStateFlow()

    private val _events = MutableSharedFlow<UiEvent>(extraBufferCapacity = 16)
    val events: SharedFlow<UiEvent> = _events.asSharedFlow()

    private var jobPollJob: Job? = null
    private var waPollJob: Job? = null

    init {
        viewModelScope.launch {
            val lang = repo.getLanguage()
            val url = repo.getServerUrl()
            _uiState.update { it.copy(language = lang, serverUrl = url) }
            fetchPublicConfig()
            if (repo.hasSession()) {
                restoreSession()
            } else {
                _uiState.update { it.copy(isBooting = false) }
            }
        }
    }

    private fun emitToast(msg: String) {
        _events.tryEmit(UiEvent.Snackbar(msg))
    }

    fun openExternal(url: String) {
        _events.tryEmit(UiEvent.OpenExternalUrl(url))
    }

    fun toggleLanguage() {
        val next = if (_uiState.value.language == "en") "bn" else "en"
        viewModelScope.launch {
            repo.setLanguageLocal(next)
            _uiState.update { it.copy(language = next) }
            if (_uiState.value.isAuthenticated) {
                repo.syncLanguage(next)
            }
        }
    }

    fun setShowServerDialog(show: Boolean) {
        _uiState.update { it.copy(showServerDialog = show) }
    }

    fun saveServerUrl(rawUrl: String) {
        val trimmed = rawUrl.trim()
        if (trimmed.isNotEmpty() && !PhoneValidator.isValidServerUrl(trimmed, allowLocalHttp = true)) {
            emitToast("Enter a valid https:// backend URL.")
            return
        }
        viewModelScope.launch {
            repo.setServerUrl(trimmed)
            val saved = repo.getServerUrl()
            _uiState.update { it.copy(serverUrl = saved, showServerDialog = false, authError = null) }
            emitToast("Backend URL updated.")
            fetchPublicConfig()
        }
    }

    fun fetchPublicConfig() {
        viewModelScope.launch {
            when (val res = repo.getPublicConfig()) {
                is ApiResult.Success -> _uiState.update { it.copy(publicConfig = res.data) }
                is ApiResult.Error -> Unit
            }
        }
    }

    private suspend fun restoreSession() {
        when (val res = repo.getMe()) {
            is ApiResult.Success -> applyAuthenticatedProfile(res.data, initialRoute = true)
            is ApiResult.Error -> {
                if (res.code == "USER_BANNED") {
                    repo.clearSession()
                    _uiState.update {
                        it.copy(
                            isBooting = false,
                            isAuthenticated = false,
                            isBannedBlocked = true,
                            bannedReason = res.banReason,
                        )
                    }
                } else {
                    if (res.httpCode == 401) repo.clearSession()
                    _uiState.update { it.copy(isBooting = false, isAuthenticated = false) }
                }
            }
        }
    }

    private fun applyAuthenticatedProfile(profile: UserProfileDto, initialRoute: Boolean) {
        val blockedMaintenance = profile.maintenanceMode && !profile.isAdminRole
        val panel = if (initialRoute) {
            if (profile.isAdminRole) ActivePanel.ADMIN else ActivePanel.USER
        } else {
            if (!profile.isAdminRole) ActivePanel.USER else _uiState.value.activePanel
        }
        _uiState.update {
            it.copy(
                isBooting = false,
                isAuthenticated = true,
                isBannedBlocked = false,
                bannedReason = null,
                isMaintenanceBlocked = blockedMaintenance,
                authLoading = false,
                authError = null,
                user = profile,
                userWa = profile.whatsapp,
                activePanel = panel,
            )
        }
        if (profile.isAdminRole) {
            refreshAdminDashboard()
        }
        refreshCheckerJobs()
        refreshLastResults()
    }

    fun clearAuthError() {
        _uiState.update { it.copy(authError = null) }
    }

    fun login(identifier: String, password: String) {
        val id = identifier.trim()
        if (id.isEmpty() || password.isEmpty()) {
            _uiState.update { it.copy(authError = "Username or email and password are required.") }
            return
        }
        viewModelScope.launch {
            _uiState.update { it.copy(authLoading = true, authError = null, isBannedBlocked = false) }
            when (val res = repo.login(id, password)) {
                is ApiResult.Success -> applyAuthenticatedProfile(res.data, initialRoute = true)
                is ApiResult.Error -> handleAuthError(res)
            }
        }
    }

    fun register(fullName: String, username: String, email: String, password: String) {
        val name = fullName.trim()
        val u = username.trim().lowercase()
        val mail = email.trim().lowercase()
        val emailRegex = Regex("^[^\\s@]+@[^\\s@]+\\.[^\\s@]{2,}$")
        when {
            name.length < 2 -> {
                _uiState.update { it.copy(authError = "Full name must be at least 2 characters.") }
                return
            }
            !Regex("^[a-z0-9_]{3,32}$").matches(u) -> {
                _uiState.update { it.copy(authError = "Username must be 3-32 letters, numbers, or underscore.") }
                return
            }
            !emailRegex.matches(mail) -> {
                _uiState.update { it.copy(authError = "Please enter a valid email address.") }
                return
            }
            password.length < 6 -> {
                _uiState.update { it.copy(authError = "Password must be at least 6 characters.") }
                return
            }
        }
        viewModelScope.launch {
            _uiState.update { it.copy(authLoading = true, authError = null) }
            when (val res = repo.register(name, u, mail, password, _uiState.value.language)) {
                is ApiResult.Success -> applyAuthenticatedProfile(res.data, initialRoute = true)
                is ApiResult.Error -> handleAuthError(res)
            }
        }
    }

    fun bootstrapSuperAdmin(fullName: String, username: String, password: String) {
        if (username.trim().length < 3 || password.length < 8) {
            _uiState.update { it.copy(authError = "Username (3+) and password (8+ chars) required.") }
            return
        }
        viewModelScope.launch {
            _uiState.update { it.copy(authLoading = true, authError = null) }
            when (val res = repo.bootstrapAdmin(fullName.trim().ifBlank { "Super Admin" }, username.trim(), password)) {
                is ApiResult.Success -> {
                    emitToast("Super admin account created.")
                    applyAuthenticatedProfile(res.data, initialRoute = true)
                    fetchPublicConfig()
                }
                is ApiResult.Error -> handleAuthError(res)
            }
        }
    }

    private fun handleAuthError(err: ApiResult.Error) {
        if (err.code == "USER_BANNED") {
            _uiState.update {
                it.copy(
                    authLoading = false,
                    isBannedBlocked = true,
                    bannedReason = err.banReason,
                    authError = "You are banned from using this app.",
                )
            }
        } else {
            _uiState.update { it.copy(authLoading = false, authError = err.message) }
        }
    }

    fun dismissBannedNotice() {
        _uiState.update { it.copy(isBannedBlocked = false, bannedReason = null) }
    }

    fun logout() {
        stopAllPolling()
        viewModelScope.launch {
            repo.logout()
            _uiState.update {
                AppUiState(
                    isBooting = false,
                    language = it.language,
                    serverUrl = it.serverUrl,
                    publicConfig = it.publicConfig,
                )
            }
            fetchPublicConfig()
        }
    }

    fun refreshProfile() {
        viewModelScope.launch {
            _uiState.update { it.copy(refreshing = true) }
            when (val res = repo.getMe()) {
                is ApiResult.Success -> applyAuthenticatedProfile(res.data, initialRoute = false)
                is ApiResult.Error -> handleRuntimeError(res)
            }
            _uiState.update { it.copy(refreshing = false) }
        }
    }

    private fun handleRuntimeError(err: ApiResult.Error) {
        when {
            err.code == "USER_BANNED" -> {
                stopAllPolling()
                viewModelScope.launch { repo.clearSession() }
                _uiState.update {
                    it.copy(
                        isAuthenticated = false,
                        isBannedBlocked = true,
                        bannedReason = err.banReason,
                    )
                }
            }
            err.code == "MAINTENANCE_MODE" && _uiState.value.user?.isAdminRole != true -> {
                _uiState.update { it.copy(isMaintenanceBlocked = true) }
            }
            err.httpCode == 401 -> {
                stopAllPolling()
                viewModelScope.launch { repo.clearSession() }
                _uiState.update { it.copy(isAuthenticated = false, authError = "Session expired. Please sign in.") }
            }
            else -> emitToast(err.message)
        }
    }

    // Navigation switching
    fun switchPanel(panel: ActivePanel) {
        if (panel == ActivePanel.ADMIN && _uiState.value.user?.isAdminRole != true) return
        stopWaPolling()
        _uiState.update { it.copy(activePanel = panel) }
        if (panel == ActivePanel.ADMIN) refreshAdminDashboard() else refreshProfile()
    }

    fun selectUserTab(tab: UserTab) {
        _uiState.update { it.copy(userTab = tab, waError = null) }
        when (tab) {
            UserTab.CONNECT_WA -> {
                refreshWaStatus(adminSlot = false)
                startWaPolling(adminSlot = false)
            }
            UserTab.LAST_RESULTS -> {
                stopWaPolling()
                refreshLastResults()
            }
            UserTab.NOTIFICATIONS -> {
                stopWaPolling()
                refreshNotifications()
            }
            UserTab.MY_LIMIT -> {
                stopWaPolling()
                refreshProfile()
            }
            else -> stopWaPolling()
        }
    }

    fun selectAdminDest(dest: AdminDestination) {
        _uiState.update { it.copy(adminDest = dest, waError = null) }
        if (dest != AdminDestination.CONNECT_WA) stopWaPolling()
        when (dest) {
            AdminDestination.DASHBOARD -> refreshAdminDashboard()
            AdminDestination.CONNECT_WA -> {
                refreshWaStatus(adminSlot = true)
                startWaPolling(adminSlot = true)
            }
            AdminDestination.ALL_USERS -> loadAdminUsers(filter = "all")
            AdminDestination.BANNED_LIST -> loadBannedUsers()
            AdminDestination.STATISTICS -> loadAdminStatistics()
            AdminDestination.TOP_USERS -> loadTopUsers()
            AdminDestination.CHECK_HISTORY -> loadCheckHistory()
            AdminDestination.APP_ON_OFF,
            AdminDestination.PIN_MESSAGE,
            AdminDestination.APP_SETTINGS -> loadAdminSettings()
            AdminDestination.SCHEDULED_BROADCAST -> loadScheduledBroadcasts()
            AdminDestination.ADMIN_MANAGEMENT -> loadAdminsList()
            AdminDestination.PREMIUM_USERS -> loadPremiumUsers()
            AdminDestination.ACTIVITY_LOGS -> loadActivityLogs()
            else -> Unit
        }
    }

    // =========================================================================
    // WhatsApp QR & Pairing Code (User or Admin slot)
    // =========================================================================
    fun refreshWaStatus(adminSlot: Boolean) {
        viewModelScope.launch {
            when (val res = repo.getWaStatus(adminSlot)) {
                is ApiResult.Success -> updateWaState(adminSlot, res.data)
                is ApiResult.Error -> Unit
            }
        }
    }

    fun requestWaQr(forceFresh: Boolean, adminSlot: Boolean) {
        viewModelScope.launch {
            _uiState.update { it.copy(waLoading = true, waError = null) }
            when (val res = repo.connectWaQr(forceFresh, adminSlot)) {
                is ApiResult.Success -> {
                    updateWaState(adminSlot, res.data)
                    startWaPolling(adminSlot)
                }
                is ApiResult.Error -> _uiState.update { it.copy(waError = res.message) }
            }
            _uiState.update { it.copy(waLoading = false) }
        }
    }

    fun requestWaPairingCode(phoneNumber: String, adminSlot: Boolean) {
        val digits = phoneNumber.filter { it.isDigit() }
        if (digits.length < 7 || digits.length > 15) {
            _uiState.update { it.copy(waError = "Enter a valid phone number with country code (7-15 digits).") }
            return
        }
        viewModelScope.launch {
            _uiState.update { it.copy(waLoading = true, waError = null) }
            when (val res = repo.connectWaPair(digits, adminSlot)) {
                is ApiResult.Success -> {
                    updateWaState(adminSlot, res.data)
                    startWaPolling(adminSlot)
                }
                is ApiResult.Error -> _uiState.update { it.copy(waError = res.message) }
            }
            _uiState.update { it.copy(waLoading = false) }
        }
    }

    fun disconnectWa(adminSlot: Boolean) {
        viewModelScope.launch {
            _uiState.update { it.copy(waLoading = true, waError = null) }
            when (val res = repo.disconnectWa(adminSlot)) {
                is ApiResult.Success -> {
                    updateWaState(adminSlot, res.data)
                    emitToast("WhatsApp disconnected.")
                }
                is ApiResult.Error -> _uiState.update { it.copy(waError = res.message) }
            }
            _uiState.update { it.copy(waLoading = false) }
        }
    }

    private fun updateWaState(adminSlot: Boolean, status: WaStatusDto) {
        _uiState.update { s ->
            if (adminSlot) {
                s.copy(
                    adminWa = status,
                    adminDashboard = s.adminDashboard?.copy(adminWhatsapp = status),
                )
            } else {
                s.copy(userWa = status, user = s.user?.copy(whatsapp = status))
            }
        }
    }

    private fun startWaPolling(adminSlot: Boolean) {
        waPollJob?.cancel()
        waPollJob = viewModelScope.launch {
            repeat(60) {
                delay(AppConfig.WA_POLL_INTERVAL_MS)
                val res = repo.getWaStatus(adminSlot)
                if (res is ApiResult.Success) {
                    updateWaState(adminSlot, res.data)
                    if (res.data.connected) return@launch
                }
            }
        }
    }

    private fun stopWaPolling() {
        waPollJob?.cancel()
        waPollJob = null
    }

    // =========================================================================
    // Number Checker, Upload, Live Polling & 3 Exports
    // =========================================================================
    fun onRawNumbersChanged(text: String) {
        _uiState.update {
            it.copy(
                rawNumbersInput = text,
                inputPreview = PhoneValidator.parseText(text),
                checkerError = null,
            )
        }
    }

    fun clearRawNumbers() {
        _uiState.update {
            it.copy(
                rawNumbersInput = "",
                inputPreview = PhoneParsePreview(emptyList(), 0, emptyList(), 0),
                checkerError = null,
            )
        }
    }

    fun startManualCheck() {
        val text = _uiState.value.rawNumbersInput.trim()
        if (text.isEmpty()) {
            _uiState.update { it.copy(checkerError = "Paste at least one phone number with country code.") }
            return
        }
        viewModelScope.launch {
            _uiState.update { it.copy(checkerSubmitting = true, checkerError = null) }
            when (val res = repo.startManualCheck(text)) {
                is ApiResult.Success -> {
                    val data = res.data
                    _uiState.update {
                        it.copy(
                            checkerSubmitting = false,
                            activeJob = data.job,
                            rawNumbersInput = "",
                            inputPreview = PhoneParsePreview(emptyList(), 0, emptyList(), 0),
                        )
                    }
                    val note = if (data.truncatedByLimit) {
                        "Queued ${data.job.totalCount} numbers (trimmed to remaining daily limit)."
                    } else {
                        "Queued ${data.job.totalCount} numbers for live checking."
                    }
                    emitToast(note)
                    startJobPolling()
                }
                is ApiResult.Error -> {
                    _uiState.update { it.copy(checkerSubmitting = false, checkerError = res.message) }
                    if (res.code == "MAINTENANCE_MODE" || res.code == "USER_BANNED") handleRuntimeError(res)
                }
            }
        }
    }

    fun uploadCheckFile(uri: Uri) {
        viewModelScope.launch {
            _uiState.update { it.copy(checkerSubmitting = true, checkerError = null) }
            when (val res = repo.uploadCheckFile(uri)) {
                is ApiResult.Success -> {
                    _uiState.update { it.copy(checkerSubmitting = false, activeJob = res.data.job) }
                    val msg = if (res.data.truncatedByLimit) {
                        "File queued (${res.data.job.totalCount} numbers trimmed to daily limit)."
                    } else {
                        "File queued (${res.data.job.totalCount} unique valid numbers)."
                    }
                    emitToast(msg)
                    startJobPolling()
                }
                is ApiResult.Error -> {
                    _uiState.update { it.copy(checkerSubmitting = false, checkerError = res.message) }
                    if (res.code == "MAINTENANCE_MODE" || res.code == "USER_BANNED") handleRuntimeError(res)
                }
            }
        }
    }

    fun refreshCheckerJobs() {
        viewModelScope.launch {
            when (val res = repo.getCheckerJobs()) {
                is ApiResult.Success -> {
                    val active = res.data.activeJob
                    _uiState.update {
                        it.copy(
                            activeJob = active,
                            queuedCount = res.data.queuedCount,
                            recentJobs = res.data.jobs,
                        )
                    }
                    if (active?.isInFlight == true || res.data.queuedCount > 0) {
                        startJobPolling()
                    }
                }
                is ApiResult.Error -> Unit
            }
        }
    }

    fun cancelActiveJob() {
        val jobId = _uiState.value.activeJob?.id ?: return
        viewModelScope.launch {
            when (val res = repo.cancelCheckerJob(jobId)) {
                is ApiResult.Success -> {
                    emitToast("Job cancelled.")
                    refreshCheckerJobs()
                    refreshLastResults()
                }
                is ApiResult.Error -> emitToast(res.message)
            }
        }
    }

    private fun startJobPolling() {
        if (jobPollJob?.isActive == true) return
        jobPollJob = viewModelScope.launch {
            while (true) {
                delay(AppConfig.JOB_POLL_INTERVAL_MS)
                val res = repo.getCheckerJobs()
                if (res is ApiResult.Success) {
                    val active = res.data.activeJob
                    _uiState.update {
                        it.copy(
                            activeJob = active,
                            queuedCount = res.data.queuedCount,
                            recentJobs = res.data.jobs,
                        )
                    }
                    if (active?.isInFlight != true && res.data.queuedCount == 0) {
                        refreshLastResults()
                        refreshProfile()
                        break
                    }
                } else {
                    break
                }
            }
        }
    }

    fun refreshLastResults() {
        viewModelScope.launch {
            when (val res = repo.getLastResults()) {
                is ApiResult.Success -> _uiState.update { it.copy(lastResults = res.data) }
                is ApiResult.Error -> Unit
            }
        }
    }

    fun exportHasWaTxt(targetUri: Uri) = runExport(targetUri, "Has WA (.txt) saved.") { it.exportHasWaTxt() }
    fun exportNoWaTxt(targetUri: Uri) = runExport(targetUri, "No WA (.txt) saved.") { it.exportNoWaTxt() }
    fun exportFullReportXlsx(targetUri: Uri) = runExport(targetUri, "Full report (.xlsx) saved.") { it.exportFullReportXlsx() }
    fun exportAdminUsersXlsx(targetUri: Uri) = runExport(targetUri, "Users Excel (.xlsx) exported.") { it.exportAdminUsersXlsx() }

    private fun runExport(
        targetUri: Uri,
        successMsg: String,
        fetcher: suspend (WhatsAppUtilityApi) -> retrofit2.Response<okhttp3.ResponseBody>,
    ) {
        viewModelScope.launch {
            _uiState.update { it.copy(exportBusy = true) }
            when (val res = repo.downloadToUri(targetUri, fetcher)) {
                is ApiResult.Success -> emitToast(successMsg)
                is ApiResult.Error -> emitToast(res.message)
            }
            _uiState.update { it.copy(exportBusy = false) }
        }
    }

    // Notifications
    fun refreshNotifications() {
        viewModelScope.launch {
            when (val res = repo.getNotifications()) {
                is ApiResult.Success -> _uiState.update { it.copy(notifications = res.data.notifications) }
                is ApiResult.Error -> emitToast(res.message)
            }
        }
    }

    fun markAllNotificationsRead() {
        viewModelScope.launch {
            when (repo.markAllNotificationsRead()) {
                is ApiResult.Success -> {
                    _uiState.update { s ->
                        s.copy(
                            notifications = s.notifications.map { it.copy(isRead = true) },
                            user = s.user?.copy(unreadNotifications = 0),
                        )
                    }
                }
                is ApiResult.Error -> Unit
            }
        }
    }

    // =========================================================================
    // Admin Panel Actions
    // =========================================================================
    fun refreshAdminDashboard() {
        viewModelScope.launch {
            _uiState.update { it.copy(adminLoading = true) }
            when (val res = repo.getAdminDashboard()) {
                is ApiResult.Success -> _uiState.update {
                    it.copy(adminDashboard = res.data, adminWa = res.data.adminWhatsapp)
                }
                is ApiResult.Error -> handleRuntimeError(res)
            }
            _uiState.update { it.copy(adminLoading = false) }
        }
    }

    fun loadAdminStatistics() {
        viewModelScope.launch {
            _uiState.update { it.copy(adminLoading = true) }
            when (val res = repo.getAdminStatistics()) {
                is ApiResult.Success -> _uiState.update { it.copy(adminStats = res.data) }
                is ApiResult.Error -> emitToast(res.message)
            }
            _uiState.update { it.copy(adminLoading = false) }
        }
    }

    fun loadAdminUsers(query: String? = null, filter: String = "all") {
        viewModelScope.launch {
            _uiState.update { it.copy(adminLoading = true) }
            when (val res = repo.getAdminUsers(query = query, filter = filter)) {
                is ApiResult.Success -> _uiState.update { it.copy(adminUsers = res.data.users) }
                is ApiResult.Error -> emitToast(res.message)
            }
            _uiState.update { it.copy(adminLoading = false) }
        }
    }

    fun searchUsers(query: String) {
        viewModelScope.launch {
            _uiState.update { it.copy(adminLoading = true) }
            when (val res = repo.getAdminUsers(query = query)) {
                is ApiResult.Success -> _uiState.update { it.copy(searchResults = res.data.users) }
                is ApiResult.Error -> emitToast(res.message)
            }
            _uiState.update { it.copy(adminLoading = false) }
        }
    }

    fun loadBannedUsers() {
        viewModelScope.launch {
            _uiState.update { it.copy(adminLoading = true) }
            when (val res = repo.getAdminUsers(filter = "banned")) {
                is ApiResult.Success -> _uiState.update { it.copy(bannedUsers = res.data.users) }
                is ApiResult.Error -> emitToast(res.message)
            }
            _uiState.update { it.copy(adminLoading = false) }
        }
    }

    fun openUserDetail(userId: Long) {
        viewModelScope.launch {
            _uiState.update { it.copy(adminLoading = true, adminDest = AdminDestination.USER_DETAIL) }
            when (val res = repo.getAdminUserDetail(userId)) {
                is ApiResult.Success -> _uiState.update { it.copy(selectedUserDetail = res.data) }
                is ApiResult.Error -> emitToast(res.message)
            }
            _uiState.update { it.copy(adminLoading = false) }
        }
    }

    fun loadTopUsers() {
        viewModelScope.launch {
            _uiState.update { it.copy(adminLoading = true) }
            when (val res = repo.getAdminTopUsers()) {
                is ApiResult.Success -> _uiState.update { it.copy(topUsers = res.data.topUsers) }
                is ApiResult.Error -> emitToast(res.message)
            }
            _uiState.update { it.copy(adminLoading = false) }
        }
    }

    fun loadCheckHistory() {
        viewModelScope.launch {
            _uiState.update { it.copy(adminLoading = true) }
            when (val res = repo.getAdminCheckHistory()) {
                is ApiResult.Success -> _uiState.update { it.copy(checkHistory = res.data.history) }
                is ApiResult.Error -> emitToast(res.message)
            }
            _uiState.update { it.copy(adminLoading = false) }
        }
    }

    fun loadAdminSettings() {
        viewModelScope.launch {
            _uiState.update { it.copy(adminLoading = true) }
            when (val res = repo.getAdminSettings()) {
                is ApiResult.Success -> _uiState.update { it.copy(appSettings = res.data) }
                is ApiResult.Error -> emitToast(res.message)
            }
            _uiState.update { it.copy(adminLoading = false) }
        }
    }

    fun updateSettings(req: UpdateSettingsRequestDto, successMsg: String = "Settings saved.") {
        viewModelScope.launch {
            _uiState.update { it.copy(adminActionBusy = true) }
            when (val res = repo.updateAdminSettings(req)) {
                is ApiResult.Success -> {
                    _uiState.update {
                        it.copy(
                            appSettings = res.data,
                            adminDashboard = it.adminDashboard?.copy(
                                maintenanceMode = res.data.maintenanceMode,
                                appStatus = if (res.data.maintenanceMode) "maintenance" else "online",
                                userWaMode = res.data.userWaMode,
                                pinMessage = res.data.pinMessage,
                            ),
                            user = it.user?.copy(
                                pinMessage = res.data.pinMessage,
                                maintenanceMode = res.data.maintenanceMode,
                                userWaMode = res.data.userWaMode,
                                delaySeconds = res.data.delaySeconds,
                            ),
                        )
                    }
                    emitToast(successMsg)
                }
                is ApiResult.Error -> emitToast(res.message)
            }
            _uiState.update { it.copy(adminActionBusy = false) }
        }
    }

    fun banUser(identifier: String, reason: String) {
        viewModelScope.launch {
            _uiState.update { it.copy(adminActionBusy = true) }
            when (val res = repo.banUser(identifier.trim(), reason.trim())) {
                is ApiResult.Success -> {
                    emitToast(res.data.message ?: "User banned.")
                    loadBannedUsers()
                    refreshAdminDashboard()
                }
                is ApiResult.Error -> emitToast(res.message)
            }
            _uiState.update { it.copy(adminActionBusy = false) }
        }
    }

    fun unbanUser(identifier: String) {
        viewModelScope.launch {
            _uiState.update { it.copy(adminActionBusy = true) }
            when (val res = repo.unbanUser(identifier.trim())) {
                is ApiResult.Success -> {
                    emitToast(res.data.message ?: "User unbanned.")
                    loadBannedUsers()
                    refreshAdminDashboard()
                }
                is ApiResult.Error -> emitToast(res.message)
            }
            _uiState.update { it.copy(adminActionBusy = false) }
        }
    }

    fun sendDirectMessage(identifier: String, title: String, message: String) {
        viewModelScope.launch {
            _uiState.update { it.copy(adminActionBusy = true) }
            when (val res = repo.sendDirectMessage(identifier.trim(), title.trim().ifBlank { "Admin Message" }, message.trim())) {
                is ApiResult.Success -> emitToast(res.data.message ?: "Message sent.")
                is ApiResult.Error -> emitToast(res.message)
            }
            _uiState.update { it.copy(adminActionBusy = false) }
        }
    }

    fun sendBroadcast(title: String, message: String, mediaUrl: String) {
        viewModelScope.launch {
            _uiState.update { it.copy(adminActionBusy = true) }
            when (val res = repo.sendBroadcast(title.trim().ifBlank { "Announcement" }, message.trim(), mediaUrl.trim())) {
                is ApiResult.Success -> emitToast(res.data.message ?: "Broadcast delivered.")
                is ApiResult.Error -> emitToast(res.message)
            }
            _uiState.update { it.copy(adminActionBusy = false) }
        }
    }

    fun loadScheduledBroadcasts() {
        viewModelScope.launch {
            _uiState.update { it.copy(adminLoading = true) }
            when (val res = repo.getScheduledBroadcasts()) {
                is ApiResult.Success -> _uiState.update { it.copy(scheduledBroadcasts = res.data.broadcasts) }
                is ApiResult.Error -> emitToast(res.message)
            }
            _uiState.update { it.copy(adminLoading = false) }
        }
    }

    fun createScheduledBroadcast(title: String, message: String, mediaUrl: String, scheduledFor: String) {
        viewModelScope.launch {
            _uiState.update { it.copy(adminActionBusy = true) }
            when (val res = repo.createScheduledBroadcast(
                title.trim().ifBlank { "Scheduled Announcement" },
                message.trim(),
                mediaUrl.trim(),
                scheduledFor.trim(),
            )) {
                is ApiResult.Success -> {
                    emitToast("Broadcast scheduled.")
                    loadScheduledBroadcasts()
                }
                is ApiResult.Error -> emitToast(res.message)
            }
            _uiState.update { it.copy(adminActionBusy = false) }
        }
    }

    fun cancelScheduledBroadcast(id: Long) {
        viewModelScope.launch {
            when (val res = repo.cancelScheduledBroadcast(id)) {
                is ApiResult.Success -> {
                    emitToast("Scheduled broadcast cancelled.")
                    loadScheduledBroadcasts()
                }
                is ApiResult.Error -> emitToast(res.message)
            }
        }
    }

    fun loadAdminsList() {
        viewModelScope.launch {
            _uiState.update { it.copy(adminLoading = true) }
            when (val res = repo.getAdminsList()) {
                is ApiResult.Success -> _uiState.update { it.copy(adminsList = res.data.admins) }
                is ApiResult.Error -> emitToast(res.message)
            }
            _uiState.update { it.copy(adminLoading = false) }
        }
    }

    fun addAdmin(identifier: String) {
        viewModelScope.launch {
            _uiState.update { it.copy(adminActionBusy = true) }
            when (val res = repo.addAdmin(identifier.trim())) {
                is ApiResult.Success -> {
                    emitToast(res.data.message ?: "Admin added.")
                    loadAdminsList()
                }
                is ApiResult.Error -> emitToast(res.message)
            }
            _uiState.update { it.copy(adminActionBusy = false) }
        }
    }

    fun removeAdmin(identifier: String) {
        viewModelScope.launch {
            _uiState.update { it.copy(adminActionBusy = true) }
            when (val res = repo.removeAdmin(identifier.trim())) {
                is ApiResult.Success -> {
                    emitToast(res.data.message ?: "Admin removed.")
                    loadAdminsList()
                }
                is ApiResult.Error -> emitToast(res.message)
            }
            _uiState.update { it.copy(adminActionBusy = false) }
        }
    }

    fun loadPremiumUsers() {
        viewModelScope.launch {
            _uiState.update { it.copy(adminLoading = true) }
            when (val res = repo.getPremiumUsers()) {
                is ApiResult.Success -> _uiState.update { it.copy(premiumUsers = res.data.premiumUsers) }
                is ApiResult.Error -> emitToast(res.message)
            }
            _uiState.update { it.copy(adminLoading = false) }
        }
    }

    fun addPremiumUser(identifier: String, duration: String, dailyLimit: Int) {
        viewModelScope.launch {
            _uiState.update { it.copy(adminActionBusy = true) }
            when (val res = repo.addPremiumUser(identifier.trim(), duration.trim(), dailyLimit)) {
                is ApiResult.Success -> {
                    emitToast(res.data.message ?: "Premium activated.")
                    loadPremiumUsers()
                }
                is ApiResult.Error -> emitToast(res.message)
            }
            _uiState.update { it.copy(adminActionBusy = false) }
        }
    }

    fun removePremiumUser(identifier: String) {
        viewModelScope.launch {
            _uiState.update { it.copy(adminActionBusy = true) }
            when (val res = repo.removePremiumUser(identifier.trim())) {
                is ApiResult.Success -> {
                    emitToast(res.data.message ?: "Premium removed.")
                    loadPremiumUsers()
                }
                is ApiResult.Error -> emitToast(res.message)
            }
            _uiState.update { it.copy(adminActionBusy = false) }
        }
    }

    fun loadActivityLogs() {
        viewModelScope.launch {
            _uiState.update { it.copy(adminLoading = true) }
            when (val res = repo.getActivityLogs()) {
                is ApiResult.Success -> _uiState.update { it.copy(activityLogs = res.data.logs) }
                is ApiResult.Error -> emitToast(res.message)
            }
            _uiState.update { it.copy(adminLoading = false) }
        }
    }

    private fun stopAllPolling() {
        jobPollJob?.cancel()
        jobPollJob = null
        waPollJob?.cancel()
        waPollJob = null
    }

    override fun onCleared() {
        super.onCleared()
        stopAllPolling()
    }
}

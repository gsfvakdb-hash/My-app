package com.example.ui.screens

import androidx.activity.compose.BackHandler
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.*
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import com.example.config.AppConfig
import com.example.data.remote.CheckerJobDto
import com.example.ui.components.LanguageToggleChip
import com.example.ui.components.PinMessageBanner
import com.example.ui.components.StatusPill
import com.example.ui.theme.LocalExtendedColors
import com.example.ui.theme.MonoFont
import com.example.ui.viewmodel.ActivePanel
import com.example.ui.viewmodel.AppUiState
import com.example.ui.viewmodel.AppViewModel
import com.example.ui.viewmodel.UserTab
import com.example.util.DhakaTimeFormatter
import com.example.util.LocalStrings

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun UserPanelScreen(
    uiState: AppUiState,
    viewModel: AppViewModel,
    snackbarHostState: SnackbarHostState,
) {
    val s = LocalStrings.current
    val cs = MaterialTheme.colorScheme
    val ext = LocalExtendedColors.current
    val user = uiState.user ?: return

    if (uiState.userTab != UserTab.CHECKER) {
        BackHandler { viewModel.selectUserTab(UserTab.CHECKER) }
    }

    // Zero-permission SAF launchers
    val fileUploadLauncher = rememberLauncherForActivityResult(
        contract = ActivityResultContracts.OpenDocument(),
    ) { uri ->
        if (uri != null) viewModel.uploadCheckFile(uri)
    }
    val saveHasWaLauncher = rememberLauncherForActivityResult(
        contract = ActivityResultContracts.CreateDocument("text/plain"),
    ) { uri ->
        if (uri != null) viewModel.exportHasWaTxt(uri)
    }
    val saveNoWaLauncher = rememberLauncherForActivityResult(
        contract = ActivityResultContracts.CreateDocument("text/plain"),
    ) { uri ->
        if (uri != null) viewModel.exportNoWaTxt(uri)
    }
    val saveReportLauncher = rememberLauncherForActivityResult(
        contract = ActivityResultContracts.CreateDocument(
            "application/vnd.openxmlformats-officedocument.spreadsheetml.sheet",
        ),
    ) { uri ->
        if (uri != null) viewModel.exportFullReportXlsx(uri)
    }

    Scaffold(
        contentWindowInsets = WindowInsets.safeDrawing,
        snackbarHost = { SnackbarHost(snackbarHostState) },
        containerColor = cs.background,
        topBar = {
            TopAppBar(
                title = {
                    Column {
                        Row(
                            verticalAlignment = Alignment.CenterVertically,
                            horizontalArrangement = Arrangement.spacedBy(6.dp),
                        ) {
                            Text(
                                text = user.fullName,
                                style = MaterialTheme.typography.titleMedium,
                                fontWeight = FontWeight.Bold,
                                maxLines = 1,
                                overflow = TextOverflow.Ellipsis,
                            )
                            if (user.isPremium) {
                                StatusPill(
                                    label = "⭐ ${s.premiumBadge}",
                                    containerColor = ext.premiumGoldContainer,
                                    contentColor = ext.premiumGold,
                                )
                            }
                        }
                        Text(
                            text = "@${user.username} • ${
                                if (user.isUnlimited) s.unlimited else "${user.remainingToday}/${user.dailyLimit} left"
                            }",
                            style = MaterialTheme.typography.labelSmall,
                            color = cs.onSurfaceVariant,
                            maxLines = 1,
                        )
                    }
                },
                actions = {
                    if (user.isAdminRole) {
                        IconButton(
                            onClick = { viewModel.switchPanel(ActivePanel.ADMIN) },
                            modifier = Modifier.testTag("switch_to_admin_button"),
                        ) {
                            Icon(
                                Icons.Filled.AdminPanelSettings,
                                contentDescription = s.switchToAdminPanel,
                                tint = cs.primary,
                            )
                        }
                    }
                    IconButton(
                        onClick = { viewModel.selectUserTab(UserTab.LAST_RESULTS) },
                        modifier = Modifier.testTag("last_results_topbar_button"),
                    ) {
                        Icon(Icons.Filled.History, contentDescription = s.lastResultsTitle)
                    }
                    IconButton(
                        onClick = { viewModel.selectUserTab(UserTab.NOTIFICATIONS) },
                        modifier = Modifier.testTag("notifications_topbar_button"),
                    ) {
                        BadgedBox(
                            badge = {
                                if (user.unreadNotifications > 0) {
                                    Badge { Text(user.unreadNotifications.coerceAtMost(99).toString()) }
                                }
                            },
                        ) {
                            Icon(Icons.Filled.Notifications, contentDescription = s.notificationsTitle)
                        }
                    }
                    LanguageToggleChip(
                        label = s.langToggleLabel,
                        onClick = { viewModel.toggleLanguage() },
                        modifier = Modifier.padding(end = 4.dp),
                    )
                    IconButton(
                        onClick = { viewModel.logout() },
                        modifier = Modifier.testTag("user_logout_button"),
                    ) {
                        Icon(Icons.Filled.Logout, contentDescription = s.logoutBtn)
                    }
                },
                colors = TopAppBarDefaults.topAppBarColors(containerColor = cs.surface),
            )
        },
        bottomBar = {
            NavigationBar(containerColor = cs.surface) {
                NavigationBarItem(
                    selected = uiState.userTab == UserTab.CHECKER,
                    onClick = { viewModel.selectUserTab(UserTab.CHECKER) },
                    icon = { Icon(Icons.Filled.FactCheck, contentDescription = s.numberCheckerTitle) },
                    label = { Text("Checker", maxLines = 1, overflow = TextOverflow.Ellipsis) },
                )
                NavigationBarItem(
                    selected = uiState.userTab == UserTab.CONNECT_WA,
                    onClick = { viewModel.selectUserTab(UserTab.CONNECT_WA) },
                    icon = { Icon(Icons.Filled.Link, contentDescription = s.connectWaBtn) },
                    label = { Text("Connect", maxLines = 1, overflow = TextOverflow.Ellipsis) },
                )
                NavigationBarItem(
                    selected = uiState.userTab == UserTab.MY_LIMIT,
                    onClick = { viewModel.selectUserTab(UserTab.MY_LIMIT) },
                    icon = { Icon(Icons.Filled.DataUsage, contentDescription = s.myLimitBtn) },
                    label = { Text("Limit", maxLines = 1, overflow = TextOverflow.Ellipsis) },
                )
                NavigationBarItem(
                    selected = uiState.userTab == UserTab.HOW_TO_USE,
                    onClick = { viewModel.selectUserTab(UserTab.HOW_TO_USE) },
                    icon = { Icon(Icons.Filled.MenuBook, contentDescription = s.howToUseBtn) },
                    label = { Text("Guide", maxLines = 1, overflow = TextOverflow.Ellipsis) },
                )
            }
        },
    ) { innerPadding ->
        Box(
            modifier = Modifier
                .fillMaxSize()
                .padding(innerPadding)
                .consumeWindowInsets(innerPadding),
        ) {
            when (uiState.userTab) {
                UserTab.CHECKER -> UserCheckerHomeContent(
                    uiState = uiState,
                    onRawChanged = viewModel::onRawNumbersChanged,
                    onClear = viewModel::clearRawNumbers,
                    onPickFile = {
                        fileUploadLauncher.launch(
                            arrayOf(
                                "text/plain",
                                "text/csv",
                                "text/comma-separated-values",
                                "application/vnd.openxmlformats-officedocument.spreadsheetml.sheet",
                                "*/*",
                            ),
                        )
                    },
                    onStartCheck = viewModel::startManualCheck,
                    onCancelJob = viewModel::cancelActiveJob,
                    onRefresh = {
                        viewModel.refreshProfile()
                        viewModel.refreshCheckerJobs()
                    },
                    onOpenConnectWa = { viewModel.selectUserTab(UserTab.CONNECT_WA) },
                    onOpenMyLimit = { viewModel.selectUserTab(UserTab.MY_LIMIT) },
                    onOpenHowToUse = { viewModel.selectUserTab(UserTab.HOW_TO_USE) },
                    onOpenAllNumberFile = {
                        viewModel.openExternal(user.links.allNumberFileChannel.ifBlank { AppConfig.ALL_NUMBER_FILE_CHANNEL_LINK })
                    },
                    onDownloadHasWa = {
                        saveHasWaLauncher.launch("has_whatsapp_${DhakaTimeFormatter.exportTimestamp()}.txt")
                    },
                    onDownloadNoWa = {
                        saveNoWaLauncher.launch("no_whatsapp_${DhakaTimeFormatter.exportTimestamp()}.txt")
                    },
                    onDownloadFullReport = {
                        saveReportLauncher.launch("full_report_${DhakaTimeFormatter.exportTimestamp()}.xlsx")
                    },
                )
                UserTab.CONNECT_WA -> WhatsAppConnectContent(
                    title = s.connectWaBtn,
                    waStatus = uiState.userWa,
                    canManageSession = user.isAdminRole || user.userWaMode,
                    loading = uiState.waLoading,
                    error = uiState.waError,
                    onGenerateQr = { fresh -> viewModel.requestWaQr(fresh, adminSlot = false) },
                    onRequestPairingCode = { phone -> viewModel.requestWaPairingCode(phone, adminSlot = false) },
                    onDisconnect = { viewModel.disconnectWa(adminSlot = false) },
                    onRefresh = { viewModel.refreshWaStatus(adminSlot = false) },
                    onBack = { viewModel.selectUserTab(UserTab.CHECKER) },
                )
                UserTab.MY_LIMIT -> MyLimitContent(
                    user = user,
                    onFastAdmin = { viewModel.openExternal(user.links.fastAdmin.ifBlank { AppConfig.FAST_ADMIN_CONTACT_LINK }) },
                    onSecondAdmin = { viewModel.openExternal(user.links.secondAdmin.ifBlank { AppConfig.SECOND_ADMIN_CONTACT_LINK }) },
                    onRefresh = viewModel::refreshProfile,
                    onBack = { viewModel.selectUserTab(UserTab.CHECKER) },
                )
                UserTab.HOW_TO_USE -> HowToUseContent(
                    onBack = { viewModel.selectUserTab(UserTab.CHECKER) },
                    onHome = { viewModel.selectUserTab(UserTab.CHECKER) },
                )
                UserTab.LAST_RESULTS -> LastResultsContent(
                    results = uiState.lastResults,
                    exportBusy = uiState.exportBusy,
                    onRefresh = viewModel::refreshLastResults,
                    onDownloadHasWa = {
                        saveHasWaLauncher.launch("has_whatsapp_${DhakaTimeFormatter.exportTimestamp()}.txt")
                    },
                    onDownloadNoWa = {
                        saveNoWaLauncher.launch("no_whatsapp_${DhakaTimeFormatter.exportTimestamp()}.txt")
                    },
                    onDownloadFullReport = {
                        saveReportLauncher.launch("full_report_${DhakaTimeFormatter.exportTimestamp()}.xlsx")
                    },
                    onBack = { viewModel.selectUserTab(UserTab.CHECKER) },
                )
                UserTab.NOTIFICATIONS -> NotificationsContent(
                    notifications = uiState.notifications,
                    onMarkAllRead = viewModel::markAllNotificationsRead,
                    onOpenMedia = viewModel::openExternal,
                    onBack = { viewModel.selectUserTab(UserTab.CHECKER) },
                )
            }
        }
    }
}

@OptIn(ExperimentalMaterial3Api::class)
@Composable
private fun UserCheckerHomeContent(
    uiState: AppUiState,
    onRawChanged: (String) -> Unit,
    onClear: () -> Unit,
    onPickFile: () -> Unit,
    onStartCheck: () -> Unit,
    onCancelJob: () -> Unit,
    onRefresh: () -> Unit,
    onOpenConnectWa: () -> Unit,
    onOpenMyLimit: () -> Unit,
    onOpenHowToUse: () -> Unit,
    onOpenAllNumberFile: () -> Unit,
    onDownloadHasWa: () -> Unit,
    onDownloadNoWa: () -> Unit,
    onDownloadFullReport: () -> Unit,
) {
    val s = LocalStrings.current
    val cs = MaterialTheme.colorScheme
    val ext = LocalExtendedColors.current
    val user = uiState.user ?: return
    val wa = uiState.userWa
    val preview = uiState.inputPreview
    val activeJob = uiState.activeJob

    var resultTab by remember { mutableIntStateOf(0) }

    Column(
        modifier = Modifier
            .fillMaxSize()
            .verticalScroll(rememberScrollState())
            .padding(horizontal = 16.dp, vertical = 12.dp),
        verticalArrangement = Arrangement.spacedBy(14.dp),
    ) {
        // Admin Pin Message Banner
        if (user.pinMessage.isNotBlank()) {
            PinMessageBanner(message = user.pinMessage)
        }

        // Premium Badge Banner (expiry & daily limit)
        if (user.isPremium) {
            Surface(
                shape = MaterialTheme.shapes.medium,
                color = ext.premiumGoldContainer,
                border = BorderStroke(1.dp, ext.premiumGold.copy(alpha = 0.35f)),
                modifier = Modifier.fillMaxWidth(),
            ) {
                Row(
                    modifier = Modifier.padding(horizontal = 14.dp, vertical = 10.dp),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.SpaceBetween,
                ) {
                    Column(verticalArrangement = Arrangement.spacedBy(2.dp)) {
                        Text(
                            text = "⭐ ${s.premiumBadge} Active",
                            style = MaterialTheme.typography.labelLarge,
                            fontWeight = FontWeight.Bold,
                            color = cs.onTertiaryContainer,
                        )
                        Text(
                            text = "${s.expiresLabel}: ${DhakaTimeFormatter.formatIsoToDhaka(user.premiumExpiresAt)}",
                            style = MaterialTheme.typography.bodySmall,
                            color = cs.onTertiaryContainer,
                        )
                    }
                    StatusPill(
                        label = if (user.isUnlimited) s.unlimited else "${user.dailyLimit}/day",
                        containerColor = cs.surface,
                        contentColor = ext.premiumGold,
                    )
                }
            }
        }

        // 1. WhatsApp Connection Status Card
        Surface(
            onClick = onOpenConnectWa,
            shape = MaterialTheme.shapes.medium,
            color = cs.surface,
            border = BorderStroke(1.dp, cs.outlineVariant),
            modifier = Modifier
                .fillMaxWidth()
                .testTag("wa_status_card"),
        ) {
            Row(
                modifier = Modifier.padding(14.dp),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.SpaceBetween,
            ) {
                Row(
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(10.dp),
                    modifier = Modifier.weight(1f),
                ) {
                    Icon(
                        imageVector = if (wa.connected) Icons.Filled.CheckCircle else Icons.Filled.Cancel,
                        contentDescription = null,
                        tint = if (wa.connected) ext.statusConnected else cs.error,
                    )
                    Column {
                        Text(
                            text = if (wa.connected) "✅ ${s.connected}" else "❌ ${s.disconnected}",
                            style = MaterialTheme.typography.titleSmall,
                            fontWeight = FontWeight.Bold,
                            color = if (wa.connected) ext.statusConnected else cs.error,
                        )
                        Text(
                            text = buildString {
                                append(if (wa.usingSharedAdminWa) s.sharedAdminWa else s.personalWa)
                                if (!wa.phone.isNullOrBlank()) append(" • ${wa.phone}")
                            },
                            style = MaterialTheme.typography.bodySmall,
                            color = cs.onSurfaceVariant,
                        )
                    }
                }
                IconButton(onClick = onRefresh) {
                    Icon(Icons.Filled.Refresh, contentDescription = s.retryBtn)
                }
            }
        }

        // 2, 3, 4. Number Checker Card (Input Box + Upload File + Check Numbers Button)
        Surface(
            shape = MaterialTheme.shapes.large,
            color = cs.surface,
            border = BorderStroke(1.dp, cs.outlineVariant),
            modifier = Modifier.fillMaxWidth(),
        ) {
            Column(
                modifier = Modifier.padding(16.dp),
                verticalArrangement = Arrangement.spacedBy(12.dp),
            ) {
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.SpaceBetween,
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    Text(
                        text = s.numberCheckerTitle,
                        style = MaterialTheme.typography.titleMedium,
                        fontWeight = FontWeight.Bold,
                    )
                    if (uiState.rawNumbersInput.isNotEmpty()) {
                        TextButton(onClick = onClear, contentPadding = PaddingValues(horizontal = 8.dp)) {
                            Text(s.clearBtn)
                        }
                    }
                }

                OutlinedTextField(
                    value = uiState.rawNumbersInput,
                    onValueChange = onRawChanged,
                    label = { Text(s.pasteNumbersLabel) },
                    placeholder = { Text(s.pasteNumbersHint, style = MaterialTheme.typography.bodySmall.copy(fontFamily = MonoFont)) },
                    textStyle = MaterialTheme.typography.bodyMedium.copy(fontFamily = MonoFont),
                    minLines = 4,
                    maxLines = 8,
                    modifier = Modifier
                        .fillMaxWidth()
                        .testTag("numbers_input_box"),
                )

                // Live auto-parse counters
                if (preview.totalTokens > 0) {
                    Row(
                        horizontalArrangement = Arrangement.spacedBy(8.dp),
                        modifier = Modifier.fillMaxWidth(),
                    ) {
                        StatusPill(
                            label = "Valid: ${preview.validNumbers.size}",
                            containerColor = ext.statusConnectedContainer,
                            contentColor = ext.statusConnected,
                        )
                        if (preview.duplicateCount > 0) {
                            StatusPill(
                                label = "Dup: ${preview.duplicateCount}",
                                containerColor = ext.statusWarningContainer,
                                contentColor = ext.statusWarning,
                            )
                        }
                        if (preview.invalidEntries.isNotEmpty()) {
                            StatusPill(
                                label = "Invalid: ${preview.invalidEntries.size}",
                                containerColor = cs.errorContainer,
                                contentColor = cs.error,
                            )
                        }
                    }
                }

                if (!uiState.checkerError.isNullOrBlank()) {
                    Surface(shape = MaterialTheme.shapes.small, color = cs.errorContainer) {
                        Text(
                            text = uiState.checkerError,
                            style = MaterialTheme.typography.bodySmall,
                            color = cs.onErrorContainer,
                            modifier = Modifier
                                .fillMaxWidth()
                                .padding(10.dp),
                        )
                    }
                }

                OutlinedButton(
                    onClick = onPickFile,
                    enabled = !uiState.checkerSubmitting,
                    modifier = Modifier
                        .fillMaxWidth()
                        .height(48.dp)
                        .testTag("upload_file_button"),
                ) {
                    Icon(Icons.Filled.UploadFile, contentDescription = null)
                    Spacer(Modifier.width(8.dp))
                    Text(s.uploadFileBtn)
                }

                val isRunning = activeJob?.isInFlight == true
                Button(
                    onClick = onStartCheck,
                    enabled = !uiState.checkerSubmitting && uiState.rawNumbersInput.isNotBlank(),
                    modifier = Modifier
                        .fillMaxWidth()
                        .height(50.dp)
                        .testTag("check_numbers_button"),
                ) {
                    if (uiState.checkerSubmitting) {
                        CircularProgressIndicator(
                            modifier = Modifier.size(18.dp),
                            strokeWidth = 2.dp,
                            color = cs.onPrimary,
                        )
                        Spacer(Modifier.width(8.dp))
                    } else {
                        Icon(if (isRunning) Icons.Filled.Queue else Icons.Filled.PlayArrow, contentDescription = null)
                        Spacer(Modifier.width(6.dp))
                    }
                    Text(if (isRunning) s.addToQueueBtn else s.checkNumbersBtn)
                }
            }
        }

        // Live Progress Card (Found, Not Found, Error, Done/Total + Cancel)
        if (activeJob != null) {
            LiveJobProgressCard(
                job = activeJob,
                queuedCount = uiState.queuedCount,
                onCancel = onCancelJob,
            )
        }

        // 5. Inline Results & 3 Export Buttons
        val hasWaList = if (activeJob != null && (activeJob.hasWhatsapp.isNotEmpty() || activeJob.noWhatsapp.isNotEmpty())) {
            activeJob.hasWhatsapp
        } else {
            uiState.lastResults.hasWhatsapp
        }
        val noWaList = if (activeJob != null && (activeJob.hasWhatsapp.isNotEmpty() || activeJob.noWhatsapp.isNotEmpty())) {
            activeJob.noWhatsapp
        } else {
            uiState.lastResults.noWhatsapp
        }

        if (hasWaList.isNotEmpty() || noWaList.isNotEmpty()) {
            Surface(
                shape = MaterialTheme.shapes.large,
                color = cs.surface,
                border = BorderStroke(1.dp, cs.outlineVariant),
                modifier = Modifier.fillMaxWidth(),
            ) {
                Column(
                    modifier = Modifier.padding(16.dp),
                    verticalArrangement = Arrangement.spacedBy(12.dp),
                ) {
                    Text(
                        text = s.lastResultsTitle,
                        style = MaterialTheme.typography.titleMedium,
                        fontWeight = FontWeight.Bold,
                    )
                    SingleChoiceSegmentedButtonRow(modifier = Modifier.fillMaxWidth()) {
                        SegmentedButton(
                            selected = resultTab == 0,
                            onClick = { resultTab = 0 },
                            shape = SegmentedButtonDefaults.itemShape(0, 2),
                        ) { Text("${s.hasWaTab} (${hasWaList.size})", maxLines = 1) }
                        SegmentedButton(
                            selected = resultTab == 1,
                            onClick = { resultTab = 1 },
                            shape = SegmentedButtonDefaults.itemShape(1, 2),
                        ) { Text("${s.noWaTab} (${noWaList.size})", maxLines = 1) }
                    }

                    val shown = (if (resultTab == 0) hasWaList else noWaList).take(12)
                    if (shown.isEmpty()) {
                        Text(
                            text = "No numbers in this tab.",
                            style = MaterialTheme.typography.bodySmall,
                            color = cs.onSurfaceVariant,
                        )
                    } else {
                        Surface(
                            shape = MaterialTheme.shapes.small,
                            color = cs.surfaceVariant.copy(alpha = 0.5f),
                            modifier = Modifier.fillMaxWidth(),
                        ) {
                            Column(modifier = Modifier.padding(12.dp), verticalArrangement = Arrangement.spacedBy(4.dp)) {
                                shown.forEach { num ->
                                    Text(
                                        text = num,
                                        style = MaterialTheme.typography.bodySmall.copy(fontFamily = MonoFont),
                                        color = if (resultTab == 0) ext.statusConnected else cs.onSurface,
                                    )
                                }
                                val totalInTab = if (resultTab == 0) hasWaList.size else noWaList.size
                                if (totalInTab > shown.size) {
                                    Text(
                                        text = "+ ${totalInTab - shown.size} more (export or tap History icon to view all)",
                                        style = MaterialTheme.typography.labelSmall,
                                        color = cs.onSurfaceVariant,
                                    )
                                }
                            }
                        }
                    }

                    // 3 Export buttons
                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        horizontalArrangement = Arrangement.spacedBy(8.dp),
                    ) {
                        OutlinedButton(
                            onClick = onDownloadHasWa,
                            enabled = !uiState.exportBusy && hasWaList.isNotEmpty(),
                            contentPadding = PaddingValues(horizontal = 8.dp, vertical = 10.dp),
                            modifier = Modifier
                                .weight(1f)
                                .testTag("download_has_wa_btn"),
                        ) {
                            Text(s.downloadHasWaBtn, maxLines = 1, style = MaterialTheme.typography.labelSmall)
                        }
                        OutlinedButton(
                            onClick = onDownloadNoWa,
                            enabled = !uiState.exportBusy && noWaList.isNotEmpty(),
                            contentPadding = PaddingValues(horizontal = 8.dp, vertical = 10.dp),
                            modifier = Modifier
                                .weight(1f)
                                .testTag("download_no_wa_btn"),
                        ) {
                            Text(s.downloadNoWaBtn, maxLines = 1, style = MaterialTheme.typography.labelSmall)
                        }
                    }
                    FilledTonalButton(
                        onClick = onDownloadFullReport,
                        enabled = !uiState.exportBusy,
                        modifier = Modifier
                            .fillMaxWidth()
                            .height(48.dp)
                            .testTag("download_full_report_btn"),
                    ) {
                        Icon(Icons.Filled.Download, contentDescription = null, modifier = Modifier.size(18.dp))
                        Spacer(Modifier.width(8.dp))
                        Text(s.downloadFullReportBtn)
                    }
                }
            }
        }

        // 4 Main Quick-Action Buttons Grid (Connect WA, My Limit, How to Use, All Number File)
        Row(
            modifier = Modifier.fillMaxWidth(),
            horizontalArrangement = Arrangement.spacedBy(10.dp),
        ) {
            QuickActionTile(
                title = s.connectWaBtn,
                icon = Icons.Filled.QrCodeScanner,
                onClick = onOpenConnectWa,
                accent = true,
                modifier = Modifier
                    .weight(1f)
                    .testTag("grid_connect_wa_btn"),
            )
            QuickActionTile(
                title = s.myLimitBtn,
                icon = Icons.Filled.Speed,
                onClick = onOpenMyLimit,
                modifier = Modifier
                    .weight(1f)
                    .testTag("grid_my_limit_btn"),
            )
        }
        Row(
            modifier = Modifier.fillMaxWidth(),
            horizontalArrangement = Arrangement.spacedBy(10.dp),
        ) {
            QuickActionTile(
                title = s.howToUseBtn,
                icon = Icons.Filled.MenuBook,
                onClick = onOpenHowToUse,
                modifier = Modifier
                    .weight(1f)
                    .testTag("grid_how_to_use_btn"),
            )
            QuickActionTile(
                title = s.allNumberFileBtn,
                icon = Icons.Filled.FolderShared,
                onClick = onOpenAllNumberFile,
                modifier = Modifier
                    .weight(1f)
                    .testTag("grid_all_number_file_btn"),
            )
        }

        Spacer(Modifier.height(8.dp))
    }
}

@Composable
private fun QuickActionTile(
    title: String,
    icon: androidx.compose.ui.graphics.vector.ImageVector,
    onClick: () -> Unit,
    modifier: Modifier = Modifier,
    accent: Boolean = false,
) {
    val cs = MaterialTheme.colorScheme
    Surface(
        onClick = onClick,
        modifier = modifier.heightIn(min = 66.dp),
        shape = MaterialTheme.shapes.medium,
        color = if (accent) cs.primaryContainer else cs.surface,
        border = BorderStroke(1.dp, if (accent) cs.primary.copy(alpha = 0.35f) else cs.outlineVariant),
    ) {
        Row(
            modifier = Modifier.padding(horizontal = 12.dp, vertical = 14.dp),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(10.dp),
        ) {
            Icon(
                imageVector = icon,
                contentDescription = null,
                tint = if (accent) cs.primary else cs.secondary,
                modifier = Modifier.size(22.dp),
            )
            Text(
                text = title,
                style = MaterialTheme.typography.labelLarge,
                color = if (accent) cs.onPrimaryContainer else cs.onSurface,
                maxLines = 2,
                overflow = TextOverflow.Ellipsis,
            )
        }
    }
}

@Composable
private fun LiveJobProgressCard(
    job: CheckerJobDto,
    queuedCount: Int,
    onCancel: () -> Unit,
) {
    val s = LocalStrings.current
    val cs = MaterialTheme.colorScheme
    val ext = LocalExtendedColors.current

    Surface(
        shape = MaterialTheme.shapes.large,
        color = cs.surface,
        border = BorderStroke(1.dp, cs.primary.copy(alpha = if (job.isInFlight) 0.5f else 0.18f)),
        modifier = Modifier.fillMaxWidth(),
    ) {
        Column(
            modifier = Modifier.padding(16.dp),
            verticalArrangement = Arrangement.spacedBy(10.dp),
        ) {
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.SpaceBetween,
                verticalAlignment = Alignment.CenterVertically,
            ) {
                Row(
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(8.dp),
                ) {
                    Text(
                        text = "${s.progressLabel}: ${job.doneCount}/${job.totalCount}",
                        style = MaterialTheme.typography.titleSmall.copy(fontFamily = MonoFont),
                        fontWeight = FontWeight.Bold,
                    )
                    StatusPill(
                        label = job.status.uppercase(),
                        containerColor = when (job.status) {
                            "completed" -> ext.statusConnectedContainer
                            "failed", "cancelled" -> cs.errorContainer
                            else -> cs.secondaryContainer
                        },
                        contentColor = when (job.status) {
                            "completed" -> ext.statusConnected
                            "failed", "cancelled" -> cs.error
                            else -> cs.secondary
                        },
                    )
                }
                if (job.isInFlight) {
                    TextButton(onClick = onCancel) {
                        Text(s.cancelBtn, color = cs.error)
                    }
                }
            }

            LinearProgressIndicator(
                progress = { job.progressFraction },
                modifier = Modifier
                    .fillMaxWidth()
                    .height(8.dp),
                trackColor = cs.surfaceVariant,
            )

            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.SpaceBetween,
            ) {
                Text("✅ ${s.foundLabel}: ${job.foundCount}", style = MaterialTheme.typography.labelMedium, color = ext.statusConnected)
                Text("❌ ${s.notFoundLabel}: ${job.notFoundCount}", style = MaterialTheme.typography.labelMedium, color = cs.onSurfaceVariant)
                Text("⚠️ ${s.errorLabel}: ${job.errorCount}", style = MaterialTheme.typography.labelMedium, color = cs.error)
            }

            if (queuedCount > 0) {
                Text(
                    text = "${s.queuedLabel}: $queuedCount pending batch(es)",
                    style = MaterialTheme.typography.labelSmall,
                    color = cs.secondary,
                )
            }

            if (!job.errorMessage.isNullOrBlank()) {
                Text(
                    text = job.errorMessage,
                    style = MaterialTheme.typography.bodySmall,
                    color = cs.error,
                )
            }
        }
    }
}

package com.example.ui.screens

import androidx.activity.compose.BackHandler
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.animation.AnimatedVisibility
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.*
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import com.example.ui.components.LanguageToggleChip
import com.example.ui.theme.LocalExtendedColors
import com.example.ui.viewmodel.ActivePanel
import com.example.ui.viewmodel.AdminDestination
import com.example.ui.viewmodel.AppUiState
import com.example.ui.viewmodel.AppViewModel
import com.example.util.DhakaTimeFormatter
import com.example.util.LocalStrings
import kotlinx.coroutines.launch

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun AdminPanelScreen(
    uiState: AppUiState,
    viewModel: AppViewModel,
    snackbarHostState: SnackbarHostState,
) {
    val s = LocalStrings.current
    val cs = MaterialTheme.colorScheme
    val ext = LocalExtendedColors.current
    val user = uiState.user ?: return

    val drawerState = rememberDrawerState(DrawerValue.Closed)
    val scope = rememberCoroutineScope()

    // Expandable submenu states inside ☰ Navigation Drawer
    var expBan by remember { mutableStateOf(false) }
    var expBroadcast by remember { mutableStateOf(false) }
    var expUserTools by remember { mutableStateOf(false) }
    var expSettings by remember { mutableStateOf(false) }
    var expAdminMgmt by remember { mutableStateOf(false) }
    var expPremium by remember { mutableStateOf(false) }

    // SAF launcher for Export Users (.xlsx)
    val exportUsersLauncher = rememberLauncherForActivityResult(
        contract = ActivityResultContracts.CreateDocument(
            "application/vnd.openxmlformats-officedocument.spreadsheetml.sheet",
        ),
    ) { uri ->
        if (uri != null) viewModel.exportAdminUsersXlsx(uri)
    }

    fun navigate(dest: AdminDestination) {
        viewModel.selectAdminDest(dest)
        scope.launch { drawerState.close() }
    }

    BackHandler(enabled = drawerState.isOpen || uiState.adminDest != AdminDestination.DASHBOARD) {
        if (drawerState.isOpen) {
            scope.launch { drawerState.close() }
        } else {
            viewModel.selectAdminDest(AdminDestination.DASHBOARD)
        }
    }

    ModalNavigationDrawer(
        drawerState = drawerState,
        drawerContent = {
            ModalDrawerSheet(
                modifier = Modifier.widthIn(max = 310.dp),
                drawerContainerColor = cs.surface,
            ) {
                Column(
                    modifier = Modifier
                        .fillMaxSize()
                        .verticalScroll(rememberScrollState()),
                ) {
                    // Drawer Brand Header
                    Box(
                        modifier = Modifier
                            .fillMaxWidth()
                            .background(Brush.linearGradient(listOf(ext.heroStart, ext.heroEnd)))
                            .statusBarsPadding()
                            .padding(horizontal = 18.dp, vertical = 20.dp),
                    ) {
                        Column(verticalArrangement = Arrangement.spacedBy(6.dp)) {
                            Row(
                                verticalAlignment = Alignment.CenterVertically,
                                horizontalArrangement = Arrangement.spacedBy(8.dp),
                            ) {
                                Icon(Icons.Filled.AdminPanelSettings, contentDescription = null, tint = Color.White)
                                Text(
                                    text = s.adminPanelTitle,
                                    style = MaterialTheme.typography.titleLarge,
                                    fontWeight = FontWeight.Bold,
                                    color = Color.White,
                                )
                            }
                            Text(
                                text = "${user.fullName} (@${user.username})",
                                style = MaterialTheme.typography.bodySmall,
                                color = Color.White.copy(alpha = 0.9f),
                            )
                            Text(
                                text = if (user.isSuperAdmin) "👑 SUPER ADMIN" else "🛡️ ADMIN",
                                style = MaterialTheme.typography.labelSmall,
                                fontWeight = FontWeight.Bold,
                                color = Color(0xFFFDEBC8),
                            )
                        }
                    }

                    Spacer(Modifier.height(8.dp))

                    // Switch to User Panel
                    DrawerSimpleItem(
                        label = "↔️ ${s.switchToUserPanel}",
                        icon = Icons.Filled.SwitchAccount,
                        selected = false,
                        onClick = {
                            scope.launch { drawerState.close() }
                            viewModel.switchPanel(ActivePanel.USER)
                        },
                        tag = "drawer_switch_user_panel",
                    )

                    HorizontalDivider(modifier = Modifier.padding(vertical = 6.dp))

                    // Primary 7+ Admin Menu items
                    DrawerSimpleItem(
                        label = s.dashboardMenu,
                        icon = Icons.Filled.Dashboard,
                        selected = uiState.adminDest == AdminDestination.DASHBOARD,
                        onClick = { navigate(AdminDestination.DASHBOARD) },
                    )
                    DrawerSimpleItem(
                        label = "👥 ${s.allUsersMenu}",
                        icon = Icons.Filled.People,
                        selected = uiState.adminDest == AdminDestination.ALL_USERS,
                        onClick = { navigate(AdminDestination.ALL_USERS) },
                    )
                    DrawerSimpleItem(
                        label = "📊 ${s.statisticsMenu}",
                        icon = Icons.Filled.BarChart,
                        selected = uiState.adminDest == AdminDestination.STATISTICS,
                        onClick = { navigate(AdminDestination.STATISTICS) },
                    )
                    DrawerSimpleItem(
                        label = "📤 ${s.exportUsersMenu}",
                        icon = Icons.Filled.FileDownload,
                        selected = false,
                        onClick = {
                            scope.launch { drawerState.close() }
                            exportUsersLauncher.launch("users_export_${DhakaTimeFormatter.exportTimestamp()}.xlsx")
                        },
                    )
                    DrawerSimpleItem(
                        label = "🏆 ${s.topUsersMenu}",
                        icon = Icons.Filled.EmojiEvents,
                        selected = uiState.adminDest == AdminDestination.TOP_USERS,
                        onClick = { navigate(AdminDestination.TOP_USERS) },
                    )
                    DrawerSimpleItem(
                        label = "📊 ${s.checkHistoryMenu}",
                        icon = Icons.Filled.History,
                        selected = uiState.adminDest == AdminDestination.CHECK_HISTORY,
                        onClick = { navigate(AdminDestination.CHECK_HISTORY) },
                    )
                    DrawerSimpleItem(
                        label = "🤖 ${s.appOnOffMenu}",
                        icon = Icons.Filled.PowerSettingsNew,
                        selected = uiState.adminDest == AdminDestination.APP_ON_OFF,
                        onClick = { navigate(AdminDestination.APP_ON_OFF) },
                    )
                    DrawerSimpleItem(
                        label = "📌 ${s.pinMessageMenu}",
                        icon = Icons.Filled.PushPin,
                        selected = uiState.adminDest == AdminDestination.PIN_MESSAGE,
                        onClick = { navigate(AdminDestination.PIN_MESSAGE) },
                    )

                    HorizontalDivider(modifier = Modifier.padding(vertical = 6.dp))

                    // Expandable Sub-Menus (▼)
                    DrawerExpandableGroup(
                        title = "🔐 ${s.banToolsMenu}",
                        expanded = expBan,
                        onToggle = { expBan = !expBan },
                    ) {
                        DrawerSubItem("🚫 Ban / Unban User", uiState.adminDest == AdminDestination.BAN_TOOLS) {
                            navigate(AdminDestination.BAN_TOOLS)
                        }
                        DrawerSubItem("🚫 Banned List", uiState.adminDest == AdminDestination.BANNED_LIST) {
                            navigate(AdminDestination.BANNED_LIST)
                        }
                    }

                    DrawerExpandableGroup(
                        title = "📢 ${s.broadcastMenu}",
                        expanded = expBroadcast,
                        onToggle = { expBroadcast = !expBroadcast },
                    ) {
                        DrawerSubItem("📢 Instant Broadcast", uiState.adminDest == AdminDestination.BROADCAST) {
                            navigate(AdminDestination.BROADCAST)
                        }
                        DrawerSubItem("📣 Scheduled Broadcast", uiState.adminDest == AdminDestination.SCHEDULED_BROADCAST) {
                            navigate(AdminDestination.SCHEDULED_BROADCAST)
                        }
                    }

                    DrawerExpandableGroup(
                        title = "👤 ${s.userToolsMenu}",
                        expanded = expUserTools,
                        onToggle = { expUserTools = !expUserTools },
                    ) {
                        DrawerSubItem("🔍 User Search & Full Info", uiState.adminDest == AdminDestination.USER_SEARCH) {
                            navigate(AdminDestination.USER_SEARCH)
                        }
                        DrawerSubItem("💬 Message to User", uiState.adminDest == AdminDestination.MESSAGE_USER) {
                            navigate(AdminDestination.MESSAGE_USER)
                        }
                    }

                    DrawerExpandableGroup(
                        title = "⚙️ ${s.appSettingsMenu}",
                        expanded = expSettings,
                        onToggle = { expSettings = !expSettings },
                    ) {
                        DrawerSubItem("⏱ Delay / 🔢 Limit / 💬 Welcome / 🔗 WA Mode", uiState.adminDest == AdminDestination.APP_SETTINGS) {
                            navigate(AdminDestination.APP_SETTINGS)
                        }
                        DrawerSubItem("🔗 Admin WhatsApp Session", uiState.adminDest == AdminDestination.CONNECT_WA) {
                            navigate(AdminDestination.CONNECT_WA)
                        }
                    }

                    DrawerExpandableGroup(
                        title = "👑 ${s.adminMgmtMenu}",
                        expanded = expAdminMgmt,
                        onToggle = { expAdminMgmt = !expAdminMgmt },
                    ) {
                        DrawerSubItem("➕ Add / ➖ Remove Admin", uiState.adminDest == AdminDestination.ADMIN_MANAGEMENT) {
                            navigate(AdminDestination.ADMIN_MANAGEMENT)
                        }
                    }

                    DrawerExpandableGroup(
                        title = "⭐ ${s.premiumUsersMenu}",
                        expanded = expPremium,
                        onToggle = { expPremium = !expPremium },
                    ) {
                        DrawerSubItem("➕ Add / ➖ Remove / 📋 List", uiState.adminDest == AdminDestination.PREMIUM_USERS) {
                            navigate(AdminDestination.PREMIUM_USERS)
                        }
                    }

                    HorizontalDivider(modifier = Modifier.padding(vertical = 6.dp))

                    DrawerSimpleItem(
                        label = s.activityLogsMenu,
                        icon = Icons.Filled.ReceiptLong,
                        selected = uiState.adminDest == AdminDestination.ACTIVITY_LOGS,
                        onClick = { navigate(AdminDestination.ACTIVITY_LOGS) },
                    )
                    DrawerSimpleItem(
                        label = s.logoutBtn,
                        icon = Icons.Filled.Logout,
                        selected = false,
                        onClick = {
                            scope.launch { drawerState.close() }
                            viewModel.logout()
                        },
                    )
                    Spacer(Modifier.height(20.dp))
                }
            }
        },
    ) {
        Scaffold(
            contentWindowInsets = WindowInsets.safeDrawing,
            snackbarHost = { SnackbarHost(snackbarHostState) },
            containerColor = cs.background,
            topBar = {
                TopAppBar(
                    navigationIcon = {
                        IconButton(
                            onClick = { scope.launch { drawerState.open() } },
                            modifier = Modifier.testTag("admin_drawer_menu_button"),
                        ) {
                            Icon(Icons.Filled.Menu, contentDescription = "Open admin menu")
                        }
                    },
                    title = {
                        Text(
                            text = when (uiState.adminDest) {
                                AdminDestination.DASHBOARD -> s.adminPanelTitle
                                AdminDestination.CONNECT_WA -> "Admin WhatsApp"
                                AdminDestination.ALL_USERS -> s.allUsersMenu
                                AdminDestination.STATISTICS -> s.statisticsMenu
                                AdminDestination.TOP_USERS -> s.topUsersMenu
                                AdminDestination.CHECK_HISTORY -> s.checkHistoryMenu
                                AdminDestination.APP_ON_OFF -> s.appOnOffMenu
                                AdminDestination.PIN_MESSAGE -> s.pinMessageMenu
                                AdminDestination.BAN_TOOLS -> s.banToolsMenu
                                AdminDestination.BANNED_LIST -> "Banned Users"
                                AdminDestination.BROADCAST -> "Instant Broadcast"
                                AdminDestination.SCHEDULED_BROADCAST -> "Scheduled Broadcast"
                                AdminDestination.USER_SEARCH -> "User Search"
                                AdminDestination.MESSAGE_USER -> "Message to User"
                                AdminDestination.USER_DETAIL -> "Full User Info"
                                AdminDestination.APP_SETTINGS -> s.appSettingsMenu
                                AdminDestination.ADMIN_MANAGEMENT -> s.adminMgmtMenu
                                AdminDestination.PREMIUM_USERS -> s.premiumUsersMenu
                                AdminDestination.ACTIVITY_LOGS -> s.activityLogsMenu
                            },
                            style = MaterialTheme.typography.titleMedium,
                            fontWeight = FontWeight.Bold,
                            maxLines = 1,
                            overflow = TextOverflow.Ellipsis,
                        )
                    },
                    actions = {
                        IconButton(
                            onClick = { viewModel.switchPanel(ActivePanel.USER) },
                            modifier = Modifier.testTag("topbar_switch_user_panel"),
                        ) {
                            Icon(Icons.Filled.Person, contentDescription = s.switchToUserPanel)
                        }
                        LanguageToggleChip(
                            label = s.langToggleLabel,
                            onClick = viewModel::toggleLanguage,
                            modifier = Modifier.padding(end = 8.dp),
                        )
                    },
                    colors = TopAppBarDefaults.topAppBarColors(containerColor = cs.surface),
                )
            },
        ) { innerPadding ->
            Box(
                modifier = Modifier
                    .fillMaxSize()
                    .padding(innerPadding)
                    .consumeWindowInsets(innerPadding),
            ) {
                when (uiState.adminDest) {
                    AdminDestination.DASHBOARD -> AdminDashboardContent(
                        uiState = uiState,
                        onRefresh = viewModel::refreshAdminDashboard,
                        onManageWa = { viewModel.selectAdminDest(AdminDestination.CONNECT_WA) },
                        onDisconnectWa = { viewModel.disconnectWa(adminSlot = true) },
                        onOpenDest = viewModel::selectAdminDest,
                        onExportUsers = {
                            exportUsersLauncher.launch("users_export_${DhakaTimeFormatter.exportTimestamp()}.xlsx")
                        },
                    )
                    AdminDestination.CONNECT_WA -> WhatsAppConnectContent(
                        title = "Admin WhatsApp Session",
                        waStatus = uiState.adminWa,
                        canManageSession = true,
                        loading = uiState.waLoading,
                        error = uiState.waError,
                        onGenerateQr = { fresh -> viewModel.requestWaQr(fresh, adminSlot = true) },
                        onRequestPairingCode = { phone -> viewModel.requestWaPairingCode(phone, adminSlot = true) },
                        onDisconnect = { viewModel.disconnectWa(adminSlot = true) },
                        onRefresh = { viewModel.refreshWaStatus(adminSlot = true) },
                        onBack = { viewModel.selectAdminDest(AdminDestination.DASHBOARD) },
                    )
                    AdminDestination.ALL_USERS -> AdminAllUsersContent(
                        users = uiState.adminUsers,
                        loading = uiState.adminLoading,
                        onRefresh = { viewModel.loadAdminUsers(filter = "all") },
                        onUserClick = { viewModel.openUserDetail(it.id) },
                        onExportUsers = {
                            exportUsersLauncher.launch("users_export_${DhakaTimeFormatter.exportTimestamp()}.xlsx")
                        },
                    )
                    AdminDestination.STATISTICS -> AdminStatisticsContent(
                        stats = uiState.adminStats,
                        loading = uiState.adminLoading,
                        onRefresh = viewModel::loadAdminStatistics,
                    )
                    AdminDestination.TOP_USERS -> AdminTopUsersContent(
                        topUsers = uiState.topUsers,
                        loading = uiState.adminLoading,
                        onRefresh = viewModel::loadTopUsers,
                        onUserClick = { viewModel.openUserDetail(it.id) },
                    )
                    AdminDestination.CHECK_HISTORY -> AdminCheckHistoryContent(
                        history = uiState.checkHistory,
                        loading = uiState.adminLoading,
                        onRefresh = viewModel::loadCheckHistory,
                    )
                    AdminDestination.APP_ON_OFF -> AdminMaintenanceContent(
                        settings = uiState.appSettings,
                        busy = uiState.adminActionBusy,
                        onToggle = { enabled ->
                            viewModel.updateSettings(
                                com.example.data.remote.UpdateSettingsRequestDto(maintenanceMode = enabled),
                                if (enabled) "App switched to Maintenance Mode." else "App is now Online.",
                            )
                        },
                    )
                    AdminDestination.PIN_MESSAGE -> AdminPinMessageContent(
                        currentPin = uiState.appSettings.pinMessage,
                        busy = uiState.adminActionBusy,
                        onSave = { msg ->
                            viewModel.updateSettings(
                                com.example.data.remote.UpdateSettingsRequestDto(pinMessage = msg),
                                if (msg.isBlank()) "Pin message cleared." else "Pin message updated.",
                            )
                        },
                    )
                    AdminDestination.BAN_TOOLS -> AdminBanToolsContent(
                        busy = uiState.adminActionBusy,
                        onBan = viewModel::banUser,
                        onUnban = viewModel::unbanUser,
                        onOpenBannedList = { viewModel.selectAdminDest(AdminDestination.BANNED_LIST) },
                    )
                    AdminDestination.BANNED_LIST -> AdminBannedListContent(
                        users = uiState.bannedUsers,
                        loading = uiState.adminLoading,
                        onUnban = { viewModel.unbanUser(it.id.toString()) },
                        onRefresh = viewModel::loadBannedUsers,
                    )
                    AdminDestination.BROADCAST -> AdminInstantBroadcastContent(
                        busy = uiState.adminActionBusy,
                        onSend = viewModel::sendBroadcast,
                    )
                    AdminDestination.SCHEDULED_BROADCAST -> AdminScheduledBroadcastContent(
                        broadcasts = uiState.scheduledBroadcasts,
                        busy = uiState.adminActionBusy,
                        onSchedule = viewModel::createScheduledBroadcast,
                        onCancel = viewModel::cancelScheduledBroadcast,
                        onRefresh = viewModel::loadScheduledBroadcasts,
                    )
                    AdminDestination.USER_SEARCH -> AdminUserSearchContent(
                        results = uiState.searchResults,
                        loading = uiState.adminLoading,
                        onSearch = viewModel::searchUsers,
                        onUserClick = { viewModel.openUserDetail(it.id) },
                    )
                    AdminDestination.MESSAGE_USER -> AdminDirectMessageContent(
                        busy = uiState.adminActionBusy,
                        onSend = viewModel::sendDirectMessage,
                    )
                    AdminDestination.USER_DETAIL -> AdminUserDetailContent(
                        detail = uiState.selectedUserDetail,
                        loading = uiState.adminLoading,
                        busy = uiState.adminActionBusy,
                        onBan = { id -> viewModel.banUser(id.toString(), "Banned from User Detail") },
                        onUnban = { id -> viewModel.unbanUser(id.toString()) },
                        onBack = { viewModel.selectAdminDest(AdminDestination.ALL_USERS) },
                    )
                    AdminDestination.APP_SETTINGS -> AdminSettingsContent(
                        settings = uiState.appSettings,
                        busy = uiState.adminActionBusy,
                        onSave = { req -> viewModel.updateSettings(req, "App settings saved.") },
                    )
                    AdminDestination.ADMIN_MANAGEMENT -> AdminManagementContent(
                        admins = uiState.adminsList,
                        busy = uiState.adminActionBusy,
                        onAdd = viewModel::addAdmin,
                        onRemove = viewModel::removeAdmin,
                        onRefresh = viewModel::loadAdminsList,
                    )
                    AdminDestination.PREMIUM_USERS -> AdminPremiumContent(
                        items = uiState.premiumUsers,
                        busy = uiState.adminActionBusy,
                        onAdd = viewModel::addPremiumUser,
                        onRemove = viewModel::removePremiumUser,
                        onRefresh = viewModel::loadPremiumUsers,
                    )
                    AdminDestination.ACTIVITY_LOGS -> AdminActivityLogsContent(
                        logs = uiState.activityLogs,
                        loading = uiState.adminLoading,
                        onRefresh = viewModel::loadActivityLogs,
                    )
                }
            }
        }
    }
}

@Composable
private fun DrawerSimpleItem(
    label: String,
    icon: ImageVector,
    selected: Boolean,
    onClick: () -> Unit,
    tag: String? = null,
) {
    NavigationDrawerItem(
        label = { Text(label, maxLines = 1, overflow = TextOverflow.Ellipsis) },
        icon = { Icon(icon, contentDescription = null) },
        selected = selected,
        onClick = onClick,
        modifier = Modifier
            .padding(NavigationDrawerItemDefaults.ItemPadding)
            .let { if (tag != null) it.testTag(tag) else it },
    )
}

@Composable
private fun DrawerExpandableGroup(
    title: String,
    expanded: Boolean,
    onToggle: () -> Unit,
    content: @Composable ColumnScope.() -> Unit,
) {
    val cs = MaterialTheme.colorScheme
    Column(modifier = Modifier.fillMaxWidth()) {
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .clickable(onClick = onToggle)
                .padding(horizontal = 24.dp, vertical = 12.dp),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.SpaceBetween,
        ) {
            Text(
                text = title,
                style = MaterialTheme.typography.labelLarge,
                color = cs.onSurface,
                fontWeight = FontWeight.SemiBold,
            )
            Icon(
                imageVector = if (expanded) Icons.Filled.ExpandLess else Icons.Filled.ExpandMore,
                contentDescription = if (expanded) "Collapse" else "Expand",
                tint = cs.onSurfaceVariant,
            )
        }
        AnimatedVisibility(visible = expanded) {
            Column(
                modifier = Modifier
                    .fillMaxWidth()
                    .padding(start = 24.dp, end = 12.dp, bottom = 4.dp),
                content = content,
            )
        }
    }
}

@Composable
private fun DrawerSubItem(
    label: String,
    selected: Boolean,
    onClick: () -> Unit,
) {
    NavigationDrawerItem(
        label = { Text(label, style = MaterialTheme.typography.bodySmall, maxLines = 1, overflow = TextOverflow.Ellipsis) },
        selected = selected,
        onClick = onClick,
        modifier = Modifier.height(42.dp),
    )
}

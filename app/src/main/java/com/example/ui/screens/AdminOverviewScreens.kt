package com.example.ui.screens

import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.*
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import com.example.data.remote.*
import com.example.ui.components.MetricCard
import com.example.ui.components.PinMessageBanner
import com.example.ui.components.StatusPill
import com.example.ui.theme.LocalExtendedColors
import com.example.ui.theme.MonoFont
import com.example.ui.viewmodel.AdminDestination
import com.example.ui.viewmodel.AppUiState
import com.example.util.DhakaTimeFormatter
import com.example.util.LocalStrings

@Composable
fun AdminDashboardContent(
    uiState: AppUiState,
    onRefresh: () -> Unit,
    onManageWa: () -> Unit,
    onDisconnectWa: () -> Unit,
    onOpenDest: (AdminDestination) -> Unit,
    onExportUsers: () -> Unit,
) {
    val s = LocalStrings.current
    val cs = MaterialTheme.colorScheme
    val ext = LocalExtendedColors.current
    val dash = uiState.adminDashboard
    val wa = uiState.adminWa

    Column(
        modifier = Modifier
            .fillMaxSize()
            .verticalScroll(rememberScrollState())
            .padding(16.dp),
        verticalArrangement = Arrangement.spacedBy(14.dp),
    ) {
        if (uiState.adminLoading && dash == null) {
            LinearProgressIndicator(modifier = Modifier.fillMaxWidth())
        }

        // 4 Summary Cards: Total Users, Active Users, Banned Users, App Status
        Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(10.dp)) {
            MetricCard(
                title = "👥 ${s.totalUsers}",
                value = (dash?.totalUsers ?: 0).toString(),
                icon = Icons.Filled.People,
                tint = cs.primary,
                containerTint = cs.primaryContainer,
                subtitle = "+${dash?.joinedToday ?: 0} today",
                modifier = Modifier.weight(1f),
            )
            MetricCard(
                title = "✅ ${s.activeUsers}",
                value = (dash?.activeUsers ?: 0).toString(),
                icon = Icons.Filled.VerifiedUser,
                tint = ext.statusConnected,
                containerTint = ext.statusConnectedContainer,
                subtitle = "⭐ ${dash?.activePremiumCount ?: 0} premium",
                modifier = Modifier.weight(1f),
            )
        }
        Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(10.dp)) {
            MetricCard(
                title = "🚫 ${s.bannedUsers}",
                value = (dash?.bannedUsers ?: 0).toString(),
                icon = Icons.Filled.Block,
                tint = cs.error,
                containerTint = cs.errorContainer,
                modifier = Modifier.weight(1f),
            )
            val maint = dash?.maintenanceMode == true
            MetricCard(
                title = "🤖 ${s.appStatus}",
                value = if (maint) s.maintenanceLabel else s.onlineLabel,
                icon = if (maint) Icons.Filled.Build else Icons.Filled.CheckCircle,
                tint = if (maint) ext.statusWarning else ext.statusConnected,
                containerTint = if (maint) ext.statusWarningContainer else ext.statusConnectedContainer,
                subtitle = "${dash?.checksToday ?: 0} checks today",
                modifier = Modifier.weight(1f),
            )
        }

        // Admin's Own WhatsApp Connect / Disconnect Control Card
        Surface(
            shape = MaterialTheme.shapes.large,
            color = cs.surface,
            border = BorderStroke(1.dp, if (wa.connected) ext.statusConnected.copy(alpha = 0.45f) else cs.outlineVariant),
            modifier = Modifier.fillMaxWidth(),
        ) {
            Column(modifier = Modifier.padding(16.dp), verticalArrangement = Arrangement.spacedBy(10.dp)) {
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.SpaceBetween,
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    Column {
                        Text(
                            text = "Admin WhatsApp Session",
                            style = MaterialTheme.typography.titleMedium,
                            fontWeight = FontWeight.Bold,
                        )
                        Text(
                            text = if (dash?.userWaMode == false) "Shared with all users (User WA Mode OFF)"
                            else "Personal Admin session (User WA Mode ON)",
                            style = MaterialTheme.typography.bodySmall,
                            color = cs.onSurfaceVariant,
                        )
                    }
                    StatusPill(
                        label = if (wa.connected) "Connected" else "Offline",
                        containerColor = if (wa.connected) ext.statusConnectedContainer else cs.errorContainer,
                        contentColor = if (wa.connected) ext.statusConnected else cs.error,
                    )
                }
                if (!wa.phone.isNullOrBlank()) {
                    Text(
                        text = "Phone: ${wa.phone}",
                        style = MaterialTheme.typography.bodySmall.copy(fontFamily = MonoFont),
                    )
                }
                Row(horizontalArrangement = Arrangement.spacedBy(10.dp), modifier = Modifier.fillMaxWidth()) {
                    Button(
                        onClick = onManageWa,
                        modifier = Modifier
                            .weight(1f)
                            .height(48.dp)
                            .testTag("admin_wa_connect_btn"),
                    ) {
                        Icon(Icons.Filled.QrCodeScanner, contentDescription = null, modifier = Modifier.size(18.dp))
                        Spacer(Modifier.width(6.dp))
                        Text(if (wa.connected) "Manage WA" else "Connect WA")
                    }
                    if (wa.connected) {
                        OutlinedButton(
                            onClick = onDisconnectWa,
                            modifier = Modifier.height(48.dp),
                        ) {
                            Text("Disconnect", color = cs.error)
                        }
                    }
                }
            }
        }

        if (!dash?.pinMessage.isNullOrBlank()) {
            PinMessageBanner(message = dash!!.pinMessage)
        }

        // Quick Shortcuts Row
        Text("Quick Actions", style = MaterialTheme.typography.titleSmall, fontWeight = FontWeight.Bold)
        Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(10.dp)) {
            FilledTonalButton(onClick = { onOpenDest(AdminDestination.ALL_USERS) }, modifier = Modifier.weight(1f)) {
                Text("👥 Users")
            }
            FilledTonalButton(onClick = { onOpenDest(AdminDestination.PREMIUM_USERS) }, modifier = Modifier.weight(1f)) {
                Text("⭐ Premium")
            }
            FilledTonalButton(onClick = onExportUsers, modifier = Modifier.weight(1f)) {
                Text("📤 Export")
            }
        }
        Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(10.dp)) {
            OutlinedButton(onClick = { onOpenDest(AdminDestination.BROADCAST) }, modifier = Modifier.weight(1f)) {
                Text("📢 Broadcast")
            }
            OutlinedButton(onClick = { onOpenDest(AdminDestination.APP_SETTINGS) }, modifier = Modifier.weight(1f)) {
                Text("⚙️ Settings")
            }
            OutlinedButton(onClick = onRefresh, modifier = Modifier.weight(1f)) {
                Text("↻ Refresh")
            }
        }
    }
}

@Composable
fun AdminAllUsersContent(
    users: List<AdminUserItemDto>,
    loading: Boolean,
    onRefresh: () -> Unit,
    onUserClick: (AdminUserItemDto) -> Unit,
    onExportUsers: () -> Unit,
) {
    val cs = MaterialTheme.colorScheme
    val ext = LocalExtendedColors.current

    Column(Modifier.fillMaxSize().padding(16.dp), verticalArrangement = Arrangement.spacedBy(10.dp)) {
        Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween, verticalAlignment = Alignment.CenterVertically) {
            Text("Registered Users (${users.size})", style = MaterialTheme.typography.titleMedium, fontWeight = FontWeight.Bold)
            Row(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                FilledTonalButton(onClick = onExportUsers) { Text("📤 .xlsx") }
                IconButton(onClick = onRefresh) { Icon(Icons.Filled.Refresh, contentDescription = "Refresh") }
            }
        }
        if (loading) LinearProgressIndicator(Modifier.fillMaxWidth())

        LazyColumn(verticalArrangement = Arrangement.spacedBy(8.dp)) {
            items(users, key = { it.id }) { u ->
                Surface(
                    onClick = { onUserClick(u) },
                    shape = MaterialTheme.shapes.medium,
                    color = cs.surface,
                    border = BorderStroke(1.dp, cs.outlineVariant),
                    modifier = Modifier.fillMaxWidth(),
                ) {
                    Column(Modifier.padding(14.dp), verticalArrangement = Arrangement.spacedBy(6.dp)) {
                        Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween, verticalAlignment = Alignment.CenterVertically) {
                            Column(Modifier.weight(1f)) {
                                Text(
                                    text = "#${u.id} • ${u.fullName}" + if (u.isPremium) " ⭐" else "",
                                    style = MaterialTheme.typography.titleSmall,
                                    fontWeight = FontWeight.Bold,
                                )
                                Text(
                                    text = "@${u.username} • ${u.role.uppercase()}",
                                    style = MaterialTheme.typography.bodySmall,
                                    color = cs.onSurfaceVariant,
                                )
                            }
                            StatusPill(
                                label = if (u.isBanned) "BANNED" else "ACTIVE",
                                containerColor = if (u.isBanned) cs.errorContainer else ext.statusConnectedContainer,
                                contentColor = if (u.isBanned) cs.error else ext.statusConnected,
                            )
                        }
                        Text(
                            text = "Joined: ${DhakaTimeFormatter.formatIsoDateOnly(u.joinedAt)} • Today: ${u.checksToday} • Total: ${u.totalChecks}",
                            style = MaterialTheme.typography.labelSmall,
                            color = cs.onSurfaceVariant,
                        )
                    }
                }
            }
        }
    }
}

@Composable
fun AdminStatisticsContent(
    stats: AdminStatisticsDto?,
    loading: Boolean,
    onRefresh: () -> Unit,
) {
    val cs = MaterialTheme.colorScheme
    val ext = LocalExtendedColors.current

    Column(
        Modifier.fillMaxSize().verticalScroll(rememberScrollState()).padding(16.dp),
        verticalArrangement = Arrangement.spacedBy(12.dp),
    ) {
        Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween, verticalAlignment = Alignment.CenterVertically) {
            Text("Live Server Statistics (${stats?.todayDhaka ?: "BDT"})", style = MaterialTheme.typography.titleMedium, fontWeight = FontWeight.Bold)
            IconButton(onClick = onRefresh) { Icon(Icons.Filled.Refresh, contentDescription = "Refresh") }
        }
        if (loading) LinearProgressIndicator(Modifier.fillMaxWidth())

        val rows = listOf(
            "Total Registered Users" to (stats?.totalUsers ?: 0).toString(),
            "Active Users" to (stats?.activeUsers ?: 0).toString(),
            "Banned Users" to (stats?.bannedUsers ?: 0).toString(),
            "New Joined Today" to (stats?.joinedToday ?: 0).toString(),
            "Active Premium Users" to (stats?.activePremiumCount ?: 0).toString(),
            "Total Checks Today" to (stats?.checksToday ?: 0).toString(),
            "Total Checks (All-Time)" to (stats?.totalChecksAllTime ?: 0).toString(),
            "Batches Today" to (stats?.batchesToday ?: 0).toString(),
            "Found (Has WA) Today" to (stats?.foundToday ?: 0).toString(),
            "Not Found Today" to (stats?.notFoundToday ?: 0).toString(),
            "Errors Today" to (stats?.errorsToday ?: 0).toString(),
            "Admin WhatsApp Status" to if (stats?.adminWhatsapp?.connected == true) "✅ Connected" else "❌ Disconnected",
            "User WA Mode" to if (stats?.userWaMode == true) "ON (Personal)" else "OFF (Shared Admin)",
            "App Status" to if (stats?.maintenanceMode == true) "Maintenance" else "Online",
        )

        Surface(
            shape = MaterialTheme.shapes.large,
            color = cs.surface,
            border = BorderStroke(1.dp, cs.outlineVariant),
            modifier = Modifier.fillMaxWidth(),
        ) {
            Column(Modifier.padding(14.dp)) {
                rows.forEachIndexed { idx, (label, value) ->
                    Row(
                        Modifier.fillMaxWidth().padding(vertical = 8.dp),
                        horizontalArrangement = Arrangement.SpaceBetween,
                    ) {
                        Text(label, style = MaterialTheme.typography.bodyMedium, color = cs.onSurfaceVariant)
                        Text(
                            value,
                            style = MaterialTheme.typography.titleSmall.copy(fontFamily = MonoFont),
                            fontWeight = FontWeight.Bold,
                            color = if (value.startsWith("✅")) ext.statusConnected else cs.onSurface,
                        )
                    }
                    if (idx < rows.lastIndex) HorizontalDivider(color = cs.outlineVariant)
                }
            }
        }
    }
}

@Composable
fun AdminTopUsersContent(
    topUsers: List<TopUserItemDto>,
    loading: Boolean,
    onRefresh: () -> Unit,
    onUserClick: (TopUserItemDto) -> Unit,
) {
    val cs = MaterialTheme.colorScheme
    Column(Modifier.fillMaxSize().padding(16.dp), verticalArrangement = Arrangement.spacedBy(10.dp)) {
        Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween, verticalAlignment = Alignment.CenterVertically) {
            Text("Top 10 Leaderboard", style = MaterialTheme.typography.titleMedium, fontWeight = FontWeight.Bold)
            IconButton(onClick = onRefresh) { Icon(Icons.Filled.Refresh, contentDescription = "Refresh") }
        }
        if (loading) LinearProgressIndicator(Modifier.fillMaxWidth())

        LazyColumn(verticalArrangement = Arrangement.spacedBy(8.dp)) {
            items(topUsers, key = { it.id }) { item ->
                val medal = when (item.rank) {
                    1 -> "🥇"
                    2 -> "🥈"
                    3 -> "🥉"
                    else -> "#${item.rank}"
                }
                Surface(
                    onClick = { onUserClick(item) },
                    shape = MaterialTheme.shapes.medium,
                    color = cs.surface,
                    border = BorderStroke(1.dp, cs.outlineVariant),
                    modifier = Modifier.fillMaxWidth(),
                ) {
                    Row(
                        Modifier.padding(14.dp),
                        horizontalArrangement = Arrangement.SpaceBetween,
                        verticalAlignment = Alignment.CenterVertically,
                    ) {
                        Row(horizontalArrangement = Arrangement.spacedBy(12.dp), verticalAlignment = Alignment.CenterVertically) {
                            Text(medal, style = MaterialTheme.typography.titleLarge, fontWeight = FontWeight.Bold)
                            Column {
                                Text(
                                    text = item.fullName + if (item.isPremium) " ⭐" else "",
                                    style = MaterialTheme.typography.titleSmall,
                                    fontWeight = FontWeight.Bold,
                                )
                                Text("@${item.username} • Today: ${item.checksToday}", style = MaterialTheme.typography.bodySmall, color = cs.onSurfaceVariant)
                            }
                        }
                        Text(
                            text = item.totalChecks.toString(),
                            style = MaterialTheme.typography.titleMedium.copy(fontFamily = MonoFont),
                            fontWeight = FontWeight.Bold,
                            color = cs.primary,
                        )
                    }
                }
            }
        }
    }
}

@Composable
fun AdminCheckHistoryContent(
    history: List<CheckHistoryItemDto>,
    loading: Boolean,
    onRefresh: () -> Unit,
) {
    val cs = MaterialTheme.colorScheme
    val ext = LocalExtendedColors.current
    Column(Modifier.fillMaxSize().padding(16.dp), verticalArrangement = Arrangement.spacedBy(10.dp)) {
        Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween, verticalAlignment = Alignment.CenterVertically) {
            Text("Recent 20 Check History", style = MaterialTheme.typography.titleMedium, fontWeight = FontWeight.Bold)
            IconButton(onClick = onRefresh) { Icon(Icons.Filled.Refresh, contentDescription = "Refresh") }
        }
        if (loading) LinearProgressIndicator(Modifier.fillMaxWidth())

        LazyColumn(verticalArrangement = Arrangement.spacedBy(8.dp)) {
            items(history, key = { it.id }) { h ->
                Surface(
                    shape = MaterialTheme.shapes.medium,
                    color = cs.surface,
                    border = BorderStroke(1.dp, cs.outlineVariant),
                    modifier = Modifier.fillMaxWidth(),
                ) {
                    Column(Modifier.padding(14.dp), verticalArrangement = Arrangement.spacedBy(6.dp)) {
                        Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween) {
                            Text(
                                text = "@${h.username ?: "user"} • ${h.sourceType.uppercase()}",
                                style = MaterialTheme.typography.titleSmall,
                                fontWeight = FontWeight.Bold,
                            )
                            Text(h.status.uppercase(), style = MaterialTheme.typography.labelSmall, color = cs.primary)
                        }
                        if (!h.fileName.isNullOrBlank()) {
                            Text(h.fileName, style = MaterialTheme.typography.bodySmall, color = cs.onSurfaceVariant)
                        }
                        Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween) {
                            Text("Total: ${h.totalCount}", style = MaterialTheme.typography.labelMedium)
                            Text("✅ ${h.foundCount}", style = MaterialTheme.typography.labelMedium, color = ext.statusConnected)
                            Text("❌ ${h.notFoundCount}", style = MaterialTheme.typography.labelMedium, color = cs.onSurfaceVariant)
                            Text("⚠️ ${h.errorCount}", style = MaterialTheme.typography.labelMedium, color = cs.error)
                        }
                        Text(
                            DhakaTimeFormatter.formatIsoToDhaka(h.createdAt),
                            style = MaterialTheme.typography.labelSmall,
                            color = cs.onSurfaceVariant,
                        )
                    }
                }
            }
        }
    }
}

@Composable
fun AdminMaintenanceContent(
    settings: AppSettingsDto,
    busy: Boolean,
    onToggle: (Boolean) -> Unit,
) {
    val cs = MaterialTheme.colorScheme
    val ext = LocalExtendedColors.current
    Column(Modifier.fillMaxSize().padding(16.dp), verticalArrangement = Arrangement.spacedBy(14.dp)) {
        Surface(
            shape = MaterialTheme.shapes.large,
            color = cs.surface,
            border = BorderStroke(1.dp, cs.outlineVariant),
            modifier = Modifier.fillMaxWidth(),
        ) {
            Column(Modifier.padding(20.dp), verticalArrangement = Arrangement.spacedBy(14.dp)) {
                Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween, verticalAlignment = Alignment.CenterVertically) {
                    Column(Modifier.weight(1f)) {
                        Text("App Status (On / Off)", style = MaterialTheme.typography.titleMedium, fontWeight = FontWeight.Bold)
                        Text(
                            text = if (settings.maintenanceMode) "Maintenance Mode is ON. Regular users see the maintenance screen."
                            else "App is ONLINE. All active users can check numbers normally.",
                            style = MaterialTheme.typography.bodySmall,
                            color = cs.onSurfaceVariant,
                        )
                    }
                    Switch(
                        checked = !settings.maintenanceMode,
                        enabled = !busy,
                        onCheckedChange = { online -> onToggle(!online) },
                    )
                }
                StatusPill(
                    label = if (settings.maintenanceMode) "MAINTENANCE MODE" else "APP ONLINE",
                    containerColor = if (settings.maintenanceMode) ext.statusWarningContainer else ext.statusConnectedContainer,
                    contentColor = if (settings.maintenanceMode) ext.statusWarning else ext.statusConnected,
                )
            }
        }
    }
}

@Composable
fun AdminPinMessageContent(
    currentPin: String,
    busy: Boolean,
    onSave: (String) -> Unit,
) {
    var text by remember(currentPin) { mutableStateOf(currentPin) }
    Column(Modifier.fillMaxSize().padding(16.dp), verticalArrangement = Arrangement.spacedBy(14.dp)) {
        if (currentPin.isNotBlank()) {
            Text("Live User Banner Preview", style = MaterialTheme.typography.labelMedium)
            PinMessageBanner(message = currentPin)
        }
        OutlinedTextField(
            value = text,
            onValueChange = { text = it },
            label = { Text("Pinned Notice Message") },
            minLines = 3,
            maxLines = 6,
            modifier = Modifier.fillMaxWidth(),
        )
        Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(10.dp)) {
            Button(
                onClick = { onSave(text.trim()) },
                enabled = !busy,
                modifier = Modifier.weight(1f).height(48.dp),
            ) { Text("📌 Save Pin") }
            OutlinedButton(
                onClick = {
                    text = ""
                    onSave("")
                },
                enabled = !busy && currentPin.isNotBlank(),
                modifier = Modifier.height(48.dp),
            ) { Text("Clear") }
        }
    }
}

@Composable
fun AdminActivityLogsContent(
    logs: List<ActivityLogItemDto>,
    loading: Boolean,
    onRefresh: () -> Unit,
) {
    val cs = MaterialTheme.colorScheme
    Column(Modifier.fillMaxSize().padding(16.dp), verticalArrangement = Arrangement.spacedBy(10.dp)) {
        Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween, verticalAlignment = Alignment.CenterVertically) {
            Text("Admin Activity Logs", style = MaterialTheme.typography.titleMedium, fontWeight = FontWeight.Bold)
            IconButton(onClick = onRefresh) { Icon(Icons.Filled.Refresh, contentDescription = "Refresh") }
        }
        if (loading) LinearProgressIndicator(Modifier.fillMaxWidth())

        LazyColumn(verticalArrangement = Arrangement.spacedBy(8.dp)) {
            items(logs, key = { it.id }) { log ->
                Surface(
                    shape = MaterialTheme.shapes.small,
                    color = cs.surface,
                    border = BorderStroke(1.dp, cs.outlineVariant),
                    modifier = Modifier.fillMaxWidth(),
                ) {
                    Column(Modifier.padding(12.dp), verticalArrangement = Arrangement.spacedBy(4.dp)) {
                        Text(log.action, style = MaterialTheme.typography.labelLarge.copy(fontFamily = MonoFont), color = cs.primary)
                        Text(
                            text = buildString {
                                append("By @${log.actorUsername}")
                                if (!log.targetUsername.isNullOrBlank()) append(" → @${log.targetUsername}")
                            },
                            style = MaterialTheme.typography.bodySmall,
                        )
                        Text(
                            DhakaTimeFormatter.formatIsoToDhaka(log.createdAt),
                            style = MaterialTheme.typography.labelSmall,
                            color = cs.onSurfaceVariant,
                        )
                    }
                }
            }
        }
    }
}

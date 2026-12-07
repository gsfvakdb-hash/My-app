package com.example.ui.screens

import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.ArrowBack
import androidx.compose.material.icons.filled.*
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.unit.dp
import com.example.data.remote.*
import com.example.ui.components.StatusPill
import com.example.ui.theme.LocalExtendedColors
import com.example.ui.theme.MonoFont
import com.example.util.DhakaTimeFormatter

// 1. Ban Tools (Ban / Unban)
@Composable
fun AdminBanToolsContent(
    busy: Boolean,
    onBan: (String, String) -> Unit,
    onUnban: (String) -> Unit,
    onOpenBannedList: () -> Unit,
) {
    var banTarget by remember { mutableStateOf("") }
    var banReason by remember { mutableStateOf("") }
    var unbanTarget by remember { mutableStateOf("") }
    val cs = MaterialTheme.colorScheme

    Column(
        Modifier.fillMaxSize().verticalScroll(rememberScrollState()).padding(16.dp),
        verticalArrangement = Arrangement.spacedBy(14.dp),
    ) {
        Surface(shape = MaterialTheme.shapes.large, color = cs.surface, border = BorderStroke(1.dp, cs.outlineVariant)) {
            Column(Modifier.padding(16.dp), verticalArrangement = Arrangement.spacedBy(10.dp)) {
                Text("🚫 Ban User", style = MaterialTheme.typography.titleMedium, fontWeight = FontWeight.Bold, color = cs.error)
                OutlinedTextField(
                    value = banTarget,
                    onValueChange = { banTarget = it },
                    label = { Text("User ID or @username") },
                    singleLine = true,
                    modifier = Modifier.fillMaxWidth(),
                )
                OutlinedTextField(
                    value = banReason,
                    onValueChange = { banReason = it },
                    label = { Text("Reason (optional)") },
                    singleLine = true,
                    modifier = Modifier.fillMaxWidth(),
                )
                Button(
                    onClick = { onBan(banTarget, banReason); banTarget = ""; banReason = "" },
                    enabled = !busy && banTarget.isNotBlank(),
                    colors = ButtonDefaults.buttonColors(containerColor = cs.error),
                    modifier = Modifier.fillMaxWidth().height(48.dp),
                ) { Text("Ban User") }
            }
        }

        Surface(shape = MaterialTheme.shapes.large, color = cs.surface, border = BorderStroke(1.dp, cs.outlineVariant)) {
            Column(Modifier.padding(16.dp), verticalArrangement = Arrangement.spacedBy(10.dp)) {
                Text("🔓 Unban User", style = MaterialTheme.typography.titleMedium, fontWeight = FontWeight.Bold)
                OutlinedTextField(
                    value = unbanTarget,
                    onValueChange = { unbanTarget = it },
                    label = { Text("User ID or @username") },
                    singleLine = true,
                    modifier = Modifier.fillMaxWidth(),
                )
                FilledTonalButton(
                    onClick = { onUnban(unbanTarget); unbanTarget = "" },
                    enabled = !busy && unbanTarget.isNotBlank(),
                    modifier = Modifier.fillMaxWidth().height(48.dp),
                ) { Text("Unban User") }
            }
        }

        OutlinedButton(onClick = onOpenBannedList, modifier = Modifier.fillMaxWidth().height(48.dp)) {
            Text("🚫 Open Banned List")
        }
    }
}

@Composable
fun AdminBannedListContent(
    users: List<AdminUserItemDto>,
    loading: Boolean,
    onUnban: (AdminUserItemDto) -> Unit,
    onRefresh: () -> Unit,
) {
    val cs = MaterialTheme.colorScheme
    Column(Modifier.fillMaxSize().padding(16.dp), verticalArrangement = Arrangement.spacedBy(10.dp)) {
        Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween, verticalAlignment = Alignment.CenterVertically) {
            Text("Banned Users (${users.size})", style = MaterialTheme.typography.titleMedium, fontWeight = FontWeight.Bold)
            IconButton(onClick = onRefresh) { Icon(Icons.Filled.Refresh, contentDescription = "Refresh") }
        }
        if (loading) LinearProgressIndicator(Modifier.fillMaxWidth())
        if (users.isEmpty() && !loading) {
            Box(Modifier.fillMaxSize(), contentAlignment = Alignment.Center) {
                Text("No banned users.", color = cs.onSurfaceVariant)
            }
            return
        }
        LazyColumn(verticalArrangement = Arrangement.spacedBy(8.dp)) {
            items(users, key = { it.id }) { u ->
                Surface(shape = MaterialTheme.shapes.medium, color = cs.surface, border = BorderStroke(1.dp, cs.outlineVariant)) {
                    Row(Modifier.fillMaxWidth().padding(14.dp), horizontalArrangement = Arrangement.SpaceBetween, verticalAlignment = Alignment.CenterVertically) {
                        Column(Modifier.weight(1f)) {
                            Text("#${u.id} • ${u.fullName} (@${u.username})", style = MaterialTheme.typography.titleSmall, fontWeight = FontWeight.Bold)
                            if (!u.banReason.isNullOrBlank()) {
                                Text("Reason: ${u.banReason}", style = MaterialTheme.typography.bodySmall, color = cs.error)
                            }
                        }
                        TextButton(onClick = { onUnban(u) }) { Text("Unban") }
                    }
                }
            }
        }
    }
}

// 2. Instant & Scheduled Broadcast
@Composable
fun AdminInstantBroadcastContent(
    busy: Boolean,
    onSend: (String, String, String) -> Unit,
) {
    var title by remember { mutableStateOf("Announcement") }
    var message by remember { mutableStateOf("") }
    var mediaUrl by remember { mutableStateOf("") }
    val cs = MaterialTheme.colorScheme

    Column(Modifier.fillMaxSize().verticalScroll(rememberScrollState()).padding(16.dp), verticalArrangement = Arrangement.spacedBy(12.dp)) {
        Surface(shape = MaterialTheme.shapes.large, color = cs.surface, border = BorderStroke(1.dp, cs.outlineVariant)) {
            Column(Modifier.padding(16.dp), verticalArrangement = Arrangement.spacedBy(12.dp)) {
                Text("📢 Send Instant Broadcast", style = MaterialTheme.typography.titleMedium, fontWeight = FontWeight.Bold)
                Text("Delivers immediately to all active (non-banned) users' notification inbox.", style = MaterialTheme.typography.bodySmall, color = cs.onSurfaceVariant)
                OutlinedTextField(value = title, onValueChange = { title = it }, label = { Text("Title") }, singleLine = true, modifier = Modifier.fillMaxWidth())
                OutlinedTextField(value = message, onValueChange = { message = it }, label = { Text("Message") }, minLines = 4, modifier = Modifier.fillMaxWidth())
                OutlinedTextField(value = mediaUrl, onValueChange = { mediaUrl = it }, label = { Text("Optional Media / Link URL (https://...)") }, singleLine = true, modifier = Modifier.fillMaxWidth())
                Button(
                    onClick = { onSend(title, message, mediaUrl); message = ""; mediaUrl = "" },
                    enabled = !busy && message.isNotBlank(),
                    modifier = Modifier.fillMaxWidth().height(50.dp),
                ) { Text("Send Broadcast Now") }
            }
        }
    }
}

@Composable
fun AdminScheduledBroadcastContent(
    broadcasts: List<ScheduledBroadcastItemDto>,
    busy: Boolean,
    onSchedule: (String, String, String, String) -> Unit,
    onCancel: (Long) -> Unit,
    onRefresh: () -> Unit,
) {
    var title by remember { mutableStateOf("Scheduled Notice") }
    var message by remember { mutableStateOf("") }
    var mediaUrl by remember { mutableStateOf("") }
    var timeStr by remember { mutableStateOf("") }
    val cs = MaterialTheme.colorScheme

    Column(Modifier.fillMaxSize().verticalScroll(rememberScrollState()).padding(16.dp), verticalArrangement = Arrangement.spacedBy(14.dp)) {
        Surface(shape = MaterialTheme.shapes.large, color = cs.surface, border = BorderStroke(1.dp, cs.outlineVariant)) {
            Column(Modifier.padding(16.dp), verticalArrangement = Arrangement.spacedBy(10.dp)) {
                Text("📣 Schedule Auto Broadcast", style = MaterialTheme.typography.titleMedium, fontWeight = FontWeight.Bold)
                OutlinedTextField(value = title, onValueChange = { title = it }, label = { Text("Title") }, singleLine = true, modifier = Modifier.fillMaxWidth())
                OutlinedTextField(value = message, onValueChange = { message = it }, label = { Text("Message") }, minLines = 3, modifier = Modifier.fillMaxWidth())
                OutlinedTextField(value = mediaUrl, onValueChange = { mediaUrl = it }, label = { Text("Optional Media URL (https://...)") }, singleLine = true, modifier = Modifier.fillMaxWidth())
                OutlinedTextField(
                    value = timeStr,
                    onValueChange = { timeStr = it },
                    label = { Text("Schedule Time (Asia/Dhaka)") },
                    placeholder = { Text("YYYY-MM-DD HH:MM") },
                    singleLine = true,
                    textStyle = MaterialTheme.typography.bodyMedium.copy(fontFamily = MonoFont),
                    modifier = Modifier.fillMaxWidth(),
                )
                Button(
                    onClick = { onSchedule(title, message, mediaUrl, timeStr); message = ""; mediaUrl = ""; timeStr = "" },
                    enabled = !busy && message.isNotBlank() && timeStr.isNotBlank(),
                    modifier = Modifier.fillMaxWidth().height(48.dp),
                ) { Text("Schedule Broadcast") }
            }
        }

        Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween, verticalAlignment = Alignment.CenterVertically) {
            Text("Scheduled Queue (${broadcasts.size})", style = MaterialTheme.typography.titleSmall, fontWeight = FontWeight.Bold)
            IconButton(onClick = onRefresh) { Icon(Icons.Filled.Refresh, contentDescription = "Refresh") }
        }
        broadcasts.forEach { bc ->
            Surface(shape = MaterialTheme.shapes.medium, color = cs.surface, border = BorderStroke(1.dp, cs.outlineVariant), modifier = Modifier.fillMaxWidth()) {
                Column(Modifier.padding(14.dp), verticalArrangement = Arrangement.spacedBy(4.dp)) {
                    Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween, verticalAlignment = Alignment.CenterVertically) {
                        Text(bc.title, style = MaterialTheme.typography.titleSmall, fontWeight = FontWeight.Bold)
                        StatusPill(
                            label = bc.status.uppercase(),
                            containerColor = cs.secondaryContainer,
                            contentColor = cs.secondary,
                        )
                    }
                    Text(bc.message, style = MaterialTheme.typography.bodySmall)
                    Text("Run at: ${DhakaTimeFormatter.formatIsoToDhaka(bc.scheduledFor)}", style = MaterialTheme.typography.labelSmall, color = cs.onSurfaceVariant)
                    if (bc.status == "pending") {
                        TextButton(onClick = { onCancel(bc.id) }, contentPadding = PaddingValues(0.dp)) {
                            Text("Cancel Schedule", color = cs.error)
                        }
                    }
                }
            }
        }
    }
}

// 3. User Tools (Search, Direct Message, Full User Detail)
@Composable
fun AdminUserSearchContent(
    results: List<AdminUserItemDto>,
    loading: Boolean,
    onSearch: (String) -> Unit,
    onUserClick: (AdminUserItemDto) -> Unit,
) {
    var query by remember { mutableStateOf("") }
    val cs = MaterialTheme.colorScheme
    Column(Modifier.fillMaxSize().padding(16.dp), verticalArrangement = Arrangement.spacedBy(10.dp)) {
        Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(8.dp), verticalAlignment = Alignment.CenterVertically) {
            OutlinedTextField(
                value = query,
                onValueChange = { query = it },
                label = { Text("Search by ID, username, or name") },
                singleLine = true,
                modifier = Modifier.weight(1f),
            )
            Button(onClick = { onSearch(query) }, modifier = Modifier.height(54.dp)) {
                Icon(Icons.Filled.Search, contentDescription = "Search")
            }
        }
        if (loading) LinearProgressIndicator(Modifier.fillMaxWidth())
        LazyColumn(verticalArrangement = Arrangement.spacedBy(8.dp)) {
            items(results, key = { it.id }) { u ->
                Surface(
                    onClick = { onUserClick(u) },
                    shape = MaterialTheme.shapes.medium,
                    color = cs.surface,
                    border = BorderStroke(1.dp, cs.outlineVariant),
                    modifier = Modifier.fillMaxWidth(),
                ) {
                    Row(Modifier.padding(14.dp), horizontalArrangement = Arrangement.SpaceBetween, verticalAlignment = Alignment.CenterVertically) {
                        Column {
                            Text("#${u.id} • ${u.fullName}" + if (u.isPremium) " ⭐" else "", style = MaterialTheme.typography.titleSmall, fontWeight = FontWeight.Bold)
                            Text("@${u.username} • ${u.role} • Total checks: ${u.totalChecks}", style = MaterialTheme.typography.bodySmall, color = cs.onSurfaceVariant)
                        }
                        Icon(Icons.Filled.ChevronRight, contentDescription = "Open full info")
                    }
                }
            }
        }
    }
}

@Composable
fun AdminDirectMessageContent(
    busy: Boolean,
    onSend: (String, String, String) -> Unit,
) {
    var target by remember { mutableStateOf("") }
    var title by remember { mutableStateOf("Message from Admin") }
    var msg by remember { mutableStateOf("") }
    val cs = MaterialTheme.colorScheme
    Column(Modifier.fillMaxSize().verticalScroll(rememberScrollState()).padding(16.dp)) {
        Surface(shape = MaterialTheme.shapes.large, color = cs.surface, border = BorderStroke(1.dp, cs.outlineVariant)) {
            Column(Modifier.padding(16.dp), verticalArrangement = Arrangement.spacedBy(12.dp)) {
                Text("💬 Send Message to User", style = MaterialTheme.typography.titleMedium, fontWeight = FontWeight.Bold)
                OutlinedTextField(value = target, onValueChange = { target = it }, label = { Text("User ID or @username") }, singleLine = true, modifier = Modifier.fillMaxWidth())
                OutlinedTextField(value = title, onValueChange = { title = it }, label = { Text("Title") }, singleLine = true, modifier = Modifier.fillMaxWidth())
                OutlinedTextField(value = msg, onValueChange = { msg = it }, label = { Text("Message") }, minLines = 4, modifier = Modifier.fillMaxWidth())
                Button(
                    onClick = { onSend(target, title, msg); msg = "" },
                    enabled = !busy && target.isNotBlank() && msg.isNotBlank(),
                    modifier = Modifier.fillMaxWidth().height(48.dp),
                ) { Text("Send Direct Message") }
            }
        }
    }
}

@Composable
fun AdminUserDetailContent(
    detail: AdminUserDetailDto?,
    loading: Boolean,
    busy: Boolean,
    onBan: (Long) -> Unit,
    onUnban: (Long) -> Unit,
    onBack: () -> Unit,
) {
    val cs = MaterialTheme.colorScheme
    val ext = LocalExtendedColors.current
    Column(Modifier.fillMaxSize().verticalScroll(rememberScrollState()).padding(16.dp), verticalArrangement = Arrangement.spacedBy(12.dp)) {
        Row(verticalAlignment = Alignment.CenterVertically) {
            IconButton(onClick = onBack) { Icon(Icons.AutoMirrored.Filled.ArrowBack, contentDescription = "Back") }
            Text("👁 Full User Info", style = MaterialTheme.typography.titleLarge, fontWeight = FontWeight.Bold)
        }
        if (loading || detail == null) {
            LinearProgressIndicator(Modifier.fillMaxWidth())
            return
        }
        val u = detail.user
        Surface(shape = MaterialTheme.shapes.large, color = cs.surface, border = BorderStroke(1.dp, cs.outlineVariant), modifier = Modifier.fillMaxWidth()) {
            Column(Modifier.padding(16.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                Text("#${u.id} • ${u.fullName}" + if (u.isPremium) " ⭐ Premium" else "", style = MaterialTheme.typography.titleMedium, fontWeight = FontWeight.Bold)
                Text("Username: @${u.username} • Role: ${u.role.uppercase()}", style = MaterialTheme.typography.bodyMedium)
                if (!u.email.isNullOrBlank()) {
                    Text("Email: ${u.email}", style = MaterialTheme.typography.bodySmall, color = cs.onSurfaceVariant)
                }
                Text("Status: ${if (u.isBanned) "🚫 Banned" else "✅ Active"} • Language: ${u.language.uppercase()}", style = MaterialTheme.typography.bodySmall)
                Text("Checks Today: ${u.checksToday} • Total Checks: ${u.totalChecks}", style = MaterialTheme.typography.bodySmall.copy(fontFamily = MonoFont))
                Text("WhatsApp: ${if (u.waConnected) "Connected (${u.waPhone ?: "-"})" else "Disconnected"}", style = MaterialTheme.typography.bodySmall)
                if (u.isPremium) {
                    Text(
                        "Premium Limit: ${if (u.premiumDailyLimit == 0) "Unlimited" else u.premiumDailyLimit} • Expires: ${DhakaTimeFormatter.formatIsoToDhaka(u.premiumExpiresAt)}",
                        style = MaterialTheme.typography.bodySmall,
                        color = ext.premiumGold,
                    )
                }
                Text("Joined: ${DhakaTimeFormatter.formatIsoToDhaka(u.joinedAt)}", style = MaterialTheme.typography.labelSmall, color = cs.onSurfaceVariant)

                if (u.role != "super_admin") {
                    if (u.isBanned) {
                        FilledTonalButton(onClick = { onUnban(u.id) }, enabled = !busy, modifier = Modifier.fillMaxWidth()) {
                            Text("🔓 Unban User")
                        }
                    } else {
                        OutlinedButton(onClick = { onBan(u.id) }, enabled = !busy, modifier = Modifier.fillMaxWidth()) {
                            Text("🚫 Ban User", color = cs.error)
                        }
                    }
                }
            }
        }

        Text("Last 5 Check History", style = MaterialTheme.typography.titleSmall, fontWeight = FontWeight.Bold)
        if (detail.recentHistory.isEmpty()) {
            Text("No checks yet.", style = MaterialTheme.typography.bodySmall, color = cs.onSurfaceVariant)
        } else {
            detail.recentHistory.forEach { h ->
                Surface(shape = MaterialTheme.shapes.small, color = cs.surface, border = BorderStroke(1.dp, cs.outlineVariant), modifier = Modifier.fillMaxWidth()) {
                    Column(Modifier.padding(12.dp), verticalArrangement = Arrangement.spacedBy(4.dp)) {
                        Text("${h.sourceType.uppercase()} • ${h.status.uppercase()} (${h.totalCount} total)", style = MaterialTheme.typography.labelLarge)
                        Text("✅ ${h.foundCount}   ❌ ${h.notFoundCount}   ⚠️ ${h.errorCount}", style = MaterialTheme.typography.bodySmall)
                        Text(DhakaTimeFormatter.formatIsoToDhaka(h.createdAt), style = MaterialTheme.typography.labelSmall, color = cs.onSurfaceVariant)
                    }
                }
            }
        }
    }
}

// 4. Bot / App Settings
@Composable
fun AdminSettingsContent(
    settings: AppSettingsDto,
    busy: Boolean,
    onSave: (UpdateSettingsRequestDto) -> Unit,
) {
    var delayText by remember(settings.delaySeconds) { mutableStateOf(settings.delaySeconds.toString()) }
    var limitText by remember(settings.dailyCheckLimit) { mutableStateOf(settings.dailyCheckLimit.toString()) }
    var welcomeText by remember(settings.welcomeMessage) { mutableStateOf(settings.welcomeMessage) }
    var reportHourText by remember(settings.dailyReportHour) { mutableStateOf(settings.dailyReportHour.toString()) }
    var userWaMode by remember(settings.userWaMode) { mutableStateOf(settings.userWaMode) }
    val cs = MaterialTheme.colorScheme

    Column(Modifier.fillMaxSize().verticalScroll(rememberScrollState()).padding(16.dp), verticalArrangement = Arrangement.spacedBy(12.dp)) {
        Surface(shape = MaterialTheme.shapes.large, color = cs.surface, border = BorderStroke(1.dp, cs.outlineVariant)) {
            Column(Modifier.padding(16.dp), verticalArrangement = Arrangement.spacedBy(14.dp)) {
                OutlinedTextField(
                    value = delayText,
                    onValueChange = { delayText = it },
                    label = { Text("⏱ Check Delay (0.5 – 30 seconds)") },
                    singleLine = true,
                    keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Decimal),
                    modifier = Modifier.fillMaxWidth(),
                )
                OutlinedTextField(
                    value = limitText,
                    onValueChange = { limitText = it.filter { c -> c.isDigit() } },
                    label = { Text("🔢 Default Daily Check Limit (0 = Unlimited)") },
                    singleLine = true,
                    keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Number),
                    modifier = Modifier.fillMaxWidth(),
                )
                OutlinedTextField(
                    value = reportHourText,
                    onValueChange = { reportHourText = it.filter { c -> c.isDigit() }.take(2) },
                    label = { Text("📈 Daily Report Hour (0 – 23, Asia/Dhaka)") },
                    singleLine = true,
                    keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Number),
                    modifier = Modifier.fillMaxWidth(),
                )
                OutlinedTextField(
                    value = welcomeText,
                    onValueChange = { welcomeText = it },
                    label = { Text("💬 Welcome Message") },
                    minLines = 3,
                    modifier = Modifier.fillMaxWidth(),
                )

                Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween, verticalAlignment = Alignment.CenterVertically) {
                    Column(Modifier.weight(1f)) {
                        Text("🔗 User WA Mode", style = MaterialTheme.typography.titleSmall, fontWeight = FontWeight.Bold)
                        Text(
                            if (userWaMode) "ON: Each user connects their own WhatsApp."
                            else "OFF: Users share Admin's WhatsApp session.",
                            style = MaterialTheme.typography.bodySmall,
                            color = cs.onSurfaceVariant,
                        )
                    }
                    Switch(checked = userWaMode, onCheckedChange = { userWaMode = it })
                }

                Button(
                    onClick = {
                        onSave(
                            UpdateSettingsRequestDto(
                                delaySeconds = delayText.toDoubleOrNull()?.coerceIn(0.5, 30.0),
                                dailyCheckLimit = limitText.toIntOrNull()?.coerceAtLeast(0),
                                welcomeMessage = welcomeText.trim(),
                                dailyReportHour = reportHourText.toIntOrNull()?.coerceIn(0, 23),
                                userWaMode = userWaMode,
                            ),
                        )
                    },
                    enabled = !busy,
                    modifier = Modifier.fillMaxWidth().height(50.dp),
                ) { Text("Save All Settings") }
            }
        }
    }
}

// 5. Admin Management (super_admin protected)
@Composable
fun AdminManagementContent(
    admins: List<AdminUserItemDto>,
    busy: Boolean,
    onAdd: (String) -> Unit,
    onRemove: (String) -> Unit,
    onRefresh: () -> Unit,
) {
    var target by remember { mutableStateOf("") }
    val cs = MaterialTheme.colorScheme
    Column(Modifier.fillMaxSize().verticalScroll(rememberScrollState()).padding(16.dp), verticalArrangement = Arrangement.spacedBy(14.dp)) {
        Surface(shape = MaterialTheme.shapes.large, color = cs.surface, border = BorderStroke(1.dp, cs.outlineVariant)) {
            Column(Modifier.padding(16.dp), verticalArrangement = Arrangement.spacedBy(10.dp)) {
                Text("👑 Promote User to Admin", style = MaterialTheme.typography.titleMedium, fontWeight = FontWeight.Bold)
                OutlinedTextField(value = target, onValueChange = { target = it }, label = { Text("User ID or @username") }, singleLine = true, modifier = Modifier.fillMaxWidth())
                Button(
                    onClick = { onAdd(target); target = "" },
                    enabled = !busy && target.isNotBlank(),
                    modifier = Modifier.fillMaxWidth().height(48.dp),
                ) { Text("➕ Add Admin") }
            }
        }

        Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween, verticalAlignment = Alignment.CenterVertically) {
            Text("Current Admins (${admins.size})", style = MaterialTheme.typography.titleSmall, fontWeight = FontWeight.Bold)
            IconButton(onClick = onRefresh) { Icon(Icons.Filled.Refresh, contentDescription = "Refresh") }
        }
        admins.forEach { a ->
            Surface(shape = MaterialTheme.shapes.medium, color = cs.surface, border = BorderStroke(1.dp, cs.outlineVariant), modifier = Modifier.fillMaxWidth()) {
                Row(Modifier.padding(14.dp), horizontalArrangement = Arrangement.SpaceBetween, verticalAlignment = Alignment.CenterVertically) {
                    Column {
                        Text("#${a.id} • ${a.fullName}", style = MaterialTheme.typography.titleSmall, fontWeight = FontWeight.Bold)
                        Text("@${a.username} • ${if (a.role == "super_admin") "👑 SUPER ADMIN (Protected)" else "🛡️ ADMIN"}", style = MaterialTheme.typography.bodySmall, color = cs.onSurfaceVariant)
                    }
                    if (a.role != "super_admin") {
                        TextButton(onClick = { onRemove(a.id.toString()) }, enabled = !busy) {
                            Text("Remove", color = cs.error)
                        }
                    }
                }
            }
        }
    }
}

// 6. Premium Users Management
@Composable
fun AdminPremiumContent(
    items: List<PremiumUserItemDto>,
    busy: Boolean,
    onAdd: (String, String, Int) -> Unit,
    onRemove: (String) -> Unit,
    onRefresh: () -> Unit,
) {
    var target by remember { mutableStateOf("") }
    var duration by remember { mutableStateOf("30d") }
    var limitText by remember { mutableStateOf("0") }
    val cs = MaterialTheme.colorScheme
    val ext = LocalExtendedColors.current
    val presets = listOf("1m", "30d", "1m 15d", "7d", "2h 30s")

    Column(Modifier.fillMaxSize().verticalScroll(rememberScrollState()).padding(16.dp), verticalArrangement = Arrangement.spacedBy(14.dp)) {
        Surface(shape = MaterialTheme.shapes.large, color = cs.surface, border = BorderStroke(1.dp, cs.outlineVariant)) {
            Column(Modifier.padding(16.dp), verticalArrangement = Arrangement.spacedBy(10.dp)) {
                Text("⭐ Add / Renew Premium", style = MaterialTheme.typography.titleMedium, fontWeight = FontWeight.Bold)
                Text("Server auto-checks expiry every 10 minutes and notifies user & admins.", style = MaterialTheme.typography.bodySmall, color = cs.onSurfaceVariant)
                OutlinedTextField(value = target, onValueChange = { target = it }, label = { Text("User ID or @username") }, singleLine = true, modifier = Modifier.fillMaxWidth())
                OutlinedTextField(
                    value = duration,
                    onValueChange = { duration = it },
                    label = { Text("Duration (e.g. 1m, 30d, 1m 15d, 2h 30s)") },
                    singleLine = true,
                    modifier = Modifier.fillMaxWidth(),
                )
                Row(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                    presets.forEach { preset ->
                        FilterChip(
                            selected = duration == preset,
                            onClick = { duration = preset },
                            label = { Text(preset, style = MaterialTheme.typography.labelSmall) },
                        )
                    }
                }
                OutlinedTextField(
                    value = limitText,
                    onValueChange = { limitText = it.filter { c -> c.isDigit() } },
                    label = { Text("Daily Limit (0 = Unlimited)") },
                    singleLine = true,
                    keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Number),
                    modifier = Modifier.fillMaxWidth(),
                )
                Button(
                    onClick = {
                        onAdd(target, duration, limitText.toIntOrNull() ?: 0)
                        target = ""
                    },
                    enabled = !busy && target.isNotBlank() && duration.isNotBlank(),
                    modifier = Modifier.fillMaxWidth().height(48.dp),
                ) { Text("➕ Grant Premium") }
            }
        }

        Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween, verticalAlignment = Alignment.CenterVertically) {
            Text("📋 Premium List (${items.size})", style = MaterialTheme.typography.titleSmall, fontWeight = FontWeight.Bold)
            IconButton(onClick = onRefresh) { Icon(Icons.Filled.Refresh, contentDescription = "Refresh") }
        }
        items.forEach { p ->
            Surface(shape = MaterialTheme.shapes.medium, color = cs.surface, border = BorderStroke(1.dp, cs.outlineVariant), modifier = Modifier.fillMaxWidth()) {
                Row(Modifier.padding(14.dp), horizontalArrangement = Arrangement.SpaceBetween, verticalAlignment = Alignment.CenterVertically) {
                    Column(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(2.dp)) {
                        Text("#${p.userId} • ${p.fullName} (@${p.username})", style = MaterialTheme.typography.titleSmall, fontWeight = FontWeight.Bold)
                        Text(
                            "Limit: ${if (p.dailyLimit == 0) "Unlimited" else "${p.dailyLimit}/day"} • ${if (p.isActive) "⭐ Active" else "Expired"}",
                            style = MaterialTheme.typography.bodySmall,
                            color = if (p.isActive) ext.premiumGold else cs.error,
                        )
                        Text("Expires: ${DhakaTimeFormatter.formatIsoToDhaka(p.expiresAt)}", style = MaterialTheme.typography.labelSmall, color = cs.onSurfaceVariant)
                    }
                    TextButton(onClick = { onRemove(p.userId.toString()) }, enabled = !busy) {
                        Text("Remove", color = cs.error)
                    }
                }
            }
        }
    }
}

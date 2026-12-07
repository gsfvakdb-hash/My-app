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
import androidx.compose.ui.platform.LocalClipboardManager
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.text.AnnotatedString
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.example.data.remote.LastResultsDto
import com.example.data.remote.UserNotificationDto
import com.example.data.remote.UserProfileDto
import com.example.data.remote.WaStatusDto
import com.example.ui.components.Base64QrImage
import com.example.ui.components.MetricCard
import com.example.ui.components.StatusPill
import com.example.ui.theme.LocalExtendedColors
import com.example.ui.theme.MonoFont
import com.example.util.DhakaTimeFormatter
import com.example.util.LocalStrings

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun WhatsAppConnectContent(
    title: String,
    waStatus: WaStatusDto,
    canManageSession: Boolean,
    loading: Boolean,
    error: String?,
    onGenerateQr: (Boolean) -> Unit,
    onRequestPairingCode: (String) -> Unit,
    onDisconnect: () -> Unit,
    onRefresh: () -> Unit,
    onBack: () -> Unit,
) {
    val s = LocalStrings.current
    val cs = MaterialTheme.colorScheme
    val ext = LocalExtendedColors.current
    val clipboard = LocalClipboardManager.current

    var connectMode by remember { mutableIntStateOf(0) } // 0 = QR, 1 = Pairing Code
    var phoneInput by remember { mutableStateOf("") }

    Column(
        modifier = Modifier
            .fillMaxSize()
            .verticalScroll(rememberScrollState())
            .padding(16.dp),
        verticalArrangement = Arrangement.spacedBy(14.dp),
    ) {
        Row(
            modifier = Modifier.fillMaxWidth(),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.SpaceBetween,
        ) {
            Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                IconButton(onClick = onBack) {
                    Icon(Icons.AutoMirrored.Filled.ArrowBack, contentDescription = s.backBtn)
                }
                Text(title, style = MaterialTheme.typography.titleLarge, fontWeight = FontWeight.Bold)
            }
            IconButton(onClick = onRefresh) {
                Icon(Icons.Filled.Refresh, contentDescription = s.retryBtn)
            }
        }

        // Status Card
        Surface(
            shape = MaterialTheme.shapes.large,
            color = if (waStatus.connected) ext.statusConnectedContainer else cs.surface,
            border = BorderStroke(1.dp, if (waStatus.connected) ext.statusConnected.copy(alpha = 0.4f) else cs.outlineVariant),
            modifier = Modifier.fillMaxWidth(),
        ) {
            Column(
                modifier = Modifier.padding(18.dp),
                verticalArrangement = Arrangement.spacedBy(8.dp),
            ) {
                Row(
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(10.dp),
                ) {
                    Icon(
                        imageVector = if (waStatus.connected) Icons.Filled.CheckCircle else Icons.Filled.LinkOff,
                        contentDescription = null,
                        tint = if (waStatus.connected) ext.statusConnected else cs.error,
                    )
                    Text(
                        text = if (waStatus.connected) "✅ ${s.connected}" else "❌ ${s.disconnected} (${waStatus.status})",
                        style = MaterialTheme.typography.titleMedium,
                        fontWeight = FontWeight.Bold,
                        color = if (waStatus.connected) ext.statusConnected else cs.onSurface,
                    )
                }
                if (!waStatus.phone.isNullOrBlank()) {
                    Text(
                        text = "Linked Number: ${waStatus.phone}",
                        style = MaterialTheme.typography.bodyMedium.copy(fontFamily = MonoFont),
                    )
                }
                if (!waStatus.lastError.isNullOrBlank() && !waStatus.connected) {
                    Text(
                        text = waStatus.lastError,
                        style = MaterialTheme.typography.bodySmall,
                        color = cs.error,
                    )
                }
                if (waStatus.connected && canManageSession) {
                    Spacer(Modifier.height(4.dp))
                    Button(
                        onClick = onDisconnect,
                        enabled = !loading,
                        colors = ButtonDefaults.buttonColors(containerColor = cs.error, contentColor = cs.onError),
                        modifier = Modifier
                            .fillMaxWidth()
                            .height(48.dp)
                            .testTag("disconnect_wa_button"),
                    ) {
                        Icon(Icons.Filled.LinkOff, contentDescription = null)
                        Spacer(Modifier.width(8.dp))
                        Text(s.disconnectWaBtn)
                    }
                }
            }
        }

        if (!canManageSession) {
            Surface(
                shape = MaterialTheme.shapes.medium,
                color = cs.secondaryContainer,
                modifier = Modifier.fillMaxWidth(),
            ) {
                Row(
                    modifier = Modifier.padding(14.dp),
                    horizontalArrangement = Arrangement.spacedBy(10.dp),
                    verticalAlignment = Alignment.Top,
                ) {
                    Icon(Icons.Filled.Info, contentDescription = null, tint = cs.secondary)
                    Text(
                        text = s.waModeDisabledNotice,
                        style = MaterialTheme.typography.bodyMedium,
                        color = cs.onSecondaryContainer,
                    )
                }
            }
            return
        }

        if (!waStatus.connected) {
            Surface(
                shape = MaterialTheme.shapes.large,
                color = cs.surface,
                border = BorderStroke(1.dp, cs.outlineVariant),
                modifier = Modifier.fillMaxWidth(),
            ) {
                Column(
                    modifier = Modifier.padding(16.dp),
                    verticalArrangement = Arrangement.spacedBy(14.dp),
                    horizontalAlignment = Alignment.CenterHorizontally,
                ) {
                    SingleChoiceSegmentedButtonRow(modifier = Modifier.fillMaxWidth()) {
                        SegmentedButton(
                            selected = connectMode == 0,
                            onClick = { connectMode = 0 },
                            shape = SegmentedButtonDefaults.itemShape(0, 2),
                        ) { Text("📷 ${s.qrScanTab}", maxLines = 1) }
                        SegmentedButton(
                            selected = connectMode == 1,
                            onClick = { connectMode = 1 },
                            shape = SegmentedButtonDefaults.itemShape(1, 2),
                        ) { Text("🔑 ${s.pairingCodeTab}", maxLines = 1) }
                    }

                    if (!error.isNullOrBlank()) {
                        Surface(shape = MaterialTheme.shapes.small, color = cs.errorContainer) {
                            Text(
                                text = error,
                                style = MaterialTheme.typography.bodySmall,
                                color = cs.onErrorContainer,
                                modifier = Modifier
                                    .fillMaxWidth()
                                    .padding(10.dp),
                            )
                        }
                    }

                    if (connectMode == 0) {
                        if (!waStatus.qrDataUrl.isNullOrBlank()) {
                            Base64QrImage(dataUrl = waStatus.qrDataUrl)
                            Text(
                                text = "Open WhatsApp → Linked Devices → Link a Device and scan this QR code.",
                                style = MaterialTheme.typography.bodySmall,
                                color = cs.onSurfaceVariant,
                                textAlign = TextAlign.Center,
                            )
                        } else {
                            Icon(
                                Icons.Filled.QrCode2,
                                contentDescription = null,
                                tint = cs.onSurfaceVariant.copy(alpha = 0.45f),
                                modifier = Modifier.size(92.dp),
                            )
                            Text(
                                text = "Tap below to request a live QR code from the Baileys backend engine.",
                                style = MaterialTheme.typography.bodySmall,
                                color = cs.onSurfaceVariant,
                                textAlign = TextAlign.Center,
                            )
                        }
                        Button(
                            onClick = { onGenerateQr(true) },
                            enabled = !loading,
                            modifier = Modifier
                                .fillMaxWidth()
                                .height(48.dp)
                                .testTag("generate_qr_button"),
                        ) {
                            if (loading) {
                                CircularProgressIndicator(Modifier.size(18.dp), strokeWidth = 2.dp, color = cs.onPrimary)
                                Spacer(Modifier.width(8.dp))
                            }
                            Text(if (waStatus.qrDataUrl != null) s.refreshQrBtn else s.generateQrBtn)
                        }
                    } else {
                        OutlinedTextField(
                            value = phoneInput,
                            onValueChange = { phoneInput = it.filter { c -> c.isDigit() || c == '+' }.take(16) },
                            label = { Text(s.pairingPhoneLabel) },
                            placeholder = { Text(s.pairingPhoneHint) },
                            singleLine = true,
                            textStyle = MaterialTheme.typography.bodyMedium.copy(fontFamily = MonoFont),
                            keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Phone),
                            modifier = Modifier
                                .fillMaxWidth()
                                .testTag("pairing_phone_input"),
                        )

                        Button(
                            onClick = { onRequestPairingCode(phoneInput) },
                            enabled = !loading && phoneInput.count { it.isDigit() } >= 7,
                            modifier = Modifier
                                .fillMaxWidth()
                                .height(48.dp)
                                .testTag("request_pairing_code_button"),
                        ) {
                            if (loading) {
                                CircularProgressIndicator(Modifier.size(18.dp), strokeWidth = 2.dp, color = cs.onPrimary)
                                Spacer(Modifier.width(8.dp))
                            }
                            Text(s.getPairingCodeBtn)
                        }

                        if (!waStatus.pairingCode.isNullOrBlank()) {
                            Surface(
                                shape = MaterialTheme.shapes.medium,
                                color = cs.primaryContainer,
                                modifier = Modifier.fillMaxWidth(),
                            ) {
                                Column(
                                    modifier = Modifier.padding(16.dp),
                                    horizontalAlignment = Alignment.CenterHorizontally,
                                    verticalArrangement = Arrangement.spacedBy(8.dp),
                                ) {
                                    Text(
                                        text = waStatus.pairingCode,
                                        style = MaterialTheme.typography.headlineMedium.copy(
                                            fontFamily = MonoFont,
                                            letterSpacing = 3.sp,
                                        ),
                                        fontWeight = FontWeight.Bold,
                                        color = cs.onPrimaryContainer,
                                    )
                                    Text(
                                        text = "WhatsApp → Linked Devices → Link with phone number instead",
                                        style = MaterialTheme.typography.bodySmall,
                                        color = cs.onPrimaryContainer,
                                        textAlign = TextAlign.Center,
                                    )
                                    FilledTonalButton(
                                        onClick = { clipboard.setText(AnnotatedString(waStatus.pairingCode)) },
                                    ) {
                                        Icon(Icons.Filled.ContentCopy, contentDescription = null, modifier = Modifier.size(16.dp))
                                        Spacer(Modifier.width(6.dp))
                                        Text(s.copyCodeBtn)
                                    }
                                }
                            }
                        }
                    }
                }
            }
        }
    }
}

@Composable
fun MyLimitContent(
    user: UserProfileDto,
    onFastAdmin: () -> Unit,
    onSecondAdmin: () -> Unit,
    onRefresh: () -> Unit,
    onBack: () -> Unit,
) {
    val s = LocalStrings.current
    val cs = MaterialTheme.colorScheme
    val ext = LocalExtendedColors.current
    val limitReached = !user.isUnlimited && user.remainingToday <= 0
    val usedFraction = if (user.isUnlimited || user.dailyLimit <= 0) 0f
    else (user.usedToday.toFloat() / user.dailyLimit.toFloat()).coerceIn(0f, 1f)

    Column(
        modifier = Modifier
            .fillMaxSize()
            .verticalScroll(rememberScrollState())
            .padding(16.dp),
        verticalArrangement = Arrangement.spacedBy(14.dp),
    ) {
        Row(
            modifier = Modifier.fillMaxWidth(),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.SpaceBetween,
        ) {
            Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                IconButton(onClick = onBack) {
                    Icon(Icons.AutoMirrored.Filled.ArrowBack, contentDescription = s.backBtn)
                }
                Text(s.myLimitBtn, style = MaterialTheme.typography.titleLarge, fontWeight = FontWeight.Bold)
            }
            IconButton(onClick = onRefresh) {
                Icon(Icons.Filled.Refresh, contentDescription = s.retryBtn)
            }
        }

        if (limitReached) {
            Surface(
                shape = MaterialTheme.shapes.medium,
                color = cs.errorContainer,
                modifier = Modifier.fillMaxWidth(),
            ) {
                Row(
                    modifier = Modifier.padding(14.dp),
                    horizontalArrangement = Arrangement.spacedBy(10.dp),
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    Icon(Icons.Filled.Warning, contentDescription = null, tint = cs.error)
                    Text(
                        text = s.limitReachedBanner,
                        style = MaterialTheme.typography.bodyMedium,
                        color = cs.onErrorContainer,
                        fontWeight = FontWeight.Medium,
                    )
                }
            }
        }

        Row(modifier = Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(10.dp)) {
            MetricCard(
                title = s.dailyLimitLabel,
                value = if (user.isUnlimited) "∞" else user.dailyLimit.toString(),
                icon = Icons.Filled.Speed,
                tint = cs.primary,
                containerTint = cs.primaryContainer,
                subtitle = if (user.isPremium) "⭐ Premium" else "Standard",
                modifier = Modifier.weight(1f),
            )
            MetricCard(
                title = s.usedTodayLabel,
                value = user.usedToday.toString(),
                icon = Icons.Filled.CheckCircleOutline,
                tint = cs.secondary,
                containerTint = cs.secondaryContainer,
                modifier = Modifier.weight(1f),
            )
        }

        Row(modifier = Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(10.dp)) {
            MetricCard(
                title = s.remainingLabel,
                value = if (user.isUnlimited) "∞" else user.remainingToday.toString(),
                icon = Icons.Filled.HourglassBottom,
                tint = if (limitReached) cs.error else ext.statusConnected,
                containerTint = if (limitReached) cs.errorContainer else ext.statusConnectedContainer,
                modifier = Modifier.weight(1f),
            )
            MetricCard(
                title = s.totalCheckedLabel,
                value = user.totalChecks.toString(),
                icon = Icons.Filled.Assessment,
                tint = ext.premiumGold,
                containerTint = ext.premiumGoldContainer,
                modifier = Modifier.weight(1f),
            )
        }

        if (!user.isUnlimited) {
            Surface(
                shape = MaterialTheme.shapes.medium,
                color = cs.surface,
                border = BorderStroke(1.dp, cs.outlineVariant),
                modifier = Modifier.fillMaxWidth(),
            ) {
                Column(modifier = Modifier.padding(16.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                    Text(
                        text = "Today's Usage (${(usedFraction * 100).toInt()}%)",
                        style = MaterialTheme.typography.titleSmall,
                        fontWeight = FontWeight.SemiBold,
                    )
                    LinearProgressIndicator(
                        progress = { usedFraction },
                        color = if (limitReached) cs.error else cs.primary,
                        modifier = Modifier
                            .fillMaxWidth()
                            .height(10.dp),
                    )
                    Text(
                        text = s.resetTimeNotice,
                        style = MaterialTheme.typography.bodySmall,
                        color = cs.onSurfaceVariant,
                    )
                }
            }
        }

        // Support / Admin Contact Buttons (Fast Admin & Second Admin)
        Surface(
            shape = MaterialTheme.shapes.large,
            color = cs.surface,
            border = BorderStroke(1.dp, cs.outlineVariant),
            modifier = Modifier.fillMaxWidth(),
        ) {
            Column(modifier = Modifier.padding(16.dp), verticalArrangement = Arrangement.spacedBy(10.dp)) {
                Text(
                    text = if (limitReached) "Contact Admin to Increase Limit" else "Need Higher Limit or Premium?",
                    style = MaterialTheme.typography.titleSmall,
                    fontWeight = FontWeight.Bold,
                )
                Button(
                    onClick = onFastAdmin,
                    modifier = Modifier
                        .fillMaxWidth()
                        .height(48.dp)
                        .testTag("fast_admin_contact_btn"),
                ) {
                    Text("⚡ ${s.fastAdminBtn}")
                }
                OutlinedButton(
                    onClick = onSecondAdmin,
                    modifier = Modifier
                        .fillMaxWidth()
                        .height(48.dp)
                        .testTag("second_admin_contact_btn"),
                ) {
                    Text("🔰 ${s.secondAdminBtn}")
                }
            }
        }
    }
}

@Composable
fun HowToUseContent(
    onBack: () -> Unit,
    onHome: () -> Unit,
) {
    val s = LocalStrings.current
    val cs = MaterialTheme.colorScheme
    val steps = remember(s.langCode) {
        if (s.langCode == "bn") {
            listOf(
                "১. WhatsApp কানেক্ট করুন" to "User WA Mode চালু থাকলে 'Connect WhatsApp' থেকে QR কোড স্ক্যান অথবা Phone Number Pairing Code দিয়ে যুক্ত করুন।",
                "২. নম্বর লিখুন বা পেস্ট করুন" to "হোম স্ক্রিনের বক্সে সিঙ্গেল বা মাল্টিপল নম্বর কান্ট্রি কোডসহ দিন (যেমন: 88017..., +1415...)।",
                "৩. ফাইল আপলোড করুন" to ".txt, .xlsx, অথবা .csv ফাইল আপলোড করলে ডুপ্লিকেট ও অবৈধ নম্বর স্বয়ংক্রিয়ভাবে আলাদা হবে।",
                "৪. লাইভ প্রোগ্রেস ও কিউ" to "'Check Numbers' চাপলে লাইভ Found, Not Found ও Error দেখাবে। রানিং অবস্থায় নতুন ব্যাচ দিলে Queue-তে যুক্ত হবে।",
                "৫. রেজাল্ট ও ডাউনলোড" to "চেক শেষে Has WA (.txt), No WA (.txt), এবং Full Report (.xlsx) ফোনে সেভ করুন।",
            )
        } else {
            listOf(
                "1. Connect WhatsApp" to "If User WA Mode is enabled, open Connect WhatsApp and link via QR Code scan or Phone Number Pairing Code. Otherwise the shared Admin session is used automatically.",
                "2. Paste Phone Numbers" to "Enter single or multiple phone numbers with country codes (e.g. 8801712345678, +14155550123). Invalid & duplicate entries are highlighted live.",
                "3. Upload TXT / XLSX / CSV" to "Use the Upload File button to pick a spreadsheet or text list without granting broad storage permissions.",
                "4. Track Live Progress & Queue" to "Tap Check Numbers to start live checking. Submitting more numbers while a batch runs automatically queues them in FIFO order.",
                "5. Review & Export Results" to "Switch between Has WhatsApp and No WhatsApp tabs, then export Has WA (.txt), No WA (.txt), or Full Report (.xlsx).",
            )
        }
    }

    Column(
        modifier = Modifier
            .fillMaxSize()
            .verticalScroll(rememberScrollState())
            .padding(16.dp),
        verticalArrangement = Arrangement.spacedBy(12.dp),
    ) {
        Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            IconButton(onClick = onBack) {
                Icon(Icons.AutoMirrored.Filled.ArrowBack, contentDescription = s.backBtn)
            }
            Text(s.howToUseBtn, style = MaterialTheme.typography.titleLarge, fontWeight = FontWeight.Bold)
        }

        steps.forEach { (title, body) ->
            Surface(
                shape = MaterialTheme.shapes.medium,
                color = cs.surface,
                border = BorderStroke(1.dp, cs.outlineVariant),
                modifier = Modifier.fillMaxWidth(),
            ) {
                Column(modifier = Modifier.padding(14.dp), verticalArrangement = Arrangement.spacedBy(4.dp)) {
                    Text(title, style = MaterialTheme.typography.titleSmall, fontWeight = FontWeight.Bold, color = cs.primary)
                    Text(body, style = MaterialTheme.typography.bodyMedium, color = cs.onSurfaceVariant)
                }
            }
        }

        Row(horizontalArrangement = Arrangement.spacedBy(10.dp), modifier = Modifier.fillMaxWidth()) {
            OutlinedButton(onClick = onBack, modifier = Modifier.weight(1f).height(48.dp)) {
                Text(s.backBtn)
            }
            Button(onClick = onHome, modifier = Modifier.weight(1f).height(48.dp)) {
                Text(s.homeBtn)
            }
        }
    }
}

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun LastResultsContent(
    results: LastResultsDto,
    exportBusy: Boolean,
    onRefresh: () -> Unit,
    onDownloadHasWa: () -> Unit,
    onDownloadNoWa: () -> Unit,
    onDownloadFullReport: () -> Unit,
    onBack: () -> Unit,
) {
    val s = LocalStrings.current
    val cs = MaterialTheme.colorScheme
    val ext = LocalExtendedColors.current
    val clipboard = LocalClipboardManager.current
    var tab by remember { mutableIntStateOf(0) }

    val list = if (tab == 0) results.hasWhatsapp else results.noWhatsapp

    Column(
        modifier = Modifier
            .fillMaxSize()
            .padding(16.dp),
        verticalArrangement = Arrangement.spacedBy(12.dp),
    ) {
        Row(
            modifier = Modifier.fillMaxWidth(),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.SpaceBetween,
        ) {
            Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                IconButton(onClick = onBack) {
                    Icon(Icons.AutoMirrored.Filled.ArrowBack, contentDescription = s.backBtn)
                }
                Text(s.lastResultsTitle, style = MaterialTheme.typography.titleLarge, fontWeight = FontWeight.Bold)
            }
            IconButton(onClick = onRefresh) {
                Icon(Icons.Filled.Refresh, contentDescription = s.retryBtn)
            }
        }

        if (!results.hasResults && results.hasWhatsapp.isEmpty() && results.noWhatsapp.isEmpty()) {
            Box(Modifier.fillMaxSize(), contentAlignment = Alignment.Center) {
                Text(
                    text = s.noResultsYet,
                    style = MaterialTheme.typography.bodyMedium,
                    color = cs.onSurfaceVariant,
                    textAlign = TextAlign.Center,
                    modifier = Modifier.padding(24.dp),
                )
            }
            return
        }

        SingleChoiceSegmentedButtonRow(modifier = Modifier.fillMaxWidth()) {
            SegmentedButton(
                selected = tab == 0,
                onClick = { tab = 0 },
                shape = SegmentedButtonDefaults.itemShape(0, 2),
            ) { Text("✅ ${s.hasWaTab} (${results.hasWhatsapp.size})", maxLines = 1) }
            SegmentedButton(
                selected = tab == 1,
                onClick = { tab = 1 },
                shape = SegmentedButtonDefaults.itemShape(1, 2),
            ) { Text("❌ ${s.noWaTab} (${results.noWhatsapp.size})", maxLines = 1) }
        }

        Row(horizontalArrangement = Arrangement.spacedBy(8.dp), modifier = Modifier.fillMaxWidth()) {
            OutlinedButton(
                onClick = onDownloadHasWa,
                enabled = !exportBusy && results.hasWhatsapp.isNotEmpty(),
                modifier = Modifier.weight(1f),
                contentPadding = PaddingValues(horizontal = 6.dp, vertical = 8.dp),
            ) { Text(s.downloadHasWaBtn, maxLines = 1, style = MaterialTheme.typography.labelSmall) }
            OutlinedButton(
                onClick = onDownloadNoWa,
                enabled = !exportBusy && results.noWhatsapp.isNotEmpty(),
                modifier = Modifier.weight(1f),
                contentPadding = PaddingValues(horizontal = 6.dp, vertical = 8.dp),
            ) { Text(s.downloadNoWaBtn, maxLines = 1, style = MaterialTheme.typography.labelSmall) }
            FilledTonalButton(
                onClick = onDownloadFullReport,
                enabled = !exportBusy,
                modifier = Modifier.weight(1f),
                contentPadding = PaddingValues(horizontal = 6.dp, vertical = 8.dp),
            ) { Text(".xlsx", maxLines = 1, style = MaterialTheme.typography.labelSmall) }
        }

        if (list.isNotEmpty()) {
            TextButton(
                onClick = { clipboard.setText(AnnotatedString(list.joinToString("\n"))) },
                modifier = Modifier.align(Alignment.End),
            ) {
                Icon(Icons.Filled.ContentCopy, contentDescription = null, modifier = Modifier.size(16.dp))
                Spacer(Modifier.width(6.dp))
                Text("Copy All (${list.size})")
            }
        }

        LazyColumn(
            modifier = Modifier.weight(1f),
            verticalArrangement = Arrangement.spacedBy(6.dp),
        ) {
            items(list) { number ->
                Surface(
                    shape = MaterialTheme.shapes.small,
                    color = cs.surface,
                    border = BorderStroke(1.dp, cs.outlineVariant),
                    modifier = Modifier.fillMaxWidth(),
                ) {
                    Row(
                        modifier = Modifier.padding(horizontal = 14.dp, vertical = 10.dp),
                        horizontalArrangement = Arrangement.SpaceBetween,
                        verticalAlignment = Alignment.CenterVertically,
                    ) {
                        Text(
                            text = number,
                            style = MaterialTheme.typography.bodyMedium.copy(fontFamily = MonoFont),
                            color = if (tab == 0) ext.statusConnected else cs.onSurface,
                        )
                        StatusPill(
                            label = if (tab == 0) "WA" else "NO WA",
                            containerColor = if (tab == 0) ext.statusConnectedContainer else cs.surfaceVariant,
                            contentColor = if (tab == 0) ext.statusConnected else cs.onSurfaceVariant,
                        )
                    }
                }
            }
        }
    }
}

@Composable
fun NotificationsContent(
    notifications: List<UserNotificationDto>,
    onMarkAllRead: () -> Unit,
    onOpenMedia: (String) -> Unit,
    onBack: () -> Unit,
) {
    val s = LocalStrings.current
    val cs = MaterialTheme.colorScheme

    Column(
        modifier = Modifier
            .fillMaxSize()
            .padding(16.dp),
        verticalArrangement = Arrangement.spacedBy(12.dp),
    ) {
        Row(
            modifier = Modifier.fillMaxWidth(),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.SpaceBetween,
        ) {
            Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                IconButton(onClick = onBack) {
                    Icon(Icons.AutoMirrored.Filled.ArrowBack, contentDescription = s.backBtn)
                }
                Text(s.notificationsTitle, style = MaterialTheme.typography.titleLarge, fontWeight = FontWeight.Bold)
            }
            if (notifications.any { !it.isRead }) {
                TextButton(onClick = onMarkAllRead) { Text(s.markAllReadBtn) }
            }
        }

        if (notifications.isEmpty()) {
            Box(Modifier.fillMaxSize(), contentAlignment = Alignment.Center) {
                Text(s.noNotificationsYet, color = cs.onSurfaceVariant)
            }
            return
        }

        LazyColumn(verticalArrangement = Arrangement.spacedBy(8.dp)) {
            items(notifications, key = { it.id }) { item ->
                Surface(
                    shape = MaterialTheme.shapes.medium,
                    color = if (item.isRead) cs.surface else cs.primaryContainer.copy(alpha = 0.35f),
                    border = BorderStroke(1.dp, if (item.isRead) cs.outlineVariant else cs.primary.copy(alpha = 0.4f)),
                    modifier = Modifier.fillMaxWidth(),
                ) {
                    Column(modifier = Modifier.padding(14.dp), verticalArrangement = Arrangement.spacedBy(6.dp)) {
                        Row(
                            modifier = Modifier.fillMaxWidth(),
                            horizontalArrangement = Arrangement.SpaceBetween,
                            verticalAlignment = Alignment.CenterVertically,
                        ) {
                            Text(item.title, style = MaterialTheme.typography.titleSmall, fontWeight = FontWeight.Bold)
                            Text(
                                text = DhakaTimeFormatter.formatIsoToDhaka(item.createdAt),
                                style = MaterialTheme.typography.labelSmall,
                                color = cs.onSurfaceVariant,
                            )
                        }
                        Text(item.message, style = MaterialTheme.typography.bodyMedium)
                        if (!item.mediaUrl.isNullOrBlank()) {
                            TextButton(
                                onClick = { onOpenMedia(item.mediaUrl) },
                                contentPadding = PaddingValues(0.dp),
                            ) {
                                Icon(Icons.Filled.OpenInNew, contentDescription = null, modifier = Modifier.size(16.dp))
                                Spacer(Modifier.width(4.dp))
                                Text("Open attachment")
                            }
                        }
                    }
                }
            }
        }
    }
}

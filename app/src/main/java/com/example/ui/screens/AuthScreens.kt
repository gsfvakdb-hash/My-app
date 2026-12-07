package com.example.ui.screens

import androidx.activity.compose.BackHandler
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.KeyboardActions
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.*
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.text.input.PasswordVisualTransformation
import androidx.compose.ui.text.input.VisualTransformation
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp
import com.example.config.AppConfig
import com.example.ui.components.LanguageToggleChip
import com.example.ui.theme.LocalExtendedColors
import com.example.ui.theme.MonoFont
import com.example.ui.viewmodel.AppUiState
import com.example.util.LocalStrings

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun AuthScreen(
    uiState: AppUiState,
    onLogin: (String, String) -> Unit,
    onRegister: (String, String, String, String) -> Unit,
    onBootstrapAdmin: (String, String, String) -> Unit,
    onClearError: () -> Unit,
    onToggleLanguage: () -> Unit,
    onOpenServerSettings: () -> Unit,
) {
    val s = LocalStrings.current
    val cs = MaterialTheme.colorScheme
    val ext = LocalExtendedColors.current

    var isSignUp by remember { mutableStateOf(false) }
    var fullName by remember { mutableStateOf("") }
    var loginIdentifier by remember { mutableStateOf("") }
    var username by remember { mutableStateOf("") }
    var email by remember { mutableStateOf("") }
    var password by remember { mutableStateOf("") }
    var showPassword by remember { mutableStateOf(false) }

    BackHandler(enabled = isSignUp) {
        isSignUp = false
        onClearError()
    }

    // One-time first-run super admin setup state (shown only when backend reports needsAdminBootstrap)
    var showBootstrap by remember { mutableStateOf(false) }
    var adminName by remember { mutableStateOf("Super Admin") }
    var adminUser by remember { mutableStateOf("admin") }
    var adminPass by remember { mutableStateOf("") }

    Scaffold(
        contentWindowInsets = WindowInsets.safeDrawing,
        containerColor = cs.background,
    ) { innerPadding ->
        Column(
            modifier = Modifier
                .fillMaxSize()
                .padding(innerPadding)
                .consumeWindowInsets(innerPadding)
                .verticalScroll(rememberScrollState())
                .padding(horizontal = 20.dp, vertical = 14.dp),
            horizontalAlignment = Alignment.CenterHorizontally,
        ) {
            // Top actions: Language EN/BN & Server Settings
            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .widthIn(max = 520.dp),
                horizontalArrangement = Arrangement.SpaceBetween,
                verticalAlignment = Alignment.CenterVertically,
            ) {
                LanguageToggleChip(label = s.langToggleLabel, onClick = onToggleLanguage)
                IconButton(
                    onClick = onOpenServerSettings,
                    modifier = Modifier.testTag("server_settings_button"),
                ) {
                    Icon(
                        imageVector = Icons.Filled.Settings,
                        contentDescription = "Configure backend server URL",
                        tint = cs.onSurfaceVariant,
                    )
                }
            }

            Spacer(Modifier.height(10.dp))

            // Hero Header Card
            Box(
                modifier = Modifier
                    .fillMaxWidth()
                    .widthIn(max = 520.dp)
                    .clip(MaterialTheme.shapes.extraLarge)
                    .background(Brush.linearGradient(listOf(ext.heroStart, ext.heroEnd)))
                    .padding(horizontal = 22.dp, vertical = 24.dp),
            ) {
                Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                    Box(
                        modifier = Modifier
                            .size(48.dp)
                            .clip(RoundedCornerShape(14.dp))
                            .background(Color.White.copy(alpha = 0.16f)),
                        contentAlignment = Alignment.Center,
                    ) {
                        Icon(
                            imageVector = Icons.Filled.VerifiedUser,
                            contentDescription = null,
                            tint = Color.White,
                            modifier = Modifier.size(28.dp),
                        )
                    }
                    Text(
                        text = s.appTitle,
                        style = MaterialTheme.typography.headlineMedium,
                        fontWeight = FontWeight.Bold,
                        color = Color.White,
                    )
                    Text(
                        text = s.appSubtitle,
                        style = MaterialTheme.typography.bodyMedium,
                        color = Color.White.copy(alpha = 0.88f),
                    )
                }
            }

            Spacer(Modifier.height(18.dp))

            // Inline First-Run Super Admin Setup card (only when server has no super_admin yet)
            if (uiState.publicConfig?.needsAdminBootstrap == true) {
                Surface(
                    modifier = Modifier
                        .fillMaxWidth()
                        .widthIn(max = 520.dp),
                    shape = MaterialTheme.shapes.large,
                    color = ext.premiumGoldContainer,
                    border = BorderStroke(1.dp, ext.premiumGold.copy(alpha = 0.4f)),
                ) {
                    Column(
                        modifier = Modifier.padding(16.dp),
                        verticalArrangement = Arrangement.spacedBy(10.dp),
                    ) {
                        Row(
                            verticalAlignment = Alignment.CenterVertically,
                            horizontalArrangement = Arrangement.spacedBy(8.dp),
                        ) {
                            Icon(Icons.Filled.AdminPanelSettings, contentDescription = null, tint = ext.premiumGold)
                            Text(
                                text = s.firstRunAdminTitle,
                                style = MaterialTheme.typography.titleSmall,
                                fontWeight = FontWeight.Bold,
                                color = cs.onTertiaryContainer,
                            )
                        }
                        Text(
                            text = s.firstRunAdminDesc,
                            style = MaterialTheme.typography.bodySmall,
                            color = cs.onTertiaryContainer,
                        )
                        if (!showBootstrap) {
                            FilledTonalButton(
                                onClick = { showBootstrap = true },
                                modifier = Modifier.testTag("open_bootstrap_admin_btn"),
                            ) {
                                Text(s.claimSuperAdminBtn)
                            }
                        } else {
                            OutlinedTextField(
                                value = adminName,
                                onValueChange = { adminName = it },
                                label = { Text(s.fullNameLabel) },
                                singleLine = true,
                                modifier = Modifier.fillMaxWidth(),
                            )
                            OutlinedTextField(
                                value = adminUser,
                                onValueChange = { adminUser = it.filter { c -> c.isLetterOrDigit() || c == '_' } },
                                label = { Text(s.usernameLabel) },
                                singleLine = true,
                                modifier = Modifier.fillMaxWidth(),
                            )
                            OutlinedTextField(
                                value = adminPass,
                                onValueChange = { adminPass = it },
                                label = { Text("${s.passwordLabel} (8+ chars)") },
                                singleLine = true,
                                visualTransformation = PasswordVisualTransformation(),
                                modifier = Modifier.fillMaxWidth(),
                            )
                            Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                                Button(
                                    onClick = { onBootstrapAdmin(adminName, adminUser, adminPass) },
                                    enabled = !uiState.authLoading,
                                    modifier = Modifier.weight(1f),
                                ) {
                                    Text(s.claimSuperAdminBtn)
                                }
                                TextButton(onClick = { showBootstrap = false }) {
                                    Text(s.cancelBtn)
                                }
                            }
                        }
                    }
                }
                Spacer(Modifier.height(14.dp))
            }

            // Main Login / Sign Up Card
            Surface(
                modifier = Modifier
                    .fillMaxWidth()
                    .widthIn(max = 520.dp),
                shape = MaterialTheme.shapes.large,
                color = cs.surface,
                border = BorderStroke(1.dp, cs.outlineVariant),
            ) {
                Column(
                    modifier = Modifier.padding(20.dp),
                    verticalArrangement = Arrangement.spacedBy(14.dp),
                ) {
                    Text(
                        text = if (isSignUp) s.createAccountBtn else s.loginBtn,
                        style = MaterialTheme.typography.titleLarge,
                        fontWeight = FontWeight.Bold,
                        color = cs.onSurface,
                        modifier = Modifier.testTag("auth_card_title"),
                    )

                    if (isSignUp) {
                        OutlinedTextField(
                            value = fullName,
                            onValueChange = { fullName = it },
                            label = { Text(s.fullNameLabel) },
                            leadingIcon = { Icon(Icons.Filled.Badge, contentDescription = null) },
                            singleLine = true,
                            keyboardOptions = KeyboardOptions(imeAction = ImeAction.Next),
                            modifier = Modifier
                                .fillMaxWidth()
                                .testTag("fullname_input"),
                        )

                        OutlinedTextField(
                            value = username,
                            onValueChange = { username = it.trim().filter { c -> c.isLetterOrDigit() || c == '_' } },
                            label = { Text(s.usernameLabel) },
                            placeholder = { Text("e.g. limon_143") },
                            leadingIcon = { Icon(Icons.Filled.Person, contentDescription = null) },
                            singleLine = true,
                            keyboardOptions = KeyboardOptions(
                                keyboardType = KeyboardType.Ascii,
                                imeAction = ImeAction.Next,
                            ),
                            modifier = Modifier
                                .fillMaxWidth()
                                .testTag("username_input"),
                        )

                        OutlinedTextField(
                            value = email,
                            onValueChange = { email = it.trim() },
                            label = { Text(s.emailLabel) },
                            placeholder = { Text("name@example.com") },
                            leadingIcon = { Icon(Icons.Filled.Email, contentDescription = null) },
                            singleLine = true,
                            keyboardOptions = KeyboardOptions(
                                keyboardType = KeyboardType.Email,
                                imeAction = ImeAction.Next,
                            ),
                            modifier = Modifier
                                .fillMaxWidth()
                                .testTag("email_input"),
                        )
                    } else {
                        OutlinedTextField(
                            value = loginIdentifier,
                            onValueChange = { loginIdentifier = it.trim() },
                            label = { Text(s.usernameOrEmailLabel) },
                            placeholder = { Text("username or name@example.com") },
                            leadingIcon = { Icon(Icons.Filled.AlternateEmail, contentDescription = null) },
                            singleLine = true,
                            keyboardOptions = KeyboardOptions(
                                keyboardType = KeyboardType.Email,
                                imeAction = ImeAction.Next,
                            ),
                            modifier = Modifier
                                .fillMaxWidth()
                                .testTag("login_identifier_input"),
                        )
                    }

                    OutlinedTextField(
                        value = password,
                        onValueChange = { password = it },
                        label = { Text(s.passwordLabel) },
                        leadingIcon = { Icon(Icons.Filled.Lock, contentDescription = null) },
                        trailingIcon = {
                            IconButton(onClick = { showPassword = !showPassword }) {
                                Icon(
                                    imageVector = if (showPassword) Icons.Filled.VisibilityOff else Icons.Filled.Visibility,
                                    contentDescription = if (showPassword) "Hide password" else "Show password",
                                )
                            }
                        },
                        visualTransformation = if (showPassword) VisualTransformation.None else PasswordVisualTransformation(),
                        singleLine = true,
                        keyboardOptions = KeyboardOptions(
                            keyboardType = KeyboardType.Password,
                            imeAction = ImeAction.Done,
                        ),
                        keyboardActions = KeyboardActions(
                            onDone = {
                                if (!uiState.authLoading) {
                                    if (isSignUp) onRegister(fullName, username, email, password)
                                    else onLogin(loginIdentifier, password)
                                }
                            },
                        ),
                        modifier = Modifier
                            .fillMaxWidth()
                            .testTag("password_input"),
                    )

                    if (!uiState.authError.isNullOrBlank()) {
                        Surface(
                            shape = MaterialTheme.shapes.small,
                            color = cs.errorContainer,
                        ) {
                            Row(
                                modifier = Modifier
                                    .fillMaxWidth()
                                    .padding(12.dp),
                                horizontalArrangement = Arrangement.spacedBy(8.dp),
                                verticalAlignment = Alignment.CenterVertically,
                            ) {
                                Icon(Icons.Filled.ErrorOutline, contentDescription = null, tint = cs.error, modifier = Modifier.size(18.dp))
                                Text(
                                    text = uiState.authError,
                                    style = MaterialTheme.typography.bodySmall,
                                    color = cs.onErrorContainer,
                                )
                            }
                        }
                    }

                    Button(
                        onClick = {
                            if (isSignUp) onRegister(fullName, username, email, password)
                            else onLogin(loginIdentifier, password)
                        },
                        enabled = !uiState.authLoading,
                        modifier = Modifier
                            .fillMaxWidth()
                            .height(50.dp)
                            .testTag("auth_submit_button"),
                    ) {
                        if (uiState.authLoading) {
                            CircularProgressIndicator(
                                modifier = Modifier.size(20.dp),
                                strokeWidth = 2.dp,
                                color = cs.onPrimary,
                            )
                            Spacer(Modifier.width(10.dp))
                        }
                        Text(
                            text = if (isSignUp) s.createAccountBtn else s.loginBtn,
                            style = MaterialTheme.typography.labelLarge,
                        )
                    }

                    HorizontalDivider(color = cs.outlineVariant)

                    Column(
                        modifier = Modifier.fillMaxWidth(),
                        horizontalAlignment = Alignment.CenterHorizontally,
                        verticalArrangement = Arrangement.spacedBy(8.dp),
                    ) {
                        Text(
                            text = if (isSignUp) s.haveAccountPrompt else s.noAccountPrompt,
                            style = MaterialTheme.typography.bodySmall,
                            color = cs.onSurfaceVariant,
                        )
                        OutlinedButton(
                            onClick = {
                                isSignUp = !isSignUp
                                onClearError()
                            },
                            enabled = !uiState.authLoading,
                            modifier = Modifier
                                .fillMaxWidth()
                                .height(48.dp)
                                .testTag("switch_auth_mode_button"),
                        ) {
                            Icon(
                                imageVector = if (isSignUp) Icons.Filled.Login else Icons.Filled.PersonAdd,
                                contentDescription = null,
                                modifier = Modifier.size(18.dp),
                            )
                            Spacer(Modifier.width(8.dp))
                            Text(
                                text = if (isSignUp) s.loginBtn else s.createAccountBtn,
                                style = MaterialTheme.typography.labelLarge,
                            )
                        }
                    }
                }
            }

            Spacer(Modifier.height(14.dp))

            // Subtle server endpoint indicator (tap to change without rebuilding APK)
            TextButton(onClick = onOpenServerSettings) {
                Icon(Icons.Filled.Cloud, contentDescription = null, modifier = Modifier.size(15.dp))
                Spacer(Modifier.width(6.dp))
                Text(
                    text = AppConfig.normalizeApiBaseUrl(uiState.serverUrl),
                    style = MaterialTheme.typography.labelSmall.copy(fontFamily = MonoFont),
                    color = cs.onSurfaceVariant,
                )
            }
        }
    }
}

@Composable
fun BannedScreen(
    reason: String?,
    onBackToLogin: () -> Unit,
    onContactFastAdmin: () -> Unit,
) {
    val s = LocalStrings.current
    val cs = MaterialTheme.colorScheme
    Scaffold(contentWindowInsets = WindowInsets.safeDrawing) { padding ->
        Column(
            modifier = Modifier
                .fillMaxSize()
                .padding(padding)
                .padding(28.dp),
            verticalArrangement = Arrangement.Center,
            horizontalAlignment = Alignment.CenterHorizontally,
        ) {
            Box(
                modifier = Modifier
                    .size(72.dp)
                    .clip(CircleShape)
                    .background(cs.errorContainer),
                contentAlignment = Alignment.Center,
            ) {
                Icon(Icons.Filled.Block, contentDescription = null, tint = cs.error, modifier = Modifier.size(40.dp))
            }
            Spacer(Modifier.height(18.dp))
            Text(s.bannedTitle, style = MaterialTheme.typography.headlineSmall, fontWeight = FontWeight.Bold)
            Spacer(Modifier.height(8.dp))
            Text(
                text = "🚫 ${s.bannedMessage}",
                style = MaterialTheme.typography.bodyLarge,
                color = cs.error,
                textAlign = TextAlign.Center,
            )
            if (!reason.isNullOrBlank()) {
                Spacer(Modifier.height(8.dp))
                Text(
                    text = "Reason: $reason",
                    style = MaterialTheme.typography.bodySmall,
                    color = cs.onSurfaceVariant,
                    textAlign = TextAlign.Center,
                )
            }
            Spacer(Modifier.height(24.dp))
            Button(onClick = onContactFastAdmin, modifier = Modifier.fillMaxWidth().widthIn(max = 320.dp)) {
                Icon(Icons.Filled.SupportAgent, contentDescription = null)
                Spacer(Modifier.width(8.dp))
                Text(s.fastAdminBtn)
            }
            Spacer(Modifier.height(8.dp))
            OutlinedButton(onClick = onBackToLogin, modifier = Modifier.fillMaxWidth().widthIn(max = 320.dp)) {
                Text(s.loginTab)
            }
        }
    }
}

@Composable
fun MaintenanceScreen(
    onRefresh: () -> Unit,
    onLogout: () -> Unit,
    onContactAdmin: () -> Unit,
) {
    val s = LocalStrings.current
    val cs = MaterialTheme.colorScheme
    val ext = LocalExtendedColors.current
    Scaffold(contentWindowInsets = WindowInsets.safeDrawing) { padding ->
        Column(
            modifier = Modifier
                .fillMaxSize()
                .padding(padding)
                .padding(28.dp),
            verticalArrangement = Arrangement.Center,
            horizontalAlignment = Alignment.CenterHorizontally,
        ) {
            Box(
                modifier = Modifier
                    .size(72.dp)
                    .clip(CircleShape)
                    .background(ext.statusWarningContainer),
                contentAlignment = Alignment.Center,
            ) {
                Icon(Icons.Filled.Build, contentDescription = null, tint = ext.statusWarning, modifier = Modifier.size(38.dp))
            }
            Spacer(Modifier.height(18.dp))
            Text(s.maintenanceTitle, style = MaterialTheme.typography.headlineSmall, fontWeight = FontWeight.Bold)
            Spacer(Modifier.height(8.dp))
            Text(
                text = s.maintenanceMessage,
                style = MaterialTheme.typography.bodyMedium,
                color = cs.onSurfaceVariant,
                textAlign = TextAlign.Center,
            )
            Spacer(Modifier.height(24.dp))
            Button(onClick = onRefresh, modifier = Modifier.fillMaxWidth().widthIn(max = 320.dp)) {
                Icon(Icons.Filled.Refresh, contentDescription = null)
                Spacer(Modifier.width(8.dp))
                Text(s.retryBtn)
            }
            Spacer(Modifier.height(8.dp))
            OutlinedButton(onClick = onContactAdmin, modifier = Modifier.fillMaxWidth().widthIn(max = 320.dp)) {
                Text(s.fastAdminBtn)
            }
            TextButton(onClick = onLogout) {
                Text(s.logoutBtn)
            }
        }
    }
}

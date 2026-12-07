package com.example.ui.navigation

import androidx.compose.foundation.background
import androidx.compose.foundation.layout.*
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.example.config.AppConfig
import com.example.ui.components.ServerUrlDialog
import com.example.ui.screens.*
import com.example.ui.viewmodel.ActivePanel
import com.example.ui.viewmodel.AppViewModel
import com.example.ui.viewmodel.UiEvent
import com.example.util.ExternalLinkHelper
import com.example.util.LinkOpenResult
import com.example.util.LocalStrings
import com.example.util.stringsFor

@Composable
fun AppNavHost(viewModel: AppViewModel) {
    val uiState by viewModel.uiState.collectAsStateWithLifecycle()
    val context = LocalContext.current
    val snackbarHostState = remember { SnackbarHostState() }
    val strings = remember(uiState.language) { stringsFor(uiState.language) }

    LaunchedEffect(Unit) {
        viewModel.events.collect { event ->
            when (event) {
                is UiEvent.Snackbar -> snackbarHostState.showSnackbar(event.message)
                is UiEvent.OpenExternalUrl -> {
                    val result = ExternalLinkHelper.openTelegramOrBrowser(context, event.url)
                    if (result is LinkOpenResult.Failed) {
                        snackbarHostState.showSnackbar("Unable to open external link.")
                    }
                }
            }
        }
    }

    CompositionLocalProvider(LocalStrings provides strings) {
        when {
            uiState.isBooting -> {
                Box(
                    modifier = Modifier
                        .fillMaxSize()
                        .background(MaterialTheme.colorScheme.background),
                    contentAlignment = Alignment.Center,
                ) {
                    Column(
                        horizontalAlignment = Alignment.CenterHorizontally,
                        verticalArrangement = Arrangement.spacedBy(12.dp),
                    ) {
                        CircularProgressIndicator()
                        Text(strings.appTitle, style = MaterialTheme.typography.titleMedium)
                    }
                }
            }

            uiState.isBannedBlocked -> {
                BannedScreen(
                    reason = uiState.bannedReason,
                    onBackToLogin = viewModel::dismissBannedNotice,
                    onContactFastAdmin = { viewModel.openExternal(AppConfig.FAST_ADMIN_CONTACT_LINK) },
                )
            }

            !uiState.isAuthenticated || uiState.user == null -> {
                Scaffold(
                    snackbarHost = { SnackbarHost(snackbarHostState) },
                    contentWindowInsets = WindowInsets(0, 0, 0, 0),
                ) { _ ->
                    AuthScreen(
                        uiState = uiState,
                        onLogin = viewModel::login,
                        onRegister = viewModel::register,
                        onBootstrapAdmin = viewModel::bootstrapSuperAdmin,
                        onClearError = viewModel::clearAuthError,
                        onToggleLanguage = viewModel::toggleLanguage,
                        onOpenServerSettings = { viewModel.setShowServerDialog(true) },
                    )
                }
            }

            uiState.isMaintenanceBlocked -> {
                MaintenanceScreen(
                    onRefresh = viewModel::refreshProfile,
                    onLogout = viewModel::logout,
                    onContactAdmin = {
                        viewModel.openExternal(
                            uiState.user?.links?.fastAdmin?.ifBlank { AppConfig.FAST_ADMIN_CONTACT_LINK }
                                ?: AppConfig.FAST_ADMIN_CONTACT_LINK,
                        )
                    },
                )
            }

            uiState.activePanel == ActivePanel.ADMIN && uiState.user?.isAdminRole == true -> {
                AdminPanelScreen(
                    uiState = uiState,
                    viewModel = viewModel,
                    snackbarHostState = snackbarHostState,
                )
            }

            else -> {
                UserPanelScreen(
                    uiState = uiState,
                    viewModel = viewModel,
                    snackbarHostState = snackbarHostState,
                )
            }
        }

        if (uiState.showServerDialog) {
            ServerUrlDialog(
                currentUrl = uiState.serverUrl,
                onDismiss = { viewModel.setShowServerDialog(false) },
                onSave = viewModel::saveServerUrl,
            )
        }
    }
}

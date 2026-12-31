package com.example

import android.os.Bundle
import androidx.activity.ComponentActivity
import androidx.activity.compose.BackHandler
import androidx.activity.compose.setContent
import androidx.activity.enableEdgeToEdge
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.safeDrawing
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.AdminPanelSettings
import androidx.compose.material.icons.filled.CloudUpload
import androidx.compose.material.icons.filled.Settings
import androidx.compose.material.icons.filled.Storefront
import androidx.compose.material.icons.outlined.AdminPanelSettings
import androidx.compose.material.icons.outlined.CloudUpload
import androidx.compose.material.icons.outlined.Settings
import androidx.compose.material.icons.outlined.Storefront
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.NavigationBar
import androidx.compose.material3.NavigationBarItem
import androidx.compose.material3.NavigationRail
import androidx.compose.material3.NavigationRailItem
import androidx.compose.material3.Scaffold
import androidx.compose.material3.SnackbarHost
import androidx.compose.material3.SnackbarHostState
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.unit.dp
import androidx.credentials.CredentialManager
import androidx.lifecycle.ViewModelProvider.AndroidViewModelFactory.Companion.APPLICATION_KEY
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.lifecycle.viewmodel.compose.viewModel
import androidx.lifecycle.viewmodel.initializer
import androidx.lifecycle.viewmodel.viewModelFactory
import com.example.data.AppConfig
import com.example.data.GliderRepository
import com.example.data.signOutSafely
import com.example.ui.screens.AdminConsoleScreen
import com.example.ui.screens.AuthScreen
import com.example.ui.screens.CatalogScreen
import com.example.ui.screens.SettingsScreen
import com.example.ui.screens.SubmitScreen
import com.example.ui.theme.GliderStoreTheme
import com.example.viewmodel.GliderViewModel
import com.example.viewmodel.StoreTab
import kotlinx.coroutines.launch

class MainActivity : ComponentActivity() {
    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        enableEdgeToEdge()
        setContent {
            val viewModel: GliderViewModel = viewModel(
                factory = viewModelFactory {
                    initializer {
                        val app = checkNotNull(this[APPLICATION_KEY]) {
                            "APPLICATION_KEY missing from CreationExtras"
                        }
                        GliderViewModel(GliderRepository.create(app))
                    }
                }
            )
            val darkTheme by viewModel.darkTheme.collectAsStateWithLifecycle()
            GliderStoreTheme(darkTheme = darkTheme) {
                GliderStoreApp(viewModel = viewModel)
            }
        }
    }
}

private data class NavDestination(
    val tab: StoreTab,
    val label: String,
    val selectedIcon: ImageVector,
    val unselectedIcon: ImageVector,
    val tag: String
)

@Composable
private fun GliderStoreApp(viewModel: GliderViewModel) {
    val context = LocalContext.current
    val scope = rememberCoroutineScope()
    val credentialManager = remember(context) { CredentialManager.create(context) }
    val snackbarHostState = remember { SnackbarHostState() }

    val session by viewModel.session.collectAsStateWithLifecycle()
    val otpState by viewModel.otpState.collectAsStateWithLifecycle()
    val activeTab by viewModel.activeTab.collectAsStateWithLifecycle()
    val appsState by viewModel.filteredApps.collectAsStateWithLifecycle()
    val selectedCategory by viewModel.selectedCategory.collectAsStateWithLifecycle()
    val searchQuery by viewModel.searchQuery.collectAsStateWithLifecycle()
    val downloadStates by viewModel.downloadStates.collectAsStateWithLifecycle()
    val reviewSummaries by viewModel.reviewSummaries.collectAsStateWithLifecycle()
    val selectedAppReviews by viewModel.selectedAppReviews.collectAsStateWithLifecycle()
    val isSubmittingReview by viewModel.isSubmittingReview.collectAsStateWithLifecycle()
    val backendHealth by viewModel.backendHealth.collectAsStateWithLifecycle()
    val mySubmissions by viewModel.mySubmissions.collectAsStateWithLifecycle()
    val uploadState by viewModel.uploadState.collectAsStateWithLifecycle()
    val isAdminMode by viewModel.isAdminMode.collectAsStateWithLifecycle()
    val darkTheme by viewModel.darkTheme.collectAsStateWithLifecycle()
    val adminSubmissions by viewModel.adminSubmissions.collectAsStateWithLifecycle()
    val adminApps by viewModel.adminAllApps.collectAsStateWithLifecycle()
    val adminUsers by viewModel.adminUsers.collectAsStateWithLifecycle()
    val adminAuditLogs by viewModel.adminAuditLogs.collectAsStateWithLifecycle()
    val adminBusy by viewModel.adminActionBusy.collectAsStateWithLifecycle()

    LaunchedEffect(viewModel) {
        viewModel.messages.collect { message ->
            snackbarHostState.showSnackbar(message)
        }
    }

    val isVerifiedAdmin = session != null &&
        session!!.isServerVerifiedAdmin &&
        AppConfig.isConfiguredAdminEmail(session!!.email)
    val showAdminTab = isVerifiedAdmin && isAdminMode
    val canUploadApk = session?.canUploadApk == true || isVerifiedAdmin

    val destinations = remember(showAdminTab) {
        buildList {
            add(NavDestination(StoreTab.CATALOG, "Store", Icons.Filled.Storefront, Icons.Outlined.Storefront, "nav_catalog"))
            add(NavDestination(StoreTab.SUBMIT, "Submit", Icons.Filled.CloudUpload, Icons.Outlined.CloudUpload, "nav_submit"))
            if (showAdminTab) {
                add(NavDestination(StoreTab.ADMIN, "Console", Icons.Filled.AdminPanelSettings, Icons.Outlined.AdminPanelSettings, "nav_admin"))
            }
            add(NavDestination(StoreTab.SETTINGS, "Settings", Icons.Filled.Settings, Icons.Outlined.Settings, "nav_settings"))
        }
    }

    BackHandler(enabled = activeTab != StoreTab.CATALOG) {
        viewModel.selectTab(StoreTab.CATALOG)
    }

    BoxWithConstraints(modifier = Modifier.fillMaxSize()) {
        val useNavRail = maxWidth >= 840.dp

        Scaffold(
            modifier = Modifier.fillMaxSize(),
            containerColor = MaterialTheme.colorScheme.background,
            contentWindowInsets = WindowInsets.safeDrawing,
            snackbarHost = { SnackbarHost(hostState = snackbarHostState) },
            bottomBar = {
                if (!useNavRail) {
                    NavigationBar(containerColor = MaterialTheme.colorScheme.surface) {
                        destinations.forEach { dest ->
                            val selected = activeTab == dest.tab
                            NavigationBarItem(
                                selected = selected,
                                onClick = { viewModel.selectTab(dest.tab) },
                                icon = {
                                    Icon(
                                        imageVector = if (selected) dest.selectedIcon else dest.unselectedIcon,
                                        contentDescription = dest.label
                                    )
                                },
                                label = { Text(dest.label) },
                                modifier = Modifier.testTag(dest.tag)
                            )
                        }
                    }
                }
            }
        ) { innerPadding ->
            Row(
                modifier = Modifier
                    .fillMaxSize()
                    .padding(innerPadding)
            ) {
                if (useNavRail) {
                    NavigationRail(
                        modifier = Modifier.fillMaxHeight(),
                        containerColor = MaterialTheme.colorScheme.surface
                    ) {
                        destinations.forEach { dest ->
                            val selected = activeTab == dest.tab
                            NavigationRailItem(
                                selected = selected,
                                onClick = { viewModel.selectTab(dest.tab) },
                                icon = {
                                    Icon(
                                        imageVector = if (selected) dest.selectedIcon else dest.unselectedIcon,
                                        contentDescription = dest.label
                                    )
                                },
                                label = { Text(dest.label) },
                                modifier = Modifier.testTag(dest.tag)
                            )
                        }
                    }
                }

                when (activeTab) {
                    StoreTab.CATALOG -> {
                        CatalogScreen(
                            appsState = appsState,
                            selectedCategory = selectedCategory,
                            searchQuery = searchQuery,
                            session = session,
                            downloadStates = downloadStates,
                            reviewSummaries = reviewSummaries,
                            selectedAppReviews = selectedAppReviews,
                            isSubmittingReview = isSubmittingReview,
                            onCategorySelected = viewModel::selectCategory,
                            onSearchChanged = viewModel::updateSearchQuery,
                            onDownloadAndInstall = { app -> viewModel.downloadAndInstall(context, app) },
                            onInstallDownloaded = { app -> viewModel.installDownloadedApp(context, app) },
                            onObserveReviews = viewModel::observeReviewsForApp,
                            onStopObservingReviews = viewModel::stopObservingReviews,
                            onSubmitReview = viewModel::submitReview,
                            onOpenSignIn = { viewModel.selectTab(StoreTab.SUBMIT) },
                            onNotify = viewModel::emitMessage,
                            modifier = Modifier.weight(1f)
                        )
                    }

                    StoreTab.SUBMIT -> {
                        val currentSession = session
                        if (currentSession == null ||
                            !AppConfig.isGliderEmail(currentSession.email) ||
                            !currentSession.emailVerified
                        ) {
                            AuthScreen(
                                otpState = otpState,
                                backendHealth = backendHealth,
                                onCheckBackendHealth = viewModel::checkBackendHealth,
                                onRequestOtp = viewModel::requestOtp,
                                onVerifyOtp = viewModel::verifyOtp,
                                onResetOtp = viewModel::resetOtpFlow,
                                onGoogleSuccess = viewModel::onGoogleSignInSuccess,
                                onAuthMessage = viewModel::emitMessage,
                                title = "Member Sign-In Required",
                                subtitle = "Authenticate with your verified @${AppConfig.ALLOWED_DOMAIN} account to rate apps or request APK upload access.",
                                modifier = Modifier.weight(1f)
                            )
                        } else {
                            SubmitScreen(
                                canUploadApk = canUploadApk,
                                isVerifiedAdmin = isVerifiedAdmin,
                                submissionsState = mySubmissions,
                                uploadState = uploadState,
                                defaultDeveloperName = currentSession.displayName,
                                onSubmitApk = viewModel::submitApk,
                                onPublishDirectAdmin = viewModel::publishDirectAdmin,
                                onClearUploadStatus = viewModel::clearUploadStatus,
                                onWithdrawSubmission = viewModel::withdrawSubmission,
                                onNotify = viewModel::emitMessage,
                                modifier = Modifier.weight(1f)
                            )
                        }
                    }

                    StoreTab.ADMIN -> {
                        if (showAdminTab) {
                            AdminConsoleScreen(
                                submissionsState = adminSubmissions,
                                appsState = adminApps,
                                usersState = adminUsers,
                                activityState = adminAuditLogs,
                                isBusy = adminBusy,
                                onApproveSubmission = viewModel::approveSubmission,
                                onRejectSubmission = viewModel::rejectSubmission,
                                onToggleAppPublished = viewModel::toggleAppPublished,
                                onToggleUserStatus = viewModel::toggleUserStatus,
                                onToggleUserUploadAccess = viewModel::toggleUserUploadAccess,
                                modifier = Modifier.weight(1f)
                            )
                        } else {
                            viewModel.selectTab(StoreTab.CATALOG)
                        }
                    }

                    StoreTab.SETTINGS -> {
                        SettingsScreen(
                            session = session,
                            darkTheme = darkTheme,
                            showAdminToggle = isVerifiedAdmin,
                            isAdminMode = isAdminMode,
                            backendHealth = backendHealth,
                            onCheckBackendHealth = viewModel::checkBackendHealth,
                            onToggleDarkTheme = viewModel::toggleDarkTheme,
                            onSetAdminMode = viewModel::setAdminMode,
                            onOpenSignIn = { viewModel.selectTab(StoreTab.SUBMIT) },
                            onSignOut = {
                                scope.launch {
                                    signOutSafely(credentialManager) {
                                        viewModel.prepareSignOut()
                                    }
                                    viewModel.emitMessage("Signed out.")
                                }
                            },
                            onNotify = viewModel::emitMessage,
                            modifier = Modifier.weight(1f)
                        )
                    }
                }
            }
        }
    }
}

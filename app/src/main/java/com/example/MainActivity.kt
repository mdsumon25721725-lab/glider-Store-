package com.example

import android.content.Intent
import android.net.Uri
import android.os.Bundle
import androidx.activity.compose.BackHandler
import androidx.activity.compose.setContent
import androidx.activity.enableEdgeToEdge
import androidx.compose.animation.Crossfade
import androidx.compose.animation.core.tween
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.safeDrawing
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.CloudUpload
import androidx.compose.material.icons.filled.Person
import androidx.compose.material.icons.filled.Storefront
import androidx.compose.material.icons.outlined.CloudUpload
import androidx.compose.material.icons.outlined.Person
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
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.unit.dp
import androidx.fragment.app.FragmentActivity
import androidx.lifecycle.ViewModelProvider.AndroidViewModelFactory.Companion.APPLICATION_KEY
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.lifecycle.viewmodel.compose.viewModel
import androidx.lifecycle.viewmodel.initializer
import androidx.lifecycle.viewmodel.viewModelFactory
import coil.Coil
import com.example.data.AppPreferences
import com.example.data.GliderHttp
import com.example.data.GliderRepository
import com.example.ui.screens.CatalogScreen
import com.example.ui.screens.ProfileScreen
import com.example.ui.screens.SecurityLockScreen
import com.example.ui.screens.SplashScreen
import com.example.ui.screens.UploadScreen
import com.example.ui.theme.GliderStoreTheme
import com.example.util.BiometricHelper
import com.example.viewmodel.GliderViewModel
import com.example.viewmodel.LaunchStage
import com.example.viewmodel.StoreTab

class MainActivity : FragmentActivity() {
    private var incomingDeepLink by mutableStateOf<Uri?>(null)

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        Coil.setImageLoader(GliderHttp.getImageLoader(applicationContext))
        incomingDeepLink = intent?.data
        enableEdgeToEdge()
        setContent {
            val viewModel: GliderViewModel = viewModel(
                factory = viewModelFactory {
                    initializer {
                        val app = checkNotNull(this[APPLICATION_KEY]) {
                            "APPLICATION_KEY missing from CreationExtras"
                        }
                        GliderViewModel(
                            repository = GliderRepository.create(app),
                            preferences = AppPreferences(app),
                            appContext = app.applicationContext
                        )
                    }
                }
            )
            val linkUri = incomingDeepLink
            LaunchedEffect(linkUri) {
                if (linkUri != null) {
                    viewModel.handleIncomingDeepLink(linkUri)
                    incomingDeepLink = null
                }
            }
            val darkTheme by viewModel.darkTheme.collectAsStateWithLifecycle()
            GliderStoreTheme(darkTheme = darkTheme) {
                GliderStoreApp(viewModel = viewModel)
            }
        }
    }

    override fun onNewIntent(intent: Intent) {
        super.onNewIntent(intent)
        setIntent(intent)
        incomingDeepLink = intent.data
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
    val snackbarHostState = remember { SnackbarHostState() }

    val launchStage by viewModel.launchStage.collectAsStateWithLifecycle()
    val lockEnabled by viewModel.lockEnabled.collectAsStateWithLifecycle()
    val darkTheme by viewModel.darkTheme.collectAsStateWithLifecycle()
    val activeTab by viewModel.activeTab.collectAsStateWithLifecycle()
    val appsState by viewModel.filteredApps.collectAsStateWithLifecycle()
    val selectedCategory by viewModel.selectedCategory.collectAsStateWithLifecycle()
    val searchQuery by viewModel.searchQuery.collectAsStateWithLifecycle()
    val downloadStates by viewModel.downloadStates.collectAsStateWithLifecycle()
    val reviewSummaries by viewModel.reviewSummaries.collectAsStateWithLifecycle()
    val selectedAppReviews by viewModel.selectedAppReviews.collectAsStateWithLifecycle()
    val isSubmittingReview by viewModel.isSubmittingReview.collectAsStateWithLifecycle()
    val userProfile by viewModel.userProfile.collectAsStateWithLifecycle()
    val profileSaving by viewModel.profileSaving.collectAsStateWithLifecycle()
    val myAppsState by viewModel.myApps.collectAsStateWithLifecycle()
    val uploadState by viewModel.uploadState.collectAsStateWithLifecycle()
    val backupStatus by viewModel.backupStatus.collectAsStateWithLifecycle()
    val isUpdatingApp by viewModel.isUpdatingApp.collectAsStateWithLifecycle()
    val updateStatusLabel by viewModel.updateStatusLabel.collectAsStateWithLifecycle()
    val gliderMailId by viewModel.gliderMailId.collectAsStateWithLifecycle()
    val gliderMailAppId by viewModel.gliderMailAppId.collectAsStateWithLifecycle()
    val gliderLoginEnabled by viewModel.gliderLoginEnabled.collectAsStateWithLifecycle()

    LaunchedEffect(viewModel) {
        viewModel.messages.collect { message ->
            snackbarHostState.showSnackbar(message)
        }
    }

    Crossfade(
        targetState = launchStage,
        animationSpec = tween(durationMillis = 360),
        label = "launch_stage_transition"
    ) { stage ->
        when (stage) {
            LaunchStage.Splash -> {
                SplashScreen(
                    onFinished = {
                        viewModel.onSplashFinished(BiometricHelper.canUseDeviceLock(context))
                    }
                )
            }

            LaunchStage.SecurityPrompt -> {
                SecurityLockScreen(
                    isSetupMode = true,
                    onAuthenticated = { viewModel.enableLockAndUnlock() },
                    onSkip = { viewModel.skipLockSetup() }
                )
            }

            LaunchStage.Locked -> {
                SecurityLockScreen(
                    isSetupMode = false,
                    onAuthenticated = { viewModel.onBiometricUnlocked() },
                    onSkip = { viewModel.onBiometricUnlocked() }
                )
            }

            LaunchStage.Unlocked -> {
                val destinations = remember {
                    listOf(
                        NavDestination(StoreTab.CATALOG, "Store", Icons.Filled.Storefront, Icons.Outlined.Storefront, "nav_catalog"),
                        NavDestination(StoreTab.UPLOAD, "Upload", Icons.Filled.CloudUpload, Icons.Outlined.CloudUpload, "nav_upload"),
                        NavDestination(StoreTab.PROFILE, "Profile", Icons.Filled.Person, Icons.Outlined.Person, "nav_profile")
                    )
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
                                        currentUserUid = userProfile.uid,
                                        downloadStates = downloadStates,
                                        reviewSummaries = reviewSummaries,
                                        selectedAppReviews = selectedAppReviews,
                                        isSubmittingReview = isSubmittingReview,
                                        gliderLoginGlobalEnabled = gliderLoginEnabled,
                                        gliderMailId = gliderMailId,
                                        gliderMailAppId = gliderMailAppId,
                                        onOpenGliderConnect = { viewModel.selectTab(StoreTab.PROFILE) },
                                        onCategorySelected = viewModel::selectCategory,
                                        onSearchChanged = viewModel::updateSearchQuery,
                                        onDownloadAndInstall = { app -> viewModel.downloadAndOpen(context, app) },
                                        onInstallDownloaded = { app -> viewModel.openDownloadedApp(context, app) },
                                        onObserveReviews = viewModel::observeReviewsForApp,
                                        onStopObservingReviews = viewModel::stopObservingReviews,
                                        onSubmitReview = viewModel::submitReview,
                                        onNotify = viewModel::emitMessage,
                                        modifier = Modifier.weight(1f)
                                    )
                                }

                                StoreTab.UPLOAD -> {
                                    UploadScreen(
                                        uploadState = uploadState,
                                        defaultDeveloperName = userProfile.displayName,
                                        onPublishPackage = viewModel::publishPackage,
                                        onPublishFromLink = viewModel::publishFromLink,
                                        onClearUploadStatus = viewModel::clearUploadStatus,
                                        onNotify = viewModel::emitMessage,
                                        modifier = Modifier.weight(1f)
                                    )
                                }

                                StoreTab.PROFILE -> {
                                    ProfileScreen(
                                        userProfile = userProfile,
                                        profileSaving = profileSaving,
                                        myAppsState = myAppsState,
                                        lockEnabled = lockEnabled,
                                        darkTheme = darkTheme,
                                        gliderMailId = gliderMailId,
                                        gliderMailAppId = gliderMailAppId,
                                        gliderLoginEnabled = gliderLoginEnabled,
                                        backupStatus = backupStatus,
                                        recoveryCode = viewModel.getRecoveryCode(),
                                        isUpdatingApp = isUpdatingApp,
                                        updateStatusLabel = updateStatusLabel,
                                        onSaveProfile = viewModel::saveProfile,
                                        onToggleLock = viewModel::setLockEnabled,
                                        onToggleDarkTheme = viewModel::toggleDarkTheme,
                                        onToggleGliderLogin = viewModel::setGliderLoginEnabled,
                                        onConnectGliderMail = viewModel::connectGliderMail,
                                        onDisconnectGliderMail = viewModel::disconnectGliderMail,
                                        onSaveBackupNow = viewModel::saveBackupNow,
                                        onRestoreBackupUri = viewModel::restoreBackupFromUri,
                                        onRestoreRecoveryCode = viewModel::restoreFromRecoveryCode,
                                        onUpdateApp = viewModel::updateApp,
                                        onDeleteApp = viewModel::deleteApp,
                                        onNotify = viewModel::emitMessage,
                                        modifier = Modifier.weight(1f)
                                    )
                                }
                            }
                        }
                    }
                }
            }
        }
    }
}

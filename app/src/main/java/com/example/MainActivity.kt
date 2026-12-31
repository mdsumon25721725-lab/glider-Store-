package com.example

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
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.unit.dp
import androidx.credentials.CredentialManager
import androidx.fragment.app.FragmentActivity
import androidx.lifecycle.ViewModelProvider.AndroidViewModelFactory.Companion.APPLICATION_KEY
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.lifecycle.viewmodel.compose.viewModel
import androidx.lifecycle.viewmodel.initializer
import androidx.lifecycle.viewmodel.viewModelFactory
import com.example.data.AppPreferences
import com.example.data.GliderRepository
import com.example.data.signOutSafely
import com.example.ui.screens.AuthScreen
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
import kotlinx.coroutines.launch

class MainActivity : FragmentActivity() {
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
                        GliderViewModel(
                            repository = GliderRepository.create(app),
                            preferences = AppPreferences(app)
                        )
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
                                        currentUserUid = userProfile?.uid,
                                        downloadStates = downloadStates,
                                        reviewSummaries = reviewSummaries,
                                        selectedAppReviews = selectedAppReviews,
                                        isSubmittingReview = isSubmittingReview,
                                        onCategorySelected = viewModel::selectCategory,
                                        onSearchChanged = viewModel::updateSearchQuery,
                                        onDownloadAndInstall = { app -> viewModel.downloadAndOpen(context, app) },
                                        onInstallDownloaded = { app -> viewModel.openDownloadedApp(context, app) },
                                        onObserveReviews = viewModel::observeReviewsForApp,
                                        onStopObservingReviews = viewModel::stopObservingReviews,
                                        onSubmitReview = viewModel::submitReview,
                                        onOpenSignIn = { viewModel.selectTab(StoreTab.UPLOAD) },
                                        onNotify = viewModel::emitMessage,
                                        modifier = Modifier.weight(1f)
                                    )
                                }

                                StoreTab.UPLOAD -> {
                                    val profile = userProfile
                                    if (profile == null) {
                                        AuthScreen(
                                            onGoogleSuccess = viewModel::onGoogleSignInSuccess,
                                            onAuthMessage = viewModel::emitMessage,
                                            title = "Sign in to Upload",
                                            subtitle = "Use any Google account to upload APK or ZIP files directly in real time.",
                                            modifier = Modifier.weight(1f)
                                        )
                                    } else {
                                        UploadScreen(
                                            uploadState = uploadState,
                                            defaultDeveloperName = profile.displayName,
                                            onPublishPackage = viewModel::publishPackage,
                                            onClearUploadStatus = viewModel::clearUploadStatus,
                                            onNotify = viewModel::emitMessage,
                                            modifier = Modifier.weight(1f)
                                        )
                                    }
                                }

                                StoreTab.PROFILE -> {
                                    ProfileScreen(
                                        userProfile = userProfile,
                                        profileSaving = profileSaving,
                                        myAppsState = myAppsState,
                                        lockEnabled = lockEnabled,
                                        darkTheme = darkTheme,
                                        onSaveProfile = viewModel::saveProfile,
                                        onToggleLock = viewModel::setLockEnabled,
                                        onToggleDarkTheme = viewModel::toggleDarkTheme,
                                        onDeleteApp = viewModel::deleteApp,
                                        onOpenSignIn = { viewModel.selectTab(StoreTab.UPLOAD) },
                                        onSignOut = {
                                            scope.launch {
                                                signOutSafely(credentialManager)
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
        }
    }
}

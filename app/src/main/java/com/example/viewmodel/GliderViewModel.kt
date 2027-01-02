package com.example.viewmodel

import android.content.Context
import android.net.Uri
import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import com.example.data.AccountBackupManager
import com.example.data.ApkDownloader
import com.example.data.AppPreferences
import com.example.data.AppReview
import com.example.data.DownloadProgressState
import com.example.data.DownloadStatus
import com.example.data.GliderMailBridge
import com.example.data.GliderRepository
import com.example.data.ParsedPackageInfo
import com.example.data.PublishedApp
import com.example.data.ReviewSummary
import com.example.data.UiState
import com.example.data.UploadProgressState
import com.example.data.UserProfile
import com.example.data.friendlyFirebaseError
import com.example.data.isNewRelease
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Job
import kotlinx.coroutines.flow.MutableSharedFlow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.SharedFlow
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asSharedFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.catch
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.flow.stateIn
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch
import java.io.File

enum class StoreTab {
    CATALOG,
    UPLOAD,
    PROFILE
}

sealed interface LaunchStage {
    data object Splash : LaunchStage
    data object SecurityPrompt : LaunchStage
    data object Locked : LaunchStage
    data object Unlocked : LaunchStage
}

class GliderViewModel(
    private val repository: GliderRepository,
    private val preferences: AppPreferences,
    private val appContext: Context? = null
) : ViewModel() {

    private var profileId: String = preferences.deviceId

    private val _launchStage = MutableStateFlow<LaunchStage>(LaunchStage.Splash)
    val launchStage: StateFlow<LaunchStage> = _launchStage.asStateFlow()

    private val _lockEnabled = MutableStateFlow(preferences.lockEnabled)
    val lockEnabled: StateFlow<Boolean> = _lockEnabled.asStateFlow()

    private val _darkTheme = MutableStateFlow(preferences.darkTheme)
    val darkTheme: StateFlow<Boolean> = _darkTheme.asStateFlow()

    private val _gliderMailId = MutableStateFlow(preferences.gliderMailId)
    val gliderMailId: StateFlow<String?> = _gliderMailId.asStateFlow()

    private val _gliderMailAppId = MutableStateFlow(preferences.gliderMailAppId)
    val gliderMailAppId: StateFlow<String?> = _gliderMailAppId.asStateFlow()

    private val _gliderLoginEnabled = MutableStateFlow(preferences.gliderLoginEnabled)
    val gliderLoginEnabled: StateFlow<Boolean> = _gliderLoginEnabled.asStateFlow()

    private val _activeTab = MutableStateFlow(StoreTab.CATALOG)
    val activeTab: StateFlow<StoreTab> = _activeTab.asStateFlow()

    private val _selectedCategory = MutableStateFlow("All")
    val selectedCategory: StateFlow<String> = _selectedCategory.asStateFlow()

    private val _searchQuery = MutableStateFlow("")
    val searchQuery: StateFlow<String> = _searchQuery.asStateFlow()

    private val _userProfile = MutableStateFlow(
        UserProfile(
            uid = profileId,
            displayName = preferences.profileName,
            bio = preferences.profileBio,
            photoUrl = preferences.profilePhotoUrl
        )
    )
    val userProfile: StateFlow<UserProfile> = _userProfile.asStateFlow()

    private val _profileSaving = MutableStateFlow(false)
    val profileSaving: StateFlow<Boolean> = _profileSaving.asStateFlow()

    private val _myApps = MutableStateFlow<UiState<List<PublishedApp>>>(UiState.Loading)
    val myApps: StateFlow<UiState<List<PublishedApp>>> = _myApps.asStateFlow()

    private val _backupStatus = MutableStateFlow("Preparing backup file…")
    val backupStatus: StateFlow<String> = _backupStatus.asStateFlow()

    private val _uploadState = MutableStateFlow(UploadProgressState())
    val uploadState: StateFlow<UploadProgressState> = _uploadState.asStateFlow()

    private val _downloadStates = MutableStateFlow<Map<String, DownloadProgressState>>(emptyMap())
    val downloadStates: StateFlow<Map<String, DownloadProgressState>> = _downloadStates.asStateFlow()

    private val _selectedAppReviews = MutableStateFlow<UiState<List<AppReview>>>(UiState.Loading)
    val selectedAppReviews: StateFlow<UiState<List<AppReview>>> = _selectedAppReviews.asStateFlow()

    private val _reviewSummaries = MutableStateFlow<Map<String, ReviewSummary>>(emptyMap())
    val reviewSummaries: StateFlow<Map<String, ReviewSummary>> = _reviewSummaries.asStateFlow()

    private val _isSubmittingReview = MutableStateFlow(false)
    val isSubmittingReview: StateFlow<Boolean> = _isSubmittingReview.asStateFlow()

    private val _isUpdatingApp = MutableStateFlow(false)
    val isUpdatingApp: StateFlow<Boolean> = _isUpdatingApp.asStateFlow()

    private val _updateStatusLabel = MutableStateFlow("")
    val updateStatusLabel: StateFlow<String> = _updateStatusLabel.asStateFlow()

    private val _messages = MutableSharedFlow<String>(extraBufferCapacity = 6)
    val messages: SharedFlow<String> = _messages.asSharedFlow()

    // Real-time public catalog (all uploaded APKs & ZIPs)
    private val rawPublishedApps: StateFlow<UiState<List<PublishedApp>>> =
        repository.observePublishedApps()
            .map<List<PublishedApp>, UiState<List<PublishedApp>>> { UiState.Success(it) }
            .catch { error ->
                val fsErr = GliderRepository.findFirestoreError(error)
                if (fsErr == null && error is CancellationException) throw error
                emit(UiState.Error(friendlyFirebaseError(error)))
            }
            .stateIn(
                scope = viewModelScope,
                started = SharingStarted.WhileSubscribed(5000L),
                initialValue = UiState.Loading
            )

    val filteredApps: StateFlow<UiState<List<PublishedApp>>> = combine(
        rawPublishedApps,
        _reviewSummaries,
        _selectedCategory,
        _searchQuery
    ) { state, summaries, category, query ->
        when (state) {
            is UiState.Success -> {
                val q = query.trim().lowercase()
                val nowSeconds = System.currentTimeMillis() / 1000L
                val filtered = state.data
                    .filter { app ->
                        val catMatch = when (category) {
                            "All" -> true
                            "New" -> app.isNewRelease(nowSeconds)
                            else -> app.category.equals(category, ignoreCase = true)
                        }
                        val queryMatch = q.isBlank() ||
                            app.appName.lowercase().contains(q) ||
                            app.packageName.lowercase().contains(q) ||
                            app.developerName.lowercase().contains(q) ||
                            app.fileName.lowercase().contains(q)
                        catMatch && queryMatch
                    }
                    .sortedWith(
                        compareByDescending<PublishedApp> { app ->
                            val summary = summaries[app.id]
                            val ratingScore = (summary?.avgRating ?: 0f) * 10f
                            val downloadScore = app.downloadCount * 2f
                            val reviewCountBonus = (summary?.totalCount ?: 0).toFloat()
                            ratingScore + downloadScore + reviewCountBonus
                        }
                            .thenByDescending { it.downloadCount }
                            .thenByDescending { it.publishedAt?.seconds ?: 0L }
                    )
                UiState.Success(filtered)
            }
            else -> state
        }
    }
        .distinctUntilChanged()
        .stateIn(
            scope = viewModelScope,
            started = SharingStarted.WhileSubscribed(5000L),
            initialValue = UiState.Loading
        )

    private var userStreamsJob: Job? = null
    private var reviewsJob: Job? = null
    private val appReviewJobs = mutableMapOf<String, Job>()
    private var lastBackupFingerprint: Int = 0

    init {
        viewModelScope.launch {
            rawPublishedApps.collect { state ->
                if (state is UiState.Success) {
                    syncCatalogReviewCollectors(state.data)
                }
            }
        }
        val ctx = appContext
        if (ctx != null) {
            viewModelScope.launch {
                val restored = AccountBackupManager.tryAutoRestore(ctx, preferences)
                if (restored != null) {
                    profileId = restored.profileId
                    _userProfile.value = UserProfile(
                        uid = restored.profileId,
                        displayName = restored.displayName,
                        bio = restored.bio,
                        photoUrl = restored.photoUrl
                    )
                    _gliderMailId.value = restored.gliderMailId ?: preferences.gliderMailId
                    _gliderMailAppId.value = restored.gliderMailAppId ?: preferences.gliderMailAppId
                    _gliderLoginEnabled.value = restored.gliderLoginEnabled
                }
                startUserStreams()
                saveBackupSilently()
            }
        } else {
            startUserStreams()
        }
    }

    private fun syncCatalogReviewCollectors(apps: List<PublishedApp>) {
        val activeIds = apps.map { it.id }.toSet()
        val removedIds = appReviewJobs.keys.filter { it !in activeIds }
        for (id in removedIds) {
            appReviewJobs.remove(id)?.cancel()
        }
        for (app in apps) {
            if (app.id.isNotBlank() && !appReviewJobs.containsKey(app.id)) {
                appReviewJobs[app.id] = viewModelScope.launch {
                    repository.observeAppReviews(app.id)
                        .catch { /* Keep previous summary if transient error occurs */ }
                        .collect { reviews ->
                            val newSummary = ReviewSummary.fromReviews(reviews)
                            _reviewSummaries.update { current ->
                                if (current[app.id] == newSummary) current
                                else current + (app.id to newSummary)
                            }
                        }
                }
            }
        }
    }

    private fun startUserStreams() {
        val currentId = profileId
        userStreamsJob?.cancel()
        userStreamsJob = viewModelScope.launch {
            launch {
                repository.observeUserProfile(
                    profileId = currentId,
                    fallbackName = preferences.profileName,
                    fallbackBio = preferences.profileBio,
                    fallbackPhotoUrl = preferences.profilePhotoUrl
                )
                    .catch { /* Keep local cached profile visible */ }
                    .collect { profile ->
                        _userProfile.value = profile
                        preferences.profileName = profile.displayName
                        preferences.profileBio = profile.bio
                        if (!profile.photoUrl.isNullOrBlank()) {
                            preferences.profilePhotoUrl = profile.photoUrl
                        }
                        saveBackupSilently()
                    }
            }
            launch {
                repository.observeMyApps(currentId)
                    .map<List<PublishedApp>, UiState<List<PublishedApp>>> { UiState.Success(it) }
                    .catch { error ->
                        val fsErr = GliderRepository.findFirestoreError(error)
                        if (fsErr == null && error is CancellationException) throw error
                        emit(UiState.Error(friendlyFirebaseError(error)))
                    }
                    .collect { state ->
                        _myApps.value = state
                        if (state is UiState.Success) {
                            saveBackupSilently()
                        }
                    }
            }
        }
    }

    private fun saveBackupSilently() {
        val ctx = appContext ?: return
        val profile = _userProfile.value
        val apps = (_myApps.value as? UiState.Success)?.data.orEmpty()
        val mailId = _gliderMailId.value
        val mailAppId = _gliderMailAppId.value
        val loginOn = _gliderLoginEnabled.value
        val fingerprint = listOf(
            profile.uid,
            profile.displayName,
            profile.bio,
            profile.photoUrl.orEmpty(),
            mailId.orEmpty(),
            mailAppId.orEmpty(),
            loginOn.toString(),
            apps.joinToString(",") { "${it.id}:${it.versionCode}:${it.iconUrl.orEmpty()}" }
        ).joinToString("|").hashCode()
        if (fingerprint == lastBackupFingerprint) return
        lastBackupFingerprint = fingerprint

        viewModelScope.launch {
            AccountBackupManager.saveBackupToMyFiles(
                context = ctx,
                profile = profile,
                myApps = apps,
                gliderMailId = mailId,
                gliderMailAppId = mailAppId,
                gliderLoginEnabled = loginOn
            )
                .onSuccess { location ->
                    _backupStatus.value = "Auto-saved in $location"
                }
                .onFailure {
                    _backupStatus.value = "Saved internally (tap Save Backup to copy to My Files)"
                }
        }
    }

    fun getRecoveryCode(): String = AccountBackupManager.encodeRecoveryCode(_userProfile.value)

    fun saveBackupNow() {
        val ctx = appContext ?: return
        val profile = _userProfile.value
        val apps = (_myApps.value as? UiState.Success)?.data.orEmpty()
        viewModelScope.launch {
            AccountBackupManager.saveBackupToMyFiles(
                context = ctx,
                profile = profile,
                myApps = apps,
                gliderMailId = _gliderMailId.value,
                gliderMailAppId = _gliderMailAppId.value,
                gliderLoginEnabled = _gliderLoginEnabled.value
            )
                .onSuccess { location ->
                    _backupStatus.value = "Auto-saved in $location"
                    _messages.tryEmit("Backup saved to $location")
                }
                .onFailure { err ->
                    _messages.tryEmit(err.localizedMessage ?: "Could not save backup file.")
                }
        }
    }

    fun restoreBackupFromUri(uri: Uri) {
        val ctx = appContext ?: return
        viewModelScope.launch {
            AccountBackupManager.restoreFromUri(ctx, uri)
                .onSuccess { payload ->
                    applyRestoredPayload(payload.profileId, payload.displayName, payload.bio, payload.photoUrl)
                    _messages.tryEmit("Account restored! Loading your apps…")
                }
                .onFailure { err ->
                    _messages.tryEmit(err.localizedMessage ?: "Invalid backup file.")
                }
        }
    }

    fun restoreFromRecoveryCode(code: String) {
        AccountBackupManager.decodeRecoveryCode(code)
            .onSuccess { payload ->
                applyRestoredPayload(payload.profileId, payload.displayName, payload.bio, payload.photoUrl)
                _messages.tryEmit("Account restored! Loading your apps…")
            }
            .onFailure { err ->
                _messages.tryEmit(err.localizedMessage ?: "Invalid recovery code.")
            }
    }

    private fun applyRestoredPayload(id: String, name: String, bio: String, photoUrl: String?) {
        profileId = id
        preferences.applyRestoredAccount(id, name, bio, photoUrl)
        _userProfile.value = UserProfile(
            uid = id,
            displayName = name,
            bio = bio,
            photoUrl = photoUrl
        )
        _myApps.value = UiState.Loading
        startUserStreams()
        saveBackupSilently()
    }

    override fun onCleared() {
        super.onCleared()
        userStreamsJob?.cancel()
        reviewsJob?.cancel()
        appReviewJobs.values.forEach { it.cancel() }
        appReviewJobs.clear()
    }

    // ---- Animated Launch Splash & Optional Biometric Lock ----

    fun onSplashFinished(deviceLockAvailable: Boolean) {
        if (_launchStage.value != LaunchStage.Splash) return
        when {
            preferences.lockEnabled && deviceLockAvailable -> {
                _launchStage.value = LaunchStage.Locked
            }
            !preferences.lockPromptSeen && deviceLockAvailable -> {
                _launchStage.value = LaunchStage.SecurityPrompt
            }
            else -> {
                _launchStage.value = LaunchStage.Unlocked
            }
        }
    }

    fun enableLockAndUnlock() {
        preferences.lockEnabled = true
        preferences.lockPromptSeen = true
        _lockEnabled.value = true
        _launchStage.value = LaunchStage.Unlocked
        _messages.tryEmit("Security lock enabled.")
    }

    fun skipLockSetup() {
        preferences.lockEnabled = false
        preferences.lockPromptSeen = true
        _lockEnabled.value = false
        _launchStage.value = LaunchStage.Unlocked
    }

    fun onBiometricUnlocked() {
        _launchStage.value = LaunchStage.Unlocked
    }

    fun setLockEnabled(enabled: Boolean) {
        preferences.lockEnabled = enabled
        preferences.lockPromptSeen = true
        _lockEnabled.value = enabled
        _messages.tryEmit(if (enabled) "App lock turned on." else "App lock turned off.")
    }

    fun toggleDarkTheme() {
        val next = !_darkTheme.value
        preferences.darkTheme = next
        _darkTheme.value = next
    }

    fun setGliderLoginEnabled(enabled: Boolean) {
        preferences.gliderLoginEnabled = enabled
        _gliderLoginEnabled.value = enabled
        saveBackupSilently()
        _messages.tryEmit(
            if (enabled) "Glider Login option turned ON for downloaded apps."
            else "Glider Login option turned OFF."
        )
    }

    fun connectGliderMail(rawMailId: String, appId: String? = null) {
        val normalized = GliderMailBridge.normalizeGliderMailId(rawMailId)
        if (normalized == null) {
            _messages.tryEmit("Enter a valid @glider.top ID (e.g. yourname@glider.top).")
            return
        }
        val cleanAppId = appId?.trim()?.takeIf { it.isNotEmpty() }
        preferences.gliderMailId = normalized
        preferences.gliderMailAppId = cleanAppId
        _gliderMailId.value = normalized
        _gliderMailAppId.value = cleanAppId
        saveBackupSilently()
        _messages.tryEmit("Connected $normalized!")
    }

    fun disconnectGliderMail() {
        preferences.gliderMailId = null
        preferences.gliderMailAppId = null
        _gliderMailId.value = null
        _gliderMailAppId.value = null
        saveBackupSilently()
        _messages.tryEmit("Glider Mail disconnected.")
    }

    fun handleIncomingDeepLink(uri: Uri?) {
        val callback = GliderMailBridge.parseAuthCallback(uri) ?: return
        connectGliderMail(callback.gliderMailId, callback.appId)
        _activeTab.value = StoreTab.PROFILE
    }

    fun selectTab(tab: StoreTab) {
        _activeTab.value = tab
    }

    fun selectCategory(category: String) {
        _selectedCategory.value = category
    }

    fun updateSearchQuery(query: String) {
        _searchQuery.value = query
    }

    fun emitMessage(message: String) {
        _messages.tryEmit(message)
    }

    // ---- Public Editable Profile (No Sign-In) ----

    fun saveProfile(displayName: String, bio: String, newPhotoUri: Uri?) {
        val safeName = displayName.trim().take(80).ifBlank { "Creator" }
        val safeBio = bio.trim().take(300)
        viewModelScope.launch {
            _profileSaving.value = true
            preferences.profileName = safeName
            preferences.profileBio = safeBio
            _userProfile.update { current ->
                current.copy(displayName = safeName, bio = safeBio)
            }
            repository.updateProfile(
                profileId = profileId,
                displayName = safeName,
                bio = safeBio,
                newPhotoUri = newPhotoUri
            )
                .onSuccess { updated ->
                    _userProfile.value = updated
                    preferences.profileName = updated.displayName
                    preferences.profileBio = updated.bio
                    if (!updated.photoUrl.isNullOrBlank()) {
                        preferences.profilePhotoUrl = updated.photoUrl
                    }
                    _messages.tryEmit("Profile updated.")
                }
                .onFailure { err ->
                    _messages.tryEmit(friendlyFirebaseError(err))
                }
            _profileSaving.value = false
        }
    }

    // ---- Direct Real-Time Upload (APK / ZIP) ----

    fun publishPackage(
        fileUri: Uri,
        iconUri: Uri?,
        parsed: ParsedPackageInfo,
        appName: String,
        versionName: String,
        category: String,
        developerName: String,
        description: String,
        screenshotUris: List<Uri> = emptyList(),
        gliderLoginEnabled: Boolean = false
    ) {
        viewModelScope.launch {
            _uploadState.value = UploadProgressState(
                active = true,
                progress = 0f,
                totalBytes = parsed.fileSizeBytes,
                stageLabel = "Preparing upload…"
            )
            val result = repository.publishPackage(
                profileId = profileId,
                fileUri = fileUri,
                iconUri = iconUri,
                parsed = parsed,
                appName = appName,
                versionName = versionName,
                category = category,
                developerName = developerName,
                description = description,
                screenshotUris = screenshotUris,
                gliderLoginEnabled = gliderLoginEnabled
            ) { transferred, total, stage ->
                val ratio = if (total > 0L) transferred.toFloat() / total.toFloat() else 0f
                _uploadState.value = UploadProgressState(
                    active = true,
                    progress = ratio.coerceIn(0f, 1f),
                    bytesTransferred = transferred,
                    totalBytes = total,
                    stageLabel = stage
                )
            }
            result.onSuccess { appId ->
                _uploadState.value = UploadProgressState(
                    active = false,
                    progress = 1f,
                    successAppId = appId
                )
                _messages.tryEmit("Uploaded & live in the Store!")
                _activeTab.value = StoreTab.CATALOG
            }.onFailure { err ->
                _uploadState.value = UploadProgressState(
                    active = false,
                    error = friendlyFirebaseError(err)
                )
            }
        }
    }

    fun publishFromLink(
        directUrl: String,
        fileType: String,
        iconUri: Uri?,
        appName: String,
        versionName: String,
        category: String,
        developerName: String,
        description: String,
        screenshotUris: List<Uri> = emptyList(),
        gliderLoginEnabled: Boolean = false
    ) {
        viewModelScope.launch {
            _uploadState.value = UploadProgressState(
                active = true,
                progress = 0.1f,
                totalBytes = 100L,
                stageLabel = "Checking download link…"
            )
            val result = repository.publishFromLink(
                profileId = profileId,
                directUrl = directUrl,
                fileType = fileType,
                iconUri = iconUri,
                appName = appName,
                versionName = versionName,
                category = category,
                developerName = developerName,
                description = description,
                screenshotUris = screenshotUris,
                gliderLoginEnabled = gliderLoginEnabled
            ) { transferred, total, stage ->
                val ratio = if (total > 0L) transferred.toFloat() / total.toFloat() else 0f
                _uploadState.value = UploadProgressState(
                    active = true,
                    progress = ratio.coerceIn(0f, 1f),
                    bytesTransferred = transferred,
                    totalBytes = total,
                    stageLabel = stage
                )
            }
            result.onSuccess { appId ->
                _uploadState.value = UploadProgressState(
                    active = false,
                    progress = 1f,
                    successAppId = appId
                )
                _messages.tryEmit("Published & live in the Store!")
                _activeTab.value = StoreTab.CATALOG
            }.onFailure { err ->
                _uploadState.value = UploadProgressState(
                    active = false,
                    error = friendlyFirebaseError(err)
                )
            }
        }
    }

    fun updateApp(
        app: PublishedApp,
        newAppName: String,
        newVersionName: String,
        newCategory: String,
        newDescription: String,
        newReleaseNotes: String = "",
        newIconUri: Uri? = null,
        newFileUri: Uri? = null,
        newParsedInfo: ParsedPackageInfo? = null,
        keepScreenshotUrls: List<String>? = null,
        newScreenshotUris: List<Uri> = emptyList(),
        newGliderLoginEnabled: Boolean? = null
    ) {
        if (_isUpdatingApp.value) return
        viewModelScope.launch {
            _isUpdatingApp.value = true
            _updateStatusLabel.value = if (newFileUri != null) {
                "Updating ${app.appName} package…"
            } else {
                "Updating ${app.appName}…"
            }
            repository.updateApp(
                profileId = profileId,
                app = app,
                newAppName = newAppName,
                newVersionName = newVersionName,
                newCategory = newCategory,
                newDescription = newDescription,
                newReleaseNotes = newReleaseNotes,
                newIconUri = newIconUri,
                newFileUri = newFileUri,
                newParsedInfo = newParsedInfo,
                keepScreenshotUrls = keepScreenshotUrls,
                newScreenshotUris = newScreenshotUris,
                newGliderLoginEnabled = newGliderLoginEnabled,
                onProgress = { stage -> _updateStatusLabel.value = stage }
            )
                .onSuccess {
                    _messages.tryEmit("Updated ${newAppName.trim()}!")
                }
                .onFailure { err ->
                    _messages.tryEmit(friendlyFirebaseError(err))
                }
            _isUpdatingApp.value = false
            _updateStatusLabel.value = ""
        }
    }

    fun clearUploadStatus() {
        _uploadState.value = UploadProgressState()
    }

    fun deleteApp(app: PublishedApp) {
        viewModelScope.launch {
            repository.deleteApp(profileId, app)
                .onSuccess { _messages.tryEmit("Deleted ${app.appName}.") }
                .onFailure { err -> _messages.tryEmit(friendlyFirebaseError(err)) }
        }
    }

    // ---- Real-Time Download & Open/Install (APK or ZIP) ----

    fun downloadAndOpen(context: Context, app: PublishedApp) {
        val current = _downloadStates.value[app.id]
        if (current?.status == DownloadStatus.DOWNLOADING) return
        if (app.downloadUrl.isBlank()) {
            _messages.tryEmit("Download link is missing for this app.")
            return
        }

        viewModelScope.launch {
            _downloadStates.update {
                it + (app.id to DownloadProgressState(
                    status = DownloadStatus.DOWNLOADING,
                    progress = 0f,
                    totalBytes = app.fileSizeBytes
                ))
            }

            val result = ApkDownloader.downloadToCache(
                context = context,
                appId = app.id,
                url = app.downloadUrl,
                fileType = app.fileType,
                expectedBytes = app.fileSizeBytes,
                storagePath = app.storagePath
            ) { read, total ->
                val ratio = if (total > 0L) read.toFloat() / total.toFloat() else 0f
                _downloadStates.update {
                    it + (app.id to DownloadProgressState(
                        status = DownloadStatus.DOWNLOADING,
                        progress = ratio.coerceIn(0f, 1f),
                        bytesRead = read,
                        totalBytes = total
                    ))
                }
            }

            result.onSuccess { file ->
                repository.recordAppDownload(app)
                _downloadStates.update {
                    it + (app.id to DownloadProgressState(
                        status = DownloadStatus.READY,
                        progress = 1f,
                        bytesRead = file.length(),
                        totalBytes = file.length(),
                        localFilePath = file.absolutePath
                    ))
                }
                ApkDownloader.launchFile(context, file, app.fileType)
                    .onFailure { err ->
                        val msg = err.localizedMessage ?: "Download complete. Tap Install Now to continue."
                        _downloadStates.update {
                            it + (app.id to (it[app.id] ?: DownloadProgressState()).copy(error = msg))
                        }
                        _messages.tryEmit(msg)
                    }
            }.onFailure { err ->
                _downloadStates.update {
                    it + (app.id to DownloadProgressState(
                        status = DownloadStatus.ERROR,
                        error = err.localizedMessage ?: "Download failed."
                    ))
                }
                _messages.tryEmit(err.localizedMessage ?: "Download failed.")
            }
        }
    }

    fun openDownloadedApp(context: Context, app: PublishedApp) {
        val path = _downloadStates.value[app.id]?.localFilePath
        if (path.isNullOrBlank()) {
            downloadAndOpen(context, app)
            return
        }
        val file = File(path)
        if (!file.exists()) {
            downloadAndOpen(context, app)
            return
        }
        ApkDownloader.launchFile(context, file, app.fileType)
            .onSuccess {
                _downloadStates.update {
                    it + (app.id to (it[app.id] ?: DownloadProgressState()).copy(error = null))
                }
            }
            .onFailure { err ->
                val msg = err.localizedMessage ?: "Could not open file."
                _downloadStates.update {
                    it + (app.id to (it[app.id] ?: DownloadProgressState()).copy(error = msg))
                }
                _messages.tryEmit(msg)
            }
    }

    // ---- Real-Time Ratings & Reviews (Public) ----

    fun observeReviewsForApp(appId: String) {
        reviewsJob?.cancel()
        _selectedAppReviews.value = UiState.Loading
        reviewsJob = viewModelScope.launch {
            repository.observeAppReviews(appId)
                .map<List<AppReview>, UiState<List<AppReview>>> { reviews ->
                    _reviewSummaries.update { it + (appId to ReviewSummary.fromReviews(reviews)) }
                    UiState.Success(reviews)
                }
                .catch { error ->
                    val fsErr = GliderRepository.findFirestoreError(error)
                    if (fsErr == null && error is CancellationException) throw error
                    emit(UiState.Error(friendlyFirebaseError(error)))
                }
                .collect { _selectedAppReviews.value = it }
        }
    }

    fun stopObservingReviews() {
        reviewsJob?.cancel()
        reviewsJob = null
    }

    fun submitReview(appId: String, rating: Int, comment: String) {
        viewModelScope.launch {
            _isSubmittingReview.value = true
            repository.submitAppReview(
                appId = appId,
                profileId = profileId,
                rating = rating,
                comment = comment,
                reviewerDisplayName = _userProfile.value.displayName
            ).onSuccess {
                _messages.tryEmit("Review saved.")
            }.onFailure { err ->
                _messages.tryEmit(friendlyFirebaseError(err))
            }
            _isSubmittingReview.value = false
        }
    }
}

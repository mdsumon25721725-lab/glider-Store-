package com.example.viewmodel

import android.content.Context
import android.net.Uri
import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import com.example.data.ApkDownloader
import com.example.data.AppPreferences
import com.example.data.AppReview
import com.example.data.DownloadProgressState
import com.example.data.DownloadStatus
import com.example.data.GliderRepository
import com.example.data.ParsedPackageInfo
import com.example.data.PublishedApp
import com.example.data.ReviewSummary
import com.example.data.UiState
import com.example.data.UploadProgressState
import com.example.data.UserProfile
import com.example.data.friendlyFirebaseError
import com.google.firebase.auth.FirebaseAuth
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
    private val auth: FirebaseAuth? = repository.firebaseAuth
) : ViewModel() {

    private val _launchStage = MutableStateFlow<LaunchStage>(LaunchStage.Splash)
    val launchStage: StateFlow<LaunchStage> = _launchStage.asStateFlow()

    private val _lockEnabled = MutableStateFlow(preferences.lockEnabled)
    val lockEnabled: StateFlow<Boolean> = _lockEnabled.asStateFlow()

    private val _darkTheme = MutableStateFlow(preferences.darkTheme)
    val darkTheme: StateFlow<Boolean> = _darkTheme.asStateFlow()

    private val _activeTab = MutableStateFlow(StoreTab.CATALOG)
    val activeTab: StateFlow<StoreTab> = _activeTab.asStateFlow()

    private val _selectedCategory = MutableStateFlow("All")
    val selectedCategory: StateFlow<String> = _selectedCategory.asStateFlow()

    private val _searchQuery = MutableStateFlow("")
    val searchQuery: StateFlow<String> = _searchQuery.asStateFlow()

    private val _userProfile = MutableStateFlow<UserProfile?>(null)
    val userProfile: StateFlow<UserProfile?> = _userProfile.asStateFlow()

    private val _profileSaving = MutableStateFlow(false)
    val profileSaving: StateFlow<Boolean> = _profileSaving.asStateFlow()

    private val _myApps = MutableStateFlow<UiState<List<PublishedApp>>>(UiState.Success(emptyList()))
    val myApps: StateFlow<UiState<List<PublishedApp>>> = _myApps.asStateFlow()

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
        _selectedCategory,
        _searchQuery
    ) { state, category, query ->
        when (state) {
            is UiState.Success -> {
                val q = query.trim().lowercase()
                val filtered = state.data.filter { app ->
                    val catMatch = category == "All" || app.category.equals(category, ignoreCase = true)
                    val queryMatch = q.isBlank() ||
                        app.appName.lowercase().contains(q) ||
                        app.packageName.lowercase().contains(q) ||
                        app.developerName.lowercase().contains(q) ||
                        app.fileName.lowercase().contains(q)
                    catMatch && queryMatch
                }
                UiState.Success(filtered)
            }
            else -> state
        }
    }.stateIn(
        scope = viewModelScope,
        started = SharingStarted.WhileSubscribed(5000L),
        initialValue = UiState.Loading
    )

    private var userStreamsJob: Job? = null
    private var reviewsJob: Job? = null

    private val authListener = FirebaseAuth.AuthStateListener { firebaseAuth ->
        val user = firebaseAuth.currentUser
        if (user == null) {
            userStreamsJob?.cancel()
            userStreamsJob = null
            _userProfile.value = null
            _myApps.value = UiState.Success(emptyList())
        } else {
            viewModelScope.launch {
                repository.ensureUserProfile(user)
            }
            startUserStreams(user.uid, user)
        }
    }

    init {
        auth?.addAuthStateListener(authListener)
    }

    override fun onCleared() {
        super.onCleared()
        auth?.removeAuthStateListener(authListener)
        userStreamsJob?.cancel()
        reviewsJob?.cancel()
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

    // ---- Sign-In & Editable Profile ----

    fun onGoogleSignInSuccess() {
        val user = auth?.currentUser ?: return
        viewModelScope.launch {
            repository.ensureUserProfile(user)
            startUserStreams(user.uid, user)
            _messages.tryEmit("Signed in as ${user.displayName ?: user.email ?: "User"}")
        }
    }

    fun saveProfile(displayName: String, bio: String, newPhotoUri: Uri?) {
        viewModelScope.launch {
            _profileSaving.value = true
            repository.updateProfile(displayName, bio, newPhotoUri)
                .onSuccess { updated ->
                    _userProfile.value = updated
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
        description: String
    ) {
        viewModelScope.launch {
            _uploadState.value = UploadProgressState(
                active = true,
                progress = 0f,
                totalBytes = parsed.fileSizeBytes,
                stageLabel = "Preparing upload…"
            )
            val result = repository.publishPackage(
                fileUri = fileUri,
                iconUri = iconUri,
                parsed = parsed,
                appName = appName,
                versionName = versionName,
                category = category,
                developerName = developerName,
                description = description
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

    fun clearUploadStatus() {
        _uploadState.value = UploadProgressState()
    }

    fun deleteApp(app: PublishedApp) {
        viewModelScope.launch {
            repository.deleteApp(app)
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
                expectedBytes = app.fileSizeBytes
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
                        _messages.tryEmit(err.localizedMessage ?: "Download complete. Tap Open to continue.")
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
            .onFailure { err ->
                _messages.tryEmit(err.localizedMessage ?: "Could not open file.")
            }
    }

    // ---- Real-Time Ratings & Reviews ----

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
                rating = rating,
                comment = comment,
                reviewerDisplayName = _userProfile.value?.displayName
            ).onSuccess {
                _messages.tryEmit("Review saved.")
            }.onFailure { err ->
                _messages.tryEmit(friendlyFirebaseError(err))
            }
            _isSubmittingReview.value = false
        }
    }

    // ---- Stream Helpers ----

    private fun startUserStreams(uid: String, user: com.google.firebase.auth.FirebaseUser) {
        userStreamsJob?.cancel()
        userStreamsJob = viewModelScope.launch {
            launch {
                repository.observeUserProfile(user)
                    .catch { /* Keep fallback profile visible */ }
                    .collect { profile -> _userProfile.value = profile }
            }
            launch {
                repository.observeMyApps(uid)
                    .map<List<PublishedApp>, UiState<List<PublishedApp>>> { UiState.Success(it) }
                    .catch { error ->
                        val fsErr = GliderRepository.findFirestoreError(error)
                        if (fsErr == null && error is CancellationException) throw error
                        emit(UiState.Error(friendlyFirebaseError(error)))
                    }
                    .collect { _myApps.value = it }
            }
        }
    }
}

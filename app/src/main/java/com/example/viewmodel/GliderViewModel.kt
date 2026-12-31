package com.example.viewmodel

import android.content.Context
import android.net.Uri
import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import com.example.data.ApkDownloader
import com.example.data.AppConfig
import com.example.data.AppReview
import com.example.data.AuditLogRecord
import com.example.data.BackendHealthStatus
import com.example.data.DownloadProgressState
import com.example.data.GliderRepository
import com.example.data.ParsedApkInfo
import com.example.data.PendingSubmission
import com.example.data.PublishedApp
import com.example.data.ReviewSummary
import com.example.data.SessionProfile
import com.example.data.UiState
import com.example.data.UploadProgressState
import com.example.data.UserAccount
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
import kotlinx.coroutines.tasks.await
import java.io.File

enum class StoreTab {
    CATALOG,
    SUBMIT,
    ADMIN,
    SETTINGS
}

sealed interface OtpFlowState {
    data object Idle : OtpFlowState
    data object RequestingOtp : OtpFlowState
    data class CodeSent(val email: String, val expiresInSeconds: Int) : OtpFlowState
    data class VerifyingOtp(val email: String) : OtpFlowState
    data class Error(val message: String, val email: String) : OtpFlowState
}

class GliderViewModel(
    private val repository: GliderRepository,
    private val auth: FirebaseAuth? = repository.firebaseAuth
) : ViewModel() {

    private val _session = MutableStateFlow<SessionProfile?>(null)
    val session: StateFlow<SessionProfile?> = _session.asStateFlow()

    private val _otpState = MutableStateFlow<OtpFlowState>(OtpFlowState.Idle)
    val otpState: StateFlow<OtpFlowState> = _otpState.asStateFlow()

    private val _activeTab = MutableStateFlow(StoreTab.CATALOG)
    val activeTab: StateFlow<StoreTab> = _activeTab.asStateFlow()

    private val _selectedCategory = MutableStateFlow("All")
    val selectedCategory: StateFlow<String> = _selectedCategory.asStateFlow()

    private val _searchQuery = MutableStateFlow("")
    val searchQuery: StateFlow<String> = _searchQuery.asStateFlow()

    private val _isAdminMode = MutableStateFlow(false)
    val isAdminMode: StateFlow<Boolean> = _isAdminMode.asStateFlow()

    private val _darkTheme = MutableStateFlow(true)
    val darkTheme: StateFlow<Boolean> = _darkTheme.asStateFlow()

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

    private val _backendHealth = MutableStateFlow(BackendHealthStatus())
    val backendHealth: StateFlow<BackendHealthStatus> = _backendHealth.asStateFlow()

    private val _adminActionBusy = MutableStateFlow(false)
    val adminActionBusy: StateFlow<Boolean> = _adminActionBusy.asStateFlow()

    private val _messages = MutableSharedFlow<String>(extraBufferCapacity = 4)
    val messages: SharedFlow<String> = _messages.asSharedFlow()

    // Public catalog stream (approved published_apps only)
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
                        app.developerName.lowercase().contains(q)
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

    private val _mySubmissions = MutableStateFlow<UiState<List<PendingSubmission>>>(UiState.Loading)
    val mySubmissions: StateFlow<UiState<List<PendingSubmission>>> = _mySubmissions.asStateFlow()

    private val _adminSubmissions = MutableStateFlow<UiState<List<PendingSubmission>>>(UiState.Loading)
    val adminSubmissions: StateFlow<UiState<List<PendingSubmission>>> = _adminSubmissions.asStateFlow()

    private val _adminAllApps = MutableStateFlow<UiState<List<PublishedApp>>>(UiState.Loading)
    val adminAllApps: StateFlow<UiState<List<PublishedApp>>> = _adminAllApps.asStateFlow()

    private val _adminUsers = MutableStateFlow<UiState<List<UserAccount>>>(UiState.Loading)
    val adminUsers: StateFlow<UiState<List<UserAccount>>> = _adminUsers.asStateFlow()

    private val _adminAuditLogs = MutableStateFlow<UiState<List<AuditLogRecord>>>(UiState.Loading)
    val adminAuditLogs: StateFlow<UiState<List<AuditLogRecord>>> = _adminAuditLogs.asStateFlow()

    private var userStreamsJob: Job? = null
    private var adminStreamsJob: Job? = null
    private var reviewsJob: Job? = null

    private val authListener = FirebaseAuth.AuthStateListener { firebaseAuth ->
        val user = firebaseAuth.currentUser
        if (user == null) {
            clearSessionState()
        } else {
            viewModelScope.launch {
                val profile = repository.resolveSessionProfile(user)
                _session.value = profile
                if (AppConfig.isGliderEmail(profile.email) && profile.emailVerified) {
                    repository.ensureMemberProfile(user)
                    startMemberStreams(profile.uid)
                }
            }
        }
    }

    init {
        auth?.addAuthStateListener(authListener)
    }

    override fun onCleared() {
        super.onCleared()
        auth?.removeAuthStateListener(authListener)
        stopAllStreams()
    }

    fun selectTab(tab: StoreTab) {
        if (tab == StoreTab.ADMIN && !canAccessAdminMode()) {
            _activeTab.value = StoreTab.CATALOG
            return
        }
        _activeTab.value = tab
    }

    fun selectCategory(category: String) {
        _selectedCategory.value = category
    }

    fun updateSearchQuery(query: String) {
        _searchQuery.value = query
    }

    fun toggleDarkTheme() {
        _darkTheme.value = !_darkTheme.value
    }

    fun canAccessAdminMode(): Boolean {
        val s = _session.value ?: return false
        return s.isServerVerifiedAdmin && AppConfig.isConfiguredAdminEmail(s.email)
    }

    fun canUploadApk(): Boolean {
        val s = _session.value ?: return false
        return s.canUploadApk || canAccessAdminMode()
    }

    fun setAdminMode(enabled: Boolean) {
        if (!canAccessAdminMode()) {
            _isAdminMode.value = false
            return
        }
        _isAdminMode.value = enabled
        if (enabled) {
            startAdminStreams()
        } else {
            stopAdminStreams()
            if (_activeTab.value == StoreTab.ADMIN) {
                _activeTab.value = StoreTab.CATALOG
            }
        }
    }

    // ---- Real Backend Health Check ----

    fun checkBackendHealth() {
        viewModelScope.launch {
            _backendHealth.value = BackendHealthStatus(
                checking = true,
                message = "Checking Glider Mail OTP server…"
            )
            repository.functionsClient.checkHealth()
                .onSuccess { status -> _backendHealth.value = status }
                .onFailure { err ->
                    _backendHealth.value = BackendHealthStatus(
                        checking = false,
                        reachable = false,
                        message = err.localizedMessage ?: "Backend health check failed."
                    )
                }
        }
    }

    // ---- Real Play-Store-Style Streaming Download & Install ----

    fun downloadAndInstall(context: Context, app: PublishedApp) {
        val current = _downloadStates.value[app.id]
        if (current?.isDownloading == true) return

        val appCtx = context.applicationContext
        viewModelScope.launch {
            _downloadStates.update {
                it + (app.id to DownloadProgressState(
                    isDownloading = true,
                    bytesRead = 0L,
                    totalBytes = app.fileSizeBytes
                ))
            }

            val result = ApkDownloader.downloadToCache(
                context = appCtx,
                appId = app.id,
                url = app.downloadUrl,
                expectedBytes = app.fileSizeBytes
            ) { bytesRead, totalBytes ->
                _downloadStates.update {
                    it + (app.id to DownloadProgressState(
                        isDownloading = true,
                        bytesRead = bytesRead,
                        totalBytes = totalBytes
                    ))
                }
            }

            result.onSuccess { apkFile ->
                val size = apkFile.length().coerceAtLeast(app.fileSizeBytes)
                _downloadStates.update {
                    it + (app.id to DownloadProgressState(
                        isDownloading = false,
                        bytesRead = size,
                        totalBytes = size,
                        localFilePath = apkFile.absolutePath
                    ))
                }
                repository.recordAppDownload(app)
                ApkDownloader.launchInstaller(appCtx, apkFile)
                    .onSuccess {
                        viewModelScope.launch { repository.recordAppInstallLaunched(app) }
                    }
                    .onFailure { err ->
                        _messages.tryEmit(
                            "Downloaded ${app.appName}. Tap Install or allow installing unknown apps (${err.localizedMessage ?: "installer blocked"})."
                        )
                    }
            }.onFailure { err ->
                val msg = err.localizedMessage ?: "Download failed."
                _downloadStates.update {
                    it + (app.id to DownloadProgressState(
                        isDownloading = false,
                        error = msg
                    ))
                }
                _messages.tryEmit(msg)
            }
        }
    }

    fun installDownloadedApp(context: Context, app: PublishedApp) {
        val localPath = _downloadStates.value[app.id]?.localFilePath
        if (localPath.isNullOrBlank()) {
            downloadAndInstall(context, app)
            return
        }
        val file = File(localPath)
        if (!file.exists()) {
            downloadAndInstall(context, app)
            return
        }
        ApkDownloader.launchInstaller(context.applicationContext, file)
            .onSuccess {
                viewModelScope.launch { repository.recordAppInstallLaunched(app) }
            }
            .onFailure { err ->
                _messages.tryEmit("Unable to launch installer: ${err.localizedMessage ?: "Check install permission."}")
            }
    }

    // ---- Real-Time Firestore Ratings & Reviews ----

    fun observeReviewsForApp(appId: String) {
        reviewsJob?.cancel()
        if (appId.isBlank()) {
            _selectedAppReviews.value = UiState.Success(emptyList())
            return
        }
        _selectedAppReviews.value = UiState.Loading
        reviewsJob = viewModelScope.launch {
            repository.observeAppReviews(appId)
                .map<List<AppReview>, UiState<List<AppReview>>> { reviews ->
                    _reviewSummaries.update { it + (appId to ReviewSummary.from(reviews)) }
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
            repository.submitAppReview(appId, rating, comment)
                .onSuccess { _messages.tryEmit("Review saved.") }
                .onFailure { err -> _messages.tryEmit(friendlyFirebaseError(err)) }
            _isSubmittingReview.value = false
        }
    }

    // ---- Real @glider.top OTP Auth (Zero Mock Flow) ----

    fun requestOtp(emailRaw: String) {
        val email = emailRaw.trim().lowercase()
        if (!AppConfig.isGliderEmail(email)) {
            _otpState.value = OtpFlowState.Error(
                message = "Only @${AppConfig.ALLOWED_DOMAIN} email addresses are allowed.",
                email = emailRaw
            )
            return
        }
        viewModelScope.launch {
            _otpState.value = OtpFlowState.RequestingOtp
            repository.functionsClient.requestOtp(email)
                .onSuccess { resp ->
                    if (resp.sent) {
                        _otpState.value = OtpFlowState.CodeSent(email, resp.expiresInSeconds)
                    } else {
                        _otpState.value = OtpFlowState.Error(
                            message = "Verification server did not confirm email dispatch.",
                            email = email
                        )
                    }
                }
                .onFailure { err ->
                    _otpState.value = OtpFlowState.Error(
                        message = err.localizedMessage ?: "Failed to request verification code.",
                        email = email
                    )
                }
        }
    }

    fun verifyOtp(emailRaw: String, codeRaw: String) {
        val email = emailRaw.trim().lowercase()
        val code = codeRaw.trim()
        if (!Regex("^\\d{6}$").matches(code)) {
            _otpState.value = OtpFlowState.Error(
                message = "Enter the 6-digit numeric code sent to your Glider Mail inbox.",
                email = email
            )
            return
        }
        viewModelScope.launch {
            _otpState.value = OtpFlowState.VerifyingOtp(email)
            val verifyResult = repository.functionsClient.verifyOtp(email, code)
            verifyResult.onFailure { err ->
                _otpState.value = OtpFlowState.Error(
                    message = err.localizedMessage ?: "Verification failed.",
                    email = email
                )
                return@launch
            }
            val tokenPayload = verifyResult.getOrNull() ?: return@launch
            try {
                val firebaseAuth = auth
                    ?: throw IllegalStateException(repository.firebaseUnavailableMessage())
                val authResult = firebaseAuth.signInWithCustomToken(tokenPayload.customToken).await()
                val user = authResult.user
                    ?: throw IllegalStateException("Firebase Auth returned no user session.")
                val profile = repository.resolveSessionProfile(user)
                _session.value = profile
                _otpState.value = OtpFlowState.Idle
                _messages.tryEmit("Signed in as ${profile.email}")
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                _otpState.value = OtpFlowState.Error(
                    message = "Custom token sign-in failed: ${e.localizedMessage ?: "Unknown error"}",
                    email = email
                )
            }
        }
    }

    fun resetOtpFlow() {
        _otpState.value = OtpFlowState.Idle
    }

    fun onGoogleSignInSuccess() {
        val user = auth?.currentUser ?: return
        viewModelScope.launch {
            repository.ensureMemberProfile(user)
                .onFailure { err -> _messages.tryEmit(friendlyFirebaseError(err)) }
            val profile = repository.resolveSessionProfile(user)
            _session.value = profile
            repository.recordInternalEvent(
                eventType = "sign_in",
                targetType = "session",
                targetId = user.uid,
                summary = "Verified sign-in for ${profile.email}"
            )
            _messages.tryEmit("Signed in as ${profile.email}")
        }
    }

    fun emitMessage(message: String) {
        _messages.tryEmit(message)
    }

    suspend fun prepareSignOut() {
        val user = auth?.currentUser
        if (user != null && AppConfig.isGliderEmail(user.email)) {
            repository.recordInternalEvent(
                eventType = "sign_out",
                targetType = "session",
                targetId = user.uid,
                summary = "Signed out ${user.email}"
            )
        }
        stopAllStreams()
    }

    // ---- Member APK Upload (Upload Access Required) ----

    fun submitApk(
        apkUri: Uri,
        parsed: ParsedApkInfo,
        appName: String,
        category: String,
        developerName: String,
        description: String,
        releaseNotes: String
    ) {
        if (!canUploadApk()) {
            _messages.tryEmit("Upload access required. Contact ${AppConfig.UPLOAD_ACCESS_WHATSAPP_DISPLAY} on WhatsApp.")
            return
        }
        viewModelScope.launch {
            _uploadState.value = UploadProgressState(
                isUploading = true,
                totalBytes = parsed.fileSizeBytes,
                statusLabel = "Preparing upload…"
            )
            val result = repository.uploadAndSubmitApk(
                apkUri = apkUri,
                parsed = parsed,
                appName = appName,
                category = category,
                developerName = developerName,
                description = description,
                releaseNotes = releaseNotes
            ) { transferred, total, stage ->
                _uploadState.value = UploadProgressState(
                    isUploading = true,
                    bytesTransferred = transferred,
                    totalBytes = total,
                    statusLabel = stage
                )
            }
            result.onSuccess { subId ->
                _uploadState.value = UploadProgressState(
                    isUploading = false,
                    statusLabel = "Submitted for review",
                    submittedId = subId
                )
                _messages.tryEmit("APK uploaded and queued for review.")
            }.onFailure { err ->
                _uploadState.value = UploadProgressState(
                    isUploading = false,
                    error = friendlyFirebaseError(err)
                )
            }
        }
    }

    // ---- Admin Direct Publish (with optional Play Store Logo Icon) ----

    fun publishDirectAdmin(
        apkUri: Uri,
        iconUri: Uri?,
        parsed: ParsedApkInfo,
        appName: String,
        category: String,
        developerName: String,
        description: String,
        releaseNotes: String
    ) {
        if (!canAccessAdminMode()) {
            _messages.tryEmit("Administrator privileges required for direct publishing.")
            return
        }
        viewModelScope.launch {
            _uploadState.value = UploadProgressState(
                isUploading = true,
                totalBytes = parsed.fileSizeBytes,
                statusLabel = "Preparing direct publish…"
            )
            val result = repository.publishDirectAdmin(
                apkUri = apkUri,
                iconUri = iconUri,
                parsed = parsed,
                appName = appName,
                category = category,
                developerName = developerName,
                description = description,
                releaseNotes = releaseNotes
            ) { transferred, total, stage ->
                _uploadState.value = UploadProgressState(
                    isUploading = true,
                    bytesTransferred = transferred,
                    totalBytes = total,
                    statusLabel = stage
                )
            }
            result.onSuccess { appId ->
                _uploadState.value = UploadProgressState(
                    isUploading = false,
                    statusLabel = "Published live to store",
                    submittedId = appId
                )
                _messages.tryEmit("$appName published live to Glider Store.")
            }.onFailure { err ->
                _uploadState.value = UploadProgressState(
                    isUploading = false,
                    error = friendlyFirebaseError(err)
                )
            }
        }
    }

    fun clearUploadStatus() {
        _uploadState.value = UploadProgressState()
    }

    fun withdrawSubmission(submission: PendingSubmission) {
        viewModelScope.launch {
            repository.deletePendingSubmission(submission)
                .onSuccess { _messages.tryEmit("Submission withdrawn.") }
                .onFailure { err -> _messages.tryEmit(friendlyFirebaseError(err)) }
        }
    }

    fun recordDownload(app: PublishedApp) {
        viewModelScope.launch {
            repository.recordAppDownload(app)
        }
    }

    // ---- Admin Mode Actions (Strictly Server-Enforced) ----

    fun approveSubmission(submissionId: String, reviewNote: String) {
        if (!canAccessAdminMode()) return
        viewModelScope.launch {
            _adminActionBusy.value = true
            repository.approveSubmissionAdmin(submissionId, reviewNote)
                .onSuccess { _messages.tryEmit("Submission approved and published.") }
                .onFailure { err -> _messages.tryEmit(err.localizedMessage ?: "Approval failed.") }
            _adminActionBusy.value = false
        }
    }

    fun rejectSubmission(submissionId: String, reviewNote: String) {
        if (!canAccessAdminMode()) return
        viewModelScope.launch {
            _adminActionBusy.value = true
            repository.rejectSubmissionAdmin(submissionId, reviewNote)
                .onSuccess { _messages.tryEmit("Submission rejected.") }
                .onFailure { err -> _messages.tryEmit(err.localizedMessage ?: "Rejection failed.") }
            _adminActionBusy.value = false
        }
    }

    fun toggleAppPublished(app: PublishedApp) {
        if (!canAccessAdminMode()) return
        val nextStatus = if (app.status == "published") "unpublished" else "published"
        viewModelScope.launch {
            _adminActionBusy.value = true
            repository.setAppPublishStateAdmin(app.id, nextStatus)
                .onSuccess { _messages.tryEmit("${app.appName} marked $nextStatus.") }
                .onFailure { err -> _messages.tryEmit(err.localizedMessage ?: "Update failed.") }
            _adminActionBusy.value = false
        }
    }

    fun toggleUserStatus(user: UserAccount) {
        if (!canAccessAdminMode()) return
        val nextStatus = if (user.status == "active") "suspended" else "active"
        viewModelScope.launch {
            _adminActionBusy.value = true
            repository.setUserStatusAdmin(user.uid, nextStatus)
                .onSuccess { _messages.tryEmit("Updated ${user.email} to $nextStatus.") }
                .onFailure { err -> _messages.tryEmit(err.localizedMessage ?: "User update failed.") }
            _adminActionBusy.value = false
        }
    }

    fun toggleUserUploadAccess(user: UserAccount) {
        if (!canAccessAdminMode()) return
        val nextAccess = !user.uploadAccess
        viewModelScope.launch {
            _adminActionBusy.value = true
            repository.setUserUploadAccessAdmin(user.uid, nextAccess)
                .onSuccess {
                    val stateLabel = if (nextAccess) "granted" else "revoked"
                    _messages.tryEmit("Upload access $stateLabel for ${user.email}.")
                }
                .onFailure { err ->
                    _messages.tryEmit(err.localizedMessage ?: "Failed to update upload access.")
                }
            _adminActionBusy.value = false
        }
    }

    // ---- Stream Lifecycle Helpers ----

    private fun startMemberStreams(uid: String) {
        userStreamsJob?.cancel()
        userStreamsJob = viewModelScope.launch {
            repository.observeMySubmissions(uid)
                .map<List<PendingSubmission>, UiState<List<PendingSubmission>>> { UiState.Success(it) }
                .catch { error ->
                    val fsErr = GliderRepository.findFirestoreError(error)
                    if (fsErr == null && error is CancellationException) throw error
                    emit(UiState.Error(friendlyFirebaseError(error)))
                }
                .collect { _mySubmissions.value = it }
        }
    }

    private fun startAdminStreams() {
        adminStreamsJob?.cancel()
        adminStreamsJob = viewModelScope.launch {
            launch {
                repository.observeAllSubmissionsAdmin()
                    .map<List<PendingSubmission>, UiState<List<PendingSubmission>>> { UiState.Success(it) }
                    .catch { error ->
                        val fsErr = GliderRepository.findFirestoreError(error)
                        if (fsErr == null && error is CancellationException) throw error
                        emit(UiState.Error(friendlyFirebaseError(error)))
                    }
                    .collect { _adminSubmissions.value = it }
            }
            launch {
                repository.observeAllAppsAdmin()
                    .map<List<PublishedApp>, UiState<List<PublishedApp>>> { UiState.Success(it) }
                    .catch { error ->
                        val fsErr = GliderRepository.findFirestoreError(error)
                        if (fsErr == null && error is CancellationException) throw error
                        emit(UiState.Error(friendlyFirebaseError(error)))
                    }
                    .collect { _adminAllApps.value = it }
            }
            launch {
                repository.observeAllUsersAdmin()
                    .map<List<UserAccount>, UiState<List<UserAccount>>> { UiState.Success(it) }
                    .catch { error ->
                        val fsErr = GliderRepository.findFirestoreError(error)
                        if (fsErr == null && error is CancellationException) throw error
                        emit(UiState.Error(friendlyFirebaseError(error)))
                    }
                    .collect { _adminUsers.value = it }
            }
            launch {
                repository.observeAuditLogsAdmin()
                    .map<List<AuditLogRecord>, UiState<List<AuditLogRecord>>> { UiState.Success(it) }
                    .catch { error ->
                        val fsErr = GliderRepository.findFirestoreError(error)
                        if (fsErr == null && error is CancellationException) throw error
                        emit(UiState.Error(friendlyFirebaseError(error)))
                    }
                    .collect { _adminAuditLogs.value = it }
            }
        }
    }

    private fun stopAdminStreams() {
        adminStreamsJob?.cancel()
        adminStreamsJob = null
        _adminSubmissions.value = UiState.Loading
        _adminAllApps.value = UiState.Loading
        _adminUsers.value = UiState.Loading
        _adminAuditLogs.value = UiState.Loading
    }

    private fun stopAllStreams() {
        userStreamsJob?.cancel()
        userStreamsJob = null
        reviewsJob?.cancel()
        reviewsJob = null
        stopAdminStreams()
    }

    private fun clearSessionState() {
        stopAllStreams()
        _session.value = null
        _isAdminMode.value = false
        _mySubmissions.value = UiState.Loading
        if (_activeTab.value == StoreTab.ADMIN) {
            _activeTab.value = StoreTab.CATALOG
        }
    }
}

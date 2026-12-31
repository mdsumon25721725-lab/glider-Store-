package com.example.data

import android.content.Context
import android.net.Uri
import android.util.Log
import com.example.R
import com.google.firebase.FirebaseApp
import com.google.firebase.auth.FirebaseAuth
import com.google.firebase.auth.FirebaseUser
import com.google.firebase.firestore.DocumentSnapshot
import com.google.firebase.firestore.FieldValue
import com.google.firebase.firestore.FirebaseFirestore
import com.google.firebase.firestore.FirebaseFirestoreException
import com.google.firebase.firestore.Query
import com.google.firebase.firestore.snapshots
import com.google.firebase.storage.FirebaseStorage
import com.google.firebase.storage.StorageMetadata
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.catch
import kotlinx.coroutines.flow.emitAll
import kotlinx.coroutines.flow.flow
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.tasks.await
import java.util.UUID

class GliderRepository(
    private val db: FirebaseFirestore?,
    private val storage: FirebaseStorage? = null,
    private val auth: FirebaseAuth? = null,
    val firebaseInitError: String? = null,
    val functionsClient: GliderCloudFunctionsClient = GliderCloudFunctionsClient()
) {
    val firebaseAuth: FirebaseAuth?
        get() = auth

    val isFirebaseReady: Boolean
        get() = db != null && auth != null

    fun firebaseUnavailableMessage(): String =
        firebaseInitError ?: "Firebase is not configured in this APK build (google-services.json missing). Re-build after setting GOOGLE_SERVICES_JSON_BASE64 in GitHub Secrets."

    private fun requireDb(): FirebaseFirestore =
        db ?: throw IllegalStateException(firebaseUnavailableMessage())

    private fun requireStorage(): FirebaseStorage =
        storage ?: throw IllegalStateException(firebaseUnavailableMessage())

    private fun requireAuth(): FirebaseAuth =
        auth ?: throw IllegalStateException(firebaseUnavailableMessage())

    private fun requireSignedInUser(): FirebaseUser =
        requireAuth().currentUser
            ?: throw IllegalStateException("Authentication required to perform this action.")

    private suspend fun requireIdToken(): String {
        val user = requireSignedInUser()
        return user.getIdToken(false).await().token
            ?: throw IllegalStateException("Unable to retrieve Firebase ID token.")
    }

    // ---- Session, Server-Verified Admin & Upload Access Resolution ----

    suspend fun resolveSessionProfile(user: FirebaseUser): SessionProfile {
        val email = user.email.orEmpty().trim()
        val emailVerified = user.isEmailVerified
        var serverAdmin = false
        var canUpload = false
        if (AppConfig.isConfiguredAdminEmail(email) && emailVerified) {
            serverAdmin = try {
                val tokenResult = user.getIdToken(true).await()
                val claimAdmin = tokenResult.claims["admin"] == true
                if (claimAdmin) {
                    true
                } else {
                    val adminDoc = requireDb().collection("admins").document(user.uid).get().await()
                    if (adminDoc.exists()) {
                        adminDoc.getBoolean("active") == true
                    } else {
                        tokenResult.claims["email_verified"] == true &&
                            AppConfig.isConfiguredAdminEmail(tokenResult.claims["email"] as? String)
                    }
                }
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                handleFirestoreError(e, OperationType.GET, "admins/${user.uid}")
                false
            }
            canUpload = serverAdmin
        } else if (AppConfig.isGliderEmail(email) && emailVerified) {
            canUpload = try {
                val userDoc = requireDb().collection("users").document(user.uid).get().await()
                userDoc.exists() &&
                    userDoc.getString("status") == "active" &&
                    userDoc.getBoolean("uploadAccess") == true
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                handleFirestoreError(e, OperationType.GET, "users/${user.uid}")
                false
            }
        }
        return SessionProfile(
            uid = user.uid,
            email = email,
            emailVerified = emailVerified,
            displayName = user.displayName?.takeIf { it.isNotBlank() } ?: email.substringBefore('@'),
            isServerVerifiedAdmin = serverAdmin,
            canUploadApk = canUpload
        )
    }

    suspend fun ensureMemberProfile(user: FirebaseUser): Result<Unit> {
        val path = "users/${user.uid}"
        return try {
            val email = user.email?.trim()?.lowercase()
                ?: return Result.failure(IllegalStateException("Missing email on authenticated session."))
            if (!AppConfig.isGliderEmail(email) || !user.isEmailVerified) {
                return Result.failure(
                    IllegalStateException("Only verified @${AppConfig.ALLOWED_DOMAIN} accounts are permitted.")
                )
            }
            val ref = requireDb().collection("users").document(user.uid)
            val snap = ref.get().await()
            if (!snap.exists()) {
                val displayName = user.displayName?.takeIf { it.length in 2..80 }
                    ?: email.substringBefore('@').take(80).padEnd(2, '_')
                ref.set(
                    mapOf(
                        "uid" to user.uid,
                        "email" to email,
                        "displayName" to displayName,
                        "role" to "member",
                        "status" to "active",
                        "uploadAccess" to false,
                        "createdAt" to FieldValue.serverTimestamp(),
                        "updatedAt" to FieldValue.serverTimestamp(),
                        "lastSignInAt" to FieldValue.serverTimestamp()
                    )
                ).await()
            } else {
                val currentStatus = snap.getString("status") ?: "active"
                if (currentStatus == "suspended") {
                    return Result.failure(
                        IllegalStateException("This account has been suspended by an administrator.")
                    )
                }
                ref.update(
                    mapOf(
                        "updatedAt" to FieldValue.serverTimestamp(),
                        "lastSignInAt" to FieldValue.serverTimestamp()
                    )
                ).await()
            }
            Result.success(Unit)
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            handleFirestoreError(e, OperationType.WRITE, path)
            Result.failure(e)
        }
    }

    // ---- Public Catalog Queries (approved published_apps only) ----

    fun observePublishedApps(): Flow<List<PublishedApp>> = flow {
        val firestore = requireDb()
        emitAll(
            firestore.collection("published_apps")
                .whereEqualTo("status", "published")
                .snapshots()
                .map { snapshot ->
                    snapshot.toObjects(
                        PublishedApp::class.java,
                        DocumentSnapshot.ServerTimestampBehavior.ESTIMATE
                    ).sortedByDescending { it.publishedAt?.seconds ?: 0L }
                }
                .catch { error ->
                    val fsErr = findFirestoreError(error)
                    if (fsErr == null && error is CancellationException) throw error
                    handleFirestoreError(fsErr ?: error, OperationType.LIST, "published_apps")
                    throw error
                }
        )
    }

    // ---- Real-Time Ratings & Reviews Subcollection ----

    fun observeAppReviews(appId: String): Flow<List<AppReview>> = flow {
        if (appId.isBlank()) {
            emit(emptyList())
            return@flow
        }
        val firestore = requireDb()
        val path = "published_apps/$appId/reviews"
        emitAll(
            firestore.collection("published_apps")
                .document(appId)
                .collection("reviews")
                .snapshots()
                .map { snapshot ->
                    snapshot.toObjects(
                        AppReview::class.java,
                        DocumentSnapshot.ServerTimestampBehavior.ESTIMATE
                    ).sortedByDescending { it.updatedAt?.seconds ?: it.createdAt?.seconds ?: 0L }
                }
                .catch { error ->
                    val fsErr = findFirestoreError(error)
                    if (fsErr == null && error is CancellationException) throw error
                    handleFirestoreError(fsErr ?: error, OperationType.LIST, path)
                    throw error
                }
        )
    }

    suspend fun submitAppReview(
        appId: String,
        rating: Int,
        comment: String
    ): Result<Unit> {
        val firebaseAuth = auth
            ?: return Result.failure(IllegalStateException(firebaseUnavailableMessage()))
        val uid = firebaseAuth.currentUser?.uid
            ?: return Result.failure(IllegalStateException("Sign in with @${AppConfig.ALLOWED_DOMAIN} to rate & review."))
        val path = "published_apps/$appId/reviews/$uid"
        return try {
            val user = requireSignedInUser()
            val email = user.email?.trim()?.lowercase().orEmpty()
            if (!AppConfig.isGliderEmail(email) || !user.isEmailVerified) {
                return Result.failure(
                    IllegalStateException("Only verified @${AppConfig.ALLOWED_DOMAIN} accounts can submit reviews.")
                )
            }
            val safeRating = rating.coerceIn(1, 5)
            val safeComment = comment.trim()
            require(safeComment.length in 1..1000) { "Write a short comment (1–1000 characters)." }
            val reviewerName = (user.displayName?.takeIf { it.isNotBlank() }
                ?: email.substringBefore('@')).take(60).padEnd(2, '_')

            val docRef = requireDb().collection("published_apps")
                .document(appId)
                .collection("reviews")
                .document(uid)
            val existing = docRef.get().await()
            if (existing.exists()) {
                docRef.update(
                    mapOf(
                        "reviewerName" to reviewerName,
                        "rating" to safeRating.toLong(),
                        "comment" to safeComment,
                        "positive" to (safeRating >= 4),
                        "updatedAt" to FieldValue.serverTimestamp()
                    )
                ).await()
            } else {
                docRef.set(
                    mapOf(
                        "reviewerUid" to uid,
                        "reviewerName" to reviewerName,
                        "rating" to safeRating.toLong(),
                        "comment" to safeComment,
                        "positive" to (safeRating >= 4),
                        "createdAt" to FieldValue.serverTimestamp(),
                        "updatedAt" to FieldValue.serverTimestamp()
                    )
                ).await()
            }

            recordInternalEvent(
                eventType = "review_submitted",
                targetType = "review",
                targetId = appId,
                summary = "Rated $appId $safeRating/5 stars"
            )
            Result.success(Unit)
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            handleFirestoreError(e, OperationType.WRITE, path)
            Result.failure(e)
        }
    }

    // ---- Authenticated Member Submissions (Restricted by uploadAccess) ----

    fun observeMySubmissions(uid: String): Flow<List<PendingSubmission>> = flow {
        if (uid.isBlank()) {
            emit(emptyList())
            return@flow
        }
        val firestore = requireDb()
        emitAll(
            firestore.collection("pending_submissions")
                .whereEqualTo("submitterUid", uid)
                .snapshots()
                .map { snapshot ->
                    snapshot.toObjects(
                        PendingSubmission::class.java,
                        DocumentSnapshot.ServerTimestampBehavior.ESTIMATE
                    ).sortedByDescending { it.createdAt?.seconds ?: 0L }
                }
                .catch { error ->
                    val fsErr = findFirestoreError(error)
                    if (fsErr == null && error is CancellationException) throw error
                    if (auth?.currentUser?.uid == uid) {
                        handleFirestoreError(fsErr ?: error, OperationType.LIST, "pending_submissions")
                    }
                    throw error
                }
        )
    }

    suspend fun uploadAndSubmitApk(
        apkUri: Uri,
        parsed: ParsedApkInfo,
        appName: String,
        category: String,
        developerName: String,
        description: String,
        releaseNotes: String,
        onProgress: (transferred: Long, total: Long, stage: String) -> Unit
    ): Result<String> {
        val submissionId = "sub_${UUID.randomUUID().toString().replace("-", "").take(20)}"
        var docPath = "pending_submissions/$submissionId"
        return try {
            val user = requireSignedInUser()
            val email = user.email?.trim()?.lowercase()
                ?: return Result.failure(IllegalStateException("Missing account email."))
            if (!AppConfig.isGliderEmail(email) || !user.isEmailVerified) {
                return Result.failure(
                    IllegalStateException("Only verified @${AppConfig.ALLOWED_DOMAIN} accounts can upload APKs.")
                )
            }

            val trimmedName = appName.trim()
            val trimmedDev = developerName.trim()
            val trimmedDesc = description.trim()
            val trimmedNotes = releaseNotes.trim()
            require(trimmedName.length in 2..80) { "App name must be 2–80 characters." }
            require(trimmedDev.length in 2..80) { "Developer name must be 2–80 characters." }
            require(trimmedDesc.length in 10..4000) { "Description must be 10–4000 characters." }
            require(trimmedNotes.length in 1..2000) { "Release notes are required (max 2000 chars)." }
            require(category in AppConfig.SUBMISSION_CATEGORIES) { "Invalid category selected." }
            require(parsed.fileSizeBytes in 1..AppConfig.MAX_APK_BYTES) { "APK exceeds 150 MB limit." }

            val storagePath = "submissions/${user.uid}/$submissionId/app.apk"
            val storageRef = requireStorage().reference.child(storagePath)
            val metadata = StorageMetadata.Builder()
                .setContentType("application/vnd.android.package-archive")
                .setCustomMetadata("submissionId", submissionId)
                .setCustomMetadata("packageName", parsed.packageName)
                .setCustomMetadata("versionName", parsed.versionName)
                .setCustomMetadata("sha256", parsed.sha256)
                .build()

            onProgress(0L, parsed.fileSizeBytes, "Uploading APK to Firebase Storage…")
            val uploadTask = storageRef.putFile(apkUri, metadata)
            uploadTask.addOnProgressListener { snapshot ->
                onProgress(
                    snapshot.bytesTransferred,
                    snapshot.totalByteCount.coerceAtLeast(parsed.fileSizeBytes),
                    "Uploading APK…"
                )
            }
            uploadTask.await()

            onProgress(parsed.fileSizeBytes, parsed.fileSizeBytes, "Finalizing review submission…")
            val downloadUrl = storageRef.downloadUrl.await().toString()

            val payload = mapOf(
                "appName" to trimmedName,
                "packageName" to parsed.packageName,
                "versionName" to parsed.versionName,
                "versionCode" to parsed.versionCode,
                "category" to category,
                "description" to trimmedDesc,
                "releaseNotes" to trimmedNotes,
                "developerName" to trimmedDev,
                "submitterUid" to user.uid,
                "submitterEmail" to email,
                "storagePath" to storagePath,
                "downloadUrl" to downloadUrl,
                "sha256" to parsed.sha256,
                "fileSizeBytes" to parsed.fileSizeBytes,
                "minSdk" to parsed.minSdk,
                "status" to "pending",
                "createdAt" to FieldValue.serverTimestamp(),
                "updatedAt" to FieldValue.serverTimestamp()
            )
            docPath = "pending_submissions/$submissionId"
            requireDb().collection("pending_submissions").document(submissionId).set(payload).await()

            recordInternalEvent(
                eventType = "apk_submitted",
                targetType = "submission",
                targetId = submissionId,
                summary = "Submitted $trimmedName v${parsed.versionName} (${parsed.packageName})"
            )

            Result.success(submissionId)
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            handleFirestoreError(e, OperationType.CREATE, docPath)
            Result.failure(e)
        }
    }

    // ---- Admin Direct Publish (bypass queue after WhatsApp testing) ----

    suspend fun publishDirectAdmin(
        apkUri: Uri,
        iconUri: Uri?,
        parsed: ParsedApkInfo,
        appName: String,
        category: String,
        developerName: String,
        description: String,
        releaseNotes: String,
        onProgress: (transferred: Long, total: Long, stage: String) -> Unit
    ): Result<String> {
        val appId = "app_${UUID.randomUUID().toString().replace("-", "").take(20)}"
        val docPath = "published_apps/$appId"
        return try {
            val user = requireSignedInUser()
            val email = user.email?.trim()?.lowercase().orEmpty()
            if (!AppConfig.isConfiguredAdminEmail(email) || !user.isEmailVerified) {
                return Result.failure(IllegalStateException("Administrator privileges required."))
            }

            val trimmedName = appName.trim()
            val trimmedDev = developerName.trim()
            val trimmedDesc = description.trim()
            val trimmedNotes = releaseNotes.trim()
            require(trimmedName.length in 2..80) { "App name must be 2–80 characters." }
            require(trimmedDev.length in 2..80) { "Developer name must be 2–80 characters." }
            require(trimmedDesc.length in 10..4000) { "Description must be 10–4000 characters." }
            require(trimmedNotes.length in 1..2000) { "Release notes are required." }
            require(category in AppConfig.SUBMISSION_CATEGORIES) { "Invalid category." }

            var iconUrl: String? = null
            if (iconUri != null) {
                onProgress(0L, parsed.fileSizeBytes, "Uploading app logo…")
                val iconRef = requireStorage().reference.child("published/$appId/icon.png")
                val iconMeta = StorageMetadata.Builder()
                    .setContentType("image/png")
                    .build()
                iconRef.putFile(iconUri, iconMeta).await()
                iconUrl = iconRef.downloadUrl.await().toString()
            }

            val storagePath = "published/$appId/app.apk"
            val apkRef = requireStorage().reference.child(storagePath)
            val apkMeta = StorageMetadata.Builder()
                .setContentType("application/vnd.android.package-archive")
                .setCustomMetadata("packageName", parsed.packageName)
                .setCustomMetadata("versionName", parsed.versionName)
                .setCustomMetadata("sha256", parsed.sha256)
                .build()

            onProgress(0L, parsed.fileSizeBytes, "Publishing APK to Firebase Storage…")
            val task = apkRef.putFile(apkUri, apkMeta)
            task.addOnProgressListener { snap ->
                onProgress(
                    snap.bytesTransferred,
                    snap.totalByteCount.coerceAtLeast(parsed.fileSizeBytes),
                    "Publishing APK…"
                )
            }
            task.await()

            val downloadUrl = apkRef.downloadUrl.await().toString()
            val baseMap = mutableMapOf<String, Any>(
                "appName" to trimmedName,
                "packageName" to parsed.packageName,
                "versionName" to parsed.versionName,
                "versionCode" to parsed.versionCode,
                "category" to category,
                "description" to trimmedDesc,
                "releaseNotes" to trimmedNotes,
                "developerName" to trimmedDev,
                "publisherUid" to user.uid,
                "storagePath" to storagePath,
                "downloadUrl" to downloadUrl,
                "sha256" to parsed.sha256,
                "fileSizeBytes" to parsed.fileSizeBytes,
                "minSdk" to parsed.minSdk,
                "downloadCount" to 0L,
                "status" to "published",
                "sourceSubmissionId" to appId,
                "publishedAt" to FieldValue.serverTimestamp(),
                "updatedAt" to FieldValue.serverTimestamp()
            )
            if (iconUrl != null) {
                baseMap["iconUrl"] = iconUrl
            }
            requireDb().collection("published_apps").document(appId).set(baseMap).await()

            recordInternalEvent(
                eventType = "app_published",
                targetType = "app",
                targetId = appId,
                summary = "Admin published $trimmedName v${parsed.versionName}"
            )
            Result.success(appId)
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            handleFirestoreError(e, OperationType.CREATE, docPath)
            Result.failure(e)
        }
    }

    suspend fun deletePendingSubmission(submission: PendingSubmission): Result<Unit> {
        val docPath = "pending_submissions/${submission.id}"
        return try {
            val user = requireSignedInUser()
            require(submission.id.isNotBlank()) { "Missing submission ID." }
            require(submission.submitterUid == user.uid) { "Cannot delete another user's submission." }
            require(submission.status == "pending") { "Only pending submissions can be withdrawn." }

            if (submission.storagePath.isNotBlank()) {
                runCatching {
                    requireStorage().reference.child(submission.storagePath).delete().await()
                }
            }
            requireDb().collection("pending_submissions").document(submission.id).delete().await()
            Result.success(Unit)
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            handleFirestoreError(e, OperationType.DELETE, docPath)
            Result.failure(e)
        }
    }

    // ---- Downloads & Internal Activity Events ----

    suspend fun recordAppDownload(app: PublishedApp): Result<Unit> {
        val docPath = "published_apps/${app.id}"
        return try {
            val user = auth?.currentUser
            val firestore = db
            if (user != null && firestore != null && AppConfig.isGliderEmail(user.email) && user.isEmailVerified) {
                runCatching {
                    firestore.collection("published_apps").document(app.id).update(
                        mapOf(
                            "downloadCount" to FieldValue.increment(1L),
                            "updatedAt" to FieldValue.serverTimestamp()
                        )
                    ).await()
                }.onFailure { err ->
                    handleFirestoreError(err, OperationType.UPDATE, docPath)
                }
                recordInternalEvent(
                    eventType = "apk_downloaded",
                    targetType = "app",
                    targetId = app.id,
                    summary = "Downloaded ${app.appName} v${app.versionName}"
                )
            }
            Result.success(Unit)
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            handleFirestoreError(e, OperationType.UPDATE, docPath)
            Result.failure(e)
        }
    }

    suspend fun recordAppInstallLaunched(app: PublishedApp) {
        val user = auth?.currentUser ?: return
        if (!AppConfig.isGliderEmail(user.email) || !user.isEmailVerified) return
        recordInternalEvent(
            eventType = "apk_install_launched",
            targetType = "app",
            targetId = app.id,
            summary = "Launched installer for ${app.appName} v${app.versionName}"
        )
    }

    suspend fun recordInternalEvent(
        eventType: String,
        targetType: String,
        targetId: String,
        summary: String
    ) {
        val user = auth?.currentUser ?: return
        val email = user.email?.trim()?.lowercase() ?: return
        if (!AppConfig.isGliderEmail(email) || !user.isEmailVerified) return

        val safeTargetId = targetId.replace(Regex("[^a-zA-Z0-9_\\-]"), "_").ifBlank { user.uid }.take(128)
        val safeSummary = summary.trim().take(400).ifBlank { eventType }

        val token = runCatching { user.getIdToken(false).await().token }.getOrNull()
        if (!token.isNullOrBlank()) {
            val fnResult = functionsClient.recordEvent(
                idToken = token,
                eventType = eventType,
                targetType = targetType,
                targetId = safeTargetId,
                summary = safeSummary
            )
            if (fnResult.isSuccess) return
        }

        val firestore = db ?: return
        val logId = "evt_${UUID.randomUUID().toString().replace("-", "").take(20)}"
        val path = "audit_logs/$logId"
        try {
            firestore.collection("audit_logs").document(logId).set(
                mapOf(
                    "eventType" to eventType,
                    "actorUid" to user.uid,
                    "actorEmail" to email,
                    "targetType" to targetType,
                    "targetId" to safeTargetId,
                    "summary" to safeSummary,
                    "source" to "client",
                    "createdAt" to FieldValue.serverTimestamp()
                )
            ).await()
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            Log.w("GliderStore", "Activity write skipped: ${e.localizedMessage}")
            handleFirestoreError(e, OperationType.CREATE, path)
        }
    }

    // ---- Admin-Only Streams & Server-Enforced Actions ----

    fun observeAllSubmissionsAdmin(): Flow<List<PendingSubmission>> = flow {
        emitAll(
            requireDb().collection("pending_submissions")
                .snapshots()
                .map { snapshot ->
                    snapshot.toObjects(
                        PendingSubmission::class.java,
                        DocumentSnapshot.ServerTimestampBehavior.ESTIMATE
                    ).sortedWith(
                        compareBy<PendingSubmission> { if (it.status == "pending") 0 else 1 }
                            .thenByDescending { it.createdAt?.seconds ?: 0L }
                    )
                }
                .catch { error ->
                    val fsErr = findFirestoreError(error)
                    if (fsErr == null && error is CancellationException) throw error
                    handleFirestoreError(fsErr ?: error, OperationType.LIST, "pending_submissions")
                    throw error
                }
        )
    }

    fun observeAllAppsAdmin(): Flow<List<PublishedApp>> = flow {
        emitAll(
            requireDb().collection("published_apps")
                .snapshots()
                .map { snapshot ->
                    snapshot.toObjects(
                        PublishedApp::class.java,
                        DocumentSnapshot.ServerTimestampBehavior.ESTIMATE
                    ).sortedByDescending { it.updatedAt?.seconds ?: it.publishedAt?.seconds ?: 0L }
                }
                .catch { error ->
                    val fsErr = findFirestoreError(error)
                    if (fsErr == null && error is CancellationException) throw error
                    handleFirestoreError(fsErr ?: error, OperationType.LIST, "published_apps")
                    throw error
                }
        )
    }

    fun observeAllUsersAdmin(): Flow<List<UserAccount>> = flow {
        emitAll(
            requireDb().collection("users")
                .snapshots()
                .map { snapshot ->
                    snapshot.toObjects(
                        UserAccount::class.java,
                        DocumentSnapshot.ServerTimestampBehavior.ESTIMATE
                    ).sortedByDescending { it.lastSignInAt?.seconds ?: it.createdAt?.seconds ?: 0L }
                }
                .catch { error ->
                    val fsErr = findFirestoreError(error)
                    if (fsErr == null && error is CancellationException) throw error
                    handleFirestoreError(fsErr ?: error, OperationType.LIST, "users")
                    throw error
                }
        )
    }

    fun observeAuditLogsAdmin(): Flow<List<AuditLogRecord>> = flow {
        emitAll(
            requireDb().collection("audit_logs")
                .orderBy("createdAt", Query.Direction.DESCENDING)
                .limit(100)
                .snapshots()
                .map { snapshot ->
                    snapshot.toObjects(
                        AuditLogRecord::class.java,
                        DocumentSnapshot.ServerTimestampBehavior.ESTIMATE
                    )
                }
                .catch { error ->
                    val fsErr = findFirestoreError(error)
                    if (fsErr == null && error is CancellationException) throw error
                    handleFirestoreError(fsErr ?: error, OperationType.LIST, "audit_logs")
                    throw error
                }
        )
    }

    suspend fun approveSubmissionAdmin(submissionId: String, reviewNote: String): Result<String> =
        try {
            val token = requireIdToken()
            functionsClient.approveSubmission(token, submissionId, reviewNote)
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            Result.failure(e)
        }

    suspend fun rejectSubmissionAdmin(submissionId: String, reviewNote: String): Result<Unit> =
        try {
            val token = requireIdToken()
            functionsClient.rejectSubmission(token, submissionId, reviewNote)
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            Result.failure(e)
        }

    suspend fun setAppPublishStateAdmin(appId: String, status: String): Result<Unit> =
        try {
            val token = requireIdToken()
            functionsClient.setAppPublishState(token, appId, status)
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            Result.failure(e)
        }

    suspend fun setUserStatusAdmin(userId: String, status: String): Result<Unit> =
        try {
            val token = requireIdToken()
            functionsClient.setUserStatus(token, userId, status)
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            Result.failure(e)
        }

    suspend fun setUserUploadAccessAdmin(userId: String, uploadAccess: Boolean): Result<Unit> =
        try {
            val token = requireIdToken()
            val fnRes = functionsClient.setUserUploadAccess(token, userId, uploadAccess)
            if (fnRes.isSuccess) return fnRes
            // If Cloud Function isn't deployed, still enforce strictly via Firestore admin security rules
            requireDb().collection("users").document(userId).update(
                mapOf(
                    "uploadAccess" to uploadAccess,
                    "updatedAt" to FieldValue.serverTimestamp()
                )
            ).await()
            recordInternalEvent(
                eventType = "user_upload_access_updated",
                targetType = "user",
                targetId = userId,
                summary = "${if (uploadAccess) "Granted" else "Revoked"} upload access for $userId"
            )
            Result.success(Unit)
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            handleFirestoreError(e, OperationType.UPDATE, "users/$userId")
            Result.failure(e)
        }

    companion object {
        fun create(context: Context): GliderRepository {
            val appContext = context.applicationContext
            return try {
                val app = FirebaseApp.getApps(appContext).firstOrNull()
                    ?: FirebaseApp.initializeApp(appContext)
                if (app == null) {
                    val msg = "Firebase is not configured in this APK build (google-services.json missing). Add GOOGLE_SERVICES_JSON_BASE64 in GitHub Secrets and rebuild."
                    Log.e("GliderStore", msg)
                    return GliderRepository(db = null, storage = null, auth = null, firebaseInitError = msg)
                }
                val dbId = runCatching {
                    appContext.getString(R.string.firestore_database_id).trim()
                }.getOrDefault("")
                val db = if (dbId.isNotEmpty()) {
                    FirebaseFirestore.getInstance(app, dbId)
                } else {
                    FirebaseFirestore.getInstance(app)
                }
                val storage = FirebaseStorage.getInstance(app)
                val auth = FirebaseAuth.getInstance(app)
                GliderRepository(db = db, storage = storage, auth = auth, firebaseInitError = null)
            } catch (e: Exception) {
                val msg = "Firebase initialization failed: ${e.localizedMessage ?: "missing google-services.json"}"
                Log.e("GliderStore", msg, e)
                GliderRepository(db = null, storage = null, auth = null, firebaseInitError = msg)
            }
        }

        fun findFirestoreError(error: Throwable): FirebaseFirestoreException? =
            generateSequence(error) { it.cause }
                .filterIsInstance<FirebaseFirestoreException>()
                .firstOrNull()
    }
}

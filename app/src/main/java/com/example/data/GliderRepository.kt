package com.example.data

import android.content.Context
import android.net.Uri
import android.util.Log
import com.example.R
import com.google.firebase.FirebaseApp
import com.google.firebase.firestore.DocumentSnapshot
import com.google.firebase.firestore.FieldValue
import com.google.firebase.firestore.FirebaseFirestore
import com.google.firebase.firestore.FirebaseFirestoreException
import com.google.firebase.firestore.snapshots
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.catch
import kotlinx.coroutines.flow.emitAll
import kotlinx.coroutines.flow.flow
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.tasks.await
import kotlinx.coroutines.withContext
import java.io.File
import java.io.FileOutputStream
import java.security.MessageDigest
import java.util.UUID

class GliderRepository(
    private val db: FirebaseFirestore?,
    val firebaseInitError: String? = null,
    private val appContext: Context? = null
) {
    val isFirebaseReady: Boolean
        get() = db != null

    fun firebaseUnavailableMessage(): String =
        firebaseInitError
            ?: "Firebase is not configured in this APK build (google-services.json missing). Add app/google-services.json in GitHub and rebuild."

    private fun requireDb(): FirebaseFirestore =
        db ?: throw IllegalStateException(firebaseUnavailableMessage())

    private fun requireCacheDir(): File =
        appContext?.cacheDir ?: throw IllegalStateException("App cache is unavailable.")

    private suspend fun copyUriToTempFile(uri: Uri, prefix: String, ext: String): File {
        val ctx = appContext ?: throw IllegalStateException("App context is unavailable.")
        return withContext(Dispatchers.IO) {
            val outFile = File(ctx.cacheDir, "${prefix}_${System.currentTimeMillis()}.$ext")
            ctx.contentResolver.openInputStream(uri)?.use { input ->
                FileOutputStream(outFile).use { output ->
                    input.copyTo(output, bufferSize = 32 * 1024)
                }
            } ?: throw IllegalStateException("Unable to read the selected file.")
            if (!outFile.exists() || outFile.length() <= 0L) {
                throw IllegalStateException("Selected file is empty.")
            }
            outFile
        }
    }

    private fun sha256Of(input: String): String {
        val digest = MessageDigest.getInstance("SHA-256")
        return digest.digest(input.toByteArray(Charsets.UTF_8))
            .joinToString("") { "%02x".format(it) }
    }

    // ---- Real-Time Public Catalog (No Login Required) ----

    fun observePublishedApps(): Flow<List<PublishedApp>> = flow {
        val firestore = requireDb()
        emitAll(
            firestore.collection("published_apps")
                .snapshots()
                .map { snapshot ->
                    snapshot.toObjects(
                        PublishedApp::class.java,
                        DocumentSnapshot.ServerTimestampBehavior.ESTIMATE
                    ).sortedBy { it.publishedAt?.seconds ?: Long.MAX_VALUE }
                }
                .catch { error ->
                    val fsErr = findFirestoreError(error)
                    if (fsErr == null && error is CancellationException) throw error
                    handleFirestoreError(fsErr ?: error, OperationType.LIST, "published_apps")
                    throw error
                }
        )
    }

    fun observeMyApps(profileId: String): Flow<List<PublishedApp>> = flow {
        if (profileId.isBlank()) {
            emit(emptyList())
            return@flow
        }
        val firestore = requireDb()
        emitAll(
            firestore.collection("published_apps")
                .whereEqualTo("publisherUid", profileId)
                .snapshots()
                .map { snapshot ->
                    snapshot.toObjects(
                        PublishedApp::class.java,
                        DocumentSnapshot.ServerTimestampBehavior.ESTIMATE
                    ).sortedBy { it.publishedAt?.seconds ?: Long.MAX_VALUE }
                }
                .catch { error ->
                    val fsErr = findFirestoreError(error)
                    if (fsErr == null && error is CancellationException) throw error
                    handleFirestoreError(fsErr ?: error, OperationType.LIST, "published_apps")
                    throw error
                }
        )
    }

    // ---- Direct Free Real-Time Upload (No Credit Card, No Manual Link Needed) ----

    suspend fun publishPackage(
        profileId: String,
        fileUri: Uri,
        iconUri: Uri?,
        parsed: ParsedPackageInfo,
        appName: String,
        versionName: String,
        category: String,
        developerName: String,
        description: String,
        screenshotUris: List<Uri> = emptyList(),
        gliderLoginEnabled: Boolean = false,
        onProgress: (transferred: Long, total: Long, stage: String) -> Unit
    ): Result<String> {
        val appId = "app_${UUID.randomUUID().toString().replace("-", "").take(20)}"
        val docPath = "published_apps/$appId"
        return try {
            val safeProfileId = profileId.trim()
            require(safeProfileId.isNotEmpty()) { "Device profile ID is missing." }
            val trimmedName = appName.trim()
            val trimmedVersion = versionName.trim().ifBlank { parsed.versionName.ifBlank { "1.0" } }
            val trimmedDev = developerName.trim().ifBlank { "Creator" }
            val trimmedDesc = description.trim().ifBlank { "Uploaded ${parsed.fileType.uppercase()} package" }
            require(trimmedName.length in 1..80) { "App name must be 1–80 characters." }
            require(category in AppConfig.UPLOAD_CATEGORIES) { "Please pick a valid category." }
            require(parsed.fileSizeBytes in 1..AppConfig.MAX_FILE_BYTES) { "File exceeds the 200 MB limit." }

            var iconUrl: String? = null
            if (iconUri != null) {
                val ctx = appContext ?: throw IllegalStateException("App context is unavailable.")
                onProgress(0L, parsed.fileSizeBytes, "Uploading app logo…")
                iconUrl = FreeFileUploader.prepareAndUploadImage(
                    context = ctx,
                    uri = iconUri,
                    fileNamePrefix = "icon_${appId}"
                ).getOrThrow()
            }

            val uploadedScreenshots = mutableListOf<String>()
            val limitedScreenshots = screenshotUris.take(8)
            if (limitedScreenshots.isNotEmpty()) {
                val ctx = appContext ?: throw IllegalStateException("App context is unavailable.")
                limitedScreenshots.forEachIndexed { idx, uri ->
                    onProgress(0L, parsed.fileSizeBytes, "Uploading screenshot ${idx + 1}/${limitedScreenshots.size}…")
                    val url = FreeFileUploader.prepareAndUploadImage(
                        context = ctx,
                        uri = uri,
                        fileNamePrefix = "shot_${appId}_$idx",
                        maxDimension = 1080,
                        jpegQuality = 85
                    ).getOrThrow()
                    uploadedScreenshots.add(url)
                }
            }

            val ext = if (parsed.fileType.equals("zip", ignoreCase = true)) "zip" else "apk"
            onProgress(0L, parsed.fileSizeBytes, "Preparing ${ext.uppercase()} file…")
            val tempPackage = copyUriToTempFile(fileUri, "upload_pkg", ext)
            val uploadResult = try {
                FreeFileUploader.uploadPackage(
                    cacheDir = requireCacheDir(),
                    packageFile = tempPackage,
                    fileType = ext,
                    originalFileName = parsed.fileName,
                    onProgress = onProgress
                ).getOrThrow()
            } finally {
                tempPackage.delete()
            }

            onProgress(parsed.fileSizeBytes, parsed.fileSizeBytes, "Publishing live…")
            val payload = mutableMapOf<String, Any>(
                "appName" to trimmedName,
                "packageName" to parsed.packageName.take(150).ifBlank { "bundle.app" },
                "versionName" to trimmedVersion.take(40),
                "versionCode" to parsed.versionCode.coerceAtLeast(1L),
                "category" to category,
                "description" to trimmedDesc.take(4000),
                "releaseNotes" to "Published live via free cloud hosting.",
                "developerName" to trimmedDev.take(80),
                "publisherUid" to safeProfileId,
                "storagePath" to uploadResult.storageTag,
                "downloadUrl" to uploadResult.downloadUrl,
                "sha256" to parsed.sha256,
                "fileSizeBytes" to parsed.fileSizeBytes,
                "fileType" to ext,
                "fileName" to parsed.fileName.take(180),
                "minSdk" to parsed.minSdk.coerceIn(1L, 40L),
                "downloadCount" to 0L,
                "status" to "published",
                "publishedAt" to FieldValue.serverTimestamp(),
                "updatedAt" to FieldValue.serverTimestamp()
            )
            if (iconUrl != null) {
                payload["iconUrl"] = iconUrl
            }
            if (uploadedScreenshots.isNotEmpty()) {
                payload["screenshotUrls"] = uploadedScreenshots
            }
            payload["gliderLoginEnabled"] = gliderLoginEnabled

            requireDb().collection("published_apps").document(appId).set(payload).await()
            Result.success(appId)
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            handleFirestoreError(e, OperationType.CREATE, docPath)
            Result.failure(e)
        }
    }

    // ---- Optional Direct HTTPS Link Publishing (GitHub Releases / Catbox / Any Direct URL) ----

    suspend fun publishFromLink(
        profileId: String,
        directUrl: String,
        fileType: String,
        iconUri: Uri?,
        appName: String,
        versionName: String,
        category: String,
        developerName: String,
        description: String,
        screenshotUris: List<Uri> = emptyList(),
        gliderLoginEnabled: Boolean = false,
        onProgress: (transferred: Long, total: Long, stage: String) -> Unit
    ): Result<String> {
        val appId = "app_${UUID.randomUUID().toString().replace("-", "").take(20)}"
        val docPath = "published_apps/$appId"
        return try {
            val safeUrl = directUrl.trim()
            require(safeUrl.startsWith("https://") && safeUrl.length in 10..2048) {
                "Enter a valid HTTPS direct download link."
            }
            val safeProfileId = profileId.trim()
            require(safeProfileId.isNotEmpty()) { "Device profile ID is missing." }
            val trimmedName = appName.trim()
            require(trimmedName.length in 1..80) { "App name must be 1–80 characters." }
            require(category in AppConfig.UPLOAD_CATEGORIES) { "Please pick a valid category." }
            val trimmedVersion = versionName.trim().ifBlank { "1.0" }.take(40)
            val trimmedDev = developerName.trim().ifBlank { "Creator" }.take(80)
            val ext = if (fileType.equals("zip", ignoreCase = true) ||
                safeUrl.substringBefore('?').lowercase().endsWith(".zip")
            ) "zip" else "apk"
            val trimmedDesc = description.trim().ifBlank { "Direct ${ext.uppercase()} release" }

            var iconUrl: String? = null
            if (iconUri != null) {
                val ctx = appContext ?: throw IllegalStateException("App context is unavailable.")
                onProgress(0L, 100L, "Uploading app logo…")
                iconUrl = FreeFileUploader.prepareAndUploadImage(
                    context = ctx,
                    uri = iconUri,
                    fileNamePrefix = "icon_${appId}"
                ).getOrThrow()
            }

            val uploadedScreenshots = mutableListOf<String>()
            val limitedScreenshots = screenshotUris.take(8)
            if (limitedScreenshots.isNotEmpty()) {
                val ctx = appContext ?: throw IllegalStateException("App context is unavailable.")
                limitedScreenshots.forEachIndexed { idx, uri ->
                    onProgress(20L, 100L, "Uploading screenshot ${idx + 1}/${limitedScreenshots.size}…")
                    val url = FreeFileUploader.prepareAndUploadImage(
                        context = ctx,
                        uri = uri,
                        fileNamePrefix = "shot_${appId}_$idx",
                        maxDimension = 1080,
                        jpegQuality = 85
                    ).getOrThrow()
                    uploadedScreenshots.add(url)
                }
            }

            onProgress(50L, 100L, "Checking file link…")
            val remoteSize = FreeFileUploader.probeRemoteFileSize(safeUrl)
                .coerceIn(1L, AppConfig.MAX_FILE_BYTES)
            val fileName = safeUrl.substringAfterLast('/').substringBefore('?')
                .ifBlank { "${trimmedName.lowercase().replace(" ", "_")}.$ext" }
                .take(180)
            val slug = trimmedName.lowercase()
                .replace(Regex("[^a-z0-9]+"), ".")
                .trim('.')
                .ifBlank { "app" }

            val payload = mutableMapOf<String, Any>(
                "appName" to trimmedName,
                "packageName" to "link.$slug".take(150),
                "versionName" to trimmedVersion,
                "versionCode" to 1L,
                "category" to category,
                "description" to trimmedDesc.take(4000),
                "releaseNotes" to "Published via direct HTTPS link.",
                "developerName" to trimmedDev,
                "publisherUid" to safeProfileId,
                "storagePath" to "external:link",
                "downloadUrl" to safeUrl,
                "sha256" to sha256Of("$safeUrl|$trimmedName|$trimmedVersion"),
                "fileSizeBytes" to remoteSize,
                "fileType" to ext,
                "fileName" to fileName,
                "minSdk" to 24L,
                "downloadCount" to 0L,
                "status" to "published",
                "publishedAt" to FieldValue.serverTimestamp(),
                "updatedAt" to FieldValue.serverTimestamp()
            )
            if (iconUrl != null) {
                payload["iconUrl"] = iconUrl
            }
            if (uploadedScreenshots.isNotEmpty()) {
                payload["screenshotUrls"] = uploadedScreenshots
            }
            payload["gliderLoginEnabled"] = gliderLoginEnabled

            onProgress(90L, 100L, "Publishing live…")
            requireDb().collection("published_apps").document(appId).set(payload).await()
            onProgress(100L, 100L, "Published live!")
            Result.success(appId)
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            handleFirestoreError(e, OperationType.CREATE, docPath)
            Result.failure(e)
        }
    }

    // ---- Edit / Update Existing App ----

    suspend fun updateApp(
        profileId: String,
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
        newGliderLoginEnabled: Boolean? = null,
        onProgress: (stage: String) -> Unit = {}
    ): Result<Unit> {
        val docPath = "published_apps/${app.id}"
        return try {
            if (app.publisherUid != profileId) {
                return Result.failure(IllegalStateException("You can only edit apps uploaded from this device."))
            }
            val safeName = newAppName.trim().take(80)
            require(safeName.isNotEmpty()) { "App name cannot be empty." }
            val safeVersion = newVersionName.trim().ifBlank { app.versionName }.take(40)
            require(newCategory in AppConfig.UPLOAD_CATEGORIES) { "Please pick a valid category." }
            val safeDesc = newDescription.trim().ifBlank { app.description }.take(4000)
            val safeNotes = newReleaseNotes.trim().take(2000)

            var uploadedIconUrl: String? = null
            if (newIconUri != null) {
                val ctx = appContext ?: throw IllegalStateException("App context is unavailable.")
                onProgress("Uploading new logo…")
                uploadedIconUrl = FreeFileUploader.prepareAndUploadImage(
                    context = ctx,
                    uri = newIconUri,
                    fileNamePrefix = "icon_${app.id}_${System.currentTimeMillis()}"
                ).getOrThrow()
            }

            val updates = mutableMapOf<String, Any>(
                "appName" to safeName,
                "versionName" to safeVersion,
                "category" to newCategory,
                "description" to safeDesc,
                "updatedAt" to FieldValue.serverTimestamp()
            )
            if (safeNotes.isNotEmpty()) {
                updates["releaseNotes"] = safeNotes
            }
            if (uploadedIconUrl != null) {
                updates["iconUrl"] = uploadedIconUrl
            }
            if (keepScreenshotUrls != null || newScreenshotUris.isNotEmpty()) {
                val baseList = (keepScreenshotUrls ?: app.screenshotUrls).take(8).toMutableList()
                val remainingSlots = (8 - baseList.size).coerceAtLeast(0)
                val toUpload = newScreenshotUris.take(remainingSlots)
                if (toUpload.isNotEmpty()) {
                    val ctx = appContext ?: throw IllegalStateException("App context is unavailable.")
                    toUpload.forEachIndexed { idx, uri ->
                        onProgress("Uploading screenshot ${idx + 1}/${toUpload.size}…")
                        val url = FreeFileUploader.prepareAndUploadImage(
                            context = ctx,
                            uri = uri,
                            fileNamePrefix = "shot_${app.id}_${System.currentTimeMillis()}_$idx",
                            maxDimension = 1080,
                            jpegQuality = 85
                        ).getOrThrow()
                        baseList.add(url)
                    }
                }
                updates["screenshotUrls"] = baseList
            }

            if (newGliderLoginEnabled != null) {
                updates["gliderLoginEnabled"] = newGliderLoginEnabled
            }

            if (newFileUri != null && newParsedInfo != null) {
                val ext = if (newParsedInfo.fileType.equals("zip", ignoreCase = true)) "zip" else "apk"
                require(newParsedInfo.fileSizeBytes in 1..AppConfig.MAX_FILE_BYTES) {
                    "File exceeds the 200 MB limit."
                }
                onProgress("Preparing updated ${ext.uppercase()}…")
                val tempPackage = copyUriToTempFile(newFileUri, "update_pkg", ext)
                val uploadResult = try {
                    FreeFileUploader.uploadPackage(
                        cacheDir = requireCacheDir(),
                        packageFile = tempPackage,
                        fileType = ext,
                        originalFileName = newParsedInfo.fileName
                    ) { transferred, total, stage ->
                        val pct = if (total > 0L) ((transferred * 100L) / total).toInt().coerceIn(0, 100) else 0
                        onProgress("$stage ($pct%)")
                    }.getOrThrow()
                } finally {
                    tempPackage.delete()
                }
                val bumpedCode = (app.versionCode + 1L).coerceAtLeast(newParsedInfo.versionCode)
                updates["packageName"] = newParsedInfo.packageName.take(150).ifBlank { app.packageName }
                updates["versionCode"] = bumpedCode
                updates["minSdk"] = newParsedInfo.minSdk.coerceIn(1L, 40L)
                updates["storagePath"] = uploadResult.storageTag
                updates["downloadUrl"] = uploadResult.downloadUrl
                updates["sha256"] = newParsedInfo.sha256
                updates["fileSizeBytes"] = newParsedInfo.fileSizeBytes
                updates["fileType"] = ext
                updates["fileName"] = newParsedInfo.fileName.take(180)
                if (safeNotes.isEmpty()) {
                    updates["releaseNotes"] = "Updated to v$safeVersion"
                }
            } else if (safeVersion != app.versionName) {
                updates["versionCode"] = app.versionCode + 1L
            }

            onProgress("Saving update…")
            requireDb().collection("published_apps").document(app.id).update(updates).await()
            Result.success(Unit)
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            handleFirestoreError(e, OperationType.UPDATE, docPath)
            Result.failure(e)
        }
    }

    suspend fun deleteApp(profileId: String, app: PublishedApp): Result<Unit> {
        val docPath = "published_apps/${app.id}"
        return try {
            if (app.publisherUid != profileId) {
                return Result.failure(IllegalStateException("You can only delete apps uploaded from this device."))
            }
            requireDb().collection("published_apps").document(app.id).delete().await()
            Result.success(Unit)
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            handleFirestoreError(e, OperationType.DELETE, docPath)
            Result.failure(e)
        }
    }

    suspend fun recordAppDownload(app: PublishedApp) {
        val firestore = db ?: return
        runCatching {
            firestore.collection("published_apps").document(app.id).update(
                mapOf("downloadCount" to FieldValue.increment(1L))
            ).await()
        }.onFailure { err ->
            handleFirestoreError(err, OperationType.UPDATE, "published_apps/${app.id}")
        }
    }

    // ---- Real-Time Public Ratings & Reviews ----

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
        profileId: String,
        rating: Int,
        comment: String,
        reviewerDisplayName: String?
    ): Result<Unit> {
        val path = "published_apps/$appId/reviews/$profileId"
        return try {
            val safeRating = rating.coerceIn(1, 5)
            val safeComment = comment.trim()
            require(profileId.isNotBlank()) { "Device profile ID is missing." }
            require(safeComment.length in 1..1000) { "Write a short comment (1–1000 characters)." }
            val reviewerName = (reviewerDisplayName?.takeIf { it.isNotBlank() } ?: "Creator").take(60)

            val docRef = requireDb().collection("published_apps")
                .document(appId)
                .collection("reviews")
                .document(profileId)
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
                        "reviewerUid" to profileId,
                        "reviewerName" to reviewerName,
                        "rating" to safeRating.toLong(),
                        "comment" to safeComment,
                        "positive" to (safeRating >= 4),
                        "createdAt" to FieldValue.serverTimestamp(),
                        "updatedAt" to FieldValue.serverTimestamp()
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

    // ---- Real-Time Public Editable Profile & Avatar Photo (100% Free, Zero Login) ----

    fun observeUserProfile(
        profileId: String,
        fallbackName: String,
        fallbackBio: String,
        fallbackPhotoUrl: String?
    ): Flow<UserProfile> = flow {
        val firestore = requireDb()
        val path = "users/$profileId"
        emitAll(
            firestore.collection("users").document(profileId)
                .snapshots()
                .map { snap ->
                    if (snap.exists()) {
                        UserProfile(
                            uid = snap.getString("uid") ?: profileId,
                            displayName = snap.getString("displayName")?.takeIf { it.isNotBlank() } ?: fallbackName,
                            bio = snap.getString("bio").orEmpty(),
                            photoUrl = snap.getString("photoUrl") ?: fallbackPhotoUrl,
                            createdAt = snap.getTimestamp("createdAt"),
                            updatedAt = snap.getTimestamp("updatedAt")
                        )
                    } else {
                        UserProfile(
                            uid = profileId,
                            displayName = fallbackName,
                            bio = fallbackBio,
                            photoUrl = fallbackPhotoUrl
                        )
                    }
                }
                .catch { error ->
                    val fsErr = findFirestoreError(error)
                    if (fsErr == null && error is CancellationException) throw error
                    handleFirestoreError(fsErr ?: error, OperationType.GET, path)
                    throw error
                }
        )
    }

    suspend fun updateProfile(
        profileId: String,
        displayName: String,
        bio: String,
        newPhotoUri: Uri?
    ): Result<UserProfile> {
        val path = "users/$profileId"
        return try {
            require(profileId.isNotBlank()) { "Device profile ID is missing." }
            val safeName = displayName.trim().take(80)
            require(safeName.isNotEmpty()) { "Display name cannot be empty." }
            val safeBio = bio.trim().take(300)

            var uploadedPhotoUrl: String? = null
            if (newPhotoUri != null) {
                val ctx = appContext ?: throw IllegalStateException("App context is unavailable.")
                uploadedPhotoUrl = FreeFileUploader.prepareAndUploadImage(
                    context = ctx,
                    uri = newPhotoUri,
                    fileNamePrefix = "avatar_${profileId}_${System.currentTimeMillis()}"
                ).getOrThrow()
            }

            val ref = requireDb().collection("users").document(profileId)
            val existing = ref.get().await()
            if (existing.exists()) {
                val updates = mutableMapOf<String, Any>(
                    "displayName" to safeName,
                    "bio" to safeBio,
                    "updatedAt" to FieldValue.serverTimestamp()
                )
                if (uploadedPhotoUrl != null) {
                    updates["photoUrl"] = uploadedPhotoUrl
                }
                ref.update(updates).await()
            } else {
                val createMap = mutableMapOf<String, Any>(
                    "uid" to profileId,
                    "displayName" to safeName,
                    "bio" to safeBio,
                    "createdAt" to FieldValue.serverTimestamp(),
                    "updatedAt" to FieldValue.serverTimestamp()
                )
                if (uploadedPhotoUrl != null) {
                    createMap["photoUrl"] = uploadedPhotoUrl
                }
                ref.set(createMap).await()
            }

            val fresh = ref.get().await()
            Result.success(
                UserProfile(
                    uid = profileId,
                    displayName = fresh.getString("displayName") ?: safeName,
                    bio = fresh.getString("bio") ?: safeBio,
                    photoUrl = fresh.getString("photoUrl") ?: uploadedPhotoUrl
                )
            )
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            handleFirestoreError(e, OperationType.WRITE, path)
            Result.failure(e)
        }
    }

    companion object {
        fun create(context: Context): GliderRepository {
            val appContext = context.applicationContext
            return try {
                val app = FirebaseApp.getApps(appContext).firstOrNull()
                    ?: FirebaseApp.initializeApp(appContext)
                if (app == null) {
                    val msg = "Firebase is not configured in this APK build (google-services.json missing). Add app/google-services.json in GitHub and rebuild."
                    Log.e("GliderStore", msg)
                    return GliderRepository(db = null, firebaseInitError = msg, appContext = appContext)
                }
                val dbId = runCatching {
                    appContext.getString(R.string.firestore_database_id).trim()
                }.getOrDefault("")
                val db = if (dbId.isNotEmpty()) {
                    FirebaseFirestore.getInstance(app, dbId)
                } else {
                    FirebaseFirestore.getInstance(app)
                }
                GliderRepository(db = db, firebaseInitError = null, appContext = appContext)
            } catch (e: Exception) {
                val msg = "Firebase initialization failed: ${e.localizedMessage ?: "missing google-services.json"}"
                Log.e("GliderStore", msg, e)
                GliderRepository(db = null, firebaseInitError = msg, appContext = appContext)
            }
        }

        fun findFirestoreError(error: Throwable): FirebaseFirestoreException? =
            generateSequence(error) { it.cause }
                .filterIsInstance<FirebaseFirestoreException>()
                .firstOrNull()
    }
}

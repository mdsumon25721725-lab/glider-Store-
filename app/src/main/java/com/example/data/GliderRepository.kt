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
    val firebaseInitError: String? = null
) {
    val firebaseAuth: FirebaseAuth?
        get() = auth

    val isFirebaseReady: Boolean
        get() = db != null && auth != null

    fun firebaseUnavailableMessage(): String =
        firebaseInitError
            ?: "Firebase is not configured in this APK build (google-services.json missing). Add app/google-services.json in GitHub and rebuild."

    private fun requireDb(): FirebaseFirestore =
        db ?: throw IllegalStateException(firebaseUnavailableMessage())

    private fun requireStorage(): FirebaseStorage =
        storage ?: throw IllegalStateException(firebaseUnavailableMessage())

    private fun requireSignedInUser(): FirebaseUser =
        (auth ?: throw IllegalStateException(firebaseUnavailableMessage())).currentUser
            ?: throw IllegalStateException("Please sign in with Google to continue.")

    // ---- Real-Time Public Catalog ----

    fun observePublishedApps(): Flow<List<PublishedApp>> = flow {
        val firestore = requireDb()
        emitAll(
            firestore.collection("published_apps")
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

    fun observeMyApps(uid: String): Flow<List<PublishedApp>> = flow {
        if (uid.isBlank()) {
            emit(emptyList())
            return@flow
        }
        val firestore = requireDb()
        emitAll(
            firestore.collection("published_apps")
                .whereEqualTo("publisherUid", uid)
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

    // ---- Direct Real-Time Upload (APK or ZIP, Open to Any Signed-In User) ----

    suspend fun publishPackage(
        fileUri: Uri,
        iconUri: Uri?,
        parsed: ParsedPackageInfo,
        appName: String,
        versionName: String,
        category: String,
        developerName: String,
        description: String,
        onProgress: (transferred: Long, total: Long, stage: String) -> Unit
    ): Result<String> {
        val appId = "app_${UUID.randomUUID().toString().replace("-", "").take(20)}"
        val docPath = "published_apps/$appId"
        return try {
            val user = requireSignedInUser()
            val trimmedName = appName.trim()
            val trimmedVersion = versionName.trim().ifBlank { parsed.versionName.ifBlank { "1.0" } }
            val trimmedDev = developerName.trim().ifBlank {
                user.displayName?.takeIf { it.isNotBlank() }
                    ?: user.email?.substringBefore('@')
                    ?: "Creator"
            }
            val trimmedDesc = description.trim().ifBlank { "Uploaded ${parsed.fileType.uppercase()} package" }
            require(trimmedName.length in 1..80) { "App name must be 1–80 characters." }
            require(category in AppConfig.UPLOAD_CATEGORIES) { "Please pick a valid category." }
            require(parsed.fileSizeBytes in 1..AppConfig.MAX_FILE_BYTES) { "File exceeds the 150 MB limit." }

            val storageClient = requireStorage()
            var iconUrl: String? = null
            if (iconUri != null) {
                onProgress(0L, parsed.fileSizeBytes, "Uploading app logo…")
                val iconRef = storageClient.reference.child("apps/${user.uid}/$appId/icon.png")
                val iconMeta = StorageMetadata.Builder()
                    .setContentType("image/png")
                    .build()
                iconRef.putFile(iconUri, iconMeta).await()
                iconUrl = iconRef.downloadUrl.await().toString()
            }

            val ext = if (parsed.fileType.equals("zip", ignoreCase = true)) "zip" else "apk"
            val storagePath = "apps/${user.uid}/$appId/package.$ext"
            val packageRef = storageClient.reference.child(storagePath)
            val contentType = if (ext == "zip") {
                "application/zip"
            } else {
                "application/vnd.android.package-archive"
            }
            val meta = StorageMetadata.Builder()
                .setContentType(contentType)
                .setCustomMetadata("fileName", parsed.fileName)
                .setCustomMetadata("sha256", parsed.sha256)
                .build()

            onProgress(0L, parsed.fileSizeBytes, "Uploading ${ext.uppercase()} file…")
            val task = packageRef.putFile(fileUri, meta)
            task.addOnProgressListener { snap ->
                onProgress(
                    snap.bytesTransferred,
                    snap.totalByteCount.coerceAtLeast(parsed.fileSizeBytes),
                    "Uploading ${ext.uppercase()} file…"
                )
            }
            task.await()

            onProgress(parsed.fileSizeBytes, parsed.fileSizeBytes, "Publishing live…")
            val downloadUrl = packageRef.downloadUrl.await().toString()

            val payload = mutableMapOf<String, Any>(
                "appName" to trimmedName,
                "packageName" to parsed.packageName.take(150).ifBlank { "bundle.app" },
                "versionName" to trimmedVersion.take(40),
                "versionCode" to parsed.versionCode.coerceAtLeast(1L),
                "category" to category,
                "description" to trimmedDesc.take(4000),
                "releaseNotes" to "Published directly to the store.",
                "developerName" to trimmedDev.take(80),
                "publisherUid" to user.uid,
                "storagePath" to storagePath,
                "downloadUrl" to downloadUrl,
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

            requireDb().collection("published_apps").document(appId).set(payload).await()
            Result.success(appId)
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            handleFirestoreError(e, OperationType.CREATE, docPath)
            Result.failure(e)
        }
    }

    suspend fun deleteApp(app: PublishedApp): Result<Unit> {
        val docPath = "published_apps/${app.id}"
        return try {
            val user = requireSignedInUser()
            if (app.publisherUid != user.uid) {
                return Result.failure(IllegalStateException("You can only delete apps you uploaded."))
            }
            if (app.storagePath.isNotBlank()) {
                runCatching {
                    requireStorage().reference.child(app.storagePath).delete().await()
                }
            }
            if (!app.iconUrl.isNullOrBlank()) {
                runCatching {
                    requireStorage().reference.child("apps/${user.uid}/${app.id}/icon.png").delete().await()
                }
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
        if (auth?.currentUser == null) return
        runCatching {
            firestore.collection("published_apps").document(app.id).update(
                mapOf(
                    "downloadCount" to FieldValue.increment(1L),
                    "updatedAt" to FieldValue.serverTimestamp()
                )
            ).await()
        }.onFailure { err ->
            handleFirestoreError(err, OperationType.UPDATE, "published_apps/${app.id}")
        }
    }

    // ---- Real-Time Ratings & Reviews ----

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
        comment: String,
        reviewerDisplayName: String?
    ): Result<Unit> {
        val user = try {
            requireSignedInUser()
        } catch (e: Exception) {
            return Result.failure(e)
        }
        val path = "published_apps/$appId/reviews/${user.uid}"
        return try {
            val safeRating = rating.coerceIn(1, 5)
            val safeComment = comment.trim()
            require(safeComment.length in 1..1000) { "Write a short comment (1–1000 characters)." }
            val reviewerName = (reviewerDisplayName?.takeIf { it.isNotBlank() }
                ?: user.displayName?.takeIf { it.isNotBlank() }
                ?: user.email?.substringBefore('@')
                ?: "User").take(60)

            val docRef = requireDb().collection("published_apps")
                .document(appId)
                .collection("reviews")
                .document(user.uid)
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
                        "reviewerUid" to user.uid,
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

    // ---- Real-Time Editable User Profile & Avatar Photo ----

    fun observeUserProfile(user: FirebaseUser): Flow<UserProfile> = flow {
        val firestore = requireDb()
        val path = "users/${user.uid}"
        emitAll(
            firestore.collection("users").document(user.uid)
                .snapshots()
                .map { snap ->
                    if (snap.exists()) {
                        UserProfile(
                            uid = snap.getString("uid") ?: user.uid,
                            email = snap.getString("email") ?: user.email,
                            displayName = snap.getString("displayName")
                                ?: user.displayName
                                ?: user.email?.substringBefore('@')
                                ?: "User",
                            bio = snap.getString("bio").orEmpty(),
                            photoUrl = snap.getString("photoUrl") ?: user.photoUrl?.toString(),
                            createdAt = snap.getTimestamp("createdAt"),
                            updatedAt = snap.getTimestamp("updatedAt")
                        )
                    } else {
                        UserProfile(
                            uid = user.uid,
                            email = user.email,
                            displayName = user.displayName
                                ?: user.email?.substringBefore('@')
                                ?: "User",
                            bio = "",
                            photoUrl = user.photoUrl?.toString()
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

    suspend fun ensureUserProfile(user: FirebaseUser): Result<Unit> {
        val path = "users/${user.uid}"
        return try {
            val ref = requireDb().collection("users").document(user.uid)
            val snap = ref.get().await()
            if (!snap.exists()) {
                val data = mutableMapOf<String, Any?>(
                    "uid" to user.uid,
                    "email" to user.email,
                    "displayName" to (user.displayName?.takeIf { it.isNotBlank() }
                        ?: user.email?.substringBefore('@')
                        ?: "User").take(80),
                    "bio" to "",
                    "photoUrl" to user.photoUrl?.toString()?.takeIf { it.startsWith("https://") },
                    "createdAt" to FieldValue.serverTimestamp(),
                    "updatedAt" to FieldValue.serverTimestamp()
                )
                ref.set(data.filterValues { it != null }).await()
            }
            Result.success(Unit)
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            handleFirestoreError(e, OperationType.WRITE, path)
            Result.failure(e)
        }
    }

    suspend fun updateProfile(
        displayName: String,
        bio: String,
        newPhotoUri: Uri?
    ): Result<UserProfile> {
        val user = try {
            requireSignedInUser()
        } catch (e: Exception) {
            return Result.failure(e)
        }
        val path = "users/${user.uid}"
        return try {
            val safeName = displayName.trim().take(80)
            require(safeName.isNotEmpty()) { "Display name cannot be empty." }
            val safeBio = bio.trim().take(300)

            var uploadedPhotoUrl: String? = null
            if (newPhotoUri != null) {
                val avatarRef = requireStorage().reference.child("avatars/${user.uid}/profile.jpg")
                val meta = StorageMetadata.Builder()
                    .setContentType("image/jpeg")
                    .build()
                avatarRef.putFile(newPhotoUri, meta).await()
                val baseUrl = avatarRef.downloadUrl.await().toString()
                uploadedPhotoUrl = baseUrl
            }

            val ref = requireDb().collection("users").document(user.uid)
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
                if (user.email != null) {
                    updates["email"] = user.email!!
                }
                ref.update(updates).await()
            } else {
                val createMap = mutableMapOf<String, Any>(
                    "uid" to user.uid,
                    "displayName" to safeName,
                    "bio" to safeBio,
                    "createdAt" to FieldValue.serverTimestamp(),
                    "updatedAt" to FieldValue.serverTimestamp()
                )
                if (user.email != null) createMap["email"] = user.email!!
                val finalPhoto = uploadedPhotoUrl ?: user.photoUrl?.toString()?.takeIf { it.startsWith("https://") }
                if (finalPhoto != null) createMap["photoUrl"] = finalPhoto
                ref.set(createMap).await()
            }

            val fresh = ref.get().await()
            Result.success(
                UserProfile(
                    uid = user.uid,
                    email = fresh.getString("email") ?: user.email,
                    displayName = fresh.getString("displayName") ?: safeName,
                    bio = fresh.getString("bio") ?: safeBio,
                    photoUrl = fresh.getString("photoUrl") ?: uploadedPhotoUrl ?: user.photoUrl?.toString()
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

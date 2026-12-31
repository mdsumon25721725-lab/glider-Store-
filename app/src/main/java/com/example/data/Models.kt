package com.example.data

import androidx.annotation.Keep
import com.google.firebase.Timestamp
import com.google.firebase.firestore.DocumentId
import com.google.firebase.firestore.IgnoreExtraProperties
import com.google.firebase.firestore.ServerTimestamp

sealed interface UiState<out T> {
    data object Loading : UiState<Nothing>
    data class Success<T>(val data: T) : UiState<T>
    data class Error(val message: String) : UiState<Nothing>
}

@Keep
@IgnoreExtraProperties
data class PublishedApp(
    @DocumentId val id: String = "",
    val appName: String = "",
    val packageName: String = "",
    val versionName: String = "",
    val versionCode: Long = 1L,
    val category: String = "Utilities",
    val description: String = "",
    val releaseNotes: String = "",
    val developerName: String = "",
    val publisherUid: String = "",
    val storagePath: String = "",
    val downloadUrl: String = "",
    val sha256: String = "",
    val fileSizeBytes: Long = 0L,
    val downloadCount: Long = 0L,
    val status: String = "published",
    val minSdk: Long = 24L,
    val sourceSubmissionId: String = "",
    @ServerTimestamp val publishedAt: Timestamp? = null,
    @ServerTimestamp val updatedAt: Timestamp? = null
)

@Keep
@IgnoreExtraProperties
data class PendingSubmission(
    @DocumentId val id: String = "",
    val appName: String = "",
    val packageName: String = "",
    val versionName: String = "",
    val versionCode: Long = 1L,
    val category: String = "Utilities",
    val description: String = "",
    val releaseNotes: String = "",
    val developerName: String = "",
    val submitterUid: String = "",
    val submitterEmail: String = "",
    val storagePath: String = "",
    val downloadUrl: String = "",
    val sha256: String = "",
    val fileSizeBytes: Long = 0L,
    val minSdk: Long = 24L,
    val status: String = "pending",
    val reviewNote: String? = null,
    val reviewedByUid: String? = null,
    val reviewedAt: Timestamp? = null,
    @ServerTimestamp val createdAt: Timestamp? = null,
    @ServerTimestamp val updatedAt: Timestamp? = null
)

@Keep
@IgnoreExtraProperties
data class UserAccount(
    @DocumentId val id: String = "",
    val uid: String = "",
    val email: String = "",
    val displayName: String = "",
    val role: String = "member",
    val status: String = "active",
    @ServerTimestamp val createdAt: Timestamp? = null,
    @ServerTimestamp val updatedAt: Timestamp? = null,
    val lastSignInAt: Timestamp? = null
)

@Keep
@IgnoreExtraProperties
data class AuditLogRecord(
    @DocumentId val id: String = "",
    val eventType: String = "",
    val actorUid: String = "",
    val actorEmail: String = "",
    val targetType: String = "",
    val targetId: String = "",
    val summary: String = "",
    val source: String = "server",
    @ServerTimestamp val createdAt: Timestamp? = null
)

data class ParsedApkInfo(
    val uriString: String,
    val fileName: String,
    val appName: String,
    val packageName: String,
    val versionName: String,
    val versionCode: Long,
    val minSdk: Long,
    val fileSizeBytes: Long,
    val sha256: String
)

data class UploadProgressState(
    val isUploading: Boolean = false,
    val bytesTransferred: Long = 0L,
    val totalBytes: Long = 0L,
    val statusLabel: String = "",
    val error: String? = null,
    val submittedId: String? = null
) {
    val fraction: Float
        get() = if (totalBytes > 0L) (bytesTransferred.toFloat() / totalBytes.toFloat()).coerceIn(0f, 1f) else 0f
}

data class SessionProfile(
    val uid: String,
    val email: String,
    val emailVerified: Boolean,
    val displayName: String,
    val isServerVerifiedAdmin: Boolean
)

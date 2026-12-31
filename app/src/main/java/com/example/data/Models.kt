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
    val iconUrl: String? = null,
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
data class AppReview(
    @DocumentId val id: String = "",
    val reviewerUid: String = "",
    val reviewerName: String = "",
    val rating: Long = 5L,
    val comment: String = "",
    val positive: Boolean = true,
    @ServerTimestamp val createdAt: Timestamp? = null,
    @ServerTimestamp val updatedAt: Timestamp? = null
)

data class ReviewSummary(
    val avgRating: Float = 0f,
    val totalCount: Int = 0,
    val positiveCount: Int = 0,
    val distribution: Map<Int, Int> = mapOf(5 to 0, 4 to 0, 3 to 0, 2 to 0, 1 to 0)
) {
    companion object {
        fun from(reviews: List<AppReview>): ReviewSummary {
            if (reviews.isEmpty()) return ReviewSummary()
            val counts = mutableMapOf(5 to 0, 4 to 0, 3 to 0, 2 to 0, 1 to 0)
            var sum = 0L
            var pos = 0
            for (r in reviews) {
                val star = r.rating.toInt().coerceIn(1, 5)
                counts[star] = (counts[star] ?: 0) + 1
                sum += star
                if (r.positive || star >= 4) pos += 1
            }
            return ReviewSummary(
                avgRating = sum.toFloat() / reviews.size.toFloat(),
                totalCount = reviews.size,
                positiveCount = pos,
                distribution = counts
            )
        }
    }
}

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
    val uploadAccess: Boolean = false,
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

data class DownloadProgressState(
    val isDownloading: Boolean = false,
    val bytesRead: Long = 0L,
    val totalBytes: Long = 0L,
    val localFilePath: String? = null,
    val error: String? = null
) {
    val percent: Int
        get() = if (totalBytes > 0L) ((bytesRead * 100L) / totalBytes).toInt().coerceIn(0, 100) else 0
    val isReadyToInstall: Boolean
        get() = !isDownloading && !localFilePath.isNullOrBlank() && error == null
}

data class BackendHealthStatus(
    val checking: Boolean = false,
    val reachable: Boolean = false,
    val smtpConfigured: Boolean = false,
    val hmacConfigured: Boolean = false,
    val message: String = ""
)

data class SessionProfile(
    val uid: String,
    val email: String,
    val emailVerified: Boolean,
    val displayName: String,
    val isServerVerifiedAdmin: Boolean,
    val canUploadApk: Boolean
)

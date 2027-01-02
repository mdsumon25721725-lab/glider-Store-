package com.example.data

import com.google.firebase.Timestamp
import com.google.firebase.firestore.DocumentId

data class PublishedApp(
    @DocumentId val id: String = "",
    val appName: String = "",
    val packageName: String = "",
    val versionName: String = "1.0",
    val versionCode: Long = 1L,
    val category: String = "Apps",
    val description: String = "",
    val releaseNotes: String = "",
    val developerName: String = "",
    val publisherUid: String = "",
    val storagePath: String = "",
    val downloadUrl: String = "",
    val sha256: String = "",
    val fileSizeBytes: Long = 0L,
    val fileType: String = "apk", // "apk" or "zip"
    val fileName: String = "",
    val minSdk: Long = 24L,
    val iconUrl: String? = null,
    val screenshotUrls: List<String> = emptyList(),
    val gliderLoginEnabled: Boolean = false,
    val downloadCount: Long = 0L,
    val status: String = "published",
    val publishedAt: Timestamp? = null,
    val updatedAt: Timestamp? = null
)

private const val SEVEN_DAYS_SECONDS = 7L * 24L * 60L * 60L

fun PublishedApp.isNewRelease(nowSeconds: Long = System.currentTimeMillis() / 1000L): Boolean {
    val pub = publishedAt?.seconds ?: return true
    return (nowSeconds - pub) in -300L..SEVEN_DAYS_SECONDS
}

fun PublishedApp.isUpdatedRelease(): Boolean = versionCode > 1L

data class AppReview(
    @DocumentId val id: String = "",
    val reviewerUid: String = "",
    val reviewerName: String = "",
    val rating: Long = 5L,
    val comment: String = "",
    val positive: Boolean = true,
    val createdAt: Timestamp? = null,
    val updatedAt: Timestamp? = null
)

data class ReviewSummary(
    val averageRating: Float = 0f,
    val totalCount: Int = 0,
    val positiveCount: Int = 0,
    val starCounts: Map<Int, Int> = mapOf(1 to 0, 2 to 0, 3 to 0, 4 to 0, 5 to 0)
) {
    val avgRating: Float get() = averageRating
    val distribution: Map<Int, Int> get() = starCounts
    companion object {
        fun fromReviews(reviews: List<AppReview>): ReviewSummary {
            if (reviews.isEmpty()) return ReviewSummary()
            val counts = mutableMapOf(1 to 0, 2 to 0, 3 to 0, 4 to 0, 5 to 0)
            var sum = 0
            var positive = 0
            for (r in reviews) {
                val star = r.rating.toInt().coerceIn(1, 5)
                counts[star] = (counts[star] ?: 0) + 1
                sum += star
                if (star >= 4 || r.positive) positive++
            }
            return ReviewSummary(
                averageRating = sum.toFloat() / reviews.size.toFloat(),
                totalCount = reviews.size,
                positiveCount = positive,
                starCounts = counts
            )
        }
    }
}

data class UserProfile(
    val uid: String = "",
    val displayName: String = "",
    val bio: String = "",
    val photoUrl: String? = null,
    val createdAt: Timestamp? = null,
    val updatedAt: Timestamp? = null
)

data class ParsedPackageInfo(
    val uriString: String,
    val fileName: String,
    val fileType: String, // "apk" or "zip"
    val appName: String,
    val packageName: String,
    val versionName: String,
    val versionCode: Long,
    val minSdk: Long,
    val fileSizeBytes: Long,
    val sha256: String
)

sealed interface UiState<out T> {
    data object Loading : UiState<Nothing>
    data class Success<T>(val data: T) : UiState<T>
    data class Error(val message: String) : UiState<Nothing>
}

data class UploadProgressState(
    val active: Boolean = false,
    val progress: Float = 0f,
    val bytesTransferred: Long = 0L,
    val totalBytes: Long = 0L,
    val stageLabel: String = "",
    val error: String? = null,
    val successAppId: String? = null
)

enum class DownloadStatus {
    IDLE,
    DOWNLOADING,
    READY,
    ERROR
}

data class DownloadProgressState(
    val status: DownloadStatus = DownloadStatus.IDLE,
    val progress: Float = 0f,
    val bytesRead: Long = 0L,
    val totalBytes: Long = 0L,
    val localFilePath: String? = null,
    val error: String? = null
) {
    val isDownloading: Boolean get() = status == DownloadStatus.DOWNLOADING
    val isReadyToInstall: Boolean get() = status == DownloadStatus.READY
    val percent: Int get() = (progress * 100f).toInt().coerceIn(0, 100)
}

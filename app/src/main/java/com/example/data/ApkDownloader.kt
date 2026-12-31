package com.example.data

import android.content.Context
import android.content.Intent
import androidx.core.content.FileProvider
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import okhttp3.OkHttpClient
import okhttp3.Request
import java.io.File
import java.io.FileOutputStream
import java.io.IOException
import java.util.concurrent.TimeUnit

object ApkDownloader {
    private val client = OkHttpClient.Builder()
        .connectTimeout(20, TimeUnit.SECONDS)
        .readTimeout(60, TimeUnit.SECONDS)
        .followRedirects(true)
        .build()

    suspend fun downloadToCache(
        context: Context,
        appId: String,
        url: String,
        fileType: String,
        expectedBytes: Long,
        onProgress: (bytesRead: Long, totalBytes: Long) -> Unit
    ): Result<File> = withContext(Dispatchers.IO) {
        if (!url.startsWith("https://", ignoreCase = true)) {
            return@withContext Result.failure(
                IllegalArgumentException("Only HTTPS download URLs are supported.")
            )
        }
        val ext = if (fileType.equals("zip", ignoreCase = true)) "zip" else "apk"
        val safeName = appId.replace(Regex("[^a-zA-Z0-9_\\-]"), "_").ifBlank { "app" }
        val dir = File(context.cacheDir, "downloads").apply { mkdirs() }
        val targetFile = File(dir, "$safeName.$ext")
        val tempFile = File(dir, "$safeName.$ext.part")

        try {
            val request = Request.Builder().url(url).build()
            client.newCall(request).execute().use { response ->
                if (!response.isSuccessful) {
                    return@withContext Result.failure(
                        IOException("Download server returned HTTP ${response.code}.")
                    )
                }
                val body = response.body
                    ?: return@withContext Result.failure(IOException("Empty download response."))
                val total = if (body.contentLength() > 0L) body.contentLength() else expectedBytes.coerceAtLeast(0L)
                var readTotal = 0L
                var lastEmitTime = 0L

                body.byteStream().use { input ->
                    FileOutputStream(tempFile).use { output ->
                        val buffer = ByteArray(16 * 1024)
                        while (true) {
                            val read = input.read(buffer)
                            if (read <= 0) break
                            output.write(buffer, 0, read)
                            readTotal += read
                            val now = System.currentTimeMillis()
                            if (now - lastEmitTime >= 80L || (total > 0L && readTotal >= total)) {
                                lastEmitTime = now
                                onProgress(readTotal, total.coerceAtLeast(readTotal))
                            }
                        }
                    }
                }
                onProgress(readTotal, total.coerceAtLeast(readTotal))
            }

            if (targetFile.exists()) targetFile.delete()
            if (!tempFile.renameTo(targetFile)) {
                tempFile.copyTo(targetFile, overwrite = true)
                tempFile.delete()
            }
            Result.success(targetFile)
        } catch (e: Exception) {
            tempFile.delete()
            Result.failure(e)
        }
    }

    fun launchFile(context: Context, file: File, fileType: String): Result<Unit> {
        return try {
            val isZip = fileType.equals("zip", ignoreCase = true) || file.extension.equals("zip", ignoreCase = true)
            val uri = FileProvider.getUriForFile(
                context,
                "${context.packageName}.fileprovider",
                file
            )
            val mime = if (isZip) "application/zip" else "application/vnd.android.package-archive"
            val intent = Intent(Intent.ACTION_VIEW).apply {
                setDataAndType(uri, mime)
                addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
                addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION)
            }
            val finalIntent = if (isZip) {
                Intent.createChooser(intent, "Open ZIP file").apply {
                    addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
                }
            } else {
                intent
            }
            context.startActivity(finalIntent)
            Result.success(Unit)
        } catch (e: Exception) {
            Result.failure(e)
        }
    }
}

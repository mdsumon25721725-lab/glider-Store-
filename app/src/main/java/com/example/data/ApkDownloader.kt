package com.example.data

import android.content.ClipData
import android.content.Context
import android.content.Intent
import android.net.Uri
import android.os.Build
import android.provider.Settings
import androidx.core.content.FileProvider
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.delay
import kotlinx.coroutines.withContext
import okhttp3.Request
import java.io.File
import java.io.FileInputStream
import java.io.FileOutputStream
import java.io.IOException
import java.util.zip.ZipInputStream

object ApkDownloader {

    suspend fun downloadToCache(
        context: Context,
        appId: String,
        url: String,
        fileType: String,
        expectedBytes: Long,
        storagePath: String = "",
        onProgress: (bytesRead: Long, totalBytes: Long) -> Unit
    ): Result<File> = withContext(Dispatchers.IO) {
        if (!url.startsWith("https://", ignoreCase = true)) {
            return@withContext Result.failure(
                IllegalArgumentException("Only HTTPS download URLs are supported.")
            )
        }
        val isWrappedApk = storagePath == "catbox:wrapped_apk"
        val isApk = fileType.equals("apk", ignoreCase = true) || isWrappedApk
        val downloadExt = if (isWrappedApk) "zip" else if (fileType.equals("zip", ignoreCase = true)) "zip" else "apk"
        val safeName = appId.replace(Regex("[^a-zA-Z0-9_\\-]"), "_").ifBlank { "app" }
        val dir = File(context.cacheDir, "downloads").apply { mkdirs() }
        val downloadedFile = File(dir, "$safeName.$downloadExt")
        val tempFile = File(dir, "$safeName.$downloadExt.part")

        var lastError: Exception? = null
        val maxAttempts = 3
        for (attempt in 1..maxAttempts) {
            try {
                val request = Request.Builder()
                    .url(url)
                    .build()
                GliderHttp.downloadClient.newCall(request).execute().use { response ->
                    if (!response.isSuccessful) {
                        val code = response.code
                        if (code == 429 || code in 500..599) {
                            throw IOException("Download server busy (HTTP $code).")
                        }
                        return@withContext Result.failure(
                            IOException("Download blocked or unavailable (HTTP $code). Try mobile data/Wi-Fi.")
                        )
                    }
                    val body = response.body
                        ?: return@withContext Result.failure(IOException("Empty download response."))
                    val total = if (body.contentLength() > 0L) body.contentLength() else expectedBytes.coerceAtLeast(0L)
                    var readTotal = 0L
                    var lastEmitTime = 0L

                    body.byteStream().use { input ->
                        FileOutputStream(tempFile).use { output ->
                            val buffer = ByteArray(64 * 1024)
                            while (true) {
                                val read = input.read(buffer)
                                if (read <= 0) break
                                output.write(buffer, 0, read)
                                readTotal += read
                                val now = System.currentTimeMillis()
                                if (now - lastEmitTime >= 150L || (total > 0L && readTotal >= total)) {
                                    lastEmitTime = now
                                    onProgress(readTotal, total.coerceAtLeast(readTotal))
                                }
                            }
                        }
                    }
                    onProgress(readTotal, total.coerceAtLeast(readTotal))
                }

                if (downloadedFile.exists()) downloadedFile.delete()
                if (!tempFile.renameTo(downloadedFile)) {
                    tempFile.copyTo(downloadedFile, overwrite = true)
                    tempFile.delete()
                }

                // If this APK was stored inside a wrapper ZIP, auto-extract the APK so Android installs it in 1 tap.
                if (isWrappedApk || (isApk && isZipWrappingSingleApk(downloadedFile))) {
                    val extractedApk = File(dir, "$safeName.apk")
                    val ok = extractFirstApk(downloadedFile, extractedApk)
                    if (ok) {
                        downloadedFile.delete()
                        return@withContext Result.success(extractedApk)
                    }
                }

                return@withContext Result.success(downloadedFile)
            } catch (e: Exception) {
                lastError = e
                tempFile.delete()
                if (attempt < maxAttempts) {
                    delay(attempt * 800L)
                }
            }
        }

        val message = lastError?.localizedMessage?.takeIf { it.isNotBlank() }
            ?: "Download server could not be reached. Check internet or try mobile data/Wi-Fi."
        Result.failure(
            IOException(
                if (message.contains("timeout", ignoreCase = true) || message.contains("Unable to resolve", ignoreCase = true)) {
                    "Download server unreachable on this network. Try switching between Wi-Fi and mobile data."
                } else {
                    message
                },
                lastError
            )
        )
    }

    private fun isZipWrappingSingleApk(file: File): Boolean {
        return runCatching {
            ZipInputStream(FileInputStream(file)).use { zis ->
                val entries = mutableListOf<String>()
                var entry = zis.nextEntry
                while (entry != null && entries.size < 3) {
                    if (!entry.isDirectory) entries.add(entry.name.lowercase())
                    entry = zis.nextEntry
                }
                entries.size == 1 && entries[0].endsWith(".apk")
            }
        }.getOrDefault(false)
    }

    private fun extractFirstApk(zipFile: File, outApk: File): Boolean {
        return runCatching {
            ZipInputStream(FileInputStream(zipFile)).use { zis ->
                var entry = zis.nextEntry
                while (entry != null) {
                    if (!entry.isDirectory && entry.name.endsWith(".apk", ignoreCase = true)) {
                        FileOutputStream(outApk).use { fos ->
                            val buf = ByteArray(32 * 1024)
                            while (true) {
                                val read = zis.read(buf)
                                if (read <= 0) break
                                fos.write(buf, 0, read)
                            }
                        }
                        return outApk.exists() && outApk.length() > 0L
                    }
                    entry = zis.nextEntry
                }
                false
            }
        }.getOrDefault(false)
    }

    fun launchFile(context: Context, file: File, fileType: String): Result<Unit> {
        return try {
            if (!file.exists() || file.length() <= 0L) {
                return Result.failure(IllegalStateException("Downloaded file is missing. Please re-download."))
            }

            val isZip = file.extension.equals("zip", ignoreCase = true) ||
                (fileType.equals("zip", ignoreCase = true) && !file.extension.equals("apk", ignoreCase = true))

            // On Android 8.0+, guide user directly to the "Install unknown apps" toggle if not yet granted.
            if (!isZip && Build.VERSION.SDK_INT >= Build.VERSION_CODES.O &&
                !context.packageManager.canRequestPackageInstalls()
            ) {
                val settingsIntent = Intent(
                    Settings.ACTION_MANAGE_UNKNOWN_APP_SOURCES,
                    Uri.parse("package:${context.packageName}")
                ).apply {
                    addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
                }
                runCatching { context.startActivity(settingsIntent) }
                return Result.failure(
                    IllegalStateException("Turn ON 'Allow from this source' in Settings, then return and tap Install Now.")
                )
            }

            val uri = FileProvider.getUriForFile(
                context,
                "${context.packageName}.fileprovider",
                file
            )
            val mime = if (isZip) "application/zip" else "application/vnd.android.package-archive"
            val intent = Intent(Intent.ACTION_VIEW).apply {
                setDataAndType(uri, mime)
                clipData = ClipData.newRawUri("package", uri)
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
            Result.failure(
                IllegalStateException(
                    "Unable to open installer: ${e.localizedMessage ?: "Try re-downloading the APK."}",
                    e
                )
            )
        }
    }
}

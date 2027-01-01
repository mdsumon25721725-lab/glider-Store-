package com.example.data

import android.content.ClipData
import android.content.Context
import android.content.Intent
import android.net.Uri
import android.os.Build
import android.provider.Settings
import androidx.core.content.FileProvider
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import okhttp3.OkHttpClient
import okhttp3.Request
import java.io.File
import java.io.FileInputStream
import java.io.FileOutputStream
import java.io.IOException
import java.util.concurrent.TimeUnit
import java.util.zip.ZipInputStream

object ApkDownloader {
    private val client = OkHttpClient.Builder()
        .connectTimeout(25, TimeUnit.SECONDS)
        .readTimeout(120, TimeUnit.SECONDS)
        .followRedirects(true)
        .build()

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

        try {
            val request = Request.Builder()
                .url(url)
                .header("User-Agent", "GliderStoreAndroid/1.0")
                .build()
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

            Result.success(downloadedFile)
        } catch (e: Exception) {
            tempFile.delete()
            Result.failure(e)
        }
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

package com.example.data

import android.content.Context
import android.content.pm.PackageManager
import android.net.Uri
import android.os.Build
import android.provider.OpenableColumns
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import java.io.File
import java.io.FileOutputStream
import java.security.MessageDigest

object ApkInspector {
    suspend fun inspect(context: Context, uri: Uri): Result<ParsedApkInfo> =
        withContext(Dispatchers.IO) {
            val contentResolver = context.contentResolver
            val fileName = resolveDisplayName(context, uri)
            if (!fileName.lowercase().endsWith(".apk")) {
                return@withContext Result.failure(
                    IllegalArgumentException("Please select a valid .apk package file.")
                )
            }

            val tempFile = File(context.cacheDir, "inspect_${System.currentTimeMillis()}.apk")
            try {
                val inputStream = contentResolver.openInputStream(uri)
                    ?: return@withContext Result.failure(
                        IllegalStateException("Unable to read the selected file stream.")
                    )

                val digest = MessageDigest.getInstance("SHA-256")
                var totalBytes = 0L
                val header = ByteArray(4)
                var headerRead = 0

                inputStream.use { input ->
                    FileOutputStream(tempFile).use { output ->
                        val buffer = ByteArray(16 * 1024)
                        while (true) {
                            val read = input.read(buffer)
                            if (read <= 0) break
                            if (headerRead < 4) {
                                val toCopy = minOf(4 - headerRead, read)
                                System.arraycopy(buffer, 0, header, headerRead, toCopy)
                                headerRead += toCopy
                            }
                            totalBytes += read
                            if (totalBytes > AppConfig.MAX_APK_BYTES) {
                                return@withContext Result.failure(
                                    IllegalArgumentException("APK exceeds the 150 MB maximum upload limit.")
                                )
                            }
                            digest.update(buffer, 0, read)
                            output.write(buffer, 0, read)
                        }
                    }
                }

                // Verify ZIP/APK magic signature PK\x03\x04
                val isZip = headerRead >= 4 &&
                    header[0] == 0x50.toByte() &&
                    header[1] == 0x4B.toByte() &&
                    header[2] == 0x03.toByte() &&
                    header[3] == 0x04.toByte()

                if (totalBytes <= 0L || !isZip) {
                    return@withContext Result.failure(
                        IllegalArgumentException("Selected file is not a valid Android APK archive.")
                    )
                }

                val pm = context.packageManager
                val pkgInfo = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
                    pm.getPackageArchiveInfo(
                        tempFile.absolutePath,
                        PackageManager.PackageInfoFlags.of(0L)
                    )
                } else {
                    @Suppress("DEPRECATION")
                    pm.getPackageArchiveInfo(tempFile.absolutePath, 0)
                } ?: return@withContext Result.failure(
                    IllegalArgumentException("Unable to parse AndroidManifest.xml inside this APK.")
                )

                val appInfo = pkgInfo.applicationInfo
                appInfo?.sourceDir = tempFile.absolutePath
                appInfo?.publicSourceDir = tempFile.absolutePath

                val parsedLabel = appInfo?.let {
                    runCatching { pm.getApplicationLabel(it).toString() }.getOrNull()
                }.orEmpty().trim()
                val packageName = pkgInfo.packageName.orEmpty().trim()
                val versionName = pkgInfo.versionName?.trim().takeUnless { it.isNullOrBlank() } ?: "1.0.0"
                val versionCode = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.P) {
                    pkgInfo.longVersionCode.coerceAtLeast(1L)
                } else {
                    @Suppress("DEPRECATION")
                    pkgInfo.versionCode.toLong().coerceAtLeast(1L)
                }
                val minSdk = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.N) {
                    (appInfo?.minSdkVersion ?: 24).toLong().coerceIn(1L, 40L)
                } else {
                    24L
                }

                val sha256Hex = digest.digest().joinToString("") { "%02x".format(it) }

                Result.success(
                    ParsedApkInfo(
                        uriString = uri.toString(),
                        fileName = fileName,
                        appName = parsedLabel.ifBlank { fileName.removeSuffix(".apk") }.take(80),
                        packageName = packageName,
                        versionName = versionName.take(40),
                        versionCode = versionCode,
                        minSdk = minSdk,
                        fileSizeBytes = totalBytes,
                        sha256 = sha256Hex
                    )
                )
            } catch (e: Exception) {
                Result.failure(e)
            } finally {
                tempFile.delete()
            }
        }

    private fun resolveDisplayName(context: Context, uri: Uri): String {
        val cursor = context.contentResolver.query(
            uri,
            arrayOf(OpenableColumns.DISPLAY_NAME),
            null,
            null,
            null
        )
        cursor?.use {
            if (it.moveToFirst()) {
                val index = it.getColumnIndex(OpenableColumns.DISPLAY_NAME)
                if (index >= 0) {
                    val name = it.getString(index)
                    if (!name.isNullOrBlank()) return name
                }
            }
        }
        return uri.lastPathSegment?.substringAfterLast('/') ?: "upload.apk"
    }
}

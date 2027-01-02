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
    suspend fun inspect(context: Context, uri: Uri): Result<ParsedPackageInfo> =
        withContext(Dispatchers.IO) {
            val contentResolver = context.contentResolver
            val rawName = resolveDisplayName(context, uri)
            val lowerName = rawName.lowercase()
            val fileType = when {
                lowerName.endsWith(".apk") -> "apk"
                lowerName.endsWith(".zip") -> "zip"
                else -> return@withContext Result.failure(
                    IllegalArgumentException("Please select an .apk or .zip file.")
                )
            }

            val tempFile = File(context.cacheDir, "inspect_${System.currentTimeMillis()}.$fileType")
            try {
                val inputStream = contentResolver.openInputStream(uri)
                    ?: return@withContext Result.failure(
                        IllegalStateException("Unable to read the selected file.")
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
                            if (totalBytes > AppConfig.MAX_FILE_BYTES) {
                                return@withContext Result.failure(
                                    IllegalArgumentException("File exceeds the 200 MB maximum upload limit.")
                                )
                            }
                            digest.update(buffer, 0, read)
                            output.write(buffer, 0, read)
                        }
                    }
                }

                // Verify PK\x03\x04 ZIP/APK archive magic bytes
                val isZip = headerRead >= 4 &&
                    header[0] == 0x50.toByte() &&
                    header[1] == 0x4B.toByte() &&
                    header[2] == 0x03.toByte() &&
                    header[3] == 0x04.toByte()

                if (totalBytes <= 0L || !isZip) {
                    return@withContext Result.failure(
                        IllegalArgumentException("Selected file is not a valid APK or ZIP archive.")
                    )
                }

                val sha256Hex = digest.digest().joinToString("") { "%02x".format(it) }
                val baseName = rawName
                    .replace(Regex("(?i)\\.(apk|zip)$"), "")
                    .replace('_', ' ')
                    .trim()
                    .ifBlank { "Uploaded App" }

                if (fileType == "apk") {
                    val pm = context.packageManager
                    val pkgInfo = runCatching {
                        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
                            pm.getPackageArchiveInfo(
                                tempFile.absolutePath,
                                PackageManager.PackageInfoFlags.of(0L)
                            )
                        } else {
                            @Suppress("DEPRECATION")
                            pm.getPackageArchiveInfo(tempFile.absolutePath, 0)
                        }
                    }.getOrNull()

                    val appInfo = pkgInfo?.applicationInfo
                    appInfo?.sourceDir = tempFile.absolutePath
                    appInfo?.publicSourceDir = tempFile.absolutePath

                    val parsedLabel = appInfo?.let {
                        runCatching { pm.getApplicationLabel(it).toString() }.getOrNull()
                    }.orEmpty().trim()
                    val packageName = pkgInfo?.packageName?.trim()
                        .takeUnless { it.isNullOrBlank() }
                        ?: safePackageSlug(baseName)
                    val versionName = pkgInfo?.versionName?.trim()
                        .takeUnless { it.isNullOrBlank() } ?: "1.0"
                    val versionCode = if (pkgInfo != null && Build.VERSION.SDK_INT >= Build.VERSION_CODES.P) {
                        pkgInfo.longVersionCode.coerceAtLeast(1L)
                    } else if (pkgInfo != null) {
                        @Suppress("DEPRECATION")
                        pkgInfo.versionCode.toLong().coerceAtLeast(1L)
                    } else {
                        1L
                    }
                    val minSdk = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.N) {
                        (appInfo?.minSdkVersion ?: 24).toLong().coerceIn(1L, 40L)
                    } else {
                        24L
                    }

                    Result.success(
                        ParsedPackageInfo(
                            uriString = uri.toString(),
                            fileName = rawName.take(180),
                            fileType = "apk",
                            appName = parsedLabel.ifBlank { baseName }.take(80),
                            packageName = packageName.take(150),
                            versionName = versionName.take(40),
                            versionCode = versionCode,
                            minSdk = minSdk,
                            fileSizeBytes = totalBytes,
                            sha256 = sha256Hex
                        )
                    )
                } else {
                    Result.success(
                        ParsedPackageInfo(
                            uriString = uri.toString(),
                            fileName = rawName.take(180),
                            fileType = "zip",
                            appName = baseName.take(80),
                            packageName = safePackageSlug(baseName),
                            versionName = "1.0",
                            versionCode = 1L,
                            minSdk = 24L,
                            fileSizeBytes = totalBytes,
                            sha256 = sha256Hex
                        )
                    )
                }
            } catch (e: Exception) {
                Result.failure(e)
            } finally {
                tempFile.delete()
            }
        }

    private fun safePackageSlug(name: String): String {
        val cleaned = name.lowercase()
            .replace(Regex("[^a-z0-9]+"), ".")
            .trim('.')
            .take(60)
            .ifBlank { "archive" }
        return "bundle.$cleaned"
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

package com.example.data

import android.content.Context
import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.net.Uri
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import okhttp3.MediaType.Companion.toMediaType
import okhttp3.MultipartBody
import okhttp3.OkHttpClient
import okhttp3.Request
import okhttp3.RequestBody
import okio.BufferedSink
import okio.source
import java.io.File
import java.io.FileInputStream
import java.io.FileOutputStream
import java.io.IOException
import java.util.concurrent.TimeUnit
import java.util.zip.ZipEntry
import java.util.zip.ZipOutputStream

data class FreeUploadResult(
    val downloadUrl: String,
    val storageTag: String, // "catbox:direct" or "catbox:wrapped_apk"
    val uploadedFileName: String
)

object FreeFileUploader {
    private const val CATBOX_ENDPOINT = "https://catbox.moe/user/api.php"
    private const val CATBOX_HOST_PREFIX = "https://files.catbox.moe/"
    const val MAX_UPLOAD_BYTES = 209_715_200L // 200 MB

    private val client = OkHttpClient.Builder()
        .connectTimeout(30, TimeUnit.SECONDS)
        .writeTimeout(180, TimeUnit.SECONDS)
        .readTimeout(120, TimeUnit.SECONDS)
        .followRedirects(true)
        .build()

    suspend fun prepareAndUploadImage(
        context: Context,
        uri: Uri,
        fileNamePrefix: String,
        maxDimension: Int = 512,
        jpegQuality: Int = 88
    ): Result<String> = withContext(Dispatchers.IO) {
        val outFile = File(context.cacheDir, "${fileNamePrefix}_${System.currentTimeMillis()}.jpg")
        try {
            val compressed = runCatching {
                val rawBytes = context.contentResolver.openInputStream(uri)?.use { it.readBytes() }
                    ?: return@runCatching false
                val bounds = BitmapFactory.Options().apply { inJustDecodeBounds = true }
                BitmapFactory.decodeByteArray(rawBytes, 0, rawBytes.size, bounds)
                val maxSide = maxOf(bounds.outWidth, bounds.outHeight)
                var sample = 1
                while (maxSide / sample > maxDimension * 2) sample *= 2

                val decodeOpts = BitmapFactory.Options().apply { inSampleSize = sample }
                val decoded = BitmapFactory.decodeByteArray(rawBytes, 0, rawBytes.size, decodeOpts)
                    ?: return@runCatching false
                val scaled = if (decoded.width > maxDimension || decoded.height > maxDimension) {
                    val ratio = maxDimension.toFloat() / maxOf(decoded.width, decoded.height).toFloat()
                    val w = (decoded.width * ratio).toInt().coerceAtLeast(1)
                    val h = (decoded.height * ratio).toInt().coerceAtLeast(1)
                    Bitmap.createScaledBitmap(decoded, w, h, true).also {
                        if (it !== decoded) decoded.recycle()
                    }
                } else {
                    decoded
                }
                FileOutputStream(outFile).use { fos ->
                    scaled.compress(Bitmap.CompressFormat.JPEG, jpegQuality, fos)
                }
                scaled.recycle()
                outFile.exists() && outFile.length() > 0L
            }.getOrDefault(false)

            if (!compressed) {
                context.contentResolver.openInputStream(uri)?.use { input ->
                    FileOutputStream(outFile).use { output -> input.copyTo(output) }
                } ?: return@withContext Result.failure(IllegalStateException("Could not read selected image."))
            }

            uploadImage(
                imageFile = outFile,
                mimeType = "image/jpeg",
                fileName = "${fileNamePrefix}.jpg"
            )
        } catch (e: Exception) {
            Result.failure(e)
        } finally {
            outFile.delete()
        }
    }

    suspend fun uploadImage(
        imageFile: File,
        mimeType: String,
        fileName: String
    ): Result<String> = withContext(Dispatchers.IO) {
        if (!imageFile.exists() || imageFile.length() <= 0L) {
            return@withContext Result.failure(IllegalArgumentException("Image file is empty."))
        }
        if (imageFile.length() > 5_242_880L) {
            return@withContext Result.failure(IllegalArgumentException("Image must be 5 MB or smaller."))
        }
        uploadToCatbox(imageFile, mimeType, fileName) { _, _ -> }
    }

    suspend fun uploadPackage(
        cacheDir: File,
        packageFile: File,
        fileType: String,
        originalFileName: String,
        onProgress: (transferred: Long, total: Long, stage: String) -> Unit
    ): Result<FreeUploadResult> = withContext(Dispatchers.IO) {
        if (!packageFile.exists() || packageFile.length() <= 0L) {
            return@withContext Result.failure(IllegalArgumentException("Selected file could not be read."))
        }
        if (packageFile.length() > MAX_UPLOAD_BYTES) {
            return@withContext Result.failure(IllegalArgumentException("File exceeds the 200 MB limit."))
        }

        val ext = if (fileType.equals("zip", ignoreCase = true)) "zip" else "apk"
        val cleanBase = originalFileName
            .replace(Regex("[^a-zA-Z0-9._\\-]"), "_")
            .take(80)
            .ifBlank { "app.$ext" }

        if (ext == "zip") {
            val zipName = if (cleanBase.endsWith(".zip", ignoreCase = true)) cleanBase else "$cleanBase.zip"
            val result = uploadToCatbox(
                file = packageFile,
                mimeType = "application/zip",
                fileName = zipName
            ) { sent, total ->
                onProgress(sent, total, "Uploading ZIP to free cloud…")
            }
            return@withContext result.map { url ->
                FreeUploadResult(
                    downloadUrl = url,
                    storageTag = "catbox:direct",
                    uploadedFileName = zipName
                )
            }
        }

        // For APK: try direct upload first; if blocked by host extension filter, wrap inside a ZIP
        // so it uploads permanently and auto-extracts for 1-tap install in Glider Store.
        val apkName = if (cleanBase.endsWith(".apk", ignoreCase = true)) cleanBase else "$cleanBase.apk"
        val directResult = uploadToCatbox(
            file = packageFile,
            mimeType = "application/vnd.android.package-archive",
            fileName = apkName
        ) { sent, total ->
            onProgress(sent, total, "Uploading APK to free cloud…")
        }

        if (directResult.isSuccess) {
            return@withContext Result.success(
                FreeUploadResult(
                    downloadUrl = directResult.getOrThrow(),
                    storageTag = "catbox:direct",
                    uploadedFileName = apkName
                )
            )
        }

        val wrappedZip = File(cacheDir, "wrap_${System.currentTimeMillis()}.zip")
        try {
            onProgress(0L, packageFile.length(), "Preparing APK package…")
            zipSingleApk(packageFile, wrappedZip, apkName)
            val zipName = apkName.replace(Regex("(?i)\\.apk$"), ".zip")
            val wrappedResult = uploadToCatbox(
                file = wrappedZip,
                mimeType = "application/zip",
                fileName = zipName
            ) { sent, total ->
                onProgress(sent, total, "Uploading APK package…")
            }
            wrappedResult.map { url ->
                FreeUploadResult(
                    downloadUrl = url,
                    storageTag = "catbox:wrapped_apk",
                    uploadedFileName = apkName
                )
            }
        } finally {
            wrappedZip.delete()
        }
    }

    suspend fun probeRemoteFileSize(url: String): Long = withContext(Dispatchers.IO) {
        if (!url.startsWith("https://", ignoreCase = true)) return@withContext 0L
        runCatching {
            val req = Request.Builder().url(url).head().build()
            client.newCall(req).execute().use { resp ->
                resp.header("Content-Length")?.toLongOrNull()?.coerceAtLeast(0L) ?: 0L
            }
        }.getOrDefault(0L)
    }

    private fun uploadToCatbox(
        file: File,
        mimeType: String,
        fileName: String,
        onProgress: (sent: Long, total: Long) -> Unit
    ): Result<String> {
        val mediaType = mimeType.toMediaType()
        val progressBody = ProgressFileRequestBody(file, mediaType, onProgress)
        val multipart = MultipartBody.Builder()
            .setType(MultipartBody.FORM)
            .addFormDataPart("reqtype", "fileupload")
            .addFormDataPart("fileToUpload", fileName, progressBody)
            .build()

        val request = Request.Builder()
            .url(CATBOX_ENDPOINT)
            .header("User-Agent", "GliderStoreAndroid/1.0")
            .post(multipart)
            .build()

        return try {
            client.newCall(request).execute().use { response ->
                val text = response.body?.string().orEmpty().trim()
                if (!response.isSuccessful) {
                    return Result.failure(
                        IOException("Upload server returned HTTP ${response.code}: ${text.take(120)}")
                    )
                }
                if (text.startsWith(CATBOX_HOST_PREFIX) || text.startsWith("https://")) {
                    Result.success(text)
                } else {
                    Result.failure(
                        IOException(text.ifBlank { "Upload server rejected this file type." })
                    )
                }
            }
        } catch (e: Exception) {
            Result.failure(
                IOException("Network upload failed: ${e.localizedMessage ?: "Check your internet connection."}", e)
            )
        }
    }

    private fun zipSingleApk(apkFile: File, outZip: File, entryName: String) {
        val safeEntry = entryName.substringAfterLast('/').ifBlank { "app.apk" }
        FileOutputStream(outZip).use { fos ->
            ZipOutputStream(fos).use { zos ->
                // Use STORED (fast, no double-compression overhead on already-zipped APKs)
                val entry = ZipEntry(safeEntry)
                zos.setMethod(ZipOutputStream.STORED)
                entry.size = apkFile.length()
                entry.compressedSize = apkFile.length()
                val crc = java.util.zip.CRC32()
                FileInputStream(apkFile).use { fis ->
                    val buf = ByteArray(32 * 1024)
                    while (true) {
                        val read = fis.read(buf)
                        if (read <= 0) break
                        crc.update(buf, 0, read)
                    }
                }
                entry.crc = crc.value
                zos.putNextEntry(entry)
                FileInputStream(apkFile).use { fis ->
                    val buf = ByteArray(32 * 1024)
                    while (true) {
                        val read = fis.read(buf)
                        if (read <= 0) break
                        zos.write(buf, 0, read)
                    }
                }
                zos.closeEntry()
            }
        }
    }

    private class ProgressFileRequestBody(
        private val file: File,
        private val contentType: okhttp3.MediaType,
        private val onProgress: (sent: Long, total: Long) -> Unit
    ) : RequestBody() {
        override fun contentType() = contentType
        override fun contentLength() = file.length()

        override fun writeTo(sink: BufferedSink) {
            val total = file.length().coerceAtLeast(1L)
            var sent = 0L
            var lastEmit = 0L
            file.source().use { source ->
                val buffer = okio.Buffer()
                while (true) {
                    val read = source.read(buffer, 16 * 1024L)
                    if (read == -1L) break
                    sink.write(buffer, read)
                    sent += read
                    val now = System.currentTimeMillis()
                    if (now - lastEmit >= 100L || sent >= total) {
                        lastEmit = now
                        onProgress(sent, total)
                    }
                }
            }
        }
    }
}

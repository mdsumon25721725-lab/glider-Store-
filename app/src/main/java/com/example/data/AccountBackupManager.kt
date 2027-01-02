package com.example.data

import android.content.ContentUris
import android.content.ContentValues
import android.content.Context
import android.net.Uri
import android.os.Build
import android.os.Environment
import android.provider.MediaStore
import android.util.Base64
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import org.json.JSONArray
import org.json.JSONObject
import java.io.File

data class AccountBackupPayload(
    val profileId: String,
    val displayName: String,
    val bio: String,
    val photoUrl: String?,
    val updatedAtMs: Long,
    val uploadedAppsCount: Int,
    val gliderMailId: String? = null,
    val gliderMailAppId: String? = null,
    val gliderLoginEnabled: Boolean = true
)

object AccountBackupManager {
    const val BACKUP_FOLDER_NAME = "GliderStore"
    const val BACKUP_FILE_NAME = "glider_account_backup.json"
    const val DISPLAY_LOCATION = "My Files → Download/$BACKUP_FOLDER_NAME/$BACKUP_FILE_NAME"
    private const val INTERNAL_MIRROR_NAME = "glider_account_backup_mirror.json"
    private const val RELATIVE_DIR = "Download/$BACKUP_FOLDER_NAME"
    private const val RECOVERY_PREFIX = "GLIDER-"

    suspend fun saveBackupToMyFiles(
        context: Context,
        profile: UserProfile,
        myApps: List<PublishedApp>,
        gliderMailId: String? = null,
        gliderMailAppId: String? = null,
        gliderLoginEnabled: Boolean = true
    ): Result<String> = withContext(Dispatchers.IO) {
        if (profile.uid.isBlank()) {
            return@withContext Result.failure(IllegalStateException("Profile ID is empty."))
        }
        val jsonText = buildBackupJson(profile, myApps, gliderMailId, gliderMailAppId, gliderLoginEnabled)
        val bytes = jsonText.toByteArray(Charsets.UTF_8)

        // Always keep an internal mirror so accidental deletion in My Files can be recreated on next launch.
        runCatching {
            File(context.filesDir, INTERNAL_MIRROR_NAME).writeBytes(bytes)
        }

        return@withContext try {
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) {
                writeViaMediaStore(context, bytes)
            } else {
                writeLegacyExternal(context, bytes)
            }
            Result.success(DISPLAY_LOCATION)
        } catch (e: Exception) {
            Result.failure(e)
        }
    }

    suspend fun tryAutoRestore(
        context: Context,
        preferences: AppPreferences
    ): AccountBackupPayload? = withContext(Dispatchers.IO) {
        // Only auto-replace if this install doesn't already have an established local profile
        // OR if the mirror/My Files backup matches cleanly.
        val externalJson = readFromMediaStoreOrLegacy(context)
        val internalJson = runCatching {
            val f = File(context.filesDir, INTERNAL_MIRROR_NAME)
            if (f.exists() && f.length() > 0L) f.readText(Charsets.UTF_8) else null
        }.getOrNull()

        val candidate = listOfNotNull(
            externalJson?.let { parseBackupJson(it).getOrNull() },
            internalJson?.let { parseBackupJson(it).getOrNull() }
        ).maxByOrNull { it.updatedAtMs } ?: return@withContext null

        // Restore if device has no saved profile yet (fresh install) or matches the backup ID with newer data.
        if (!preferences.hasSavedDeviceId || preferences.deviceId == candidate.profileId) {
            preferences.applyRestoredAccount(
                profileId = candidate.profileId,
                displayName = candidate.displayName,
                bio = candidate.bio,
                photoUrl = candidate.photoUrl
            )
            if (!candidate.gliderMailId.isNullOrBlank()) {
                preferences.gliderMailId = candidate.gliderMailId
            }
            if (!candidate.gliderMailAppId.isNullOrBlank()) {
                preferences.gliderMailAppId = candidate.gliderMailAppId
            }
            preferences.gliderLoginEnabled = candidate.gliderLoginEnabled
            return@withContext candidate
        }
        null
    }

    suspend fun restoreFromUri(
        context: Context,
        uri: Uri
    ): Result<AccountBackupPayload> = withContext(Dispatchers.IO) {
        try {
            val text = context.contentResolver.openInputStream(uri)?.use { input ->
                input.bufferedReader(Charsets.UTF_8).readText()
            } ?: return@withContext Result.failure(IllegalStateException("Unable to read selected backup file."))

            if (text.trim().startsWith(RECOVERY_PREFIX)) {
                return@withContext decodeRecoveryCode(text.trim())
            }
            parseBackupJson(text)
        } catch (e: Exception) {
            Result.failure(IllegalArgumentException("Invalid backup file. Pick $BACKUP_FILE_NAME."))
        }
    }

    fun encodeRecoveryCode(profile: UserProfile): String {
        val obj = JSONObject().apply {
            put("id", profile.uid)
            put("n", profile.displayName.take(80))
            put("b", profile.bio.take(200))
            if (!profile.photoUrl.isNullOrBlank()) put("p", profile.photoUrl)
        }
        val encoded = Base64.encodeToString(
            obj.toString().toByteArray(Charsets.UTF_8),
            Base64.URL_SAFE or Base64.NO_WRAP or Base64.NO_PADDING
        )
        return "$RECOVERY_PREFIX$encoded"
    }

    fun decodeRecoveryCode(rawCode: String): Result<AccountBackupPayload> {
        return try {
            val trimmed = rawCode.trim()
            val payloadPart = trimmed.removePrefix(RECOVERY_PREFIX)
            require(payloadPart.isNotBlank()) { "Recovery code is empty." }
            val decoded = String(
                Base64.decode(payloadPart, Base64.URL_SAFE or Base64.NO_WRAP or Base64.NO_PADDING),
                Charsets.UTF_8
            )
            val obj = JSONObject(decoded)
            val profileId = obj.getString("id").trim()
            require(isValidProfileId(profileId)) { "Recovery code does not contain a valid account ID." }
            val displayName = obj.optString("n", "Creator").trim().ifBlank { "Creator" }.take(80)
            val bio = obj.optString("b", "").trim().take(300)
            val photoUrl = obj.optString("p", "").takeIf { it.startsWith("https://") }
            Result.success(
                AccountBackupPayload(
                    profileId = profileId,
                    displayName = displayName,
                    bio = bio,
                    photoUrl = photoUrl,
                    updatedAtMs = System.currentTimeMillis(),
                    uploadedAppsCount = 0
                )
            )
        } catch (e: Exception) {
            Result.failure(IllegalArgumentException("Invalid Glider recovery code."))
        }
    }

    private fun buildBackupJson(
        profile: UserProfile,
        myApps: List<PublishedApp>,
        gliderMailId: String?,
        gliderMailAppId: String?,
        gliderLoginEnabled: Boolean
    ): String {
        val appsArray = JSONArray()
        myApps.forEachIndexed { index, app ->
            appsArray.put(
                JSONObject().apply {
                    put("serial", index + 1)
                    put("id", app.id)
                    put("appName", app.appName)
                    put("versionName", app.versionName)
                    put("category", app.category)
                    put("fileType", app.fileType)
                    put("fileSizeBytes", app.fileSizeBytes)
                    put("downloadUrl", app.downloadUrl)
                    if (!app.iconUrl.isNullOrBlank()) put("iconUrl", app.iconUrl)
                }
            )
        }

        return JSONObject().apply {
            put("version", 2)
            put("app", "Glider Store")
            put("packageId", "com.gliderstore.hub.xz92")
            put("profileId", profile.uid)
            put("displayName", profile.displayName)
            put("bio", profile.bio)
            if (!profile.photoUrl.isNullOrBlank()) put("photoUrl", profile.photoUrl)
            if (!gliderMailId.isNullOrBlank()) put("gliderMailId", gliderMailId)
            if (!gliderMailAppId.isNullOrBlank()) put("gliderMailAppId", gliderMailAppId)
            put("gliderLoginEnabled", gliderLoginEnabled)
            put("updatedAtMs", System.currentTimeMillis())
            put("uploadedApps", appsArray)
        }.toString(2)
    }

    private fun parseBackupJson(raw: String): Result<AccountBackupPayload> {
        return try {
            val obj = JSONObject(raw)
            val profileId = obj.optString("profileId").trim()
            if (!isValidProfileId(profileId)) {
                return Result.failure(IllegalArgumentException("Backup file is missing a valid profile ID."))
            }
            val displayName = obj.optString("displayName", "Creator").trim().ifBlank { "Creator" }.take(80)
            val bio = obj.optString("bio", "").trim().take(300)
            val photoUrl = obj.optString("photoUrl", "").takeIf { it.startsWith("https://") }
            val updatedAt = obj.optLong("updatedAtMs", System.currentTimeMillis())
            val appsCount = obj.optJSONArray("uploadedApps")?.length() ?: 0
            val mailId = obj.optString("gliderMailId", "").takeIf { it.endsWith("@glider.top") }
            val mailAppId = obj.optString("gliderMailAppId", "").takeIf { it.isNotBlank() }
            val loginEnabled = obj.optBoolean("gliderLoginEnabled", true)
            Result.success(
                AccountBackupPayload(
                    profileId = profileId,
                    displayName = displayName,
                    bio = bio,
                    photoUrl = photoUrl,
                    updatedAtMs = updatedAt,
                    uploadedAppsCount = appsCount,
                    gliderMailId = mailId,
                    gliderMailAppId = mailAppId,
                    gliderLoginEnabled = loginEnabled
                )
            )
        } catch (e: Exception) {
            Result.failure(IllegalArgumentException("Could not parse backup JSON file."))
        }
    }

    private fun isValidProfileId(id: String): Boolean =
        id.matches(Regex("^[a-zA-Z0-9_\\-]{4,128}$"))

    private fun writeViaMediaStore(context: Context, bytes: ByteArray) {
        if (Build.VERSION.SDK_INT < Build.VERSION_CODES.Q) return
        val resolver = context.contentResolver
        val collection = MediaStore.Downloads.EXTERNAL_CONTENT_URI
        val selection = "${MediaStore.MediaColumns.DISPLAY_NAME} = ? AND ${MediaStore.MediaColumns.RELATIVE_PATH} = ?"
        val selectionArgs = arrayOf(BACKUP_FILE_NAME, "$RELATIVE_DIR/")

        val existingUri: Uri? = resolver.query(
            collection,
            arrayOf(MediaStore.MediaColumns._ID),
            selection,
            selectionArgs,
            null
        )?.use { cursor ->
            if (cursor.moveToFirst()) {
                val id = cursor.getLong(cursor.getColumnIndexOrThrow(MediaStore.MediaColumns._ID))
                ContentUris.withAppendedId(collection, id)
            } else {
                null
            }
        }

        if (existingUri != null) {
            val wrote = runCatching {
                resolver.openOutputStream(existingUri, "wt")?.use { out ->
                    out.write(bytes)
                    out.flush()
                    true
                } ?: false
            }.getOrDefault(false)
            if (wrote) return
        }

        // Insert a fresh file owned by this installation (zero storage permission needed on API 29+).
        val values = ContentValues().apply {
            put(MediaStore.MediaColumns.DISPLAY_NAME, BACKUP_FILE_NAME)
            put(MediaStore.MediaColumns.MIME_TYPE, "application/json")
            put(MediaStore.MediaColumns.RELATIVE_PATH, "$RELATIVE_DIR/")
            put(MediaStore.MediaColumns.IS_PENDING, 1)
        }
        val insertedUri = resolver.insert(collection, values)
            ?: throw IllegalStateException("Could not create backup file in My Files.")

        resolver.openOutputStream(insertedUri, "w")?.use { out ->
            out.write(bytes)
            out.flush()
        } ?: throw IllegalStateException("Could not write backup file in My Files.")

        val publishValues = ContentValues().apply {
            put(MediaStore.MediaColumns.IS_PENDING, 0)
        }
        resolver.update(insertedUri, publishValues, null, null)
    }

    private fun readFromMediaStoreOrLegacy(context: Context): String? {
        return if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) {
            runCatching {
                val resolver = context.contentResolver
                val collection = MediaStore.Downloads.EXTERNAL_CONTENT_URI
                val selection = "${MediaStore.MediaColumns.DISPLAY_NAME} = ? AND ${MediaStore.MediaColumns.RELATIVE_PATH} = ?"
                val selectionArgs = arrayOf(BACKUP_FILE_NAME, "$RELATIVE_DIR/")
                resolver.query(
                    collection,
                    arrayOf(MediaStore.MediaColumns._ID),
                    selection,
                    selectionArgs,
                    "${MediaStore.MediaColumns.DATE_MODIFIED} DESC"
                )?.use { cursor ->
                    if (cursor.moveToFirst()) {
                        val id = cursor.getLong(cursor.getColumnIndexOrThrow(MediaStore.MediaColumns._ID))
                        val uri = ContentUris.withAppendedId(collection, id)
                        resolver.openInputStream(uri)?.use { it.bufferedReader(Charsets.UTF_8).readText() }
                    } else {
                        null
                    }
                }
            }.getOrNull()
        } else {
            runCatching {
                val dir = File(context.getExternalFilesDir(Environment.DIRECTORY_DOWNLOADS), BACKUP_FOLDER_NAME)
                val file = File(dir, BACKUP_FILE_NAME)
                if (file.exists()) file.readText(Charsets.UTF_8) else null
            }.getOrNull()
        }
    }

    private fun writeLegacyExternal(context: Context, bytes: ByteArray) {
        val dir = File(context.getExternalFilesDir(Environment.DIRECTORY_DOWNLOADS), BACKUP_FOLDER_NAME)
        dir.mkdirs()
        File(dir, BACKUP_FILE_NAME).writeBytes(bytes)
    }
}

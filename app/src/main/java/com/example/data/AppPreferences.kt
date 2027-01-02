package com.example.data

import android.content.Context
import android.content.SharedPreferences
import java.util.UUID

class AppPreferences(context: Context) {
    private val prefs: SharedPreferences = context.applicationContext.getSharedPreferences(
        PREFS_NAME,
        Context.MODE_PRIVATE
    )

    val hasSavedDeviceId: Boolean
        get() = !prefs.getString(KEY_DEVICE_ID, null).isNullOrBlank()

    val deviceId: String
        get() {
            val existing = prefs.getString(KEY_DEVICE_ID, null)
            if (!existing.isNullOrBlank()) return existing
            val generated = "usr_${UUID.randomUUID().toString().replace("-", "").take(20)}"
            prefs.edit().putString(KEY_DEVICE_ID, generated).apply()
            return generated
        }

    fun applyRestoredAccount(
        profileId: String,
        displayName: String,
        bio: String,
        photoUrl: String?
    ) {
        prefs.edit()
            .putString(KEY_DEVICE_ID, profileId.trim().take(128))
            .putString(KEY_PROFILE_NAME, displayName.trim().take(80).ifBlank { "Creator" })
            .putString(KEY_PROFILE_BIO, bio.trim().take(300))
            .apply {
                if (!photoUrl.isNullOrBlank()) {
                    putString(KEY_PROFILE_PHOTO, photoUrl)
                }
            }
            .apply()
    }

    var profileName: String
        get() = prefs.getString(KEY_PROFILE_NAME, "Creator").orEmpty().ifBlank { "Creator" }
        set(value) {
            prefs.edit().putString(KEY_PROFILE_NAME, value.trim().take(80)).apply()
        }

    var profileBio: String
        get() = prefs.getString(KEY_PROFILE_BIO, "").orEmpty()
        set(value) {
            prefs.edit().putString(KEY_PROFILE_BIO, value.trim().take(300)).apply()
        }

    var profilePhotoUrl: String?
        get() = prefs.getString(KEY_PROFILE_PHOTO, null)?.takeIf { it.isNotBlank() }
        set(value) {
            prefs.edit().putString(KEY_PROFILE_PHOTO, value).apply()
        }

    var lockEnabled: Boolean
        get() = prefs.getBoolean(KEY_LOCK_ENABLED, false)
        set(value) {
            prefs.edit().putBoolean(KEY_LOCK_ENABLED, value).apply()
        }

    var lockPromptSeen: Boolean
        get() = prefs.getBoolean(KEY_LOCK_PROMPT_SEEN, false)
        set(value) {
            prefs.edit().putBoolean(KEY_LOCK_PROMPT_SEEN, value).apply()
        }

    var darkTheme: Boolean
        get() = prefs.getBoolean(KEY_DARK_THEME, true)
        set(value) {
            prefs.edit().putBoolean(KEY_DARK_THEME, value).apply()
        }

    var gliderMailId: String?
        get() = prefs.getString(KEY_GLIDER_MAIL_ID, null)?.takeIf { it.isNotBlank() }
        set(value) {
            prefs.edit().putString(KEY_GLIDER_MAIL_ID, value?.trim()?.take(120)).apply()
        }

    var gliderMailAppId: String?
        get() = prefs.getString(KEY_GLIDER_MAIL_APP_ID, null)?.takeIf { it.isNotBlank() }
        set(value) {
            prefs.edit().putString(KEY_GLIDER_MAIL_APP_ID, value?.trim()?.take(120)).apply()
        }

    var gliderLoginEnabled: Boolean
        get() = prefs.getBoolean(KEY_GLIDER_LOGIN_ENABLED, true)
        set(value) {
            prefs.edit().putBoolean(KEY_GLIDER_LOGIN_ENABLED, value).apply()
        }

    companion object {
        private const val PREFS_NAME = "store_device_prefs"
        private const val KEY_DEVICE_ID = "public_profile_id"
        private const val KEY_PROFILE_NAME = "public_profile_name"
        private const val KEY_PROFILE_BIO = "public_profile_bio"
        private const val KEY_PROFILE_PHOTO = "public_profile_photo"
        private const val KEY_LOCK_ENABLED = "biometric_lock_enabled"
        private const val KEY_LOCK_PROMPT_SEEN = "biometric_prompt_seen"
        private const val KEY_DARK_THEME = "dark_theme"
        private const val KEY_GLIDER_MAIL_ID = "glider_mail_id"
        private const val KEY_GLIDER_MAIL_APP_ID = "glider_mail_app_id"
        private const val KEY_GLIDER_LOGIN_ENABLED = "glider_login_enabled"
    }
}

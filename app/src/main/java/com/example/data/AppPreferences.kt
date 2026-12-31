package com.example.data

import android.content.Context
import android.content.SharedPreferences

class AppPreferences(context: Context) {
    private val prefs: SharedPreferences = context.applicationContext.getSharedPreferences(
        PREFS_NAME,
        Context.MODE_PRIVATE
    )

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

    companion object {
        private const val PREFS_NAME = "store_device_prefs"
        private const val KEY_LOCK_ENABLED = "biometric_lock_enabled"
        private const val KEY_LOCK_PROMPT_SEEN = "biometric_prompt_seen"
        private const val KEY_DARK_THEME = "dark_theme"
    }
}

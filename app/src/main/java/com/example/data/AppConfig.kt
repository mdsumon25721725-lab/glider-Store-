package com.example.data

import com.example.BuildConfig

object AppConfig {
    const val PROJECT_ID = "gen-lang-client-0675218252"
    const val ALLOWED_DOMAIN = "glider.top"
    const val ADMIN_EMAIL = "mdsumon25721725@glider.top"
    const val MAX_APK_BYTES: Long = 157_286_400L // 150 MB

    // Admin review / upload access contact (WhatsApp)
    const val UPLOAD_ACCESS_WHATSAPP_DISPLAY = "01753062886"
    const val UPLOAD_ACCESS_WHATSAPP_INTL = "+8801753062886"
    const val UPLOAD_ACCESS_WHATSAPP_DIGITS = "8801753062886"

    val CATEGORIES = listOf(
        "All",
        "Productivity",
        "Developer Tools",
        "Utilities",
        "Communication",
        "Media",
        "Security",
        "Games"
    )

    val SUBMISSION_CATEGORIES = CATEGORIES.drop(1)

    val functionsBaseUrl: String
        get() {
            val raw = BuildConfig.GLIDER_FUNCTIONS_BASE_URL.trim().trimEnd('/')
            return if (raw.startsWith("https://", ignoreCase = true) && raw.length > "https://x".length) {
                raw
            } else {
                "https://us-central1-$PROJECT_ID.cloudfunctions.net"
            }
        }

    fun isGliderEmail(email: String?): Boolean {
        if (email.isNullOrBlank()) return false
        val normalized = email.trim().lowercase()
        val pattern = Regex("^[^\\s@]+@glider\\.top$")
        return pattern.matches(normalized)
    }

    fun isConfiguredAdminEmail(email: String?): Boolean =
        email?.trim()?.equals(ADMIN_EMAIL, ignoreCase = true) == true

    fun whatsappDeepLink(prefilledText: String = "Assalamu Alaikum, I want to request upload access / submit my app for testing on Glider Store."): String {
        val encoded = java.net.URLEncoder.encode(prefilledText, "UTF-8")
        return "https://wa.me/$UPLOAD_ACCESS_WHATSAPP_DIGITS?text=$encoded"
    }
}

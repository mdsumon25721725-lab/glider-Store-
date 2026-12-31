package com.example.data

import com.example.BuildConfig

object AppConfig {
    const val PROJECT_ID = "gen-lang-client-0675218252"
    const val ALLOWED_DOMAIN = "glider.top"
    const val ADMIN_EMAIL = "mdsumon25721725@glider.top"
    const val MAX_APK_BYTES: Long = 157_286_400L // 150 MB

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
            return raw.ifBlank {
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
}

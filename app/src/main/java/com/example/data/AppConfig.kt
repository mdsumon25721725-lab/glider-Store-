package com.example.data

object AppConfig {
    const val PROJECT_ID = "gen-lang-client-0675218252"
    const val MAX_FILE_BYTES: Long = 157_286_400L // 150 MB

    val CATEGORIES = listOf(
        "All",
        "Apps",
        "Games",
        "Tools",
        "Media",
        "Productivity",
        "Social",
        "Utilities",
        "Other"
    )

    val UPLOAD_CATEGORIES = CATEGORIES.drop(1)
}

package com.example.data

object AppConfig {
    const val PROJECT_ID = "gen-lang-client-0675218252"
    const val MAX_FILE_BYTES: Long = 209_715_200L // 200 MB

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

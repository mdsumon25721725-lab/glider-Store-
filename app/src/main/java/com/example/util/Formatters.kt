package com.example.util

import com.google.firebase.Timestamp
import java.text.SimpleDateFormat
import java.util.Locale

object Formatters {
    fun fileSize(bytes: Long): String {
        if (bytes <= 0L) return "0 B"
        val kb = bytes / 1024.0
        val mb = kb / 1024.0
        return when {
            mb >= 1.0 -> String.format(Locale.US, "%.1f MB", mb)
            kb >= 1.0 -> String.format(Locale.US, "%.0f KB", kb)
            else -> "$bytes B"
        }
    }

    fun shortSha256(hash: String): String {
        if (hash.length < 16) return hash
        return "${hash.take(8)}…${hash.takeLast(8)}"
    }

    fun dateTime(ts: Timestamp?): String {
        val date = ts?.toDate() ?: return "Pending timestamp"
        val formatter = SimpleDateFormat("MMM d, yyyy · HH:mm", Locale.US)
        return formatter.format(date)
    }

    fun shortDate(ts: Timestamp?): String {
        val date = ts?.toDate() ?: return "—"
        val formatter = SimpleDateFormat("MMM d, yyyy", Locale.US)
        return formatter.format(date)
    }
}

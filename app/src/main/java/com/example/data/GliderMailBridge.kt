package com.example.data

import android.content.Context
import android.content.Intent
import android.net.Uri

data class GliderAuthCallback(
    val gliderMailId: String,
    val appId: String?
)

object GliderMailBridge {
    const val BRAND_DOMAIN = "@glider.top"
    const val CALLBACK_URI = "gliderstore://auth"
    const val EXTRA_GLIDER_LOGIN_ENABLED = "com.glider.extra.LOGIN_ENABLED"
    const val EXTRA_GLIDER_MAIL_ID = "com.glider.extra.GLIDER_MAIL_ID"
    const val EXTRA_GLIDER_APP_ID = "com.glider.extra.GLIDER_APP_ID"
    const val EXTRA_GLIDER_SOURCE = "com.glider.extra.SOURCE"

    fun normalizeGliderMailId(raw: String): String? {
        val cleaned = raw.trim().lowercase().replace(" ", "")
        if (cleaned.isEmpty()) return null
        val full = if (cleaned.contains("@")) cleaned else "$cleaned$BRAND_DOMAIN"
        if (!full.endsWith(BRAND_DOMAIN)) return null
        val local = full.removeSuffix(BRAND_DOMAIN)
        if (local.length !in 2..64) return null
        if (!local.matches(Regex("^[a-z0-9._\\-]+$"))) return null
        return full
    }

    fun buildConnectUri(storeProfileId: String, storeName: String = "Glider Store"): Uri =
        Uri.parse("glidermail://connect")
            .buildUpon()
            .appendQueryParameter("source", "glider_store")
            .appendQueryParameter("profile_id", storeProfileId)
            .appendQueryParameter("app_name", storeName)
            .appendQueryParameter("callback", CALLBACK_URI)
            .build()

    fun parseAuthCallback(uri: Uri?): GliderAuthCallback? {
        if (uri == null) return null
        if (!uri.scheme.equals("gliderstore", ignoreCase = true)) return null
        if (!uri.host.equals("auth", ignoreCase = true)) return null
        val rawId = uri.getQueryParameter("glider_id")
            ?: uri.getQueryParameter("email")
            ?: uri.getQueryParameter("mail")
            ?: return null
        val normalized = normalizeGliderMailId(rawId) ?: return null
        val appId = uri.getQueryParameter("app_id")?.trim()?.takeIf { it.isNotEmpty() }
        return GliderAuthCallback(gliderMailId = normalized, appId = appId)
    }

    fun openGliderMailForConnect(context: Context, storeProfileId: String): Result<Unit> {
        return try {
            val intent = Intent(Intent.ACTION_VIEW, buildConnectUri(storeProfileId)).apply {
                addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
            }
            context.startActivity(intent)
            Result.success(Unit)
        } catch (_: Exception) {
            Result.failure(
                IllegalStateException(
                    "Glider Mail auto-link handler is not installed yet. Install Glider Mail with the deep-link update, or connect using your @glider.top ID below."
                )
            )
        }
    }

    fun launchAppWithGliderLogin(
        context: Context,
        packageName: String,
        gliderMailId: String?,
        gliderMailAppId: String?,
        loginEnabled: Boolean
    ): Result<Unit> {
        val safePkg = packageName.trim()
        if (safePkg.isEmpty()) {
            return Result.failure(IllegalArgumentException("Package name is missing for this app."))
        }
        val launchIntent = context.packageManager.getLaunchIntentForPackage(safePkg)
            ?: return Result.failure(
                IllegalStateException("Install this app first, then tap Open with Glider Login.")
            )
        launchIntent.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
        launchIntent.putExtra(EXTRA_GLIDER_SOURCE, "glider_store")
        launchIntent.putExtra(EXTRA_GLIDER_LOGIN_ENABLED, loginEnabled)
        if (loginEnabled && !gliderMailId.isNullOrBlank()) {
            launchIntent.putExtra(EXTRA_GLIDER_MAIL_ID, gliderMailId)
            if (!gliderMailAppId.isNullOrBlank()) {
                launchIntent.putExtra(EXTRA_GLIDER_APP_ID, gliderMailAppId)
            }
        }
        return runCatching {
            context.startActivity(launchIntent)
        }.recoverCatching {
            throw IllegalStateException("Could not open $safePkg on this device.")
        }
    }
}

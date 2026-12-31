package com.example.data

import com.example.BuildConfig
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import okhttp3.MediaType.Companion.toMediaType
import okhttp3.OkHttpClient
import okhttp3.Request
import okhttp3.RequestBody.Companion.toRequestBody
import org.json.JSONObject
import java.io.IOException
import java.util.concurrent.TimeUnit

data class OtpRequestResponse(
    val sent: Boolean,
    val expiresInSeconds: Int
)

data class OtpVerifyResponse(
    val customToken: String,
    val uid: String,
    val email: String,
    val isAdmin: Boolean,
    val uploadAccess: Boolean
)

class GliderBackendException(
    val statusCode: Int,
    override val message: String
) : IOException(message)

class GliderCloudFunctionsClient(
    private val baseUrl: String = AppConfig.functionsBaseUrl,
    private val client: OkHttpClient = OkHttpClient.Builder()
        .connectTimeout(15, TimeUnit.SECONDS)
        .readTimeout(25, TimeUnit.SECONDS)
        .writeTimeout(25, TimeUnit.SECONDS)
        .build()
) {
    private val jsonMediaType = "application/json; charset=utf-8".toMediaType()

    suspend fun checkHealth(): Result<BackendHealthStatus> = withContext(Dispatchers.IO) {
        val url = "${baseUrl.trimEnd('/')}/health"
        try {
            val request = Request.Builder()
                .url(url)
                .get()
                .header("Accept", "application/json")
                .build()
            client.newCall(request).execute().use { response ->
                val raw = response.body?.string().orEmpty()
                if (!response.isSuccessful) {
                    return@withContext Result.success(
                        BackendHealthStatus(
                            checking = false,
                            reachable = false,
                            message = "Health check returned HTTP ${response.code}. Deploy functions/ to enable Glider Mail OTP."
                        )
                    )
                }
                val json = runCatching { JSONObject(raw) }.getOrDefault(JSONObject())
                val smtpOk = json.optBoolean("smtpConfigured", false)
                val hmacOk = json.optBoolean("hmacConfigured", false)
                val msg = when {
                    smtpOk && hmacOk -> "Connected to Glider Mail OTP server."
                    !smtpOk -> "Server reachable, but Glider Mail SMTP secrets are not set yet."
                    else -> "Server reachable, but OTP HMAC secret is missing."
                }
                Result.success(
                    BackendHealthStatus(
                        checking = false,
                        reachable = json.optBoolean("ok", true),
                        smtpConfigured = smtpOk,
                        hmacConfigured = hmacOk,
                        message = msg
                    )
                )
            }
        } catch (e: Exception) {
            Result.success(
                BackendHealthStatus(
                    checking = false,
                    reachable = false,
                    message = "Cannot reach $baseUrl: ${e.localizedMessage ?: "Network error"}"
                )
            )
        }
    }

    suspend fun requestOtp(email: String): Result<OtpRequestResponse> = postJson(
        path = "/requestOtp",
        payload = JSONObject().apply {
            put("email", email.trim().lowercase())
            put("appPackage", BuildConfig.APPLICATION_ID)
        },
        bearerToken = null
    ) { body ->
        OtpRequestResponse(
            sent = body.optBoolean("sent", false),
            expiresInSeconds = body.optInt("expiresInSeconds", 600)
        )
    }

    suspend fun verifyOtp(email: String, otp: String): Result<OtpVerifyResponse> = postJson(
        path = "/verifyOtp",
        payload = JSONObject().apply {
            put("email", email.trim().lowercase())
            put("otp", otp.trim())
        },
        bearerToken = null
    ) { body ->
        val token = body.optString("customToken", "")
        if (token.isBlank()) {
            throw GliderBackendException(502, "Server did not return a Firebase custom token.")
        }
        OtpVerifyResponse(
            customToken = token,
            uid = body.optString("uid", ""),
            email = body.optString("email", email.trim().lowercase()),
            isAdmin = body.optBoolean("isAdmin", false),
            uploadAccess = body.optBoolean("uploadAccess", false)
        )
    }

    suspend fun approveSubmission(
        idToken: String,
        submissionId: String,
        reviewNote: String
    ): Result<String> = postJson(
        path = "/approveSubmission",
        payload = JSONObject().apply {
            put("submissionId", submissionId)
            put("reviewNote", reviewNote)
        },
        bearerToken = idToken
    ) { body ->
        body.optString("appId", submissionId)
    }

    suspend fun rejectSubmission(
        idToken: String,
        submissionId: String,
        reviewNote: String
    ): Result<Unit> = postJson(
        path = "/rejectSubmission",
        payload = JSONObject().apply {
            put("submissionId", submissionId)
            put("reviewNote", reviewNote)
        },
        bearerToken = idToken
    ) { }

    suspend fun setAppPublishState(
        idToken: String,
        appId: String,
        status: String
    ): Result<Unit> = postJson(
        path = "/setAppPublishState",
        payload = JSONObject().apply {
            put("appId", appId)
            put("status", status)
        },
        bearerToken = idToken
    ) { }

    suspend fun setUserStatus(
        idToken: String,
        userId: String,
        status: String
    ): Result<Unit> = postJson(
        path = "/setUserStatus",
        payload = JSONObject().apply {
            put("userId", userId)
            put("status", status)
        },
        bearerToken = idToken
    ) { }

    suspend fun setUserUploadAccess(
        idToken: String,
        userId: String,
        uploadAccess: Boolean
    ): Result<Unit> = postJson(
        path = "/setUserUploadAccess",
        payload = JSONObject().apply {
            put("userId", userId)
            put("uploadAccess", uploadAccess)
        },
        bearerToken = idToken
    ) { }

    suspend fun recordEvent(
        idToken: String,
        eventType: String,
        targetType: String,
        targetId: String,
        summary: String
    ): Result<Unit> = postJson(
        path = "/recordEvent",
        payload = JSONObject().apply {
            put("eventType", eventType)
            put("targetType", targetType)
            put("targetId", targetId)
            put("summary", summary)
        },
        bearerToken = idToken
    ) { }

    private suspend fun <T> postJson(
        path: String,
        payload: JSONObject,
        bearerToken: String?,
        parser: (JSONObject) -> T
    ): Result<T> = withContext(Dispatchers.IO) {
        val url = "${baseUrl.trimEnd('/')}$path"
        try {
            val requestBuilder = Request.Builder()
                .url(url)
                .post(payload.toString().toRequestBody(jsonMediaType))
                .header("Accept", "application/json")
            if (!bearerToken.isNullOrBlank()) {
                requestBuilder.header("Authorization", "Bearer $bearerToken")
            }

            client.newCall(requestBuilder.build()).execute().use { response ->
                val rawBody = response.body?.string().orEmpty()
                val json = try {
                    if (rawBody.isNotBlank()) JSONObject(rawBody) else JSONObject()
                } catch (_: Exception) {
                    JSONObject()
                }

                if (!response.isSuccessful) {
                    val serverError = json.optString("error", "").ifBlank {
                        when (response.code) {
                            404 -> "Cloud Function $path is not deployed at $baseUrl yet."
                            401 -> "Authentication required or verification code rejected."
                            403 -> "Server denied access for this account."
                            429 -> "Too many requests. Please wait and retry."
                            else -> "Backend returned HTTP ${response.code} for $path."
                        }
                    }
                    return@withContext Result.failure(
                        GliderBackendException(response.code, serverError)
                    )
                }

                Result.success(parser(json))
            }
        } catch (e: GliderBackendException) {
            Result.failure(e)
        } catch (e: Exception) {
            val message = e.localizedMessage?.takeIf { it.isNotBlank() }
                ?: "Unable to reach Glider Cloud Functions at $baseUrl."
            Result.failure(GliderBackendException(0, "Network error calling $path: $message"))
        }
    }
}

package com.etrain.tracking.data.location

import com.etrain.tracking.BuildConfig
import com.google.firebase.auth.FirebaseAuth
import kotlinx.coroutines.tasks.await
import okhttp3.MediaType.Companion.toMediaType
import okhttp3.OkHttpClient
import okhttp3.Request
import okhttp3.RequestBody.Companion.toRequestBody
import org.json.JSONObject

/**
 * Cloudflare Worker API (build #24): the Cloud Functions backend cannot
 * deploy on the free Spark plan, so the server is a free Worker.
 * Single base URL: BuildConfig.API_BASE (app/build.gradle.kts).
 * Every call attaches the user's Firebase ID token; the Worker verifies it.
 */
object WorkerApi {
    private val client = OkHttpClient()
    private val jsonMediaType = "application/json; charset=utf-8".toMediaType()

    data class ReportResult(val stored: Boolean, val accepted: Boolean, val error: String? = null)

    suspend fun submitGpsReport(
        trainId: String,
        lat: Double,
        lon: Double,
        speedMps: Double?,
        accuracyM: Double?
    ): ReportResult {
        val token = runCatching {
            FirebaseAuth.getInstance().currentUser?.getIdToken(false)?.await()?.token
        }.getOrNull() ?: return ReportResult(false, false, "not signed in")
        val body = JSONObject().apply {
            put("trainId", trainId)
            put("lat", lat)
            put("lon", lon)
            if (speedMps != null) put("speedMps", speedMps)
            if (accuracyM != null) put("accuracyM", accuracyM)
        }.toString().toRequestBody(jsonMediaType)
        val req = Request.Builder()
            .url("${BuildConfig.API_BASE}/api/gps-report")
            .addHeader("Authorization", "Bearer $token")
            .post(body)
            .build()
        return try {
            client.newCall(req).execute().use { res ->
                val json = runCatching { JSONObject(res.body?.string() ?: "{}") }.getOrNull()
                if (!res.isSuccessful) {
                    return ReportResult(false, false, json?.optString("error") ?: "HTTP ${res.code}")
                }
                // Stored on the server whether accepted or pending (trust is a
                // server-side state, not a delivery failure) — do not retry
                // a stored report, or it would be duplicated.
                ReportResult(true, json?.optBoolean("accepted") == true)
            }
        } catch (e: Exception) {
            ReportResult(false, false, e.message)
        }
    }
}

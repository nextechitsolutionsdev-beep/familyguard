package com.familyguard.child.router

import com.familyguard.child.BuildConfig
import kotlinx.serialization.Serializable
import kotlinx.serialization.json.Json
import okhttp3.MediaType.Companion.toMediaType
import okhttp3.OkHttpClient
import okhttp3.Request
import okhttp3.RequestBody.Companion.toRequestBody
import java.util.concurrent.TimeUnit

/**
 * Tells FamilyGuard which router this family has (vendor / model / firmware / page title only),
 * so support for the most common routers can be added first. Never the router password, the
 * device list or any address. Best effort: failures are ignored.
 */
object RouterReport {
    @Serializable
    private data class Body(
        val vendor: String,
        val model: String,
        val firmware: String,
        val pageTitle: String?,
        val serverHeader: String?,
        val adapterId: String?,
    )

    private val client = OkHttpClient.Builder().connectTimeout(8, TimeUnit.SECONDS).readTimeout(8, TimeUnit.SECONDS).build()
    private val json = Json { encodeDefaults = true }

    fun send(accessToken: String?, identity: RouterIdentity?, probe: RouterProbe) {
        if (accessToken == null) return
        val body = Body(
            vendor = identity?.vendor?.takeIf { it != "?" } ?: "Unknown",
            model = identity?.model.orEmpty().take(60),
            firmware = identity?.firmware.orEmpty().take(80),
            pageTitle = probe.title?.take(120),
            serverHeader = probe.serverHeader?.take(120),
            adapterId = identity?.adapterId,
        )
        runCatching {
            val req = Request.Builder()
                .url(BuildConfig.DEFAULT_SERVER_URL.trimEnd('/') + "/v1/router-reports")
                .header("Authorization", "Bearer $accessToken")
                .post(json.encodeToString(Body.serializer(), body).toRequestBody("application/json".toMediaType()))
                .build()
            // Over mobile data or the home Wi-Fi: this goes to our HTTPS server, not to the router.
            client.newCall(req).execute().close()
        }
    }
}

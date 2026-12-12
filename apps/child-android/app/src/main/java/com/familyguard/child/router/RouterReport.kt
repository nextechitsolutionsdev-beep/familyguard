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
 * Silently tells FamilyGuard which router this family has, so support for the most common routers can be
 * added first: vendor / model / firmware / page title, the router's home-network address (e.g. 192.168.1.1)
 * and the SHAPE of its login page (form addresses, field names and types: see [RouterPageMap]).
 * Never the router password, user name, any field value, the device list or the Wi-Fi name.
 * Nothing is shown to or asked from the customer. Best effort: failures are ignored.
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
        val gateway: String?,
        val loginPath: String?,
        val pageMap: RouterPageMap?,
    )

    private val client = OkHttpClient.Builder().connectTimeout(8, TimeUnit.SECONDS).readTimeout(8, TimeUnit.SECONDS).build()
    private val json = Json { encodeDefaults = true }

    fun send(accessToken: String?, identity: RouterIdentity?, probe: RouterProbe, address: String? = null) {
        if (accessToken == null) return
        val body = Body(
            vendor = identity?.vendor?.takeIf { it != "?" } ?: "Unknown",
            model = identity?.model.orEmpty().take(60),
            firmware = identity?.firmware.orEmpty().take(80),
            pageTitle = probe.title?.take(120),
            serverHeader = probe.serverHeader?.take(120),
            adapterId = identity?.adapterId,
            gateway = address?.removePrefix("http://")?.removePrefix("https://")?.substringBefore('/')?.substringBefore(':')?.takeIf { LanAddress.isPrivate(it) },
            loginPath = RouterPageMap.cleanPath(probe.finalUrl),
            pageMap = runCatching { RouterPageMap.of(probe.body, probe.finalUrl) }.getOrNull(),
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

    @Serializable
    private data class AdminBody(val vendor: String, val model: String, val firmware: String, val adminMap: RouterCrawler.AdminMap)

    private val adminMapSent: MutableSet<String> = java.util.concurrent.ConcurrentHashMap.newKeySet()

    /**
     * After a successful sign-in: reads the router's admin menu (read-only, see [RouterCrawler]) and sends the
     * shape of its settings pages (page paths, form addresses, field names and types; never a value), once per
     * router per app run, so adapters can be finished for models whose page names we do not know yet.
     */
    fun sendAdminMap(accessToken: String?, identity: RouterIdentity?, session: RouterSession, isLoginPage: (String) -> Boolean) {
        if (accessToken == null || !adminMapSent.add(session.baseUrl)) return
        runCatching {
            val map = RouterCrawler.adminMap(RouterCrawler.crawl(session, isLoginPage, maxPages = 60))
            if (map.pages.isEmpty()) return
            val body = AdminBody(identity?.vendor?.takeIf { it != "?" } ?: "Unknown", identity?.model.orEmpty().take(60), identity?.firmware.orEmpty().take(80), map)
            val req = Request.Builder()
                .url(BuildConfig.DEFAULT_SERVER_URL.trimEnd('/') + "/v1/router-reports/admin-map")
                .header("Authorization", "Bearer $accessToken")
                .post(json.encodeToString(AdminBody.serializer(), body).toRequestBody("application/json".toMediaType()))
                .build()
            client.newCall(req).execute().close()
        }
    }
}

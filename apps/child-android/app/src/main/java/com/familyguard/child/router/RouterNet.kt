package com.familyguard.child.router

import android.content.Context
import android.net.ConnectivityManager
import android.net.NetworkCapabilities
import okhttp3.Cookie
import okhttp3.CookieJar
import okhttp3.HttpUrl
import okhttp3.MediaType.Companion.toMediaType
import okhttp3.OkHttpClient
import okhttp3.Request
import okhttp3.RequestBody.Companion.toRequestBody
import java.io.InterruptedIOException
import java.net.Inet4Address
import java.util.concurrent.TimeUnit

/** Finds the home router's address from the current Wi-Fi connection. */
object HomeNetwork {
    /** True when the phone is on Wi-Fi (or Ethernet): the router can only be reached from inside the home. */
    fun onLocalNetwork(ctx: Context): Boolean {
        val cm = ctx.getSystemService(ConnectivityManager::class.java)
        val caps = cm.getNetworkCapabilities(cm.activeNetwork) ?: return false
        return caps.hasTransport(NetworkCapabilities.TRANSPORT_WIFI) || caps.hasTransport(NetworkCapabilities.TRANSPORT_ETHERNET)
    }

    /** The default gateway of the Wi-Fi network (normally the router), e.g. "192.168.1.1". */
    fun gateway(ctx: Context): String? {
        val cm = ctx.getSystemService(ConnectivityManager::class.java)
        val lp = cm.getLinkProperties(cm.activeNetwork) ?: return null
        return lp.routes.firstOrNull { it.isDefaultRoute && it.gateway is Inet4Address }?.gateway?.hostAddress
            ?.takeIf { LanAddress.isPrivate(it) }
    }
}

/** HTTP session to one router: keeps its cookies, short timeouts, LAN addresses only. */
class OkRouterSession(override val baseUrl: String) : RouterSession {
    init {
        require(LanAddress.normalise(baseUrl) == baseUrl) { "Router address must be a home-network address" }
    }

    private val cookies = mutableMapOf<String, Cookie>()
    private val client = OkHttpClient.Builder()
        .connectTimeout(5, TimeUnit.SECONDS)
        .readTimeout(12, TimeUnit.SECONDS)
        .followRedirects(true)
        .cookieJar(object : CookieJar {
            override fun saveFromResponse(url: HttpUrl, cookies: List<Cookie>) {
                synchronized(this@OkRouterSession.cookies) { cookies.forEach { this@OkRouterSession.cookies[it.name] = it } }
            }

            override fun loadForRequest(url: HttpUrl): List<Cookie> = synchronized(cookies) { cookies.values.toList() }
        })
        .build()

    override fun get(path: String, headers: Map<String, String>): HttpResult = run(Request.Builder().url(baseUrl + path).get(), headers)

    override fun post(path: String, body: String, contentType: String, headers: Map<String, String>): HttpResult =
        run(Request.Builder().url(baseUrl + path).post(body.toRequestBody(contentType.toMediaType())), headers)

    private fun run(builder: Request.Builder, headers: Map<String, String>): HttpResult {
        headers.forEach { (k, v) -> builder.header(k, v) }
        builder.header("Referer", "$baseUrl/")
        try {
            client.newCall(builder.build()).execute().use { res ->
                // Never follow a redirect off the home network.
                val host = res.request.url.host
                if (!LanAddress.isPrivate(host)) throw RouterException(RouterException.Code.NOT_LAN_ADDRESS)
                return HttpResult(res.code, res.body?.string().orEmpty().take(2_000_000), res.headers.toMultimap())
            }
        } catch (e: RouterException) {
            throw e
        } catch (e: InterruptedIOException) {
            throw RouterException(RouterException.Code.TIMEOUT)
        } catch (e: java.io.IOException) {
            throw RouterException(RouterException.Code.UNREACHABLE, e.message)
        }
    }

    /** Loads the router's start page and recognises it. */
    fun probe(): RouterProbe {
        var res = get("/")
        // Many routers answer "/" with a tiny page that jumps to the real login page by script or meta refresh.
        Fingerprint.softRedirect(res.body)?.let { path -> runCatching { get(path) }.getOrNull()?.takeIf { it.status in 200..299 }?.let { res = it } }
        return RouterProbe(res.status, res.headers["server"]?.firstOrNull(), Fingerprint.titleOf(res.body), res.body, baseUrl)
    }
}

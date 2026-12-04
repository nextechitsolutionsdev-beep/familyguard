package com.familyguard.child.data

import com.familyguard.child.policy.Policy
import com.familyguard.child.policy.json
import kotlinx.serialization.Serializable
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive
import okhttp3.MediaType.Companion.toMediaType
import okhttp3.OkHttpClient
import okhttp3.Request
import okhttp3.RequestBody.Companion.toRequestBody
import java.io.IOException
import java.util.concurrent.TimeUnit

/** Server error with the backend's machine-readable code (e.g. INVALID_PAIRING_CODE, DEVICE_RETIRED). */
class ApiException(val status: Int, val code: String) : Exception("$status $code")

/** installId: SHA-256 of the Android ID (never the raw value). The server uses it only so one phone gets one free trial. */
@Serializable data class DeviceInfo(val model: String, val manufacturer: String, val osVersion: String, val sdkInt: Int, val appVersion: String, val installId: String? = null)
@Serializable data class EnrollRequest(val pairingCode: String, val mode: String, val device: DeviceInfo, val capabilities: List<String>)
@Serializable data class GoogleEnrollRequest(val credential: String, val mode: String, val device: DeviceInfo, val capabilities: List<String>)
@Serializable data class GoogleClient(val clientId: String)
@Serializable data class AuthOptions(val google: GoogleClient? = null)
@Serializable data class EnrolledChild(val id: String, val name: String)
@Serializable data class EnrollResponse(val deviceId: String, val deviceToken: String, val child: EnrolledChild)
@Serializable data class Heartbeat(
    val policyVersion: Long?,
    val appVersion: String,
    val mode: String,
    val permissions: Map<String, Boolean>,
    val vpnActive: Boolean,
    val capabilities: List<String>,
    val battery: BatteryInfo? = null,
    val uninstallProtection: Boolean? = null,
)
@Serializable data class BatteryInfo(val level: Int, val charging: Boolean)
@Serializable data class HeartbeatResponse(val serverTime: String, val policyVersion: Long)
@Serializable data class InstalledApp(
    val packageName: String,
    val label: String,
    val isSystem: Boolean,
    /** essential | important | system (see AppCatalog.kindOf). */
    val kind: String = "important",
    val iconHash: String? = null,
)
@Serializable data class AppsResponse(val count: Int = 0, val newApps: Int = 0, val missingIcons: List<String> = emptyList())
@Serializable data class IconUpload(val hash: String, val png: String)
@Serializable data class IconsRequest(val icons: List<IconUpload>)
@Serializable data class AppsRequest(val apps: List<InstalledApp>)
@Serializable data class AppUsage(val packageName: String, val foregroundSeconds: Long, val launches: Int, val blockedAttempts: Int)
@Serializable data class DataUsage(val packageName: String, val network: String, val rxBytes: Long, val txBytes: Long)
@Serializable data class WebBlock(val domain: String, val count: Int)
@Serializable data class UsageDay(val localDate: String, val apps: List<AppUsage>, val data: List<DataUsage>, val web: List<WebBlock> = emptyList())
@Serializable data class UsageRequest(val days: List<UsageDay>)
@Serializable data class EventsRequest(val events: List<PendingEvent>)

sealed interface PolicyFetch {
    data object NotModified : PolicyFetch
    data class Updated(val policy: Policy, val etag: String?) : PolicyFetch
}

/** Where to reach the server and how to authenticate (implemented by [Prefs]; plain objects in tests). */
interface Credentials {
    val serverUrl: String?
    val deviceToken: String?
}

/** Talks to the FamilyGuard backend's device API. All calls are blocking: run them on Dispatchers.IO. */
class ApiClient(private val prefs: Credentials, quick: Boolean = false) {
    // "quick" = short timeouts for last-second messages (phone shutting down, admin switched off).
    private val http = OkHttpClient.Builder()
        .connectTimeout(if (quick) 3L else 10L, TimeUnit.SECONDS)
        .readTimeout(if (quick) 3L else 20L, TimeUnit.SECONDS)
        .writeTimeout(if (quick) 3L else 20L, TimeUnit.SECONDS)
        .build()
    private val jsonType = "application/json; charset=utf-8".toMediaType()

    fun enroll(serverUrl: String, req: EnrollRequest): EnrollResponse {
        val body = json.encodeToString(EnrollRequest.serializer(), req).toRequestBody(jsonType)
        val request = Request.Builder().url("${normalize(serverUrl)}/device/v1/enroll").post(body).build()
        return json.decodeFromString(EnrollResponse.serializer(), execute(request))
    }

    /** Child signs in with their own Google account (registered by the parent on the child's profile). */
    fun enrollWithGoogle(serverUrl: String, req: GoogleEnrollRequest): EnrollResponse {
        val body = json.encodeToString(GoogleEnrollRequest.serializer(), req).toRequestBody(jsonType)
        val request = Request.Builder().url("${normalize(serverUrl)}/device/v1/enroll/google").post(body).build()
        return json.decodeFromString(EnrollResponse.serializer(), execute(request))
    }

    /** Which sign-in methods the server offers (the Google client ID is public). */
    fun authOptions(serverUrl: String): AuthOptions =
        json.decodeFromString(AuthOptions.serializer(), execute(Request.Builder().url("${normalize(serverUrl)}/v1/auth/options").get().build()))

    fun fetchPolicy(etag: String?): PolicyFetch {
        val builder = authed("/device/v1/policy").get()
        if (etag != null) builder.header("If-None-Match", etag)
        http.newCall(builder.build()).execute().use { res ->
            if (res.code == 304) return PolicyFetch.NotModified
            val text = res.body?.string().orEmpty()
            if (!res.isSuccessful) throw toApiException(res.code, text)
            return PolicyFetch.Updated(json.decodeFromString(Policy.serializer(), text), res.header("ETag"))
        }
    }

    fun heartbeat(hb: Heartbeat): HeartbeatResponse =
        json.decodeFromString(HeartbeatResponse.serializer(), post("/device/v1/heartbeat", json.encodeToString(Heartbeat.serializer(), hb)))

    fun putApps(apps: List<InstalledApp>): AppsResponse {
        val body = json.encodeToString(AppsRequest.serializer(), AppsRequest(apps)).toRequestBody(jsonType)
        return json.decodeFromString(AppsResponse.serializer(), execute(authed("/device/v1/apps").put(body).build()))
    }

    fun putIcons(icons: List<IconUpload>) {
        val body = json.encodeToString(IconsRequest.serializer(), IconsRequest(icons)).toRequestBody(jsonType)
        execute(authed("/device/v1/icons").put(body).build())
    }

    fun postUsage(days: List<UsageDay>) {
        post("/device/v1/usage", json.encodeToString(UsageRequest.serializer(), UsageRequest(days)))
    }

    fun postEvents(events: List<PendingEvent>) {
        post("/device/v1/events", json.encodeToString(EventsRequest.serializer(), EventsRequest(events)))
    }

    private fun post(path: String, body: String): String = execute(authed(path).post(body.toRequestBody(jsonType)).build())

    private fun authed(path: String): Request.Builder {
        val base = prefs.serverUrl ?: throw ApiException(0, "NOT_ENROLLED")
        val token = prefs.deviceToken ?: throw ApiException(0, "NOT_ENROLLED")
        return Request.Builder().url("${normalize(base)}$path").header("Authorization", "Device $token")
    }

    private fun execute(request: Request): String {
        http.newCall(request).execute().use { res ->
            val text = res.body?.string().orEmpty()
            if (!res.isSuccessful) throw toApiException(res.code, text)
            return text
        }
    }

    private fun toApiException(status: Int, body: String): ApiException {
        val code = runCatching {
            json.parseToJsonElement(body).jsonObject["error"]!!.jsonObject["code"]!!.jsonPrimitive.content
        }.getOrDefault("HTTP_$status")
        return ApiException(status, code)
    }

    companion object {
        /** "192.168.1.5:8080" -> "http://192.168.1.5:8080" (no trailing slash). */
        fun normalize(url: String): String {
            var u = url.trim().trimEnd('/')
            if (!u.startsWith("http://") && !u.startsWith("https://")) u = "http://$u"
            return u
        }

        fun isNetworkError(e: Throwable) = e is IOException
    }
}

@Suppress("unused")
private val emptyPayload = JsonObject(emptyMap())

/** SHA-256 (hex) of this phone's Android ID; null if the phone does not provide one. */
fun installId(ctx: android.content.Context): String? {
    val raw = android.provider.Settings.Secure.getString(ctx.contentResolver, android.provider.Settings.Secure.ANDROID_ID) ?: return null
    if (raw.isBlank()) return null
    return java.security.MessageDigest.getInstance("SHA-256").digest("familyguard:$raw".toByteArray()).joinToString("") { "%02x".format(it) }
}

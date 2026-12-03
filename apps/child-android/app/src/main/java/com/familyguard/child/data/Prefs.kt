package com.familyguard.child.data

import android.content.Context
import com.familyguard.child.policy.Policy
import com.familyguard.child.policy.json
import kotlinx.serialization.Serializable
import kotlinx.serialization.builtins.ListSerializer
import kotlinx.serialization.builtins.MapSerializer
import kotlinx.serialization.builtins.serializer
import kotlinx.serialization.json.JsonObject

/** Events waiting to be sent to the server (kept if the phone is offline). */
@Serializable
data class PendingEvent(val type: String, val occurredAt: String, val payload: JsonObject = JsonObject(emptyMap()))

/**
 * Small persistent store (SharedPreferences, private to this app).
 * TODO(P5): encrypt the device token with an Android Keystore key.
 */
class Prefs(context: Context) : Credentials {
    private val sp = context.applicationContext.getSharedPreferences("familyguard", Context.MODE_PRIVATE)

    var language: String
        get() = sp.getString("language", "ar") ?: "ar"
        set(v) = sp.edit().putString("language", v).apply()
    var languageChosen: Boolean
        get() = sp.getBoolean("languageChosen", false)
        set(v) = sp.edit().putBoolean("languageChosen", v).apply()
    var welcomeSeen: Boolean
        get() = sp.getBoolean("welcomeSeen", false)
        set(v) = sp.edit().putBoolean("welcomeSeen", v).apply()

    override var serverUrl: String?
        get() = sp.getString("serverUrl", null)
        set(v) = sp.edit().putString("serverUrl", v).apply()
    override val deviceToken: String? get() = sp.getString("deviceToken", null)
    val childName: String? get() = sp.getString("childName", null)
    val isEnrolled: Boolean get() = deviceToken != null && serverUrl != null

    fun saveEnrollment(serverUrl: String, deviceToken: String, childName: String) {
        sp.edit().putString("serverUrl", serverUrl).putString("deviceToken", deviceToken).putString("childName", childName)
            .remove("policy").remove("policyEtag").apply()
    }

    /** Called when the parent removes this phone: forget the link and the rules. */
    fun clearEnrollment() {
        sp.edit().remove("deviceToken").remove("childName").remove("policy").remove("policyEtag").remove("events")
            .putBoolean("wasUnlinked", true).apply()
    }

    /** "parent" (dashboard in the app), "child" (protected phone) or null (not chosen yet). */
    var role: String?
        get() = sp.getString("role", null)
        set(v) = sp.edit().putString("role", v).apply()

    /** The parent asked to remove FamilyGuard from this phone. */
    var uninstallRequested: Boolean
        get() = sp.getBoolean("uninstallRequested", false)
        set(v) = sp.edit().putBoolean("uninstallRequested", v).apply()

    var wasUnlinked: Boolean
        get() = sp.getBoolean("wasUnlinked", false)
        set(v) = sp.edit().putBoolean("wasUnlinked", v).apply()

    var policy: Policy?
        get() = sp.getString("policy", null)?.let { runCatching { json.decodeFromString(Policy.serializer(), it) }.getOrNull() }
        set(v) = sp.edit().putString("policy", v?.let { json.encodeToString(Policy.serializer(), it) }).apply()
    var policyEtag: String?
        get() = sp.getString("policyEtag", null)
        set(v) = sp.edit().putString("policyEtag", v).apply()
    var lastSyncAt: Long
        get() = sp.getLong("lastSyncAt", 0)
        set(v) = sp.edit().putLong("lastSyncAt", v).apply()

    /** Blocked-attempt counters for one local day: date -> (package -> count). */
    fun blockedCounts(date: String): Map<String, Int> {
        val raw = sp.getString("blocked_$date", null) ?: return emptyMap()
        return runCatching { json.decodeFromString(MapSerializer(String.serializer(), Int.serializer()), raw) }.getOrDefault(emptyMap())
    }

    /** Blocked website attempts for one local day: domain -> count (only blocked sites, never normal browsing). */
    @Synchronized
    fun webBlockedCounts(date: String): Map<String, Int> {
        val raw = sp.getString("web_$date", null) ?: return emptyMap()
        return runCatching { json.decodeFromString(MapSerializer(String.serializer(), Int.serializer()), raw) }.getOrDefault(emptyMap())
    }

    @Synchronized
    fun incrementWebBlocked(date: String, domain: String) {
        if (!Regex("^[a-z0-9.-]{1,253}$").matches(domain)) return
        val map = webBlockedCounts(date).toMutableMap()
        if (map.size >= 1500 && domain !in map) return
        map[domain] = (map[domain] ?: 0) + 1
        sp.edit().putString("web_$date", json.encodeToString(MapSerializer(String.serializer(), Int.serializer()), map)).apply()
    }

    fun incrementBlocked(date: String, pkg: String) {
        val map = blockedCounts(date).toMutableMap()
        map[pkg] = (map[pkg] ?: 0) + 1
        sp.edit().putString("blocked_$date", json.encodeToString(MapSerializer(String.serializer(), Int.serializer()), map)).apply()
    }

    /** Epoch millis of the last boot we reported (see DeviceHealth.noteBootIfNew). */
    var lastBootEpoch: Long
        get() = sp.getLong("lastBootEpoch", 0)
        set(v) = sp.edit().putLong("lastBootEpoch", v).apply()

    var quotaNotifiedDate: String?
        get() = sp.getString("quotaNotifiedDate", null)
        set(v) = sp.edit().putString("quotaNotifiedDate", v).apply()

    private val eventsSerializer = ListSerializer(PendingEvent.serializer())

    @Synchronized
    fun addEvent(event: PendingEvent) {
        val list = pendingEvents().toMutableList()
        list.add(event)
        // Keep at most 200 events while offline.
        val trimmed = list.takeLast(200)
        sp.edit().putString("events", json.encodeToString(eventsSerializer, trimmed)).apply()
    }

    @Synchronized
    fun pendingEvents(): List<PendingEvent> =
        sp.getString("events", null)?.let { runCatching { json.decodeFromString(eventsSerializer, it) }.getOrNull() } ?: emptyList()

    @Synchronized
    fun removeEvents(count: Int) {
        val rest = pendingEvents().drop(count)
        sp.edit().putString("events", json.encodeToString(eventsSerializer, rest)).apply()
    }
}

package com.familyguard.child.policy

import kotlinx.serialization.Serializable
import kotlinx.serialization.json.Json

/**
 * The policy document produced by the backend (see apps/backend/src/policy/policy.service.ts).
 * Unknown fields are ignored so newer servers don't break older apps.
 */
@Serializable
data class Policy(
    val schemaVersion: Int = 1,
    val version: Long,
    val childId: String,
    val timezone: String = "Africa/Cairo",
    val generatedAt: String? = null,
    val device: PauseState = PauseState(),
    val internet: InternetPolicy = InternetPolicy(),
    val blockNewApps: Boolean = false,
    val apps: List<AppRule> = emptyList(),
    val web: WebPolicy = WebPolicy(),
)

/** Website filtering rules (enforced by the DNS filter inside the local VPN). */
@Serializable
data class WebPolicy(
    val adultFilter: Boolean = false,
    val safeSearch: Boolean = false,
    val blockedDomains: List<String> = emptyList(),
    val allowedDomains: List<String> = emptyList(),
) {
    /** The filter only runs (and the VPN key icon only shows) when something is switched on. */
    val isActive: Boolean get() = adultFilter || safeSearch || blockedDomains.isNotEmpty()
}

@Serializable
data class PauseState(val paused: Boolean = false, val pausedUntil: String? = null)

@Serializable
data class InternetPolicy(val paused: Boolean = false, val pausedUntil: String? = null, val dailyQuotaMb: Int? = null)

@Serializable
data class AppRule(val packageName: String, val action: String, val dailyLimitMinutes: Int? = null)

object Rules {
    const val BLOCK = "block"
    const val LIMIT = "limit"
    const val ALWAYS_ALLOW = "always_allow"
}

val json = Json {
    ignoreUnknownKeys = true
    explicitNulls = false
    encodeDefaults = true
}

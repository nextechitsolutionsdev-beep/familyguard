package com.familyguard.child.data

import java.net.URI
import java.net.URLDecoder

/** What the parent dashboard's pairing QR code contains. */
data class PairingInfo(val server: String, val code: String)

/**
 * Parses `familyguard://pair?s=<url-encoded server>&c=<code>`.
 * Returns null for anything else, so random QR codes or malicious links are ignored.
 * Pure Kotlin (no Android classes) so it is unit-tested on the JVM.
 */
object PairingLink {
    private val CODE = Regex("^[A-Z2-9]{8}$")

    fun parse(raw: String?): PairingInfo? {
        if (raw.isNullOrBlank()) return null
        val uri = runCatching { URI(raw.trim()) }.getOrNull() ?: return null
        if (!uri.scheme.equals("familyguard", ignoreCase = true) || !uri.host.equals("pair", ignoreCase = true)) return null
        val params = (uri.rawQuery ?: return null).split('&').mapNotNull {
            val i = it.indexOf('=')
            if (i <= 0) null else it.substring(0, i) to URLDecoder.decode(it.substring(i + 1), "UTF-8")
        }.toMap()
        val server = params["s"]?.trim()?.trimEnd('/') ?: return null
        val code = params["c"]?.uppercase()?.replace(Regex("[^A-Z0-9]"), "") ?: return null
        val serverUri = runCatching { URI(server) }.getOrNull() ?: return null
        if (serverUri.scheme !in setOf("http", "https") || serverUri.host.isNullOrBlank()) return null
        if (!CODE.matches(code)) return null
        return PairingInfo(server, code)
    }
}

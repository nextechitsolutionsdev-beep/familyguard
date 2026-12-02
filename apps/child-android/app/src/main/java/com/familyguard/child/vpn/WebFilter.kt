package com.familyguard.child.vpn

import com.familyguard.child.policy.WebPolicy

/** What to do with one DNS lookup. */
sealed interface WebDecision {
    /** Parent's own block list. */
    data object BlockedByParent : WebDecision

    /** Rewrite to the search engine's "safe" address (Google SafeSearch, YouTube Restricted Mode...). */
    data class SafeSearch(val target: String) : WebDecision

    /** Ask a public resolver. [familyFilter] = use the adult/malware-filtering resolver. */
    data class Forward(val familyFilter: Boolean) : WebDecision
}

/**
 * Decides per website name. Order: parent's block list > safe search > parent's allow list > adult filter.
 * A rule for "example.com" also covers "www.example.com", "m.example.com", etc.
 * Pure Kotlin, unit-tested.
 */
class WebFilter(private val policy: WebPolicy) {
    private val blocked = policy.blockedDomains.toHashSet()
    private val allowed = policy.allowedDomains.toHashSet()

    fun decide(name: String): WebDecision {
        val host = name.lowercase().trimEnd('.')
        if (matches(host, blocked)) return WebDecision.BlockedByParent
        if (policy.safeSearch) safeSearchTarget(host)?.let { return WebDecision.SafeSearch(it) }
        if (matches(host, allowed)) return WebDecision.Forward(familyFilter = false)
        return WebDecision.Forward(familyFilter = policy.adultFilter)
    }

    private fun matches(host: String, set: Set<String>): Boolean {
        if (set.isEmpty()) return false
        var h = host
        while (true) {
            if (h in set) return true
            val dot = h.indexOf('.')
            if (dot < 0) return false
            h = h.substring(dot + 1)
        }
    }

    companion object {
        private val GOOGLE = Regex("^(www\\.)?google\\.[a-z]{2,3}(\\.[a-z]{2})?$")
        private val YOUTUBE = setOf(
            "www.youtube.com", "m.youtube.com", "youtube.com", "youtubei.googleapis.com",
            "youtube.googleapis.com", "www.youtube-nocookie.com",
        )

        /** Official "safe" hostnames published by Google, YouTube, Bing and DuckDuckGo for network-level enforcement. */
        fun safeSearchTarget(host: String): String? = when {
            GOOGLE.matches(host) -> "forcesafesearch.google.com"
            host in YOUTUBE -> "restrict.youtube.com"
            host == "www.bing.com" || host == "bing.com" -> "strict.bing.com"
            host == "duckduckgo.com" || host == "www.duckduckgo.com" -> "safe.duckduckgo.com"
            else -> null
        }
    }
}

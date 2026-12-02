package com.familyguard.child.policy

/** One app-usage event, mirroring android.app.usage.UsageEvents.Event (kept pure for unit tests). */
data class UsageEvent(val packageName: String, val type: Int, val timeMs: Long)

data class AppTotals(val foregroundMs: Long, val launches: Int) {
    val foregroundSeconds: Long get() = foregroundMs / 1000
}

object UsageMath {
    // Values of UsageEvents.Event constants.
    const val ACTIVITY_RESUMED = 1
    const val ACTIVITY_PAUSED = 2
    const val SCREEN_NON_INTERACTIVE = 16
    const val ACTIVITY_STOPPED = 23
    const val DEVICE_SHUTDOWN = 26

    /**
     * Turns a time-ordered event list into foreground time and launch counts per app,
     * clipped to [windowStart, windowEnd]. Sessions still open at the end are counted until windowEnd.
     */
    fun foregroundTotals(events: List<UsageEvent>, windowStart: Long, windowEnd: Long): Map<String, AppTotals> {
        val open = HashMap<String, Long>()
        val time = HashMap<String, Long>()
        val launches = HashMap<String, Int>()
        var lastForeground: String? = null

        fun close(pkg: String, at: Long) {
            val start = open.remove(pkg) ?: return
            val end = at.coerceAtMost(windowEnd)
            if (end > start) time[pkg] = (time[pkg] ?: 0L) + (end - start)
        }

        for (e in events.sortedBy { it.timeMs }) {
            when (e.type) {
                ACTIVITY_RESUMED -> {
                    // Only one app is in the foreground: close any other open session.
                    for (other in open.keys.toList()) if (other != e.packageName) close(other, e.timeMs)
                    if (e.packageName !in open) open[e.packageName] = maxOf(e.timeMs, windowStart)
                    if (lastForeground != e.packageName) launches[e.packageName] = (launches[e.packageName] ?: 0) + 1
                    lastForeground = e.packageName
                }
                ACTIVITY_PAUSED, ACTIVITY_STOPPED -> close(e.packageName, e.timeMs)
                SCREEN_NON_INTERACTIVE, DEVICE_SHUTDOWN -> {
                    for (pkg in open.keys.toList()) close(pkg, e.timeMs)
                    lastForeground = null
                }
            }
        }
        for (pkg in open.keys.toList()) close(pkg, windowEnd)

        return (time.keys + launches.keys).associateWith { AppTotals(time[it] ?: 0L, launches[it] ?: 0) }
    }

    /** The package currently in the foreground according to the events, or null if unknown/screen off. */
    fun currentForeground(events: List<UsageEvent>, previous: String?): String? {
        var current = previous
        for (e in events.sortedBy { it.timeMs }) {
            when (e.type) {
                ACTIVITY_RESUMED -> current = e.packageName
                SCREEN_NON_INTERACTIVE, DEVICE_SHUTDOWN -> current = null
            }
        }
        return current
    }

    /** Package-name format accepted by the backend. */
    private val PACKAGE = Regex("^[a-zA-Z][a-zA-Z0-9_]*(\\.[a-zA-Z0-9_]+)+$")
    fun isValidPackage(name: String): Boolean = name.length <= 255 && PACKAGE.matches(name)
}

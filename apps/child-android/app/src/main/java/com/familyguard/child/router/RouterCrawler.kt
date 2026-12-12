package com.familyguard.child.router

import kotlinx.serialization.Serializable

/**
 * Reads the router's own admin menu to find its settings pages (read-only, pure Kotlin, unit-tested).
 * Only plain pages are opened (.htm/.html/.asp/.php, never /boafrm/ or .cgi handlers), and anything whose
 * name sounds like an action (reboot, reset, logout, upgrade, ...) is skipped, so crawling never changes
 * anything on the router. Used to find a page an adapter needs when its name differs between firmwares,
 * and to send the SHAPE of the admin pages (names only, never values) with the silent router report.
 */
object RouterCrawler {
    @Serializable
    data class Page(val path: String, val forms: List<RouterPageMap.Form>)

    @Serializable
    data class AdminMap(val pages: List<Page>)

    val starts = listOf("/", "/index.htm", "/home.htm", "/menu.htm", "/top.htm", "/left.htm", "/status.htm", "/index.html", "/index.asp")

    private val danger = Regex(
        "logout|logoff|signout|reboot|restart|reset|factory|default|upgrade|firmware|fota|restore|backup|update|" +
            "apply|save|delete|remove|clear|diag|ping|trace|wps|formreboot|boafrm|goform|\\.cgi",
        RegexOption.IGNORE_CASE,
    )

    fun safeToOpen(path: String): Boolean =
        path.startsWith("/") && !danger.containsMatchIn(path) &&
            (path == "/" || Regex("""\.(htm|html|asp|php)$""", RegexOption.IGNORE_CASE).containsMatchIn(path))

    /**
     * Opens up to [maxPages] pages, breadth first, and stops as soon as [stopWhen] accepts one.
     * Returns every page read (path to body); a page that bounces to the login form ends the crawl.
     */
    fun crawl(
        session: RouterSession,
        isLoginPage: (String) -> Boolean,
        maxPages: Int = 60,
        extraStarts: List<String> = emptyList(),
        stopWhen: (path: String, body: String) -> Boolean = { _, _ -> false },
    ): LinkedHashMap<String, String> {
        val seen = LinkedHashMap<String, String>()
        val queue = ArrayDeque((extraStarts + starts).distinct())
        val tried = HashSet<String>()
        while (queue.isNotEmpty() && tried.size < maxPages) {
            val path = queue.removeFirst()
            if (!tried.add(path) || !safeToOpen(path)) continue
            val res = runCatching { session.get(path) }.getOrNull() ?: continue
            if (res.status != 200) continue
            if (isLoginPage(res.body) && path != "/") break
            seen[path] = res.body
            if (stopWhen(path, res.body)) break
            RouterPageMap.of(res.body).paths.filter { it !in tried && safeToOpen(it) }.forEach(queue::addLast)
        }
        return seen
    }

    /** Shape of the admin pages read by [crawl]: page paths and their forms (field names and types only). */
    fun adminMap(pages: Map<String, String>): AdminMap =
        AdminMap(pages.entries.take(80).map { (path, body) -> Page(path, RouterPageMap.of(body).forms) })
}

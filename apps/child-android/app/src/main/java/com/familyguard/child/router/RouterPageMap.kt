package com.familyguard.child.router

import kotlinx.serialization.Serializable

/**
 * The SHAPE of a router's web page, sent with the router report so an adapter can be written for models
 * we do not support yet: form addresses, field NAMES and TYPES, and the page paths it loads.
 * Never a field value (so no password, user name, token or network name can leave the phone), never text.
 * Pure Kotlin, unit-tested.
 */
@Serializable
data class RouterPageMap(val forms: List<Form>, val paths: List<String>) {
    @Serializable
    data class Form(val action: String, val method: String, val fields: List<Field>)

    @Serializable
    data class Field(val name: String, val type: String)

    companion object {
        private val formRe = Regex("""<form\b([^>]*)>(.*?)(?:</form>|$)""", setOf(RegexOption.IGNORE_CASE, RegexOption.DOT_MATCHES_ALL))
        private val fieldRe = Regex("""<(input|select|textarea)\b([^>]*)>""", RegexOption.IGNORE_CASE)
        private val pathRe = Regex("""\b(?:src|href|action)\s*=\s*["']?([^"'\s>]+)""", RegexOption.IGNORE_CASE)
        private val scriptPathRe = Regex("""["'](/?(?:[\w.-]+/)*[\w.-]+\.(?:htm|html|asp|cgi|php|js|json|xml|lua|cgi\?[\w=&]*))["']""", RegexOption.IGNORE_CASE)
        private val safeName = Regex("""^[\w.:\[\]-]{1,60}$""")

        /** Only paths on the router itself; query strings are dropped (they can carry session tokens). */
        fun cleanPath(raw: String): String? {
            var p = HtmlForms.decode(raw.trim())
            if (p.startsWith("javascript:", true) || p.startsWith("data:", true) || p.startsWith("mailto:", true) || p.startsWith("#")) return null
            val abs = Regex("""^https?://([^/]+)(/.*)?$""", RegexOption.IGNORE_CASE).find(p)
            if (abs != null) {
                val host = abs.groupValues[1].substringBefore(':')
                if (!LanAddress.isPrivate(host)) return null
                p = abs.groupValues[2].ifEmpty { "/" }
            }
            p = p.substringBefore('?').substringBefore('#').substringBefore(';')
            if (p.isEmpty() || p.length > 200 || !p.all { it.isLetterOrDigit() || it in "/._-~" }) return null
            return if (p.startsWith("/")) p else "/$p"
        }

        fun of(html: String, finalUrl: String? = null): RouterPageMap {
            val page = html.take(200_000)
            val forms = formRe.findAll(page).take(6).map { f ->
                val a = HtmlForms.attrs(f.groupValues[1])
                val fields = fieldRe.findAll(f.groupValues[2]).mapNotNull { m ->
                    val at = HtmlForms.attrs(m.groupValues[2])
                    val name = (at["name"] ?: at["id"])?.takeIf { safeName.matches(it) } ?: return@mapNotNull null
                    val type = if (m.groupValues[1].equals("input", true)) (at["type"] ?: "text").lowercase().take(20) else m.groupValues[1].lowercase()
                    Field(name, type)
                }.distinct().take(40).toList()
                Form(a["action"]?.let(::cleanPath) ?: "", (a["method"] ?: "get").lowercase().take(10), fields)
            }.toList()
            val paths = LinkedHashSet<String>()
            finalUrl?.let(::cleanPath)?.let(paths::add)
            (pathRe.findAll(page).map { it.groupValues[1] } + scriptPathRe.findAll(page).map { it.groupValues[1] })
                .mapNotNull(::cleanPath).forEach { if (paths.size < 60) paths += it }
            return RouterPageMap(forms, paths.toList())
        }
    }
}

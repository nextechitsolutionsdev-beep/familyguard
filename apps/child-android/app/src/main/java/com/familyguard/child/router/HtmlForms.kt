package com.familyguard.child.router

import java.net.URLEncoder

/**
 * Minimal HTML form reader for router admin pages (pure Kotlin, unit-tested).
 * Used to "replay" a router's own settings form: read every current value, change only the field we
 * need, and post the form back exactly like the router's page would.
 */
data class HtmlForm(val action: String, val method: String, val fields: LinkedHashMap<String, String>, val raw: String) {
    fun with(changes: Map<String, String>): LinkedHashMap<String, String> = LinkedHashMap(fields).apply { putAll(changes) }
}

object HtmlForms {
    private val formRe = Regex("""<form\b([^>]*)>(.*?)</form>""", setOf(RegexOption.IGNORE_CASE, RegexOption.DOT_MATCHES_ALL))
    private val inputRe = Regex("""<input\b([^>]*)>""", RegexOption.IGNORE_CASE)
    private val selectRe = Regex("""<select\b([^>]*)>(.*?)</select>""", setOf(RegexOption.IGNORE_CASE, RegexOption.DOT_MATCHES_ALL))
    private val optionRe = Regex("""<option\b([^>]*)>([^<]*)""", RegexOption.IGNORE_CASE)
    private val textareaRe = Regex("""<textarea\b([^>]*)>(.*?)</textarea>""", setOf(RegexOption.IGNORE_CASE, RegexOption.DOT_MATCHES_ALL))
    private val attrRe = Regex("""([a-zA-Z_:-]+)\s*=\s*(?:"([^"]*)"|'([^']*)'|([^\s>]+))""")
    private val boolAttrRe = Regex("""(?:^|\s)(checked|selected|disabled)(?=\s|/|$)""", RegexOption.IGNORE_CASE)

    fun attrs(tag: String): Map<String, String> {
        val m = LinkedHashMap<String, String>()
        attrRe.findAll(tag).forEach { a -> m[a.groupValues[1].lowercase()] = decode(a.groupValues[2].ifEmpty { a.groupValues[3].ifEmpty { a.groupValues[4] } }) }
        boolAttrRe.findAll(tag).forEach { m.putIfAbsent(it.groupValues[1].lowercase(), "") }
        return m
    }

    fun parse(html: String): List<HtmlForm> = formRe.findAll(html).map { f ->
        val fa = attrs(f.groupValues[1])
        val body = f.groupValues[2]
        val fields = LinkedHashMap<String, String>()
        inputRe.findAll(body).forEach { i ->
            val a = attrs(i.groupValues[1])
            val name = a["name"] ?: return@forEach
            if ("disabled" in a) return@forEach
            when ((a["type"] ?: "text").lowercase()) {
                "checkbox", "radio" -> if ("checked" in a) fields[name] = a["value"] ?: "on"
                "submit", "button", "image", "reset", "file" -> Unit
                else -> fields[name] = a["value"] ?: ""
            }
        }
        selectRe.findAll(body).forEach { s ->
            val a = attrs(s.groupValues[1])
            val name = a["name"] ?: return@forEach
            if ("disabled" in a) return@forEach
            val options = optionRe.findAll(s.groupValues[2]).map { o -> attrs(o.groupValues[1]) to o.groupValues[2].trim() }.toList()
            val chosen = options.firstOrNull { "selected" in it.first } ?: options.firstOrNull()
            if (chosen != null) fields[name] = chosen.first["value"] ?: chosen.second
        }
        textareaRe.findAll(body).forEach { t -> attrs(t.groupValues[1])["name"]?.let { fields[it] = decode(t.groupValues[2]) } }
        HtmlForm(fa["action"] ?: "", (fa["method"] ?: "get").lowercase(), fields, f.value)
    }.toList()

    /** The form whose action contains [actionPart] (e.g. "formWlanSetup"), if any. */
    fun find(html: String, actionPart: String): HtmlForm? = parse(html).firstOrNull { it.action.contains(actionPart, ignoreCase = true) }

    fun encode(fields: Map<String, String>): String =
        fields.entries.joinToString("&") { (k, v) -> URLEncoder.encode(k, "UTF-8") + "=" + URLEncoder.encode(v, "UTF-8") }

    fun decode(s: String): String = s.replace("&quot;", "\"").replace("&#39;", "'").replace("&lt;", "<").replace("&gt;", ">").replace("&nbsp;", " ").replace("&amp;", "&")

    /** Text of every table row, cell by cell (tags removed), for reading device lists. */
    fun tableRows(html: String): List<List<String>> =
        Regex("""<tr\b[^>]*>(.*?)</tr>""", setOf(RegexOption.IGNORE_CASE, RegexOption.DOT_MATCHES_ALL)).findAll(html).map { row ->
            Regex("""<t[dh]\b[^>]*>(.*?)</t[dh]>""", setOf(RegexOption.IGNORE_CASE, RegexOption.DOT_MATCHES_ALL)).findAll(row.groupValues[1])
                .map { decode(it.groupValues[1].replace(Regex("<[^>]+>"), " ")).replace(Regex("\\s+"), " ").trim() }.toList()
        }.filter { it.isNotEmpty() }.toList()
}

package com.familyguard.child.router

import javax.crypto.Mac
import javax.crypto.spec.SecretKeySpec

/**
 * Routers built on Realtek's "Boa" web server (admin forms under /boafrm/...): D-Link DWR-M920 (4G),
 * many D-Link DIR / DWR and TOTOLINK / Netis / Tenda-OEM models.
 *
 * Every change is made the way the router's own page makes it: read the page's form, change only our
 * field, post it back, then read the page again and report success only if the router really changed.
 * Page names differ between firmware versions, so each operation tries the known names in order.
 */
object RealtekBoaAdapter : RouterAdapter {
    override val id = "realtek-boa"
    override val defaultUsername = "admin"
    override val features = setOf(
        RouterFeature.DEVICES, RouterFeature.BLOCK, RouterFeature.WIFI, RouterFeature.WIFI_HIDE, RouterFeature.REBOOT,
    )

    private val devicePages = listOf("/dhcptbl.htm", "/wlstatbl.htm?wlan_id=0", "/wlstatbl.htm", "/wlstatbl.htm?wlan_id=1", "/lan_dhcp_list.htm", "/status.htm")
    private val wifiPages = listOf("/wlbasic.htm", "/wlbasic.htm?wlan_id=0", "/wifi_basic.htm", "/wlan_basic.htm")
    private val securityPages = listOf("/wlwpa.htm", "/wlwpa.htm?wlan_id=0", "/wlsecurity.htm", "/wifi_security.htm")
    private val aclPages = listOf("/wlactrl.htm", "/wlactrl.htm?wlan_id=0", "/wlan_acl.htm")
    private val macFilterPages = listOf("/macfilter.htm", "/mac_filter.htm", "/fw_macfilter.htm", "/firewall_mac.htm", "/macfilter.asp", "/fw_mac.htm")
    private val rebootPages = listOf("/reboot.htm", "/restart.htm", "/saveconf.htm", "/system_reboot.htm")

    override fun recognise(probe: RouterProbe): RouterIdentity? {
        val text = (probe.title.orEmpty() + " " + probe.body.take(30_000)).lowercase()
        val boa = text.contains("/boafrm/") || probe.serverHeader?.contains("boa", ignoreCase = true) == true
        val dwr = Regex("""\bDWR-M?\d{3,4}[A-Z]?\b""", RegexOption.IGNORE_CASE).find(probe.title.orEmpty() + " " + probe.body.take(30_000))?.value?.uppercase()
        if (!boa && dwr == null) return null
        val guess = Fingerprint.guess(probe)
        return RouterIdentity(guess?.vendor?.takeIf { it != "?" } ?: if (dwr != null) "D-Link" else "Router", dwr ?: guess?.model, null, id)
    }

    // ---------- login ----------

    override fun login(session: RouterSession, username: String, password: String) {
        val keyRes = session.post("/boafrm/formLoginKey", HtmlForms.encode(mapOf("username" to username)), FORM)
        val publicKey = jsonField(keyRes.body, "PublicKey")
        val challenge = jsonField(keyRes.body, "Challenge")
        val loginBody = if (keyRes.status == 200 && publicKey != null && challenge != null) {
            // Challenge login (newer firmware): the password itself never travels over the network.
            val privateKey = hmacMd5(publicKey + password, challenge)
            mapOf("username" to username, "password" to hmacMd5(privateKey, challenge))
        } else {
            mapOf("username" to username, "password" to password)
        }
        val res = session.post("/boafrm/formLoginSetup", HtmlForms.encode(loginBody), FORM)
        if (res.status == 404) {
            // Older Boa firmware.
            session.post("/boafrm/formLogin", HtmlForms.encode(mapOf("username" to username, "password" to password, "submit-url" to "/")), FORM)
        }
        if (looksLocked(res.body)) throw RouterException(RouterException.Code.LOCKED_OUT)
        // Confirm we are in: an admin page must load without bouncing back to the login form.
        val check = firstPage(session, wifiPages + devicePages)
        if (check == null) throw RouterException(RouterException.Code.UNEXPECTED_RESPONSE, "no admin page")
        if (isLoginPage(check.body)) throw RouterException(RouterException.Code.BAD_CREDENTIALS)
    }

    // ---------- devices ----------

    override fun devices(session: RouterSession): List<NetDevice> {
        val byMac = LinkedHashMap<String, NetDevice>()
        for (path in devicePages) {
            val res = runCatching { session.get(path) }.getOrNull() ?: continue
            if (res.status != 200 || isLoginPage(res.body)) continue
            val wifi = path.startsWith("/wlstatbl")
            for (row in HtmlForms.tableRows(res.body)) {
                val mac = row.firstNotNullOfOrNull { c -> MAC_RE.find(c)?.value?.let(::normaliseMac) } ?: continue
                val ip = row.firstNotNullOfOrNull { c -> IP_RE.find(c)?.value }
                val name = row.firstOrNull { c -> looksLikeName(c) }
                val old = byMac[mac]
                byMac[mac] = NetDevice(
                    mac = mac,
                    ip = ip ?: old?.ip,
                    name = old?.name ?: name,
                    online = true,
                    connection = if (wifi) "wifi" else old?.connection,
                    band = old?.band,
                    blocked = false,
                )
            }
        }
        val blocked = blockedMacs(session)
        blocked.forEach { mac -> if (mac !in byMac) byMac[mac] = NetDevice(mac, null, null, online = false, connection = "wifi", band = null, blocked = true) }
        if (byMac.isEmpty() && firstPage(session, devicePages) == null) throw RouterException(RouterException.Code.FEATURE_UNSUPPORTED)
        return byMac.values.map { it.copy(blocked = it.mac in blocked) }
    }

    /**
     * "Cut internet" for one device. First choice: the router's MAC filter (formFilter: listed devices get
     * no internet, over Wi-Fi or cable). Fallback: the Wi-Fi access list (formWlAc, deny mode).
     * After posting, the router's list is read again; only a confirmed change counts as success.
     */
    override fun setBlocked(session: RouterSession, device: NetDevice, blocked: Boolean) {
        val filter = filterPage(session)
        val macPlain = device.mac.replace(":", "")
        if (blocked) {
            if (filter != null) {
                val (path, page) = filter
                val add = filterForms(page).firstOrNull { isAddForm(it) } ?: throw RouterException(RouterException.Code.UNEXPECTED_RESPONSE, "no add form")
                post(session, add, add.with(fillFromScript(page, add) + mapOf(
                    "enabled" to "ON", "mac" to macPlain, "comment" to "FamilyGuard", "addFilterMac" to "Apply Changes", "submit-url" to path,
                )))
            } else {
                val (path, page) = formPage(session, aclPages, "formWlAc") ?: throw RouterException(RouterException.Code.FEATURE_UNSUPPORTED)
                val form = HtmlForms.find(page, "formWlAc")!!
                val mode = form.fields["wlanAcEnabled"] ?: scriptSelect(page, "wlanAcEnabled")
                // "1" = only listed devices may connect: adding a device there would not block it. Refuse safely.
                if (mode == "1") throw RouterException(RouterException.Code.FEATURE_UNSUPPORTED, "allow-list mode")
                post(session, form, form.with(mapOf("wlanAcEnabled" to "2", "mac" to macPlain, "comment" to "FamilyGuard", "addFilterMac" to "Add", "submit-url" to path)))
            }
        } else {
            // Remove it from every list it is on.
            filter?.let { (path, page) ->
                val idx = rowIndex(page, device.mac) ?: return@let
                val del = filterForms(page).firstOrNull { it.raw.contains("deleteSelFilterMac", true) || it.raw.contains("select$idx") } ?: filterForms(page).first()
                post(session, del, del.with(mapOf("select$idx" to "ON", "deleteSelFilterMac" to "Delete Selected", "submit-url" to path)))
            }
            formPage(session, aclPages, "formWlAc")?.let { (path, page) ->
                val idx = rowIndex(page, device.mac) ?: return@let
                val form = HtmlForms.find(page, "formWlAc")!!
                post(session, form, form.with(mapOf("select$idx" to "ON", "deleteSelFilterMac" to "Delete Selected", "submit-url" to path)))
            }
        }
        // Read back.
        if ((device.mac in blockedMacs(session)) != blocked) throw RouterException(RouterException.Code.UNEXPECTED_RESPONSE, "not applied")
    }

    private fun blockedMacs(session: RouterSession): Set<String> {
        val out = HashSet<String>()
        filterPage(session)?.let { (_, page) ->
            val add = filterForms(page).firstOrNull { isAddForm(it) }
            val enabled = add?.fields?.get("enabled") == "ON" || Regex("""\.enabled\.checked\s*=\s*(true|1)""").containsMatchIn(page) ||
                Regex("""name\s*=\s*["']?enabled["']?[^>]*\bchecked""", RegexOption.IGNORE_CASE).containsMatchIn(page)
            if (enabled) out += listedMacs(page)
        }
        formPage(session, aclPages, "formWlAc")?.let { (_, page) ->
            val mode = HtmlForms.find(page, "formWlAc")?.fields?.get("wlanAcEnabled") ?: scriptSelect(page, "wlanAcEnabled")
            if (mode == "2") out += listedMacs(page)
        }
        return out
    }

    private fun listedMacs(page: String): Set<String> =
        HtmlForms.tableRows(page).mapNotNull { r -> r.firstNotNullOfOrNull { MAC_RE.find(it)?.value?.let(::normaliseMac) } }.toSet()

    private fun filterForms(page: String) = HtmlForms.parse(page).filter { it.action.contains("formFilter", true) }

    /** The "add a device" form of the MAC filter page (it has a "mac" box). */
    private fun isAddForm(f: HtmlForm) = "mac" in f.fields || f.raw.contains("addFilterMac", true)

    private fun isMacFilterPage(page: String) = filterForms(page).any { isAddForm(it) } && !isLoginPage(page)

    /** Where the MAC filter page is on each router (page names differ between firmwares; found once, then remembered). */
    private val filterPathCache: MutableMap<RouterSession, String> = java.util.Collections.synchronizedMap(java.util.WeakHashMap())
    private val filterMissing: MutableMap<RouterSession, Boolean> = java.util.Collections.synchronizedMap(java.util.WeakHashMap())

    private fun filterPage(session: RouterSession): Pair<String, String>? {
        val known = listOfNotNull(filterPathCache[session]) + macFilterPages
        for (p in known) {
            val res = runCatching { session.get(p) }.getOrNull() ?: continue
            if (res.status == 200 && isMacFilterPage(res.body)) { filterPathCache[session] = p; return p to res.body }
        }
        // Not under a known name: follow the router's own menu (read-only) until the page is found.
        if (filterMissing[session] == true) return null
        val pages = RouterCrawler.crawl(session, ::isLoginPage, maxPages = 50) { _, body -> isMacFilterPage(body) }
        val hit = pages.entries.lastOrNull()?.takeIf { isMacFilterPage(it.value) }
        if (hit == null) {
            if (pages.size > 1) filterMissing[session] = true // the menu was readable and has no MAC filter
            return null
        }
        filterPathCache[session] = hit.key
        return hit.key to hit.value
    }

    private fun rowIndex(page: String, mac: String): Int? {
        // Rows carry checkboxes named select0, select1, ... in table order.
        val rows = Regex("""<tr\b[^>]*>(.*?)</tr>""", setOf(RegexOption.IGNORE_CASE, RegexOption.DOT_MATCHES_ALL)).findAll(page)
        for (r in rows) {
            val text = r.groupValues[1]
            val m = MAC_RE.find(text.replace(Regex("<[^>]+>"), " "))?.value?.let(::normaliseMac) ?: continue
            if (m != mac) continue
            return Regex("""name\s*=\s*["']?select(\d+)""", RegexOption.IGNORE_CASE).find(text)?.groupValues?.get(1)?.toIntOrNull()
        }
        return null
    }

    // ---------- Wi-Fi ----------

    override fun wifi(session: RouterSession): List<WifiSettings> {
        val (_, basic) = formPage(session, wifiPages, "formWlanSetup") ?: throw RouterException(RouterException.Code.FEATURE_UNSUPPORTED)
        val bf = HtmlForms.find(basic, "formWlanSetup")!!
        val ssid = value(basic, bf, "ssid") ?: throw RouterException(RouterException.Code.UNEXPECTED_RESPONSE, "no ssid")
        val hidden = (value(basic, bf, "hiddenSSID") ?: value(basic, bf, "hidden_ssid"))?.let { it == "1" }
        val enabled = value(basic, bf, "wlanDisabled")?.let { it != "ON" && it != "1" }
        val sec = formPage(session, securityPages, "formWlEncrypt")
        val password = sec?.let { (_, page) -> HtmlForms.find(page, "formWlEncrypt")?.let { f -> value(page, f, "pskValue") ?: value(page, f, "wpapsk") } }
        return listOf(WifiSettings(ssid = ssid, password = password, hidden = hidden, enabled = enabled, maxClients = null))
    }

    override fun setWifi(session: RouterSession, settings: WifiSettings) {
        val current = wifi(session).first()
        if (settings.ssid != current.ssid || (settings.hidden != null && settings.hidden != current.hidden)) {
            val (path, page) = formPage(session, wifiPages, "formWlanSetup") ?: throw RouterException(RouterException.Code.FEATURE_UNSUPPORTED)
            val form = HtmlForms.find(page, "formWlanSetup")!!
            val changes = mutableMapOf("ssid" to settings.ssid, "submit-url" to path)
            settings.hidden?.let { h -> changes[if ("hidden_ssid" in form.fields) "hidden_ssid" else "hiddenSSID"] = if (h) "1" else "0" }
            post(session, form, form.with(fillFromScript(page, form) + changes))
        }
        val pw = settings.password
        if (pw != null && pw != current.password) {
            if (pw.length !in 8..63) throw RouterException(RouterException.Code.UNEXPECTED_RESPONSE, "password length")
            val (path, page) = formPage(session, securityPages, "formWlEncrypt") ?: throw RouterException(RouterException.Code.FEATURE_UNSUPPORTED)
            val form = HtmlForms.find(page, "formWlEncrypt")!!
            val key = if ("wpapsk" in form.fields && "pskValue" !in form.fields) "wpapsk" else "pskValue"
            post(session, form, form.with(fillFromScript(page, form) + mapOf(key to pw, "submit-url" to path)))
        }
        // Read back (the phone may lose Wi-Fi right after this; the screen explains that).
        val after = runCatching { wifi(session).first() }.getOrNull() ?: return
        if (after.ssid != settings.ssid) throw RouterException(RouterException.Code.UNEXPECTED_RESPONSE, "ssid not applied")
        if (settings.hidden != null && after.hidden != null && after.hidden != settings.hidden) throw RouterException(RouterException.Code.UNEXPECTED_RESPONSE, "hidden not applied")
        if (pw != null && after.password != null && after.password != pw) throw RouterException(RouterException.Code.UNEXPECTED_RESPONSE, "password not applied")
    }

    // ---------- reboot ----------

    override fun reboot(session: RouterSession) {
        for (path in rebootPages) {
            val page = runCatching { session.get(path) }.getOrNull()?.takeIf { it.status == 200 && !isLoginPage(it.body) } ?: continue
            val form = HtmlForms.parse(page.body).firstOrNull { it.action.contains("Reboot", true) || it.action.contains("Restart", true) || it.raw.contains("reboot", true) }
                ?: continue
            post(session, form, form.with(mapOf("reboot" to "Reboot", "submit-url" to path)))
            return
        }
        // Common direct endpoint.
        val res = session.post("/boafrm/formReboot", HtmlForms.encode(mapOf("reboot" to "Reboot", "submit-url" to "/reboot.htm")), FORM)
        if (res.status !in 200..399) throw RouterException(RouterException.Code.FEATURE_UNSUPPORTED)
    }

    // ---------- helpers ----------

    private const val FORM = "application/x-www-form-urlencoded"
    private val MAC_RE = Regex("""\b[0-9A-Fa-f]{2}([:-])[0-9A-Fa-f]{2}(\1[0-9A-Fa-f]{2}){4}\b|\b[0-9A-Fa-f]{12}\b""")
    private val IP_RE = Regex("""\b(?:\d{1,3}\.){3}\d{1,3}\b""")

    /** A host name cell: not a MAC, IP, number, time or "expire" counter. */
    fun looksLikeName(c: String): Boolean =
        c.length in 2..40 && MAC_RE.find(c) == null && IP_RE.find(c) == null && !c.matches(Regex("""[\d\s:.,-]+(sec|s|min|m|h|day|days)?""", RegexOption.IGNORE_CASE)) &&
            !c.equals("N/A", true) && !c.equals("unknown", true) && c != "*"

    private fun post(session: RouterSession, form: HtmlForm, fields: Map<String, String>) {
        val action = form.action.ifBlank { "/" }.let { if (it.startsWith("/")) it else "/$it" }
        val res = session.post(action, HtmlForms.encode(fields), FORM)
        if (res.status >= 400) throw RouterException(RouterException.Code.UNEXPECTED_RESPONSE, "HTTP ${res.status}")
        if (isLoginPage(res.body)) throw RouterException(RouterException.Code.BAD_CREDENTIALS)
    }

    private fun firstPage(session: RouterSession, paths: List<String>): HttpResult? =
        paths.firstNotNullOfOrNull { p -> runCatching { session.get(p) }.getOrNull()?.takeIf { it.status == 200 } }

    private fun formPage(session: RouterSession, paths: List<String>, action: String): Pair<String, String>? {
        for (p in paths) {
            val res = runCatching { session.get(p) }.getOrNull() ?: continue
            if (res.status == 200 && !isLoginPage(res.body) && HtmlForms.find(res.body, action) != null) return p to res.body
        }
        return null
    }

    /** A field's current value: from the HTML, or from a script that fills it (many Boa pages do that). */
    private fun value(page: String, form: HtmlForm, name: String): String? =
        scriptValue(page, name) ?: form.fields[name]?.takeIf { it.isNotEmpty() || name !in setOf("ssid", "pskValue", "wpapsk") }

    private fun fillFromScript(page: String, form: HtmlForm): Map<String, String> =
        form.fields.keys.mapNotNull { k -> scriptValue(page, k)?.let { k to it } }.toMap()

    fun scriptValue(page: String, name: String): String? {
        val n = Regex.escape(name)
        val patterns = listOf(
            Regex("""\.$n\.value\s*=\s*["']([^"']*)["']"""),
            Regex("""getElementById\(\s*["']$n["']\s*\)\.value\s*=\s*["']([^"']*)["']"""),
            Regex("""\[\s*["']$n["']\s*]\.value\s*=\s*["']([^"']*)["']"""),
        )
        return patterns.firstNotNullOfOrNull { it.find(page)?.groupValues?.get(1) }?.let(HtmlForms::decode)
    }

    private fun scriptSelect(page: String, name: String): String? {
        val n = Regex.escape(name)
        return Regex("""\.$n\.(?:selectedIndex|value)\s*=\s*["']?(\d+)""").find(page)?.groupValues?.get(1)
    }

    fun isLoginPage(body: String): Boolean {
        val b = body.take(40_000)
        return b.contains("formLoginSetup", true) || b.contains("formLoginKey", true) ||
            (b.contains("type=\"password\"", true) && b.contains("login", true) && !b.contains("formWl", true))
    }

    private fun looksLocked(body: String) = body.contains("locked", true) || body.contains("too many", true)

    fun jsonField(json: String, name: String): String? =
        Regex(""""${Regex.escape(name)}"\s*:\s*"([^"]*)"""").find(json)?.groupValues?.get(1)

    /** Uppercase hex HMAC-MD5, as the router's login page computes it. */
    fun hmacMd5(key: String, message: String): String {
        val mac = Mac.getInstance("HmacMD5")
        mac.init(SecretKeySpec(key.toByteArray(Charsets.UTF_8), "HmacMD5"))
        return mac.doFinal(message.toByteArray(Charsets.UTF_8)).joinToString("") { "%02X".format(it) }
    }
}

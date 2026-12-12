package com.familyguard.child

import com.familyguard.child.router.HtmlForms
import com.familyguard.child.router.HttpResult
import com.familyguard.child.router.NetDevice
import com.familyguard.child.router.RealtekBoaAdapter
import com.familyguard.child.router.RouterException
import com.familyguard.child.router.RouterCrawler
import com.familyguard.child.router.RouterProbe
import com.familyguard.child.router.RouterSession
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Assert.fail
import org.junit.Test
import java.net.URLDecoder

/** A pretend D-Link DWR (Realtek "Boa") router that keeps its settings, so every change can be read back. */
private class FakeBoaRouter(private val password: String = "sticker-pass") : RouterSession {
    override val baseUrl = "http://192.168.0.1"
    var loggedIn = false
    var ssid = "Home"
    var hidden = false
    var psk = "oldpassword"
    var aclMode = "2" // 0 off, 1 allow-list, 2 deny-list
    val acl = mutableListOf<String>() // plain MACs
    var ignoreChanges = false // a router that answers OK but saves nothing
    var aclAvailable = true // Wi-Fi access list page (formWlAc)
    var filterPath: String? = null // MAC filter page (formFilter), only linked from the menu
    var filterEnabled = false
    val filter = mutableListOf<String>()
    val gets = mutableListOf<String>()
    val posts = mutableListOf<Pair<String, Map<String, String>>>()

    private val loginPage = """<html><form action="/boafrm/formLoginSetup" method="post"><input name="username"><input type="password" name="password"></form>login</html>"""

    private fun parse(body: String) = body.split("&").filter { it.isNotEmpty() }.associate {
        val (k, v) = (it.split("=", limit = 2) + "").take(2)
        URLDecoder.decode(k, "UTF-8") to URLDecoder.decode(v, "UTF-8")
    }

    private fun colon(mac: String) = mac.chunked(2).joinToString(":").lowercase()

    override fun get(path: String, headers: Map<String, String>): HttpResult {
        gets += path
        if (!loggedIn && path != "/") return HttpResult(200, loginPage)
        if (path == filterPath) return HttpResult(200, buildString {
            append("""<form action="/boafrm/formFilter" method=POST name="formFilterAdd"><input type="checkbox" name="enabled" value="ON" ${if (filterEnabled) "checked" else ""}>""")
            append("""<input type="text" name="mac" value=""><input type="text" name="comment" value=""><input type="submit" value="Apply Changes" name="addFilterMac">""")
            append("""<input type="hidden" value="$path" name="submit-url"></form><form action="/boafrm/formFilter" method=POST name="formFilterDel"><table>""")
            filter.forEachIndexed { i, m -> append("""<tr><td>${colon(m)}</td><td>FamilyGuard</td><td><input type="checkbox" name="select$i" value="ON"></td></tr>""") }
            append("""</table><input type="submit" value="Delete Selected" name="deleteSelFilterMac"><input type="hidden" value="$path" name="submit-url"></form>""")
        })
        if (path == "/wlactrl.htm" && !aclAvailable) return HttpResult(404, "")
        return when (path) {
            "/home.htm" -> HttpResult(200, """<a href="wlbasic.htm">Wireless</a><a href="firewall/menu.htm">Firewall</a><a href="reboot.htm">Reboot</a><a href="/boafrm/formLogout">Logout</a>""")
            "/firewall/menu.htm" -> HttpResult(200, filterPath?.let { """<a href="$it">MAC Filter</a>""" } ?: "<p>none</p>")
            "/wlbasic.htm" -> HttpResult(200, """<form action="/boafrm/formWlanSetup" method="POST">
                <input type="text" name="ssid" value="$ssid">
                <select name="hiddenSSID"><option value="0" ${if (!hidden) "selected" else ""}>No</option><option value="1" ${if (hidden) "selected" else ""}>Yes</option></select>
                <input type="hidden" name="wlan_idx" value="0"><input type="submit" value="Apply"></form>""")
            "/wlwpa.htm" -> HttpResult(200, """<form action="/boafrm/formWlEncrypt" method="POST">
                <input type="password" name="pskValue" value="$psk"><input type="hidden" name="method" value="6"></form>""")
            "/dhcptbl.htm" -> HttpResult(200, """<table><tr><th>Name</th><th>IP Address</th><th>MAC Address</th><th>Time Expired(s)</th></tr>
                <tr><td>kid-phone</td><td>192.168.0.10</td><td>aa:bb:cc:dd:ee:01</td><td>86400</td></tr>
                <tr><td>laptop</td><td>192.168.0.11</td><td>aa:bb:cc:dd:ee:02</td><td>3600</td></tr></table>""")
            "/wlactrl.htm" -> HttpResult(200, buildString {
                append("""<form action="/boafrm/formWlAc" method="POST"><select name="wlanAcEnabled">""")
                listOf("0", "1", "2").forEach { append("""<option value="$it" ${if (it == aclMode) "selected" else ""}>m$it</option>""") }
                append("</select><input name=\"mac\" value=\"\"><input name=\"comment\" value=\"\"><table>")
                acl.forEachIndexed { i, m -> append("""<tr><td>${colon(m)}</td><td>FamilyGuard</td><td><input type="checkbox" name="select$i" value="ON"></td></tr>""") }
                append("</table></form>")
            })
            else -> HttpResult(404, "")
        }
    }

    override fun post(path: String, body: String, contentType: String, headers: Map<String, String>): HttpResult {
        val f = parse(body)
        posts += path to f
        when (path) {
            "/boafrm/formLoginKey" -> return HttpResult(200, """{"PublicKey":"PK123","Challenge":"CH456"}""")
            "/boafrm/formLoginSetup" -> {
                val expected = RealtekBoaAdapter.hmacMd5(RealtekBoaAdapter.hmacMd5("PK123$password", "CH456"), "CH456")
                loggedIn = f["username"] == "admin" && f["password"] == expected
                return HttpResult(200, "ok")
            }
        }
        if (!loggedIn) return HttpResult(200, loginPage)
        if (ignoreChanges) return HttpResult(200, "ok")
        when (path) {
            "/boafrm/formWlanSetup" -> { ssid = f["ssid"]!!; hidden = f["hiddenSSID"] == "1" }
            "/boafrm/formWlEncrypt" -> psk = f["pskValue"]!!
            "/boafrm/formFilter" -> {
                if (f.containsKey("addFilterMac")) { filterEnabled = f["enabled"] == "ON"; filter += f["mac"]!!.uppercase() }
                if (f.containsKey("deleteSelFilterMac")) {
                    val keep = filter.filterIndexed { i, _ -> f["select$i"] != "ON" }
                    filter.clear(); filter += keep
                }
            }
            "/boafrm/formWlAc" -> {
                aclMode = f["wlanAcEnabled"] ?: aclMode
                if (f.containsKey("addFilterMac")) acl += f["mac"]!!.uppercase()
                if (f.containsKey("deleteSelFilterMac")) {
                    val keep = acl.filterIndexed { i, _ -> f["select$i"] != "ON" }
                    acl.clear(); acl += keep
                }
            }
            else -> return HttpResult(404, "")
        }
        return HttpResult(200, "ok")
    }
}

class RealtekBoaAdapterTest {
    private val kid = NetDevice("AA:BB:CC:DD:EE:01", "192.168.0.10", "kid-phone", true, null, null, false)

    private fun signedIn() = FakeBoaRouter().also { RealtekBoaAdapter.login(it, "admin", "sticker-pass") }

    @Test
    fun hmacMd5MatchesTheStandardTestVector() {
        // RFC 2104 test case 2.
        assertEquals("750C783E6AB0B503EAA86E310A5DB738", RealtekBoaAdapter.hmacMd5("Jefe", "what do ya want for nothing?"))
    }

    @Test
    fun recognisesTheDLinkDwrM920() {
        val id = RealtekBoaAdapter.recognise(RouterProbe(200, "Boa/0.94.14rc21", "DWR-M920", "<script src=/boafrm/x></script>", "http://192.168.0.1"))!!
        assertEquals("D-Link", id.vendor)
        assertEquals("DWR-M920", id.model)
        assertNull(RealtekBoaAdapter.recognise(RouterProbe(200, "nginx", "TP-Link", "<html></html>", "http://192.168.0.1")))
    }

    @Test
    fun signsInWithTheChallengeAndNeverSendsThePasswordInClear() {
        val r = FakeBoaRouter()
        RealtekBoaAdapter.login(r, "admin", "sticker-pass")
        assertTrue(r.loggedIn)
        assertFalse(r.posts.any { (_, f) -> f.values.contains("sticker-pass") })
    }

    @Test
    fun wrongPasswordIsReportedAsBadCredentials() {
        try {
            RealtekBoaAdapter.login(FakeBoaRouter(), "admin", "wrong")
            fail("should not sign in")
        } catch (e: RouterException) {
            assertEquals(RouterException.Code.BAD_CREDENTIALS, e.code)
        }
    }

    @Test
    fun readsAndChangesTheWifiNamePasswordAndHiddenFlag() {
        val r = signedIn()
        val w = RealtekBoaAdapter.wifi(r).first()
        assertEquals("Home", w.ssid)
        assertEquals("oldpassword", w.password)
        assertEquals(false, w.hidden)

        RealtekBoaAdapter.setWifi(r, w.copy(ssid = "Family 5G", password = "newpass123", hidden = true))
        assertEquals("Family 5G", r.ssid)
        assertEquals("newpass123", r.psk)
        assertTrue(r.hidden)
        // Untouched fields were posted back as they were.
        assertEquals("0", r.posts.last { it.first == "/boafrm/formWlanSetup" }.second["wlan_idx"])
    }

    @Test
    fun aRouterThatDoesNotSaveIsNeverReportedAsSuccess() {
        val r = signedIn().apply { ignoreChanges = true }
        val w = RealtekBoaAdapter.wifi(r).first()
        try {
            RealtekBoaAdapter.setWifi(r, w.copy(ssid = "New"))
            fail("must not claim success")
        } catch (e: RouterException) {
            assertEquals(RouterException.Code.UNEXPECTED_RESPONSE, e.code)
        }
    }

    @Test
    fun shortWifiPasswordIsRefusedBeforeTouchingTheRouter() {
        val r = signedIn()
        val w = RealtekBoaAdapter.wifi(r).first()
        try {
            RealtekBoaAdapter.setWifi(r, w.copy(password = "123"))
            fail("short password")
        } catch (e: RouterException) {
            assertEquals("oldpassword", r.psk)
        }
    }

    @Test
    fun listsDevicesAndBlocksThenUnblocksOne() {
        val r = signedIn()
        val list = RealtekBoaAdapter.devices(r)
        assertEquals(listOf("kid-phone", "laptop"), list.map { it.name })
        assertEquals("192.168.0.10", list.first().ip)

        RealtekBoaAdapter.setBlocked(r, kid, true)
        assertEquals(listOf("AABBCCDDEE01"), r.acl)
        assertTrue(RealtekBoaAdapter.devices(r).first { it.mac == kid.mac }.blocked)

        RealtekBoaAdapter.setBlocked(r, kid, false)
        assertTrue(r.acl.isEmpty())
        assertFalse(RealtekBoaAdapter.devices(r).first { it.mac == kid.mac }.blocked)
    }

    @Test
    fun refusesToBlockWhenTheRouterUsesAnAllowList() {
        val r = signedIn().apply { aclMode = "1" }
        try {
            RealtekBoaAdapter.setBlocked(r, kid, true)
            fail("allow-list mode")
        } catch (e: RouterException) {
            assertEquals(RouterException.Code.FEATURE_UNSUPPORTED, e.code)
            assertTrue(r.acl.isEmpty())
        }
    }
}

class RealtekBoaMacFilterTest {
    private val kid = NetDevice("AA:BB:CC:DD:EE:01", "192.168.0.10", "kid-phone", true, null, null, false)

    @Test
    fun findsTheMacFilterPageThroughTheMenuAndCutsTheInternet() {
        val r = FakeBoaRouter().apply { aclAvailable = false; filterPath = "/fw_dlink_mac.htm" }
        RealtekBoaAdapter.login(r, "admin", "sticker-pass")
        RealtekBoaAdapter.setBlocked(r, kid, true)
        assertEquals(listOf("AABBCCDDEE01"), r.filter)
        assertTrue(r.filterEnabled)
        assertTrue(RealtekBoaAdapter.devices(r).first { it.mac == kid.mac }.blocked)

        RealtekBoaAdapter.setBlocked(r, kid, false)
        assertTrue(r.filter.isEmpty())
        assertFalse(RealtekBoaAdapter.devices(r).first { it.mac == kid.mac }.blocked)
        // Reading the menu never opened an action page.
        assertFalse(r.gets.any { it.contains("reboot") || it.contains("boafrm") })
    }

    @Test
    fun aListedDeviceIsNotReportedBlockedWhileTheFilterIsOff() {
        val r = FakeBoaRouter().apply { aclAvailable = false; filterPath = "/macfilter.htm"; filter += "AABBCCDDEE01"; filterEnabled = false }
        RealtekBoaAdapter.login(r, "admin", "sticker-pass")
        assertFalse(RealtekBoaAdapter.devices(r).first { it.mac == kid.mac }.blocked)
    }
}

class RouterCrawlerTest {
    @Test
    fun opensOnlyPlainPagesAndSkipsActions() {
        assertTrue(RouterCrawler.safeToOpen("/macfilter.htm"))
        assertTrue(RouterCrawler.safeToOpen("/"))
        listOf("/reboot.htm", "/logout.htm", "/boafrm/formFilter", "/cgi-bin/x.cgi", "/factory_default.htm", "/upgrade.html", "/style.css", "x.htm")
            .forEach { assertFalse(it, RouterCrawler.safeToOpen(it)) }
    }
}

class HtmlFormsTest {
    @Test
    fun readsEveryKindOfField() {
        val html = """<form action="/boafrm/formX" method=POST>
            <input name="a" value="1"><input type="checkbox" name="on" value="ON" checked><input type="checkbox" name="off" value="ON">
            <input type="radio" name="r" value="x"><input type="radio" name="r" value="y" checked>
            <input type="submit" name="save" value="Apply"><input name="dis" value="z" disabled>
            <select name="s"><option value="0">a</option><option value="5" selected>b</option></select>
            <select name="first"><option value="7">x</option></select>
            <input name="q" value="a &amp; &quot;b&quot;"><textarea name="t">hello</textarea></form>"""
        val f = HtmlForms.find(html, "formX")
        assertNotNull(f)
        f!!
        assertEquals("post", f.method)
        assertEquals("1", f.fields["a"])
        assertEquals("ON", f.fields["on"])
        assertNull(f.fields["off"])
        assertEquals("y", f.fields["r"])
        assertNull(f.fields["save"])
        assertNull(f.fields["dis"])
        assertEquals("5", f.fields["s"])
        assertEquals("7", f.fields["first"])
        assertEquals("a & \"b\"", f.fields["q"])
        assertEquals("hello", f.fields["t"])
        assertEquals("2", f.with(mapOf("a" to "2"))["a"])
        assertNull(HtmlForms.find(html, "formOther"))
    }

    @Test
    fun encodesFormBodies() {
        assertEquals("ssid=My+Home&pw=a%26b%3Dc", HtmlForms.encode(linkedMapOf("ssid" to "My Home", "pw" to "a&b=c")))
    }

    @Test
    fun readsTableRowsAsCells() {
        val rows = HtmlForms.tableRows("<table><tr><th>Name</th><th>IP</th></tr><tr><td><b>tv</b></td><td> 192.168.0.5 </td></tr></table>")
        assertEquals(listOf(listOf("Name", "IP"), listOf("tv", "192.168.0.5")), rows)
    }
}

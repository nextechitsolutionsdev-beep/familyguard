package com.familyguard.child

import com.familyguard.child.router.DnsPresets
import com.familyguard.child.router.Fingerprint
import com.familyguard.child.router.LatencyStats
import com.familyguard.child.router.Redactor
import com.familyguard.child.router.RouterPageJs
import com.familyguard.child.router.RouterProbe
import com.familyguard.child.router.Speed
import com.familyguard.child.router.Subnet
import com.familyguard.child.router.jsString
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class NetToolsTest {
    @Test
    fun subnetHostsForAHomeNetwork() {
        val hosts = Subnet.hosts("192.168.1.37", 24)
        assertEquals(254, hosts.size)
        assertEquals("192.168.1.1", hosts.first())
        assertEquals("192.168.1.254", hosts.last())
        // Big networks are limited to the phone's own /24.
        assertEquals(254, Subnet.hosts("10.0.5.9", 16).size)
        assertEquals("10.0.5.1", Subnet.hosts("10.0.5.9", 16).first())
        assertTrue(Subnet.hosts("not an ip", 24).isEmpty())
    }

    @Test
    fun latencyStatsAndQuality() {
        val s = LatencyStats.of(listOf(20L, 30L, null, 40L))
        assertEquals(30, s.avgMs)
        assertEquals(20, s.minMs)
        assertEquals(40, s.maxMs)
        assertEquals(10, s.jitterMs)
        assertEquals(25, s.lossPercent)
        assertEquals(LatencyStats.Quality.WEAK, s.quality) // 25 % lost
        assertEquals(LatencyStats.Quality.GOOD, LatencyStats.of(listOf(20L, 22L, 21L)).quality)
        assertEquals(LatencyStats.Quality.BAD, LatencyStats.of(listOf(null, null)).quality)
        assertNull(LatencyStats.of(emptyList()).avgMs)
    }

    @Test
    fun speedInMegabits() {
        assertEquals(8.0, Speed.mbps(10_000_000, 10_000), 0.001)
        assertEquals("8.0", Speed.format(8.0))
        assertEquals("95", Speed.format(94.6))
    }

    @Test
    fun jsStringCannotBreakOutOfTheScript() {
        val bs = '\\'
        assertEquals("\"a${bs}\"b\"", jsString("a\"b"))
        assertEquals("\"${bs}${bs}\"", jsString("$bs"))
        assertEquals("\"${bs}u003c/script>\"", jsString("</script>"))
        assertEquals("\"${bs}u000a\"", jsString("\n"))
        val js = RouterPageJs.fillLogin("admin", "p\"); alert(1); (\"")
        assertFalse(js.contains("p\"); alert"))
    }

    @Test
    fun redactorRemovesThePasswordInCommonEncodings() {
        val pw = "S3cret+pw"
        val text = "user=admin&pass=$pw&enc=S3cret%2Bpw&b64=UzNjcmV0K3B3"
        val out = Redactor.redact(text, listOf(pw))
        assertFalse(out.contains("S3cret"))
        assertFalse(out.contains("UzNjcmV0K3B3"))
        assertTrue(out.contains("user=admin"))
    }

    @Test
    fun softRedirectFindsTheRealLoginPage() {
        assertEquals("/login.html", Fingerprint.softRedirect("<script>window.location.href = '/login.html';</script>"))
        assertEquals("/cgi-bin/login.asp", Fingerprint.softRedirect("<meta http-equiv=\"refresh\" content=\"0; url=/cgi-bin/login.asp\">"))
        assertEquals("/index.html", Fingerprint.softRedirect("<script>location.replace(\"index.html\")</script>"))
        assertEquals("/x", Fingerprint.softRedirect("<script>top.location='http://192.168.0.1/x'</script>"))
        assertNull(Fingerprint.softRedirect("<script>location.href='https://evil.example/x'</script>"))
        assertNull(Fingerprint.softRedirect("<html><title>Login</title></html>"))
    }

    @Test
    fun recognisesTheOwnersDLinkLteRouter() {
        val probe = RouterProbe(200, null, "DWR-M920", "<html><title>DWR-M920</title></html>", "http://192.168.0.1")
        val id = Fingerprint.guess(probe)!!
        assertEquals("D-Link", id.vendor)
        assertEquals("DWR-M920", id.model)
    }

    @Test
    fun familyDnsPresetsBlockAdultSites() {
        assertEquals("1.1.1.3", DnsPresets.byId("cloudflare_family")!!.primary)
        assertTrue(DnsPresets.all.filter { it.id.endsWith("_family") }.all { it.blocksAdult })
    }
}

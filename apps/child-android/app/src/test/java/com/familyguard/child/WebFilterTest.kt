package com.familyguard.child

import com.familyguard.child.policy.WebPolicy
import com.familyguard.child.vpn.Dns
import com.familyguard.child.vpn.Packets
import com.familyguard.child.vpn.WebDecision
import com.familyguard.child.vpn.WebFilter
import org.junit.Assert.assertArrayEquals
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class WebFilterTest {
    private val policy = WebPolicy(adultFilter = true, safeSearch = true, blockedDomains = listOf("bad-site.com"), allowedDomains = listOf("wikipedia.org"))

    @Test fun parentBlockListCoversSubdomains() {
        val f = WebFilter(policy)
        assertEquals(WebDecision.BlockedByParent, f.decide("bad-site.com"))
        assertEquals(WebDecision.BlockedByParent, f.decide("www.BAD-SITE.com."))
        assertEquals(WebDecision.BlockedByParent, f.decide("a.b.bad-site.com"))
        assertEquals(WebDecision.Forward(true), f.decide("notbad-site.com"))
    }

    @Test fun safeSearchRewrites() {
        val f = WebFilter(policy)
        assertEquals(WebDecision.SafeSearch("forcesafesearch.google.com"), f.decide("www.google.com"))
        assertEquals(WebDecision.SafeSearch("forcesafesearch.google.com"), f.decide("www.google.com.eg"))
        assertEquals(WebDecision.SafeSearch("restrict.youtube.com"), f.decide("m.youtube.com"))
        assertEquals(WebDecision.SafeSearch("strict.bing.com"), f.decide("www.bing.com"))
        // Other Google services are untouched.
        assertEquals(WebDecision.Forward(true), f.decide("mail.google.com"))
        // Safe search off -> plain forwarding.
        assertEquals(WebDecision.Forward(true), WebFilter(policy.copy(safeSearch = false)).decide("www.google.com"))
    }

    @Test fun allowListSkipsTheAdultFilter() {
        assertEquals(WebDecision.Forward(false), WebFilter(policy).decide("ar.wikipedia.org"))
    }

    @Test fun adultFilterOff() {
        assertEquals(WebDecision.Forward(false), WebFilter(WebPolicy()).decide("example.com"))
        assertFalse(WebPolicy().isActive)
        assertTrue(WebPolicy(blockedDomains = listOf("x.com")).isActive)
    }

    // ---- DNS + packets

    private val query = Dns.query(0x1234, "www.bad-site.com", Dns.TYPE_A)

    @Test fun parsesQuery() {
        val q = Dns.parseQuery(query)!!
        assertEquals(0x1234, q.id)
        assertEquals("www.bad-site.com", q.name)
        assertEquals(Dns.TYPE_A, q.type)
        assertNull(Dns.parseQuery(ByteArray(5)))
    }

    @Test fun blockedAnswerIsZeroAddressAndDetectedAsFiltered() {
        val q = Dns.parseQuery(query)!!
        val resp = Dns.blockedResponse(query, q)
        assertEquals(0x12, resp[0].toInt() and 0xFF)
        assertTrue((resp[2].toInt() and 0x80) != 0) // it's a response
        val addrs = Dns.addresses(resp, Dns.TYPE_A)
        assertEquals(1, addrs.size)
        assertArrayEquals(ByteArray(4), addrs[0])
        assertTrue(Dns.isFilteredResponse(resp))
        val normal = Dns.answer(query, q, listOf(byteArrayOf(93, 184.toByte(), 216.toByte(), 34)), Dns.TYPE_A, 300)
        assertFalse(Dns.isFilteredResponse(normal))
        assertEquals(1, Dns.addresses(normal, Dns.TYPE_A).size)
    }

    @Test fun udpPacketRoundTrip() {
        val req = Packets.UdpPacket(byteArrayOf(10, 111, 222.toByte(), 1), byteArrayOf(10, 111, 222.toByte(), 2), 40000, 53, query)
        // Build a "request" by building a reply of a reversed packet, then parse it back.
        val asIfFromApp = Packets.buildIpv4UdpReply(Packets.UdpPacket(req.dstIp, req.srcIp, req.dstPort, req.srcPort, ByteArray(0)), query)
        val parsed = Packets.parseIpv4Udp(asIfFromApp, asIfFromApp.size)
        assertNotNull(parsed)
        assertEquals(53, parsed!!.dstPort)
        assertEquals(40000, parsed.srcPort)
        assertArrayEquals(query, parsed.payload)
        val reply = Packets.buildIpv4UdpReply(parsed, byteArrayOf(1, 2, 3))
        assertEquals(0, Packets.checksum(reply, 0, 20)) // valid IPv4 header checksum
        val back = Packets.parseIpv4Udp(reply, reply.size)!!
        assertEquals(53, back.srcPort)
        assertEquals(40000, back.dstPort)
        assertArrayEquals(byteArrayOf(10, 111, 222.toByte(), 2), back.srcIp)
    }
}

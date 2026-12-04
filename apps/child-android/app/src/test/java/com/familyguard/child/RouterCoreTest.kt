package com.familyguard.child

import com.familyguard.child.router.Fingerprint
import com.familyguard.child.router.LanAddress
import com.familyguard.child.router.RouterProbe
import com.familyguard.child.router.isRandomMac
import com.familyguard.child.router.normaliseMac
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class RouterCoreTest {
    @Test fun `router password only goes to home-network addresses`() {
        assertTrue(LanAddress.isPrivate("192.168.1.1"))
        assertTrue(LanAddress.isPrivate("10.0.0.1"))
        assertTrue(LanAddress.isPrivate("172.16.5.1"))
        assertFalse(LanAddress.isPrivate("172.32.0.1"))
        assertFalse(LanAddress.isPrivate("8.8.8.8"))
        assertFalse(LanAddress.isPrivate("guard.nextechitsolutions.com"))
        assertFalse(LanAddress.isPrivate("192.168.1.256"))
    }

    @Test fun `normalises what people type`() {
        assertEquals("http://192.168.1.1", LanAddress.normalise(" 192.168.1.1 "))
        assertEquals("http://192.168.0.1", LanAddress.normalise("https://192.168.0.1/"))
        assertEquals("http://192.168.1.1:8080", LanAddress.normalise("192.168.1.1:8080"))
        assertNull(LanAddress.normalise("example.com"))
        assertNull(LanAddress.normalise("192.168.1.1:99999"))
    }

    @Test fun `recognises common router pages without claiming support`() {
        val hw = Fingerprint.guess(RouterProbe(200, null, "HG630 V2 Home Gateway", "<html>HUAWEI</html>", "http://192.168.1.1"))!!
        assertEquals("Huawei", hw.vendor)
        assertEquals("HG630 V2", hw.model)
        assertNull(hw.adapterId)
        val zte = Fingerprint.guess(RouterProbe(200, null, "ZXHN H188A", "", "http://192.168.1.1"))!!
        assertEquals("ZTE", zte.vendor)
        assertEquals("H188A", zte.model)
        assertNull(Fingerprint.guess(RouterProbe(200, "nginx", "Welcome", "<p>hello</p>", "http://192.168.1.1")))
        assertEquals("Login", Fingerprint.titleOf("<html><TITLE> Login </TITLE></html>"))
    }

    @Test fun `MAC helpers`() {
        assertEquals("AA:BB:CC:DD:EE:FF", normaliseMac("aa-bb-cc-dd-ee-ff"))
        assertNull(normaliseMac("xyz"))
        assertTrue(isRandomMac("DA:A1:19:00:00:01"))
        assertFalse(isRandomMac("00:1A:2B:3C:4D:5E"))
    }
}

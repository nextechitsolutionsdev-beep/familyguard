package com.familyguard.child

import com.familyguard.child.data.PairingInfo
import com.familyguard.child.data.PairingLink
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test

class PairingLinkTest {
    @Test fun parsesDashboardQr() {
        assertEquals(
            PairingInfo("http://192.168.0.101:8080", "C6PQZQB4"),
            PairingLink.parse("familyguard://pair?s=http%3A%2F%2F192.168.0.101%3A8080&c=C6PQZQB4"),
        )
    }

    @Test fun acceptsHttpsDomainAndTrailingSlash() {
        assertEquals(
            PairingInfo("https://app.example.com", "ABCD2345"),
            PairingLink.parse("familyguard://pair?s=https%3A%2F%2Fapp.example.com%2F&c=abcd-2345"),
        )
    }

    @Test fun rejectsOtherQrCodes() {
        assertNull(PairingLink.parse("https://example.com"))
        assertNull(PairingLink.parse("WIFI:S:home;T:WPA;P:secret;;"))
        assertNull(PairingLink.parse(""))
        assertNull(PairingLink.parse(null))
    }

    @Test fun rejectsBadServerOrCode() {
        assertNull(PairingLink.parse("familyguard://pair?s=javascript%3Aalert(1)&c=ABCD2345"))
        assertNull(PairingLink.parse("familyguard://pair?s=http%3A%2F%2F1.2.3.4%3A8080&c=SHORT"))
        assertNull(PairingLink.parse("familyguard://pair?c=ABCD2345"))
        assertNull(PairingLink.parse("familyguard://other?s=http%3A%2F%2F1.2.3.4&c=ABCD2345"))
    }
}

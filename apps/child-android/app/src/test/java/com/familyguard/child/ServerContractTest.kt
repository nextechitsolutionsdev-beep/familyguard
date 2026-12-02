package com.familyguard.child

import com.familyguard.child.data.ApiClient
import com.familyguard.child.data.ApiException
import com.familyguard.child.data.AppUsage
import com.familyguard.child.data.BatteryInfo
import com.familyguard.child.data.Credentials
import com.familyguard.child.data.DataUsage
import com.familyguard.child.data.DeviceInfo
import com.familyguard.child.data.EnrollRequest
import com.familyguard.child.data.Heartbeat
import com.familyguard.child.data.InstalledApp
import com.familyguard.child.data.PendingEvent
import com.familyguard.child.data.PolicyFetch
import com.familyguard.child.data.UsageDay
import com.familyguard.child.data.WebBlock
import com.familyguard.child.policy.PolicyEngine
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.buildJsonObject
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Assume.assumeTrue
import org.junit.Test
import java.time.Instant
import java.time.LocalDate
import java.time.ZoneId

/**
 * Runs the app's real networking + JSON code against a running FamilyGuard server.
 * Skipped unless FG_SERVER and FG_PAIRING_CODE are set (scripts/test-device-contract.ps1 sets them).
 */
class ServerContractTest {
    private class Creds(override val serverUrl: String?, override var deviceToken: String?) : Credentials

    @Test
    fun fullDeviceLifecycleAgainstRealServer() {
        val server = System.getenv("FG_SERVER")
        val code = System.getenv("FG_PAIRING_CODE")
        assumeTrue("FG_SERVER/FG_PAIRING_CODE not set", !server.isNullOrBlank() && !code.isNullOrBlank())

        val creds = Creds(server, null)
        val api = ApiClient(creds)

        // 1. Enroll with the pairing code, exactly like the Connect screen does.
        val enrolled = api.enroll(
            server!!,
            EnrollRequest(code!!, "standard", DeviceInfo("ContractTest", "JVM", "14", 34, "0.1.0"), listOf("app_block", "internet_pause")),
        )
        creds.deviceToken = enrolled.deviceToken
        assertTrue(enrolled.child.name.isNotBlank())

        // 2. Fetch + parse the policy, then confirm ETag caching works.
        val first = api.fetchPolicy(null) as PolicyFetch.Updated
        assertEquals(PolicyFetch.NotModified, api.fetchPolicy(first.etag))

        // 3. Heartbeat with permission state.
        val hb = api.heartbeat(
            Heartbeat(
                first.policy.version, "0.1.0", "standard",
                mapOf("usageAccess" to true, "overlay" to true, "vpn" to true, "notifications" to true), false, listOf("app_block"),
                battery = BatteryInfo(57, false), uninstallProtection = true,
            ),
        )
        assertEquals(first.policy.version, hb.policyVersion)

        // 4. App inventory, usage (incl. the "_other" data bucket) and events, as the service sends them.
        api.putApps(listOf(InstalledApp("com.whatsapp", "WhatsApp", false), InstalledApp("com.zhiliaoapp.musically", "TikTok", false), InstalledApp("com.android.chrome", "Chrome", true)))
        val today = LocalDate.now(ZoneId.of(first.policy.timezone)).toString()
        api.postUsage(
            listOf(
                UsageDay(
                    today,
                    listOf(AppUsage("com.whatsapp", 1200, 5, 0), AppUsage("com.zhiliaoapp.musically", 0, 0, 2)),
                    listOf(DataUsage("com.whatsapp", "wifi", 3_000_000, 500_000), DataUsage("_other", "mobile", 100_000, 0)),
                    listOf(WebBlock("bad-site.com", 3)),
                ),
            ),
        )
        api.postEvents(
            listOf(
                PendingEvent("service_started", Instant.now().toString()),
                PendingEvent("quota_reached", Instant.now().toString(), buildJsonObject { put("bytes", JsonPrimitive(123L)) }),
                PendingEvent("device_booted", Instant.now().toString()),
                PendingEvent("admin_disabled", Instant.now().toString()),
            ),
        )

        // Website rules arrive in the policy and drive the DNS filter.
        if (System.getenv("FG_EXPECT_WEB") != null) {
            val web = first.policy.web
            assertTrue(web.adultFilter && web.safeSearch)
            assertEquals(listOf("bad-site.com"), web.blockedDomains)
            assertEquals(
                com.familyguard.child.vpn.WebDecision.BlockedByParent,
                com.familyguard.child.vpn.WebFilter(web).decide("www.bad-site.com"),
            )
        }

        // 5. If the test runner told us a rule was set by the parent, the engine must enforce it.
        System.getenv("FG_EXPECT_BLOCKED")?.let { pkg ->
            val policy = (api.fetchPolicy(null) as PolicyFetch.Updated).policy
            val decision = PolicyEngine(policy, emptySet()).decideApp(pkg, System.currentTimeMillis(), 0)
            assertTrue("expected $pkg to be blocked, got $decision", decision is com.familyguard.child.policy.AppDecision.Blocked)
        }

        // 6. A wrong token is rejected with the code the service uses to unlink itself.
        val bad = ApiClient(Creds(server, enrolled.deviceId + ".wrong"))
        try {
            bad.fetchPolicy(null)
            throw AssertionError("forged token was accepted")
        } catch (e: ApiException) {
            assertEquals("DEVICE_UNAUTHORIZED", e.code)
        }
    }
}

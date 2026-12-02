package com.familyguard.child

import com.familyguard.child.policy.AppDecision
import com.familyguard.child.policy.AppRule
import com.familyguard.child.policy.BlockReason
import com.familyguard.child.policy.InternetBlockReason
import com.familyguard.child.policy.InternetPolicy
import com.familyguard.child.policy.PauseState
import com.familyguard.child.policy.Policy
import com.familyguard.child.policy.PolicyEngine
import com.familyguard.child.policy.json
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import java.time.Instant

class PolicyEngineTest {
    private val now = Instant.parse("2026-11-28T12:00:00Z").toEpochMilli()
    private val essential = setOf("com.android.launcher3", "com.familyguard.child")

    private fun policy(
        apps: List<AppRule> = emptyList(),
        device: PauseState = PauseState(),
        internet: InternetPolicy = InternetPolicy(),
    ) = Policy(version = 1, childId = "c1", apps = apps, device = device, internet = internet)

    private val rules = listOf(
        AppRule("com.zhiliaoapp.musically", "block"),
        AppRule("com.android.chrome", "limit", 60),
        AppRule("com.whatsapp", "always_allow"),
    )

    @Test fun noPolicyAllowsEverything() {
        assertEquals(AppDecision.Allowed, PolicyEngine(null, essential).decideApp("com.zhiliaoapp.musically", now, 0))
    }

    @Test fun blockedAppIsBlocked() {
        val d = PolicyEngine(policy(rules), essential).decideApp("com.zhiliaoapp.musically", now, 0)
        assertEquals(AppDecision.Blocked(BlockReason.APP_BLOCKED), d)
    }

    @Test fun unknownAppIsAllowed() {
        assertEquals(AppDecision.Allowed, PolicyEngine(policy(rules), essential).decideApp("com.example.game", now, 99999))
    }

    @Test fun timeLimitBlocksOnlyAfterLimit() {
        val e = PolicyEngine(policy(rules), essential)
        assertEquals(AppDecision.Allowed, e.decideApp("com.android.chrome", now, 59 * 60))
        assertEquals(AppDecision.Blocked(BlockReason.TIME_LIMIT, 60), e.decideApp("com.android.chrome", now, 60 * 60))
        assertEquals(1, e.remainingMinutes("com.android.chrome", 59 * 60))
        assertEquals(0, e.remainingMinutes("com.android.chrome", 90 * 60))
    }

    @Test fun devicePauseBlocksAllButEssentialAndAlwaysAllowed() {
        val e = PolicyEngine(policy(rules, device = PauseState(paused = true)), essential)
        assertEquals(AppDecision.Blocked(BlockReason.DEVICE_PAUSED), e.decideApp("com.example.game", now, 0))
        assertEquals(AppDecision.Allowed, e.decideApp("com.whatsapp", now, 0))
        assertEquals(AppDecision.Allowed, e.decideApp("com.android.launcher3", now, 0))
    }

    @Test fun expiredPauseIsIgnored() {
        val e = PolicyEngine(policy(device = PauseState(true, "2026-11-28T11:59:00Z")), essential)
        assertFalse(e.isDevicePaused(now))
        assertEquals(AppDecision.Allowed, e.decideApp("com.example.game", now, 0))
        val active = PolicyEngine(policy(device = PauseState(true, "2026-11-28T12:30:00Z")), essential)
        assertTrue(active.isDevicePaused(now))
    }

    @Test fun internetPauseAndQuota() {
        assertEquals(InternetBlockReason.PAUSED, PolicyEngine(policy(internet = InternetPolicy(paused = true)), essential).decideInternet(now, 0).reason)
        val quota = PolicyEngine(policy(internet = InternetPolicy(dailyQuotaMb = 1024)), essential)
        assertFalse(quota.decideInternet(now, 1023L * 1024 * 1024).blocked)
        val over = quota.decideInternet(now, 1024L * 1024 * 1024)
        assertTrue(over.blocked)
        assertEquals(InternetBlockReason.QUOTA, over.reason)
        assertFalse(PolicyEngine(policy(), essential).decideInternet(now, Long.MAX_VALUE / 2).blocked)
    }

    @Test fun alwaysAllowedSet() {
        assertEquals(setOf("com.whatsapp"), PolicyEngine(policy(rules), essential).alwaysAllowed)
    }

    @Test fun parsesServerJsonAndIgnoresUnknownFields() {
        val raw = """{"schemaVersion":1,"version":7,"childId":"c1","timezone":"Africa/Cairo","generatedAt":"2026-11-28T10:00:00.000Z",
            "device":{"paused":false,"pausedUntil":null},"internet":{"paused":true,"pausedUntil":"2026-11-28T13:00:00.000Z","dailyQuotaMb":null},
            "blockNewApps":false,"apps":[{"packageName":"com.whatsapp","action":"always_allow","dailyLimitMinutes":null}],"futureField":42}"""
        val p = json.decodeFromString(Policy.serializer(), raw)
        assertEquals(7L, p.version)
        assertTrue(PolicyEngine(p, essential).isInternetPaused(now))
        assertEquals("always_allow", p.apps.single().action)
    }
}

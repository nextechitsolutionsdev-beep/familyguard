package com.familyguard.child

import com.familyguard.child.policy.UsageEvent
import com.familyguard.child.policy.UsageMath
import com.familyguard.child.policy.UsageMath.ACTIVITY_PAUSED
import com.familyguard.child.policy.UsageMath.ACTIVITY_RESUMED
import com.familyguard.child.policy.UsageMath.SCREEN_NON_INTERACTIVE
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class UsageMathTest {
    private fun ev(pkg: String, type: Int, sec: Long) = UsageEvent(pkg, type, sec * 1000)

    @Test fun sumsSessionsAndCountsLaunches() {
        val events = listOf(
            ev("yt", ACTIVITY_RESUMED, 0), ev("yt", ACTIVITY_PAUSED, 600),
            ev("wa", ACTIVITY_RESUMED, 600), ev("wa", ACTIVITY_PAUSED, 660),
            ev("yt", ACTIVITY_RESUMED, 700), ev("yt", ACTIVITY_PAUSED, 1000),
        )
        val t = UsageMath.foregroundTotals(events, 0, 2_000_000)
        assertEquals(900L, t.getValue("yt").foregroundSeconds)
        assertEquals(2, t.getValue("yt").launches)
        assertEquals(60L, t.getValue("wa").foregroundSeconds)
    }

    @Test fun activityChangesInsideOneAppAreOneLaunch() {
        val events = listOf(ev("yt", ACTIVITY_RESUMED, 0), ev("yt", ACTIVITY_PAUSED, 10), ev("yt", ACTIVITY_RESUMED, 10), ev("yt", ACTIVITY_PAUSED, 100))
        val t = UsageMath.foregroundTotals(events, 0, 1_000_000)
        assertEquals(100L, t.getValue("yt").foregroundSeconds)
        assertEquals(1, t.getValue("yt").launches)
    }

    @Test fun openSessionCountsUntilNowAndScreenOffCloses() {
        val open = UsageMath.foregroundTotals(listOf(ev("yt", ACTIVITY_RESUMED, 100)), 0, 400_000)
        assertEquals(300L, open.getValue("yt").foregroundSeconds)
        val off = UsageMath.foregroundTotals(listOf(ev("yt", ACTIVITY_RESUMED, 100), ev("android", SCREEN_NON_INTERACTIVE, 160)), 0, 400_000)
        assertEquals(60L, off.getValue("yt").foregroundSeconds)
    }

    @Test fun missingPauseIsClosedByNextResume() {
        val t = UsageMath.foregroundTotals(listOf(ev("a", ACTIVITY_RESUMED, 0), ev("b", ACTIVITY_RESUMED, 50), ev("b", ACTIVITY_PAUSED, 80)), 0, 1_000_000)
        assertEquals(50L, t.getValue("a").foregroundSeconds)
        assertEquals(30L, t.getValue("b").foregroundSeconds)
    }

    @Test fun clipsToWindowStart() {
        val t = UsageMath.foregroundTotals(listOf(ev("a", ACTIVITY_RESUMED, 0), ev("a", ACTIVITY_PAUSED, 100)), 40_000, 1_000_000)
        assertEquals(60L, t.getValue("a").foregroundSeconds)
    }

    @Test fun currentForeground() {
        assertEquals("b", UsageMath.currentForeground(listOf(ev("a", ACTIVITY_RESUMED, 0), ev("b", ACTIVITY_RESUMED, 5)), null))
        assertNull(UsageMath.currentForeground(listOf(ev("a", ACTIVITY_RESUMED, 0), ev("x", SCREEN_NON_INTERACTIVE, 5)), null))
        assertEquals("prev", UsageMath.currentForeground(emptyList(), "prev"))
    }

    @Test fun packageValidation() {
        assertTrue(UsageMath.isValidPackage("com.whatsapp"))
        assertFalse(UsageMath.isValidPackage("android"))
        assertFalse(UsageMath.isValidPackage("com..bad"))
    }
}

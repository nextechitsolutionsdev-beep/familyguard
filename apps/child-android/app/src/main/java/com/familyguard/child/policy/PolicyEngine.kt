package com.familyguard.child.policy

import java.time.Instant

enum class BlockReason { APP_BLOCKED, TIME_LIMIT, DEVICE_PAUSED }

sealed interface AppDecision {
    data object Allowed : AppDecision
    data class Blocked(val reason: BlockReason, val limitMinutes: Int? = null) : AppDecision
}

enum class InternetBlockReason { PAUSED, QUOTA }

data class InternetDecision(val blocked: Boolean, val reason: InternetBlockReason? = null)

/**
 * Pure decision logic (no Android dependencies) so it is fully unit-tested on the JVM.
 *
 * Order of rules for an app:
 *  1. essential packages (phone, launcher, FamilyGuard, settings) are always allowed
 *  2. "always allowed" apps (e.g. WhatsApp) are allowed even while the device is paused
 *  3. device pause blocks everything else
 *  4. app rule: block, or time limit reached
 *  5. otherwise allowed
 */
class PolicyEngine(private val policy: Policy?, private val essential: Set<String>) {

    private val rules: Map<String, AppRule> = policy?.apps?.associateBy { it.packageName } ?: emptyMap()

    val alwaysAllowed: Set<String> = rules.values.filter { it.action == Rules.ALWAYS_ALLOW }.map { it.packageName }.toSet()

    fun isDevicePaused(nowMs: Long): Boolean =
        policy != null && isPauseActive(policy.device.paused, policy.device.pausedUntil, nowMs)

    fun isInternetPaused(nowMs: Long): Boolean =
        policy != null && isPauseActive(policy.internet.paused, policy.internet.pausedUntil, nowMs)

    fun decideApp(pkg: String, nowMs: Long, usedSecondsToday: Long): AppDecision {
        if (policy == null || pkg in essential) return AppDecision.Allowed
        val rule = rules[pkg]
        if (rule?.action == Rules.ALWAYS_ALLOW) return AppDecision.Allowed
        if (isDevicePaused(nowMs)) return AppDecision.Blocked(BlockReason.DEVICE_PAUSED)
        return when (rule?.action) {
            Rules.BLOCK -> AppDecision.Blocked(BlockReason.APP_BLOCKED)
            Rules.LIMIT -> {
                val limit = rule.dailyLimitMinutes ?: return AppDecision.Allowed
                if (usedSecondsToday >= limit * 60L) AppDecision.Blocked(BlockReason.TIME_LIMIT, limit) else AppDecision.Allowed
            }
            else -> AppDecision.Allowed
        }
    }

    fun decideInternet(nowMs: Long, bytesToday: Long): InternetDecision {
        if (policy == null) return InternetDecision(false)
        if (isInternetPaused(nowMs)) return InternetDecision(true, InternetBlockReason.PAUSED)
        val quotaMb = policy.internet.dailyQuotaMb
        if (quotaMb != null && bytesToday >= quotaMb * 1024L * 1024L) return InternetDecision(true, InternetBlockReason.QUOTA)
        return InternetDecision(false)
    }

    /** Minutes left today for a time-limited app, or null if the app has no limit. */
    fun remainingMinutes(pkg: String, usedSecondsToday: Long): Int? {
        val rule = rules[pkg] ?: return null
        if (rule.action != Rules.LIMIT) return null
        val limit = rule.dailyLimitMinutes ?: return null
        return maxOf(0, limit - (usedSecondsToday / 60).toInt())
    }

    companion object {
        /** A pause is active when switched on and its end time (if any) is still in the future. */
        fun isPauseActive(paused: Boolean, untilIso: String?, nowMs: Long): Boolean {
            if (!paused) return false
            if (untilIso == null) return true
            val until = runCatching { Instant.parse(untilIso).toEpochMilli() }.getOrNull() ?: return true
            return nowMs < until
        }
    }
}

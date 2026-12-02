package com.familyguard.child.service

import android.content.Context
import android.content.Intent
import android.content.IntentFilter
import android.os.BatteryManager
import android.os.SystemClock
import android.util.Log
import com.familyguard.child.BuildConfigInfo
import com.familyguard.child.Permissions
import com.familyguard.child.data.ApiClient
import com.familyguard.child.data.ApiException
import com.familyguard.child.data.BatteryInfo
import com.familyguard.child.data.Heartbeat
import com.familyguard.child.data.PendingEvent
import com.familyguard.child.data.PolicyFetch
import com.familyguard.child.data.Prefs
import com.familyguard.child.owner.OwnerEnforcer
import com.familyguard.child.vpn.FamilyGuardVpnService
import java.time.Instant
import kotlin.math.abs

/** Everything the parent sees about the phone's health, sent with every heartbeat. */
object DeviceHealth {
    private const val TAG = "FG.Health"

    val CAPABILITIES = listOf("app_block", "app_time_limit", "usage_report", "data_usage", "internet_pause", "data_quota", "device_pause")

    fun battery(ctx: Context): BatteryInfo? = runCatching {
        val status = ctx.registerReceiver(null, IntentFilter(Intent.ACTION_BATTERY_CHANGED))
        val level = status?.getIntExtra(BatteryManager.EXTRA_LEVEL, -1) ?: -1
        val scale = status?.getIntExtra(BatteryManager.EXTRA_SCALE, -1) ?: -1
        val plugged = (status?.getIntExtra(BatteryManager.EXTRA_PLUGGED, 0) ?: 0) != 0
        if (level < 0 || scale <= 0) null else BatteryInfo((level * 100 / scale).coerceIn(0, 100), plugged)
    }.getOrNull()

    fun heartbeat(ctx: Context, prefs: Prefs): Heartbeat {
        val owner = OwnerEnforcer(ctx)
        val caps = CAPABILITIES + if (owner.isActive) listOf("package_suspend") else emptyList()
        return Heartbeat(
            policyVersion = prefs.policy?.version,
            appVersion = BuildConfigInfo.versionName(ctx),
            mode = if (owner.isActive) "protected" else "standard",
            permissions = Permissions.snapshot(ctx),
            vpnActive = FamilyGuardVpnService.active,
            capabilities = caps,
            battery = battery(ctx),
            uninstallProtection = Permissions.uninstallProtection(ctx),
        )
    }

    /**
     * Records a "phone restarted" event once per boot. Works even if the boot broadcast was missed
     * (some phones delay or drop it): the boot time is derived from the system clocks.
     */
    fun noteBootIfNew(prefs: Prefs) {
        val bootEpoch = System.currentTimeMillis() - SystemClock.elapsedRealtime()
        val last = prefs.lastBootEpoch
        if (last == 0L || abs(bootEpoch - last) > 60_000) {
            if (last != 0L) {
                prefs.addEvent(PendingEvent("device_booted", Instant.ofEpochMilli(bootEpoch).toString()))
            }
            prefs.lastBootEpoch = bootEpoch
        }
    }

    /** Sends queued events right now (used when the phone is shutting down or admin is switched off). */
    fun flushEventsNow(ctx: Context) {
        val prefs = Prefs(ctx)
        if (!prefs.isEnrolled) return
        val events = prefs.pendingEvents().take(100)
        if (events.isEmpty()) return
        try {
            ApiClient(prefs, quick = true).postEvents(events)
            prefs.removeEvents(events.size)
        } catch (e: Exception) {
            Log.w(TAG, "flush failed (will retry later): ${e.message}")
        }
    }

    /**
     * One complete sync without the foreground service: policy, heartbeat, events.
     * Used by the 15-minute watchdog so the parent still sees the phone online if Android refused to
     * (re)start the service in the background.
     */
    fun syncOnce(ctx: Context): Boolean {
        val prefs = Prefs(ctx)
        if (!prefs.isEnrolled) return false
        val api = ApiClient(prefs)
        return try {
            noteBootIfNew(prefs)
            when (val r = api.fetchPolicy(prefs.policyEtag)) {
                is PolicyFetch.Updated -> {
                    prefs.policy = r.policy
                    prefs.policyEtag = r.etag
                }
                PolicyFetch.NotModified -> Unit
            }
            api.heartbeat(heartbeat(ctx, prefs))
            val events = prefs.pendingEvents().take(100)
            if (events.isNotEmpty()) {
                api.postEvents(events)
                prefs.removeEvents(events.size)
            }
            prefs.lastSyncAt = System.currentTimeMillis()
            true
        } catch (e: ApiException) {
            if (e.code == "DEVICE_RETIRED" || e.code == "DEVICE_UNAUTHORIZED" || e.code == "DEVICE_UNINSTALL") prefs.clearEnrollment()
            if (e.code == "DEVICE_UNINSTALL") SelfRemoval.begin(ctx)
            false
        } catch (e: Exception) {
            false
        }
    }
}

package com.familyguard.child.owner

import android.app.admin.DeviceAdminReceiver
import android.app.admin.DevicePolicyManager
import android.content.ComponentName
import android.content.Context
import android.os.Build
import android.os.UserManager
import android.content.Intent
import android.util.Log
import com.familyguard.child.Localized
import com.familyguard.child.R
import com.familyguard.child.data.PendingEvent
import com.familyguard.child.data.Prefs
import com.familyguard.child.service.DeviceHealth
import java.time.Instant

/**
 * Device-admin receiver.
 *  - Standard Mode: optional "uninstall protection". The child must switch it off in Settings before
 *    Android allows uninstalling FamilyGuard; when that happens we warn them and tell the parent immediately.
 *  - Protected Mode: required for Device Owner.
 */
class FamilyGuardAdminReceiver : DeviceAdminReceiver() {
    override fun onEnabled(context: Context, intent: Intent) {
        Prefs(context).addEvent(PendingEvent("admin_enabled", Instant.now().toString()))
    }

    /** Text shown by Android in the "deactivate?" dialog. */
    override fun onDisableRequested(context: Context, intent: Intent): CharSequence =
        Localized.context(context).getString(R.string.admin_disable_warning)

    override fun onDisabled(context: Context, intent: Intent) {
        Prefs(context).addEvent(PendingEvent("admin_disabled", Instant.now().toString()))
        // Try to tell the parent right away: uninstalling may follow within seconds.
        val pending = goAsync()
        Thread {
            try {
                DeviceHealth.flushEventsNow(context)
            } finally {
                pending.finish()
            }
        }.start()
    }
}

/**
 * Protected Mode enforcement: when FamilyGuard is the Device Owner, Android itself refuses to open
 * blocked apps (package suspension) and the child cannot uninstall FamilyGuard or boot into safe mode.
 *
 * STATUS: implemented but NOT tested on a real device (needs a factory-reset phone + QR provisioning).
 * On normal phones [isActive] is false and nothing here runs.
 */
class OwnerEnforcer(private val context: Context) {
    private val dpm = context.getSystemService(Context.DEVICE_POLICY_SERVICE) as DevicePolicyManager
    private val admin = ComponentName(context, FamilyGuardAdminReceiver::class.java)
    private var suspended: Set<String> = emptySet()
    private var baselineApplied = false

    val isActive: Boolean get() = dpm.isDeviceOwnerApp(context.packageName)

    /** One-time hardening applied when we are Device Owner. */
    fun applyBaseline() {
        if (!isActive || baselineApplied) return
        try {
            dpm.setUninstallBlocked(admin, context.packageName, true)
            listOf(
                UserManager.DISALLOW_SAFE_BOOT,
                UserManager.DISALLOW_ADD_USER,
                UserManager.DISALLOW_DEBUGGING_FEATURES,
                UserManager.DISALLOW_INSTALL_UNKNOWN_SOURCES,
                UserManager.DISALLOW_CONFIG_DATE_TIME,
            ).forEach { dpm.addUserRestriction(admin, it) }
            if (Build.VERSION.SDK_INT >= 30) dpm.setUserControlDisabledPackages(admin, listOf(context.packageName))
            baselineApplied = true
        } catch (e: Exception) {
            Log.e("FG.Owner", "baseline failed: ${e.message}")
        }
    }

    /** Suspends exactly [shouldSuspend]; un-suspends apps that are allowed again. */
    fun syncSuspended(shouldSuspend: Set<String>) {
        if (!isActive) return
        try {
            val toRelease = (suspended - shouldSuspend).toTypedArray()
            if (toRelease.isNotEmpty()) dpm.setPackagesSuspended(admin, toRelease, false)
            val toSuspend = (shouldSuspend - suspended).toTypedArray()
            val failed = if (toSuspend.isNotEmpty()) dpm.setPackagesSuspended(admin, toSuspend, true).toSet() else emptySet()
            suspended = shouldSuspend - failed
        } catch (e: Exception) {
            Log.e("FG.Owner", "suspend failed: ${e.message}")
        }
    }
}

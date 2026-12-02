package com.familyguard.child

import android.app.AppOpsManager
import android.app.admin.DevicePolicyManager
import android.content.ComponentName
import com.familyguard.child.owner.FamilyGuardAdminReceiver
import android.content.Context
import android.content.Intent
import android.net.Uri
import android.net.VpnService
import android.os.Build
import android.os.PowerManager
import android.os.Process
import android.provider.Settings
import androidx.core.app.NotificationManagerCompat

/** Checks and settings shortcuts for the special permissions FamilyGuard needs. */
object Permissions {
    fun usageAccess(ctx: Context): Boolean {
        val ops = ctx.getSystemService(Context.APP_OPS_SERVICE) as AppOpsManager
        val mode = if (Build.VERSION.SDK_INT >= 29) {
            ops.unsafeCheckOpNoThrow(AppOpsManager.OPSTR_GET_USAGE_STATS, Process.myUid(), ctx.packageName)
        } else {
            @Suppress("DEPRECATION")
            ops.checkOpNoThrow(AppOpsManager.OPSTR_GET_USAGE_STATS, Process.myUid(), ctx.packageName)
        }
        return mode == AppOpsManager.MODE_ALLOWED
    }

    fun overlay(ctx: Context): Boolean = Settings.canDrawOverlays(ctx)

    fun vpnConsent(ctx: Context): Boolean = VpnService.prepare(ctx) == null

    fun notifications(ctx: Context): Boolean = NotificationManagerCompat.from(ctx).areNotificationsEnabled()

    fun batteryUnrestricted(ctx: Context): Boolean =
        (ctx.getSystemService(Context.POWER_SERVICE) as PowerManager).isIgnoringBatteryOptimizations(ctx.packageName)

    /**
     * Optional "uninstall protection" (device admin). While on, Android won't uninstall FamilyGuard until it is
     * switched off in Settings — and switching it off tells the parent. It does NOT make uninstalling impossible.
     */
    fun uninstallProtection(ctx: Context): Boolean {
        val dpm = ctx.getSystemService(Context.DEVICE_POLICY_SERVICE) as DevicePolicyManager
        return dpm.isAdminActive(ComponentName(ctx, FamilyGuardAdminReceiver::class.java))
    }

    fun uninstallProtectionIntent(ctx: Context, explanation: String): Intent =
        Intent(DevicePolicyManager.ACTION_ADD_DEVICE_ADMIN)
            .putExtra(DevicePolicyManager.EXTRA_DEVICE_ADMIN, ComponentName(ctx, FamilyGuardAdminReceiver::class.java))
            .putExtra(DevicePolicyManager.EXTRA_ADD_EXPLANATION, explanation)

    /**
     * "Private DNS" set to a specific provider (Settings > Connections > More > Private DNS) makes the phone
     * skip our website filter. "Automatic" or "Off" are fine.
     */
    fun privateDnsOk(ctx: Context): Boolean =
        runCatching { Settings.Global.getString(ctx.contentResolver, "private_dns_mode") != "hostname" }.getOrDefault(true)

    /** Reported to the parent dashboard in every heartbeat. */
    fun snapshot(ctx: Context): Map<String, Boolean> = mapOf(
        "usageAccess" to usageAccess(ctx),
        "overlay" to overlay(ctx),
        "vpn" to vpnConsent(ctx),
        "notifications" to notifications(ctx),
        "privateDns" to privateDnsOk(ctx),
    )

    /** The two permissions without which app rules cannot work at all. */
    fun essentialGranted(ctx: Context) = usageAccess(ctx) && overlay(ctx)

    fun usageAccessIntent(): Intent = Intent(Settings.ACTION_USAGE_ACCESS_SETTINGS)

    fun overlayIntent(ctx: Context): Intent =
        Intent(Settings.ACTION_MANAGE_OVERLAY_PERMISSION, Uri.parse("package:${ctx.packageName}"))

    fun notificationSettingsIntent(ctx: Context): Intent =
        Intent(Settings.ACTION_APP_NOTIFICATION_SETTINGS).putExtra(Settings.EXTRA_APP_PACKAGE, ctx.packageName)

    fun batteryIntent(): Intent = Intent(Settings.ACTION_IGNORE_BATTERY_OPTIMIZATION_SETTINGS)
}

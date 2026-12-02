package com.familyguard.child.service

import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.PendingIntent
import android.app.admin.DevicePolicyManager
import android.content.ComponentName
import android.content.Context
import android.content.Intent
import android.net.Uri
import android.os.Build
import android.util.Log
import androidx.core.app.NotificationCompat
import com.familyguard.child.Localized
import com.familyguard.child.R
import com.familyguard.child.data.Prefs
import com.familyguard.child.owner.FamilyGuardAdminReceiver
import com.familyguard.child.vpn.FamilyGuardVpnService

/**
 * The parent pressed "Uninstall from the phone". Android never lets an app remove itself silently
 * (only Device Owner apps can), so we:
 *  1. switch our own uninstall protection (device admin) off, and stop any VPN/blocking
 *  2. open Android's "Uninstall FamilyGuard?" dialog, plus a notification in case the screen was off
 * Whoever holds the phone confirms with one tap.
 */
object SelfRemoval {
    private const val CHANNEL = "actions"
    private const val NOTIF_ID = 7

    fun deleteIntent(ctx: Context): Intent =
        Intent(Intent.ACTION_DELETE, Uri.parse("package:${ctx.packageName}")).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)

    fun begin(ctx: Context) {
        Prefs(ctx).uninstallRequested = true
        FamilyGuardVpnService.unblock(ctx)
        runCatching {
            val dpm = ctx.getSystemService(Context.DEVICE_POLICY_SERVICE) as DevicePolicyManager
            val admin = ComponentName(ctx, FamilyGuardAdminReceiver::class.java)
            if (dpm.isAdminActive(admin) && !dpm.isDeviceOwnerApp(ctx.packageName)) dpm.removeActiveAdmin(admin)
        }.onFailure { Log.w("FG.Remove", "could not remove admin: ${it.message}") }

        val text = Localized.context(ctx)
        val nm = ctx.getSystemService(Context.NOTIFICATION_SERVICE) as NotificationManager
        if (Build.VERSION.SDK_INT >= 26) {
            nm.createNotificationChannel(NotificationChannel(CHANNEL, text.getString(R.string.uninstall_title), NotificationManager.IMPORTANCE_HIGH))
        }
        val tap = PendingIntent.getActivity(ctx, 1, deleteIntent(ctx), PendingIntent.FLAG_IMMUTABLE)
        nm.notify(
            NOTIF_ID,
            NotificationCompat.Builder(ctx, CHANNEL)
                .setSmallIcon(R.drawable.ic_launcher)
                .setContentTitle(text.getString(R.string.uninstall_title))
                .setContentText(text.getString(R.string.uninstall_notif))
                .setContentIntent(tap)
                .setAutoCancel(true)
                .setPriority(NotificationCompat.PRIORITY_HIGH)
                .build(),
        )
        // Show the dialog right away when Android allows it (app visible / overlay permission).
        runCatching { ctx.startActivity(deleteIntent(ctx)) }
    }
}

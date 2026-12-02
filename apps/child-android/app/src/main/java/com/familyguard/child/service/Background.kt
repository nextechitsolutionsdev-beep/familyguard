package com.familyguard.child.service

import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import androidx.work.Constraints
import androidx.work.CoroutineWorker
import androidx.work.ExistingPeriodicWorkPolicy
import androidx.work.ExistingWorkPolicy
import androidx.work.NetworkType
import androidx.work.OneTimeWorkRequestBuilder
import androidx.work.PeriodicWorkRequestBuilder
import androidx.work.WorkManager
import androidx.work.WorkerParameters
import com.familyguard.child.data.Prefs
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import java.util.concurrent.TimeUnit

/**
 * After a reboot (or app update) Android sends BOOT_COMPLETED. We then:
 *  1. start the enforcement service (rules apply again immediately, even before internet is back)
 *  2. queue an expedited one-off sync as a backup, which runs as soon as the network is up
 */
class BootReceiver : BroadcastReceiver() {
    override fun onReceive(context: Context, intent: Intent) {
        if (!Prefs(context).isEnrolled) return
        EnforcementService.start(context, syncNow = true)
        WatchdogWorker.syncSoon(context)
    }
}

/**
 * Safety net every 15 minutes (Android's minimum):
 *  - if the enforcement service is not running, try to start it
 *  - always do one direct sync, so the parent sees the phone online even if Android refuses to
 *    start the service from the background (some phone makers do this)
 */
class WatchdogWorker(ctx: Context, params: WorkerParameters) : CoroutineWorker(ctx, params) {
    override suspend fun doWork(): Result {
        if (!Prefs(applicationContext).isEnrolled) return Result.success()
        if (!EnforcementService.running) EnforcementService.start(applicationContext, syncNow = true)
        if (!EnforcementService.running) withContext(Dispatchers.IO) { DeviceHealth.syncOnce(applicationContext) }
        return Result.success()
    }

    companion object {
        private val online = Constraints.Builder().setRequiredNetworkType(NetworkType.CONNECTED).build()

        fun schedule(ctx: Context) {
            val req = PeriodicWorkRequestBuilder<WatchdogWorker>(15, TimeUnit.MINUTES).build()
            WorkManager.getInstance(ctx).enqueueUniquePeriodicWork("fg-watchdog", ExistingPeriodicWorkPolicy.KEEP, req)
        }

        /** One-off sync as soon as there is internet (used right after boot). */
        fun syncSoon(ctx: Context) {
            val req = OneTimeWorkRequestBuilder<WatchdogWorker>()
                .setConstraints(online)
                .build()
            WorkManager.getInstance(ctx).enqueueUniqueWork("fg-boot-sync", ExistingWorkPolicy.REPLACE, req)
        }
    }
}

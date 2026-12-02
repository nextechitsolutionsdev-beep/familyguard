package com.familyguard.child

import android.app.Application
import android.content.Context
import android.os.Build
import com.familyguard.child.service.EnforcementService
import com.familyguard.child.service.WatchdogWorker

class FamilyGuardApp : Application() {
    override fun onCreate() {
        super.onCreate()
        WatchdogWorker.schedule(this)
        EnforcementService.start(this)
    }
}

object BuildConfigInfo {
    fun versionName(ctx: Context): String = runCatching {
        @Suppress("DEPRECATION")
        ctx.packageManager.getPackageInfo(ctx.packageName, 0).versionName ?: "?"
    }.getOrDefault("?")

    fun deviceSummary() = "${Build.MANUFACTURER} ${Build.MODEL}"
}

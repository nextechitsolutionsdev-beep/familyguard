package com.familyguard.child.service

import android.app.Notification
import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.PendingIntent
import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.content.IntentFilter
import android.content.pm.ServiceInfo
import android.os.Build
import android.os.PowerManager
import android.os.SystemClock
import android.util.Log
import androidx.core.app.NotificationCompat
import androidx.core.app.ServiceCompat
import androidx.core.content.ContextCompat
import androidx.lifecycle.LifecycleService
import androidx.lifecycle.lifecycleScope
import com.familyguard.child.Localized
import com.familyguard.child.Permissions
import com.familyguard.child.R
import com.familyguard.child.block.BlockOverlay
import com.familyguard.child.data.ApiClient
import com.familyguard.child.data.ApiException
import com.familyguard.child.data.AppUsage
import com.familyguard.child.data.IconUpload
import com.familyguard.child.data.PendingEvent
import com.familyguard.child.data.PolicyFetch
import com.familyguard.child.data.Prefs
import com.familyguard.child.data.UsageDay
import com.familyguard.child.data.WebBlock
import com.familyguard.child.owner.OwnerEnforcer
import com.familyguard.child.policy.AppDecision
import com.familyguard.child.policy.AppTotals
import com.familyguard.child.policy.InternetBlockReason
import com.familyguard.child.policy.PolicyEngine
import com.familyguard.child.ui.MainActivity
import com.familyguard.child.usage.AppCatalog
import com.familyguard.child.usage.DataUsageCollector
import com.familyguard.child.usage.Day
import com.familyguard.child.usage.UsageCollector
import com.familyguard.child.vpn.FamilyGuardVpnService
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.delay
import kotlinx.coroutines.isActive
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.buildJsonObject
import java.time.Instant
import kotlin.math.abs

/**
 * The heart of the child app. Runs as a visible foreground service and:
 *  - every second: checks which app is on screen and covers it if it isn't allowed
 *  - every 20 s:   fetches the parent's latest rules (cheap: HTTP 304 when nothing changed)
 *  - every 30 s:   recomputes today's screen time + data use, applies internet pause / quota
 *  - every 60 s:   heartbeat (online status + permission health) and pending alerts
 *  - every 5 min:  uploads usage totals; app list every 30 min or when apps change
 * Rules keep being enforced when the phone is offline (cached policy).
 */
class EnforcementService : LifecycleService() {
    private lateinit var prefs: Prefs
    private lateinit var api: ApiClient
    private lateinit var usage: UsageCollector
    private lateinit var data: DataUsageCollector
    private lateinit var catalog: AppCatalog
    private lateinit var overlay: BlockOverlay
    private lateinit var owner: OwnerEnforcer

    @Volatile private var engine = PolicyEngine(null, emptySet())
    @Volatile private var essential: Set<String> = emptySet()
    @Volatile private var todayTotals: Map<String, AppTotals> = emptyMap()
    @Volatile private var todayBytes = 0L
    @Volatile private var inventoryDirty = true
    private var lastBlockedPkg: String? = null
    private var clockOffset = 0L

    private val receiver = object : BroadcastReceiver() {
        override fun onReceive(c: Context, intent: Intent) {
            when (intent.action) {
                Intent.ACTION_PACKAGE_ADDED, Intent.ACTION_PACKAGE_REMOVED -> {
                    inventoryDirty = true
                    essential = catalog.essentialPackages()
                }
                Intent.ACTION_TIME_CHANGED -> checkClock(report = true)
                Intent.ACTION_SHUTDOWN -> {
                    // Tell the parent "switched off" so a later silence isn't mistaken for uninstalling.
                    prefs.addEvent(PendingEvent("device_shutdown", Instant.now().toString()))
                    val pending = goAsync()
                    Thread { try { DeviceHealth.flushEventsNow(applicationContext) } finally { pending.finish() } }.start()
                }
            }
        }
    }

    override fun onCreate() {
        super.onCreate()
        prefs = Prefs(this)
        api = ApiClient(prefs)
        usage = UsageCollector(this)
        data = DataUsageCollector(this)
        catalog = AppCatalog(this)
        overlay = BlockOverlay(applicationContext)
        owner = OwnerEnforcer(this)
        startAsForeground()
        essential = catalog.essentialPackages()
        engine = PolicyEngine(prefs.policy, essential)
        checkClock(report = false)

        ContextCompat.registerReceiver(
            this, receiver,
            IntentFilter().apply { addAction(Intent.ACTION_TIME_CHANGED); addAction(Intent.ACTION_SHUTDOWN) },
            ContextCompat.RECEIVER_NOT_EXPORTED,
        )
        ContextCompat.registerReceiver(
            this, receiver,
            IntentFilter().apply { addAction(Intent.ACTION_PACKAGE_ADDED); addAction(Intent.ACTION_PACKAGE_REMOVED); addDataScheme("package") },
            ContextCompat.RECEIVER_NOT_EXPORTED,
        )
        owner.applyBaseline()
        DeviceHealth.noteBootIfNew(prefs)
        prefs.addEvent(PendingEvent("service_started", Instant.now().toString()))

        lifecycleScope.launch { loop(1_000) { enforceTick() } }
        lifecycleScope.launch(Dispatchers.IO) { loop(20_000) { syncPolicy() } }
        lifecycleScope.launch(Dispatchers.IO) { loop(30_000) { statsTick() } }
        lifecycleScope.launch(Dispatchers.IO) { delay(5_000); loop(60_000) { heartbeat() } }
        lifecycleScope.launch(Dispatchers.IO) {
            delay(10_000)
            var n = 0
            loop(5 * 60_000) {
                uploadUsage()
                if (inventoryDirty || n % 6 == 0) uploadInventory()
                n++
            }
        }
        lifecycleScope.launch(Dispatchers.IO) { loop(15_000) { if (inventoryDirty) uploadInventory() } }
        // Blocked websites reach the parent within ~30 s instead of waiting for the 5-minute upload.
        lifecycleScope.launch(Dispatchers.IO) {
            loop(30_000) {
                if (FamilyGuardVpnService.webReportPending) {
                    FamilyGuardVpnService.webReportPending = false
                    uploadUsage()
                }
            }
        }
        running = true
    }

    override fun onStartCommand(intent: Intent?, flags: Int, startId: Int): Int {
        super.onStartCommand(intent, flags, startId)
        if (intent?.action == ACTION_SYNC_NOW) {
            // Opening the app = "refresh everything now" (rules, app list + icons, usage).
            inventoryDirty = true
            lifecycleScope.launch(Dispatchers.IO) {
                runCatching { syncPolicy() }
                runCatching { statsTick() }
                runCatching { uploadUsage() }
            }
        }
        return START_STICKY
    }

    override fun onDestroy() {
        running = false
        runCatching { unregisterReceiver(receiver) }
        overlay.hide()
        super.onDestroy()
    }

    private suspend fun loop(periodMs: Long, block: suspend () -> Unit) {
        while (lifecycleScope.isActive) {
            try {
                block()
            } catch (e: ApiException) {
                handleApiError(e)
            } catch (e: Exception) {
                if (!ApiClient.isNetworkError(e)) Log.w(TAG, "tick failed", e)
            }
            delay(periodMs)
        }
    }

    // ---------- enforcement ----------

    private suspend fun enforceTick() {
        if (!prefs.isEnrolled) return shutdown()
        val pm = getSystemService(POWER_SERVICE) as PowerManager
        if (!pm.isInteractive || !Permissions.usageAccess(this)) {
            overlay.hide()
            return
        }
        val now = System.currentTimeMillis()
        val fg = withContext(Dispatchers.IO) { usage.currentForeground(now) }
        if (fg == null || fg == packageName) {
            overlay.hide()
            lastBlockedPkg = null
            return
        }
        val used = todayTotals[fg]?.foregroundSeconds ?: 0L
        when (val d = engine.decideApp(fg, now, used)) {
            is AppDecision.Blocked -> {
                overlay.show(catalog.label(fg), d.reason, d.limitMinutes)
                if (lastBlockedPkg != fg) {
                    lastBlockedPkg = fg
                    prefs.incrementBlocked(today().toString(), fg)
                }
            }
            AppDecision.Allowed -> {
                overlay.hide()
                lastBlockedPkg = null
            }
        }
    }

    private fun statsTick() {
        if (!prefs.isEnrolled) return
        val zone = Day.zone(prefs.policy?.timezone)
        val start = Day.startMs(Day.today(zone), zone)
        val now = System.currentTimeMillis()
        if (Permissions.usageAccess(this)) {
            todayTotals = usage.totals(start, now)
            todayBytes = data.perApp(start, now).sumOf { it.rxBytes + it.txBytes }
        }
        applyInternet(now)
        applyOwnerSuspension(now)
        StatusStore.update(this, todayTotals, todayBytes)
    }

    private fun applyInternet(now: Long) {
        val decision = engine.decideInternet(now, todayBytes)
        if (decision.blocked) {
            FamilyGuardVpnService.block(this, engine.alwaysAllowed)
            if (decision.reason == InternetBlockReason.QUOTA) {
                val date = today().toString()
                if (prefs.quotaNotifiedDate != date) {
                    prefs.quotaNotifiedDate = date
                    prefs.addEvent(PendingEvent("quota_reached", Instant.now().toString(), buildJsonObject { put("bytes", JsonPrimitive(todayBytes)) }))
                }
            }
        } else {
            // Not paused: run the website filter if the parent switched anything on, otherwise no VPN at all.
            val web = prefs.policy?.web
            if (web != null && web.isActive) FamilyGuardVpnService.filter(this, web) else FamilyGuardVpnService.unblock(this)
        }
    }

    /** Protected Mode only: let Android itself suspend apps that are not allowed right now. */
    private fun applyOwnerSuspension(now: Long) {
        if (!owner.isActive) return
        val apps = catalog.launchableApps().map { it.packageName }
        val blocked = apps.filter { engine.decideApp(it, now, todayTotals[it]?.foregroundSeconds ?: 0L) is AppDecision.Blocked }
        owner.syncSuspended(blocked.toSet())
    }

    // ---------- sync with the parent ----------

    private fun syncPolicy() {
        if (!prefs.isEnrolled) return
        when (val r = api.fetchPolicy(prefs.policyEtag)) {
            PolicyFetch.NotModified -> Unit
            is PolicyFetch.Updated -> {
                prefs.policy = r.policy
                prefs.policyEtag = r.etag
                engine = PolicyEngine(r.policy, essential)
                Log.i(TAG, "new policy v${r.policy.version}")
                applyInternet(System.currentTimeMillis())
                applyOwnerSuspension(System.currentTimeMillis())
                StatusStore.update(this, todayTotals, todayBytes)
            }
        }
        prefs.lastSyncAt = System.currentTimeMillis()
    }

    private fun heartbeat() {
        if (!prefs.isEnrolled) return
        val res = api.heartbeat(DeviceHealth.heartbeat(this, prefs))
        if (res.policyVersion != prefs.policy?.version) syncPolicy()
        val events = prefs.pendingEvents().take(100)
        if (events.isNotEmpty()) {
            api.postEvents(events)
            prefs.removeEvents(events.size)
        }
    }

    private fun uploadUsage() {
        if (!prefs.isEnrolled || !Permissions.usageAccess(this)) return
        val zone = Day.zone(prefs.policy?.timezone)
        val today = Day.today(zone)
        val now = System.currentTimeMillis()
        // Re-send yesterday too, so the last minutes before midnight are never lost (uploads are idempotent).
        val days = listOf(today.minusDays(1), today).map { date ->
            val start = Day.startMs(date, zone)
            val end = minOf(now, Day.startMs(date.plusDays(1), zone))
            val totals = usage.totals(start, end)
            val blocked = prefs.blockedCounts(date.toString())
            val apps = (totals.keys + blocked.keys)
                .filter { com.familyguard.child.policy.UsageMath.isValidPackage(it) && it != packageName }
                .map { AppUsage(it, totals[it]?.foregroundSeconds ?: 0L, totals[it]?.launches ?: 0, blocked[it] ?: 0) }
            val web = prefs.webBlockedCounts(date.toString()).map { (domain, count) -> WebBlock(domain, count) }
            UsageDay(date.toString(), apps, data.perApp(start, end), web)
        }
        api.postUsage(days)
    }

    private fun uploadInventory() {
        if (!prefs.isEnrolled) return
        inventoryDirty = false
        try {
            val entries = catalog.inventory(withIcons = true)
            val res = api.putApps(entries.map { it.app })
            // Upload only icons the server doesn't have yet, 20 at a time.
            val missing = res.missingIcons.toSet()
            entries.filter { it.app.iconHash in missing && it.iconPng != null }
                .distinctBy { it.app.iconHash }
                .chunked(20)
                .forEach { chunk ->
                    api.putIcons(chunk.map { IconUpload(it.app.iconHash!!, android.util.Base64.encodeToString(it.iconPng, android.util.Base64.NO_WRAP)) })
                }
        } catch (e: Exception) {
            inventoryDirty = true
            throw e
        }
    }

    private fun handleApiError(e: ApiException) {
        if (e.code == "DEVICE_RETIRED" || e.code == "DEVICE_UNAUTHORIZED" || e.code == "DEVICE_UNINSTALL") {
            Log.w(TAG, "device unlinked by parent (${e.code})")
            prefs.clearEnrollment()
            shutdown()
            if (e.code == "DEVICE_UNINSTALL") SelfRemoval.begin(applicationContext)
        } else {
            Log.w(TAG, "api error ${e.status} ${e.code}")
        }
    }

    private fun shutdown() {
        overlay.hide()
        FamilyGuardVpnService.unblock(this)
        owner.syncSuspended(emptySet())
        StatusStore.clear()
        stopSelf()
    }

    /** Detects manual clock changes (used to escape schedules) and tells the parent. */
    private fun checkClock(report: Boolean) {
        val offset = System.currentTimeMillis() - SystemClock.elapsedRealtime()
        if (report && abs(offset - clockOffset) > 2 * 60_000) {
            prefs.addEvent(
                PendingEvent("clock_changed", Instant.now().toString(), buildJsonObject { put("shiftSeconds", JsonPrimitive((offset - clockOffset) / 1000)) }),
            )
        }
        clockOffset = offset
    }

    private fun today() = Day.today(Day.zone(prefs.policy?.timezone))

    // ---------- foreground notification ----------

    private fun startAsForeground() {
        val ctx = Localized.context(this)
        val nm = getSystemService(NOTIFICATION_SERVICE) as NotificationManager
        if (Build.VERSION.SDK_INT >= 26) {
            nm.createNotificationChannel(NotificationChannel(CHANNEL, ctx.getString(R.string.channel_status), NotificationManager.IMPORTANCE_LOW))
        }
        val open = PendingIntent.getActivity(this, 0, Intent(this, MainActivity::class.java), PendingIntent.FLAG_IMMUTABLE)
        val notification: Notification = NotificationCompat.Builder(this, CHANNEL)
            .setSmallIcon(R.drawable.ic_launcher)
            .setContentTitle(ctx.getString(R.string.notif_active))
            .setContentText(ctx.getString(R.string.notif_active_body))
            .setContentIntent(open)
            .setOngoing(true)
            .build()
        val type = if (Build.VERSION.SDK_INT >= 34) ServiceInfo.FOREGROUND_SERVICE_TYPE_SPECIAL_USE else 0
        ServiceCompat.startForeground(this, NOTIF_ID, notification, type)
    }

    companion object {
        private const val TAG = "FG.Service"
        private const val CHANNEL = "status"
        private const val NOTIF_ID = 1
        const val ACTION_SYNC_NOW = "com.familyguard.child.SYNC_NOW"

        @Volatile var running = false
            private set

        /** Starts the service if the phone is linked. Safe to call often. */
        fun start(ctx: Context, syncNow: Boolean = false) {
            if (!Prefs(ctx).isEnrolled) return
            val intent = Intent(ctx, EnforcementService::class.java)
            if (syncNow) intent.action = ACTION_SYNC_NOW
            try {
                ContextCompat.startForegroundService(ctx, intent)
            } catch (e: Exception) {
                // Android may refuse to start it from the background; WorkManager retries later.
                Log.w(TAG, "could not start service: ${e.message}")
            }
        }
    }
}

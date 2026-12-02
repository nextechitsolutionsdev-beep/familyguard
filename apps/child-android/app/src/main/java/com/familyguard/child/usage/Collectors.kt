package com.familyguard.child.usage

import android.app.usage.NetworkStats
import android.app.usage.NetworkStatsManager
import android.app.usage.UsageEvents
import android.app.usage.UsageStatsManager
import android.content.Context
import android.content.Intent
import android.content.pm.ApplicationInfo
import android.content.pm.PackageManager
import android.net.ConnectivityManager
import android.os.Build
import android.telecom.TelecomManager
import android.util.Log
import com.familyguard.child.data.DataUsage
import com.familyguard.child.data.InstalledApp
import com.familyguard.child.policy.AppTotals
import com.familyguard.child.policy.UsageEvent
import com.familyguard.child.policy.UsageMath
import java.time.LocalDate
import java.time.ZoneId

private const val TAG = "FG.Usage"

/** Local-day helpers in the child's time zone. */
object Day {
    fun zone(tz: String?): ZoneId = runCatching { ZoneId.of(tz ?: "") }.getOrDefault(ZoneId.systemDefault())
    fun today(zone: ZoneId): LocalDate = LocalDate.now(zone)
    fun startMs(date: LocalDate, zone: ZoneId): Long = date.atStartOfDay(zone).toInstant().toEpochMilli()
}

/** Reads app usage from Android's UsageStatsManager (requires the "Usage access" permission). */
class UsageCollector(context: Context) {
    private val usm = context.getSystemService(Context.USAGE_STATS_SERVICE) as UsageStatsManager
    private var lastQuery = 0L
    private var foreground: String? = null

    private fun events(start: Long, end: Long): List<UsageEvent> {
        val out = ArrayList<UsageEvent>()
        val iter = usm.queryEvents(start, end) ?: return out
        val e = UsageEvents.Event()
        while (iter.hasNextEvent()) {
            iter.getNextEvent(e)
            when (e.eventType) {
                UsageMath.ACTIVITY_RESUMED, UsageMath.ACTIVITY_PAUSED, UsageMath.ACTIVITY_STOPPED,
                UsageMath.SCREEN_NON_INTERACTIVE, UsageMath.DEVICE_SHUTDOWN -> out.add(UsageEvent(e.packageName ?: "", e.eventType, e.timeStamp))
            }
        }
        return out
    }

    /** Per-app foreground time and launches between start and end. */
    fun totals(start: Long, end: Long): Map<String, AppTotals> = UsageMath.foregroundTotals(events(start, end), start, end)

    /**
     * The app currently on screen. Reads only new events since the last call (cheap enough for every second).
     */
    fun currentForeground(now: Long = System.currentTimeMillis()): String? {
        val from = if (lastQuery == 0L) now - 30 * 60_000L else lastQuery - 2_000L
        foreground = UsageMath.currentForeground(events(from, now), foreground)
        lastQuery = now
        return foreground
    }
}

/** Reads internet usage per app from NetworkStatsManager (also needs "Usage access"). */
class DataUsageCollector(private val context: Context) {
    private val nsm = context.getSystemService(Context.NETWORK_STATS_SERVICE) as NetworkStatsManager
    private val pm = context.packageManager

    fun perApp(start: Long, end: Long): List<DataUsage> {
        val totals = HashMap<Pair<String, String>, LongArray>()
        for ((type, name) in listOf(ConnectivityManager.TYPE_WIFI to "wifi", ConnectivityManager.TYPE_MOBILE to "mobile")) {
            try {
                @Suppress("DEPRECATION")
                val stats = nsm.querySummary(type, null, start, end) ?: continue
                val bucket = NetworkStats.Bucket()
                while (stats.hasNextBucket()) {
                    stats.getNextBucket(bucket)
                    val pkg = packageForUid(bucket.uid)
                    val arr = totals.getOrPut(pkg to name) { LongArray(2) }
                    arr[0] += bucket.rxBytes
                    arr[1] += bucket.txBytes
                }
                stats.close()
            } catch (e: Exception) {
                // e.g. mobile stats unavailable without a SIM / on some Android versions.
                Log.w(TAG, "network stats for $name unavailable: ${e.message}")
            }
        }
        return totals.filter { it.value[0] + it.value[1] > 0 }
            .map { (k, v) -> DataUsage(k.first, k.second, v[0], v[1]) }
    }

    private val uidCache = HashMap<Int, String>()
    private fun packageForUid(uid: Int): String = uidCache.getOrPut(uid) {
        val pkgs = runCatching { pm.getPackagesForUid(uid) }.getOrNull()
        pkgs?.firstOrNull { UsageMath.isValidPackage(it) } ?: "_other"
    }
}

/** An installed app plus its icon as PNG bytes (uploaded only when the server doesn't have it yet). */
class AppEntry(val app: InstalledApp, val iconPng: ByteArray?)

/** Launchable apps, their icons and kinds, and the packages that must never be blocked. */
class AppCatalog(private val context: Context) {
    private val pm = context.packageManager

    /** pkg -> (lastUpdateTime, (sha256, png)); icons are re-rendered only after the app is updated. */
    private val iconCache = HashMap<String, Pair<Long, Pair<String, ByteArray>?>>()

    fun launchableApps(): List<InstalledApp> = inventory(withIcons = false).map { it.app }

    /** Every launchable app (except FamilyGuard) with its kind and, optionally, its icon. */
    fun inventory(withIcons: Boolean = true): List<AppEntry> {
        val intent = Intent(Intent.ACTION_MAIN).addCategory(Intent.CATEGORY_LAUNCHER)
        @Suppress("DEPRECATION")
        val list = pm.queryIntentActivities(intent, 0)
        val essential = essentialPackages()
        return list.mapNotNull { ri ->
            val ai = ri.activityInfo?.applicationInfo ?: return@mapNotNull null
            val pkg = ai.packageName
            if (pkg == context.packageName || !UsageMath.isValidPackage(pkg)) return@mapNotNull null
            val icon = if (withIcons) iconFor(pkg) else null
            AppEntry(
                InstalledApp(
                    packageName = pkg,
                    label = ri.loadLabel(pm).toString().take(200).ifBlank { pkg },
                    isSystem = (ai.flags and ApplicationInfo.FLAG_SYSTEM) != 0,
                    kind = kindOf(ai, essential),
                    iconHash = icon?.first,
                ),
                icon?.second,
            )
        }.distinctBy { it.app.packageName }
    }

    /**
     * essential: phone, settings, home screen... (can't be blocked, so hidden from the parent)
     * important: anything the child installed, plus preinstalled browsers/video/social/games/stores
     * system:    remaining preinstalled tools (clock, calculator, files, calendar...)
     */
    private fun kindOf(ai: ApplicationInfo, essential: Set<String>): String {
        val pkg = ai.packageName
        if (pkg in essential) return "essential"
        if (pkg in IMPORTANT_PREINSTALLED) return "important"
        if (pkg in TOOL_PACKAGES) return "system"
        val preinstalled = (ai.flags and ApplicationInfo.FLAG_SYSTEM) != 0
        if (!preinstalled) return "important"
        if (Build.VERSION.SDK_INT >= 26 && ai.category in ENTERTAINMENT_CATEGORIES) return "important"
        return "system"
    }

    /** 96x96 PNG of the app icon + its SHA-256. */
    private fun iconFor(pkg: String): Pair<String, ByteArray>? {
        val updated = runCatching {
            @Suppress("DEPRECATION")
            pm.getPackageInfo(pkg, 0).lastUpdateTime
        }.getOrDefault(0L)
        iconCache[pkg]?.let { (time, value) -> if (time == updated) return value }
        val value = runCatching {
            val drawable = pm.getApplicationIcon(pkg)
            val size = 96
            val bitmap = android.graphics.Bitmap.createBitmap(size, size, android.graphics.Bitmap.Config.ARGB_8888)
            val canvas = android.graphics.Canvas(bitmap)
            drawable.setBounds(0, 0, size, size)
            drawable.draw(canvas)
            val out = java.io.ByteArrayOutputStream()
            bitmap.compress(android.graphics.Bitmap.CompressFormat.PNG, 100, out)
            bitmap.recycle()
            val png = out.toByteArray()
            if (png.size > 60 * 1024) {
                null
            } else {
                java.security.MessageDigest.getInstance("SHA-256").digest(png).joinToString("") { "%02x".format(it) } to png
            }
        }.getOrNull()
        iconCache[pkg] = updated to value
        return value
    }

    fun label(pkg: String): String = runCatching {
        @Suppress("DEPRECATION")
        pm.getApplicationLabel(pm.getApplicationInfo(pkg, 0)).toString()
    }.getOrDefault(pkg)

    /** Home screen(s), phone/dialer, settings and FamilyGuard itself. */
    fun essentialPackages(): Set<String> {
        val set = HashSet(STATIC_ESSENTIAL)
        set.add(context.packageName)
        val home = Intent(Intent.ACTION_MAIN).addCategory(Intent.CATEGORY_HOME)
        @Suppress("DEPRECATION")
        pm.queryIntentActivities(home, PackageManager.MATCH_DEFAULT_ONLY).forEach { set.add(it.activityInfo.packageName) }
        runCatching {
            val tm = context.getSystemService(Context.TELECOM_SERVICE) as TelecomManager
            tm.defaultDialerPackage?.let { set.add(it) }
        }
        if (Build.VERSION.SDK_INT >= 29) set.add("com.google.android.permissioncontroller")
        return set
    }

    companion object {
        // Must stay in sync with PROTECTED_PACKAGES in apps/backend/src/controls/controls.controller.ts.
        val STATIC_ESSENTIAL = setOf(
            "com.android.phone", "com.android.server.telecom", "com.android.emergency",
            "com.google.android.dialer", "com.samsung.android.dialer", "com.android.dialer",
            "com.android.settings", "com.android.systemui", "com.android.permissioncontroller",
        )

        /** Preinstalled apps parents usually DO want to control. */
        val IMPORTANT_PREINSTALLED = setOf(
            "com.android.chrome", "com.sec.android.app.sbrowser", "com.google.android.youtube", "com.android.vending",
            "com.sec.android.app.samsungapps", "com.facebook.katana", "com.facebook.orca", "com.instagram.android",
            "com.netflix.mediaclient", "com.spotify.music", "com.google.android.apps.youtube.music",
            "com.sec.android.gallery3d", "com.google.android.apps.photos", "com.sec.android.app.camera",
            "com.google.android.GoogleCamera", "com.android.camera2", "com.google.android.apps.messaging",
            "com.samsung.android.messaging", "com.google.android.gm", "com.microsoft.emmx", "org.mozilla.firefox",
        )

        /** Everyday tools that are rarely worth controlling (shown in a collapsed section). */
        val TOOL_PACKAGES = setOf(
            "com.sec.android.app.clockpackage", "com.google.android.deskclock", "com.android.deskclock",
            "com.sec.android.app.popupcalculator", "com.google.android.calculator", "com.android.calculator2",
            "com.sec.android.app.myfiles", "com.google.android.documentsui", "com.google.android.apps.nbu.files",
            "com.samsung.android.calendar", "com.google.android.calendar", "com.samsung.android.app.contacts",
            "com.google.android.contacts", "com.samsung.android.app.notes", "com.sec.android.app.voicenote",
            "com.samsung.android.app.reminder", "com.sec.android.app.kidshome",
        )

        private val ENTERTAINMENT_CATEGORIES = setOf(
            ApplicationInfo.CATEGORY_GAME, ApplicationInfo.CATEGORY_AUDIO, ApplicationInfo.CATEGORY_VIDEO,
            ApplicationInfo.CATEGORY_IMAGE, ApplicationInfo.CATEGORY_SOCIAL, ApplicationInfo.CATEGORY_NEWS,
        )
    }
}

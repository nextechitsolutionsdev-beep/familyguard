package com.familyguard.child.router

import android.app.usage.NetworkStats
import android.app.usage.NetworkStatsManager
import android.content.Context
import android.net.ConnectivityManager
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.async
import kotlinx.coroutines.awaitAll
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.sync.Semaphore
import kotlinx.coroutines.sync.withPermit
import kotlinx.coroutines.withContext
import okhttp3.MediaType.Companion.toMediaType
import okhttp3.OkHttpClient
import okhttp3.Request
import okhttp3.RequestBody
import okio.BufferedSink
import java.net.ConnectException
import java.net.Inet4Address
import java.net.InetAddress
import java.net.InetSocketAddress
import java.net.Socket
import java.util.Calendar
import java.util.concurrent.TimeUnit

/** A device found on the home Wi-Fi. Android does not let apps read other devices' MAC addresses. */
data class LanHost(val ip: String, val name: String?, val isRouter: Boolean, val isThisPhone: Boolean)

/** Finds devices on the home network: each address is "knocked" on; a reply or a refusal means something is there. */
object LanScanner {
    private val ports = intArrayOf(80, 443, 62078, 8080, 22, 445, 139, 554, 8008, 5000)

    fun myAddress(ctx: Context): Pair<String, Int>? {
        val cm = ctx.getSystemService(ConnectivityManager::class.java)
        val lp = cm.getLinkProperties(cm.activeNetwork) ?: return null
        val la = lp.linkAddresses.firstOrNull { it.address is Inet4Address && LanAddress.isPrivate(it.address.hostAddress ?: "") } ?: return null
        return la.address.hostAddress!! to la.prefixLength
    }

    suspend fun scan(ctx: Context, onProgress: (done: Int, total: Int) -> Unit): List<LanHost> = withContext(Dispatchers.IO) {
        val (me, prefix) = myAddress(ctx) ?: return@withContext emptyList()
        val gateway = HomeNetwork.gateway(ctx)
        val hosts = Subnet.hosts(me, prefix)
        val gate = Semaphore(48)
        var done = 0
        val found = coroutineScope {
            hosts.map { ip ->
                async {
                    gate.withPermit {
                        val alive = ip == me || ip == gateway || alive(ip)
                        synchronized(this@LanScanner) { done++; onProgress(done, hosts.size) }
                        if (alive) ip else null
                    }
                }
            }.awaitAll().filterNotNull()
        }
        found.map { ip ->
            val name = runCatching { InetAddress.getByName(ip).canonicalHostName }.getOrNull()?.takeIf { it != ip }
            LanHost(ip, name, isRouter = ip == gateway, isThisPhone = ip == me)
        }.sortedWith(compareBy({ !it.isRouter }, { !it.isThisPhone }, { Subnet.toInt(it.ip) ?: 0 }))
    }

    private fun alive(ip: String): Boolean {
        val addr = InetAddress.getByName(ip)
        if (runCatching { addr.isReachable(350) }.getOrDefault(false)) return true
        for (port in ports.take(4)) {
            try {
                Socket().use { it.connect(InetSocketAddress(addr, port), 250) }
                return true
            } catch (e: ConnectException) {
                // "Connection refused" = a device answered.
                if (e.message?.contains("refused", ignoreCase = true) == true) return true
            } catch (_: Exception) {
            }
        }
        return false
    }
}

/** Ping test without special permissions: times a TCP connection to well-known servers. */
object PingTester {
    data class Target(val label: String, val host: String, val port: Int = 443)

    val targets = listOf(
        Target("Google", "www.google.com"),
        Target("Cloudflare", "1.1.1.1"),
        Target("Facebook", "www.facebook.com"),
        Target("YouTube", "www.youtube.com"),
        Target("Microsoft", "www.microsoft.com"),
    )

    suspend fun run(target: Target, samples: Int = 6): LatencyStats = withContext(Dispatchers.IO) {
        val addr = runCatching { InetAddress.getByName(target.host) }.getOrNull() ?: return@withContext LatencyStats.of(List(samples) { null })
        val results = (1..samples).map {
            val t0 = System.nanoTime()
            val ok = runCatching { Socket().use { s -> s.connect(InetSocketAddress(addr, target.port), 2000) } }.isSuccess
            if (ok) (System.nanoTime() - t0) / 1_000_000 else null
        }
        LatencyStats.of(results)
    }
}

/** Internet speed test using Cloudflare's public speed-test endpoints. */
object SpeedTester {
    private val client = OkHttpClient.Builder().connectTimeout(8, TimeUnit.SECONDS).readTimeout(15, TimeUnit.SECONDS).writeTimeout(15, TimeUnit.SECONDS).build()
    private const val BASE = "https://speed.cloudflare.com"

    /** Downloads for up to [maxMillis]; returns Mbps. [onLive] gets the running speed. */
    suspend fun download(maxMillis: Long = 10_000, onLive: (Double) -> Unit): Double = withContext(Dispatchers.IO) {
        val req = Request.Builder().url("$BASE/__down?bytes=200000000").build()
        val t0 = System.currentTimeMillis()
        var bytes = 0L
        client.newCall(req).execute().use { res ->
            if (!res.isSuccessful) throw java.io.IOException("HTTP ${res.code}")
            val src = res.body!!.byteStream()
            val buf = ByteArray(64 * 1024)
            var lastReport = t0
            while (true) {
                val n = src.read(buf)
                if (n < 0) break
                bytes += n
                val now = System.currentTimeMillis()
                if (now - lastReport > 300) { onLive(Speed.mbps(bytes, now - t0)); lastReport = now }
                if (now - t0 > maxMillis) break
            }
        }
        Speed.mbps(bytes, System.currentTimeMillis() - t0)
    }

    /** Uploads for up to [maxMillis]; returns Mbps. */
    suspend fun upload(maxMillis: Long = 10_000, onLive: (Double) -> Unit): Double = withContext(Dispatchers.IO) {
        val t0 = System.currentTimeMillis()
        var sent = 0L
        val chunk = ByteArray(64 * 1024)
        val body = object : RequestBody() {
            override fun contentType() = "application/octet-stream".toMediaType()
            override fun writeTo(sink: BufferedSink) {
                var lastReport = t0
                while (System.currentTimeMillis() - t0 < maxMillis && sent < 100_000_000) {
                    sink.write(chunk)
                    sink.flush()
                    sent += chunk.size
                    val now = System.currentTimeMillis()
                    if (now - lastReport > 300) { onLive(Speed.mbps(sent, now - t0)); lastReport = now }
                }
            }
        }
        runCatching { client.newCall(Request.Builder().url("$BASE/__up").post(body).build()).execute().close() }
        Speed.mbps(sent, System.currentTimeMillis() - t0)
    }
}

/** This phone's own internet use (Wi-Fi and mobile data). Needs "Usage access". */
object PhoneDataUsage {
    data class Totals(val wifiBytes: Long, val mobileBytes: Long)
    data class Day(val startMillis: Long, val totals: Totals)

    fun total(ctx: Context, start: Long, end: Long): Totals {
        val nsm = ctx.getSystemService(Context.NETWORK_STATS_SERVICE) as NetworkStatsManager
        fun sum(type: Int): Long = runCatching {
            @Suppress("DEPRECATION")
            val b: NetworkStats.Bucket = nsm.querySummaryForDevice(type, null, start, end)
            b.rxBytes + b.txBytes
        }.getOrDefault(0L)
        return Totals(sum(ConnectivityManager.TYPE_WIFI), sum(ConnectivityManager.TYPE_MOBILE))
    }

    fun startOfToday(): Long = Calendar.getInstance().apply {
        set(Calendar.HOUR_OF_DAY, 0); set(Calendar.MINUTE, 0); set(Calendar.SECOND, 0); set(Calendar.MILLISECOND, 0)
    }.timeInMillis

    fun startOfMonth(): Long = Calendar.getInstance().apply {
        timeInMillis = startOfToday(); set(Calendar.DAY_OF_MONTH, 1)
    }.timeInMillis

    /** Last [days] days, newest first. */
    fun daily(ctx: Context, days: Int = 7): List<Day> {
        val today = startOfToday()
        return (0 until days).map { i ->
            val start = Calendar.getInstance().apply { timeInMillis = today; add(Calendar.DAY_OF_MONTH, -i) }.timeInMillis
            val end = if (i == 0) System.currentTimeMillis() else Calendar.getInstance().apply { timeInMillis = start; add(Calendar.DAY_OF_MONTH, 1) }.timeInMillis
            Day(start, total(ctx, start, end))
        }
    }
}

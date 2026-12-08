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

/** Ping test without special permissions: times a TCP connection to the service's servers. */
object PingTester {
    data class Target(val id: String, val label: String, val host: String, val port: Int = 443)

    /** What a normal family cares about. PUBG Mobile is estimated with the Middle East cloud region (UAE) its servers run near. */
    val targets = listOf(
        Target("facebook", "Facebook", "www.facebook.com"),
        Target("youtube", "YouTube", "www.youtube.com"),
        Target("messenger", "Messenger", "www.messenger.com"),
        Target("pubg", "PUBG Mobile", "ec2.me-central-1.amazonaws.com"),
    )

    val gateway = Target("google_dns", "Google", "8.8.8.8")

    suspend fun run(target: Target, samples: Int = 6): LatencyStats = withContext(Dispatchers.IO) {
        val addr = runCatching { InetAddress.getByName(target.host) }.getOrNull() ?: return@withContext LatencyStats.of(List(samples) { null })
        // First connection warms up DNS / routing; it is not counted.
        runCatching { Socket().use { s -> s.connect(InetSocketAddress(addr, target.port), 2000) } }
        val results = (1..samples).map {
            val t0 = System.nanoTime()
            val ok = runCatching { Socket().use { s -> s.connect(InetSocketAddress(addr, target.port), 2000) } }.isSuccess
            if (ok) (System.nanoTime() - t0) / 1_000_000 else null
        }
        LatencyStats.of(results)
    }
}

/**
 * Multi-stream speed test. Download: 4 parallel streams of 25 MB pieces from Cloudflare's speed servers
 * (bigger single requests are refused), with public test-file servers as backup. Upload: 4 parallel streams.
 */
object SpeedTester {
    private val client = OkHttpClient.Builder().connectTimeout(6, TimeUnit.SECONDS).readTimeout(10, TimeUnit.SECONDS)
        .writeTimeout(10, TimeUnit.SECONDS).retryOnConnectionFailure(true).build()
    private const val STREAMS = 4
    private val downloadSources = listOf(
        "https://speed.cloudflare.com/__down?bytes=25000000",
        "https://proof.ovh.net/files/100Mb.dat",
        "https://fsn1-speed.hetzner.com/100MB.bin",
    )

    /** Returns Mbps; [onLive] gets the running speed about 4 times a second. */
    suspend fun download(maxMillis: Long = 8_000, onLive: (Double) -> Unit): Double = withContext(Dispatchers.IO) {
        for (source in downloadSources) {
            val result = runCatching { measure(maxMillis, onLive) { counter, deadline -> downloadStream(source, counter, deadline) } }.getOrNull()
            if (result != null && result > 0.05) return@withContext result
        }
        throw java.io.IOException("download failed")
    }

    suspend fun upload(maxMillis: Long = 8_000, onLive: (Double) -> Unit): Double = withContext(Dispatchers.IO) {
        val r = measure(maxMillis, onLive) { counter, deadline -> uploadStream(counter, deadline) }
        if (r <= 0.05) throw java.io.IOException("upload failed")
        r
    }

    private suspend fun measure(maxMillis: Long, onLive: (Double) -> Unit, stream: (java.util.concurrent.atomic.AtomicLong, Long) -> Unit): Double = coroutineScope {
        val counter = java.util.concurrent.atomic.AtomicLong(0)
        val t0 = System.currentTimeMillis()
        val deadline = t0 + maxMillis
        val jobs = (1..STREAMS).map { async(Dispatchers.IO) { runCatching { stream(counter, deadline) } } }
        // Skip the first second (connection start-up) for a fairer number.
        var warmBytes = -1L
        var warmAt = 0L
        while (System.currentTimeMillis() < deadline && jobs.any { it.isActive }) {
            kotlinx.coroutines.delay(250)
            val now = System.currentTimeMillis()
            if (warmBytes < 0 && now - t0 >= 1000) { warmBytes = counter.get(); warmAt = now }
            if (warmBytes >= 0 && now > warmAt) onLive(Speed.mbps(counter.get() - warmBytes, now - warmAt))
            else onLive(Speed.mbps(counter.get(), now - t0))
        }
        jobs.forEach { it.cancel() }
        val end = System.currentTimeMillis()
        if (warmBytes >= 0 && end - warmAt > 500) Speed.mbps(counter.get() - warmBytes, end - warmAt) else Speed.mbps(counter.get(), end - t0)
    }

    private fun downloadStream(url: String, counter: java.util.concurrent.atomic.AtomicLong, deadline: Long) {
        val buf = ByteArray(64 * 1024)
        while (System.currentTimeMillis() < deadline) {
            client.newCall(Request.Builder().url(url).header("Cache-Control", "no-cache").build()).execute().use { res ->
                if (!res.isSuccessful) throw java.io.IOException("HTTP ${res.code}")
                val src = res.body!!.byteStream()
                while (System.currentTimeMillis() < deadline) {
                    val n = src.read(buf)
                    if (n < 0) break
                    counter.addAndGet(n.toLong())
                }
            }
        }
    }

    private fun uploadStream(counter: java.util.concurrent.atomic.AtomicLong, deadline: Long) {
        val chunk = ByteArray(64 * 1024) { (it % 251).toByte() }
        while (System.currentTimeMillis() < deadline) {
            val body = object : RequestBody() {
                override fun contentType() = "application/octet-stream".toMediaType()
                override fun contentLength() = 5L * 1024 * 1024
                override fun writeTo(sink: BufferedSink) {
                    var left = contentLength()
                    while (left > 0) {
                        val n = minOf(left, chunk.size.toLong()).toInt()
                        sink.write(chunk, 0, n)
                        left -= n
                        counter.addAndGet(n.toLong())
                        if (System.currentTimeMillis() >= deadline) throw java.io.IOException("time up")
                    }
                }
            }
            client.newCall(Request.Builder().url("https://speed.cloudflare.com/__up").post(body).build()).execute().close()
        }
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

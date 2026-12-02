package com.familyguard.child.vpn

import android.app.PendingIntent
import android.content.Context
import android.content.Intent
import android.content.pm.PackageManager
import android.net.VpnService
import android.os.ParcelFileDescriptor
import android.util.Log
import com.familyguard.child.data.PendingEvent
import com.familyguard.child.data.Prefs
import com.familyguard.child.policy.WebPolicy
import com.familyguard.child.ui.MainActivity
import com.familyguard.child.usage.Day
import java.io.FileInputStream
import java.io.FileOutputStream
import java.net.DatagramPacket
import java.net.DatagramSocket
import java.net.InetAddress
import java.time.Instant
import java.util.concurrent.ConcurrentHashMap
import java.util.concurrent.Executors
import kotlin.random.Random

/**
 * FamilyGuard's local VPN. Nothing is ever sent to FamilyGuard's servers; it works only inside the phone.
 *
 * Two modes:
 *  - BLACKHOLE (internet paused / quota used): all traffic of all apps is routed into the tunnel and dropped,
 *    except FamilyGuard itself and "always allowed" apps.
 *  - FILTER (website filtering): only DNS lookups go through the tunnel. Each website name is checked
 *    (parent's lists, safe search) and then answered by a public resolver — Cloudflare's family resolver
 *    (1.1.1.3, blocks adult + malicious sites) when the adult filter is on. All other traffic is untouched,
 *    so there is almost no battery/speed cost.
 */
class FamilyGuardVpnService : VpnService() {
    private val workers = Executors.newFixedThreadPool(4)

    override fun onStartCommand(intent: Intent?, flags: Int, startId: Int): Int {
        when (intent?.action) {
            ACTION_BLACKHOLE -> establish(Mode.BLACKHOLE, intent.getStringArrayListExtra(EXTRA_ALLOWED) ?: arrayListOf())
            ACTION_FILTER -> establish(Mode.FILTER, emptyList())
            ACTION_STOP -> {
                stopTunnel()
                stopSelf()
            }
        }
        return START_NOT_STICKY
    }

    private enum class Mode { BLACKHOLE, FILTER }

    private fun establish(mode: Mode, allowed: List<String>) {
        val key = "$mode:" + allowed.sorted().joinToString(",")
        if (tunnel != null && key == currentKey) return
        stopTunnel()
        val builder = Builder()
            .setSession("FamilyGuard")
            .addAddress(TUNNEL_IP, 32)
            .setConfigureIntent(PendingIntent.getActivity(this, 0, Intent(this, MainActivity::class.java), PendingIntent.FLAG_IMMUTABLE))
        when (mode) {
            Mode.BLACKHOLE -> {
                builder.addRoute("0.0.0.0", 0)
                runCatching { builder.addAddress("fd00:6667::1", 128).addRoute("::", 0) }
            }
            Mode.FILTER -> {
                builder.addDnsServer(DNS_IP).addRoute(DNS_IP, 32)
                // Apps that ask public DNS servers directly are caught too (their DNS is filtered,
                // encrypted DNS to them is dropped so they fall back to normal DNS).
                for (ip in PUBLIC_DNS) builder.addRoute(ip, 32)
            }
        }
        val exempt = if (mode == Mode.BLACKHOLE) allowed + packageName else listOf(packageName)
        for (pkg in exempt) {
            try {
                builder.addDisallowedApplication(pkg)
            } catch (_: PackageManager.NameNotFoundException) {
                // not installed on this phone
            }
        }
        val pfd = try {
            builder.establish()
        } catch (e: Exception) {
            Log.w(TAG, "establish failed: ${e.message}")
            null
        } ?: run {
            active = false
            return
        }
        tunnel = pfd
        currentKey = key
        active = true
        filtering = mode == Mode.FILTER
        val output = FileOutputStream(pfd.fileDescriptor)
        Thread({ readLoop(pfd, output, mode) }, "fg-vpn").apply { isDaemon = true; start() }
        Log.i(TAG, "tunnel up: $mode")
    }

    private fun readLoop(pfd: ParcelFileDescriptor, output: FileOutputStream, mode: Mode) {
        val buf = ByteArray(32767)
        try {
            FileInputStream(pfd.fileDescriptor).use { input ->
                while (true) {
                    val n = input.read(buf)
                    if (n < 0) break
                    if (mode != Mode.FILTER) continue // blackhole: drop everything
                    val udp = Packets.parseIpv4Udp(buf, n) ?: continue // TCP etc. to DNS servers: drop
                    if (udp.dstPort != 53) continue
                    workers.execute { handleDns(udp, output) }
                }
            }
        } catch (_: Exception) {
            // tunnel closed
        }
    }

    private fun handleDns(req: Packets.UdpPacket, output: FileOutputStream) {
        val query = req.payload
        val q = Dns.parseQuery(query) ?: return
        val filter = WebFilter(currentPolicy)
        val response: ByteArray? = when (val d = filter.decide(q.name)) {
            WebDecision.BlockedByParent -> {
                countBlocked(q.name)
                Dns.blockedResponse(query, q)
            }
            is WebDecision.SafeSearch -> safeSearchAnswer(query, q, d.target)
            is WebDecision.Forward -> {
                val answer = forward(query, if (d.familyFilter) FAMILY_DNS else OPEN_DNS)
                if (d.familyFilter && answer != null && Dns.isFilteredResponse(answer)) countBlocked(q.name)
                answer
            }
        }
        if (response == null) return
        val packet = Packets.buildIpv4UdpReply(req, response)
        synchronized(output) { runCatching { output.write(packet) } }
    }

    /** Resolves the "safe" hostname and answers with its addresses under the original name. */
    private fun safeSearchAnswer(query: ByteArray, q: Dns.Question, target: String): ByteArray? {
        if (q.type != Dns.TYPE_A) return Dns.answer(query, q, emptyList(), q.type, 300) // force IPv4
        val resp = forward(Dns.query(Random.nextInt(0, 0xFFFF), target, Dns.TYPE_A), OPEN_DNS) ?: return null
        return Dns.answer(query, q, Dns.addresses(resp, Dns.TYPE_A), Dns.TYPE_A, 300)
    }

    /** Sends the query to the resolvers (outside the VPN thanks to protect()) and returns the raw answer. */
    private fun forward(query: ByteArray, servers: List<String>): ByteArray? {
        for (server in servers) {
            try {
                DatagramSocket().use { socket ->
                    if (!protect(socket)) return null
                    socket.soTimeout = 4000
                    socket.send(DatagramPacket(query, query.size, InetAddress.getByName(server), 53))
                    val buf = ByteArray(4096)
                    val packet = DatagramPacket(buf, buf.size)
                    socket.receive(packet)
                    return buf.copyOf(packet.length)
                }
            } catch (_: Exception) {
                // try the next server
            }
        }
        return null
    }

    /** Counts a blocked website for the parent's report (at most once per 15 s per site, to ignore retries). */
    private fun countBlocked(name: String) {
        val now = System.currentTimeMillis()
        val last = lastCounted[name]
        if (last != null && now - last < 15_000) return
        lastCounted[name] = now
        val prefs = Prefs(this)
        val date = Day.today(Day.zone(prefs.policy?.timezone)).toString()
        prefs.incrementWebBlocked(date, name.removePrefix("www."))
        webReportPending = true // the enforcement service uploads within ~30 s
    }

    private fun stopTunnel() {
        runCatching { tunnel?.close() }
        tunnel = null
        currentKey = null
        active = false
        filtering = false
    }

    /** Called when the user switches the VPN off or another VPN app takes over. The parent is told. */
    override fun onRevoke() {
        Prefs(this).addEvent(PendingEvent("vpn_revoked", Instant.now().toString()))
        stopTunnel()
        super.onRevoke()
    }

    override fun onDestroy() {
        stopTunnel()
        workers.shutdownNow()
        super.onDestroy()
    }

    companion object {
        private const val TAG = "FG.Vpn"
        private const val ACTION_BLACKHOLE = "com.familyguard.child.VPN_BLACKHOLE"
        private const val ACTION_FILTER = "com.familyguard.child.VPN_FILTER"
        private const val ACTION_STOP = "com.familyguard.child.VPN_STOP"
        private const val EXTRA_ALLOWED = "allowed"
        private const val TUNNEL_IP = "10.111.222.1"
        private const val DNS_IP = "10.111.222.2"

        /** Cloudflare for Families: blocks adult content and malware. */
        private val FAMILY_DNS = listOf("1.1.1.3", "1.0.0.3")
        private val OPEN_DNS = listOf("1.1.1.1", "1.0.0.1")
        private val PUBLIC_DNS = listOf(
            "8.8.8.8", "8.8.4.4", "1.1.1.1", "1.0.0.1", "9.9.9.9", "149.112.112.112",
            "208.67.222.222", "208.67.220.220", "94.140.14.14", "94.140.15.15",
        )

        @Volatile var active: Boolean = false
            private set
        /** True while website filtering (not a full internet pause) is running. */
        @Volatile var filtering: Boolean = false
            private set
        @Volatile private var tunnel: ParcelFileDescriptor? = null
        @Volatile private var currentKey: String? = null
        @Volatile private var currentPolicy: WebPolicy = WebPolicy()
        /** Set when a website was blocked and the parent hasn't been told yet. */
        @Volatile var webReportPending: Boolean = false
        private val lastCounted = ConcurrentHashMap<String, Long>()

        /** Internet paused: block everything except [allowedPackages]. */
        fun block(ctx: Context, allowedPackages: Set<String>) {
            if (prepare(ctx) != null) return // no VPN consent; reported as missing permission
            ctx.startService(Intent(ctx, FamilyGuardVpnService::class.java).setAction(ACTION_BLACKHOLE).putStringArrayListExtra(EXTRA_ALLOWED, ArrayList(allowedPackages)))
        }

        /** Website filtering on. Rule changes apply instantly without rebuilding the tunnel. */
        fun filter(ctx: Context, policy: WebPolicy) {
            currentPolicy = policy
            if (prepare(ctx) != null) return
            ctx.startService(Intent(ctx, FamilyGuardVpnService::class.java).setAction(ACTION_FILTER))
        }

        fun unblock(ctx: Context) {
            if (!active) return
            ctx.startService(Intent(ctx, FamilyGuardVpnService::class.java).setAction(ACTION_STOP))
        }
    }
}

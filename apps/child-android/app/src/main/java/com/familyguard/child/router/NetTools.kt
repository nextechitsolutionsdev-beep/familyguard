package com.familyguard.child.router

import java.net.URLEncoder
import java.util.Base64

/*
 * Pure-Kotlin helpers for the Router section tools (network scan, ping, speed test, router page,
 * Router Lab capture). Unit-tested; the Android code that uses them is in NetToolsAndroid.kt.
 */

/** A JavaScript / JSON string literal for [s] (quotes, backslashes, control and line-separator characters escaped). */
fun jsString(s: String): String {
    val sb = StringBuilder("\"")
    for (c in s) {
        when {
            c == '"' -> sb.append("\\\"")
            c == '\\' -> sb.append("\\\\")
            c == '<' -> sb.append("\\u003c")
            c.code < 0x20 || c == '\u2028' || c == '\u2029' -> sb.append("\\u%04x".format(c.code))
            else -> sb.append(c)
        }
    }
    return sb.append('"').toString()
}

/** IPv4 helpers for scanning the home network. */
object Subnet {
    fun toInt(ip: String): Int? {
        val p = ip.trim().split('.')
        if (p.size != 4) return null
        var n = 0
        for (s in p) {
            val v = s.toIntOrNull() ?: return null
            if (v !in 0..255) return null
            n = (n shl 8) or v
        }
        return n
    }

    fun toIp(n: Int): String = listOf(n ushr 24, (n ushr 16) and 255, (n ushr 8) and 255, n and 255).joinToString(".")

    /**
     * Host addresses to scan around [ip]. Networks bigger than /24 are limited to the /24 the phone is in
     * (a home network almost never uses more, and scanning 65k addresses would take too long).
     */
    fun hosts(ip: String, prefix: Int): List<String> {
        val addr = toInt(ip) ?: return emptyList()
        val p = prefix.coerceIn(24, 30)
        val mask = if (p == 0) 0 else (-1 shl (32 - p))
        val network = addr and mask
        val broadcast = network or mask.inv()
        return ((network + 1) until broadcast).map(::toIp)
    }
}

/** Result of several latency samples to one server; null samples are lost attempts. */
data class LatencyStats(val avgMs: Int?, val minMs: Int?, val maxMs: Int?, val jitterMs: Int?, val lossPercent: Int) {
    companion object {
        fun of(samples: List<Long?>): LatencyStats {
            val ok = samples.filterNotNull()
            val loss = if (samples.isEmpty()) 100 else ((samples.size - ok.size) * 100) / samples.size
            if (ok.isEmpty()) return LatencyStats(null, null, null, null, loss)
            val jitter = if (ok.size < 2) 0 else ok.zipWithNext { a, b -> kotlin.math.abs(a - b) }.average().toInt()
            return LatencyStats(ok.average().toInt(), ok.min().toInt(), ok.max().toInt(), jitter, loss)
        }
    }

    /** Plain-language quality for the parent. */
    val quality: Quality
        get() = when {
            avgMs == null || lossPercent >= 50 -> Quality.BAD
            lossPercent > 5 || avgMs > 150 || (jitterMs ?: 0) > 50 -> Quality.WEAK
            avgMs > 60 -> Quality.OK
            else -> Quality.GOOD
        }

    enum class Quality { GOOD, OK, WEAK, BAD }
}

object Speed {
    /** Megabits per second from bytes moved in [millis]. */
    fun mbps(bytes: Long, millis: Long): Double = if (millis <= 0) 0.0 else (bytes * 8.0) / (millis / 1000.0) / 1_000_000.0

    fun format(mbps: Double): String = if (mbps >= 10) "%.0f".format(java.util.Locale.US, mbps) else "%.1f".format(java.util.Locale.US, mbps)
}

/** Family-safe DNS services a router can be set to (applied only on routers whose adapter supports DNS). */
data class DnsPreset(val id: String, val name: String, val primary: String, val secondary: String, val blocksAdult: Boolean)

object DnsPresets {
    val all = listOf(
        DnsPreset("cloudflare_family", "Cloudflare for Families", "1.1.1.3", "1.0.0.3", blocksAdult = true),
        DnsPreset("cleanbrowsing_family", "CleanBrowsing Family", "185.228.168.168", "185.228.169.168", blocksAdult = true),
        DnsPreset("opendns_family", "OpenDNS FamilyShield", "208.67.222.123", "208.67.220.123", blocksAdult = true),
        DnsPreset("adguard_family", "AdGuard Family", "94.140.14.15", "94.140.15.16", blocksAdult = true),
        DnsPreset("cloudflare", "Cloudflare (fast)", "1.1.1.1", "1.0.0.1", blocksAdult = false),
        DnsPreset("google", "Google", "8.8.8.8", "8.8.4.4", blocksAdult = false),
    )

    fun byId(id: String): DnsPreset? = all.firstOrNull { it.id == id }
}

/** JavaScript injected into the router's own page. Values are JSON-quoted, so a quote in a password cannot break out. */
object RouterPageJs {
    /** Fills the first visible username field and password field; does not press "login" (the parent does). */
    fun fillLogin(username: String, password: String): String = """
        (function(u, p) {
          function visible(e) { return !!(e.offsetWidth || e.offsetHeight || e.getClientRects().length); }
          function set(e, v) {
            var proto = Object.getPrototypeOf(e);
            var d = Object.getOwnPropertyDescriptor(proto, 'value');
            if (d && d.set) d.set.call(e, v); else e.value = v;
            e.dispatchEvent(new Event('input', { bubbles: true }));
            e.dispatchEvent(new Event('change', { bubbles: true }));
          }
          var docs = [document];
          for (var i = 0; i < window.frames.length; i++) { try { docs.push(window.frames[i].document); } catch (x) {} }
          var filled = false;
          docs.forEach(function(doc) {
            var pass = Array.prototype.filter.call(doc.querySelectorAll('input[type=password]'), visible)[0];
            if (!pass) return;
            var inputs = Array.prototype.filter.call(doc.querySelectorAll('input'), function(e) {
              return visible(e) && (e.type === 'text' || e.type === 'email' || e.type === '' || e.type === 'tel');
            });
            var user = inputs.filter(function(e) { return e.compareDocumentPosition(pass) & 4; }).pop() || inputs[0];
            if (user && u) set(user, u);
            set(pass, p);
            filled = true;
          });
          return filled;
        })(${jsString(username)}, ${jsString(password)});
    """.trimIndent()
}

/** Removes the router password (and its common encodings) from captured traffic before it is shared. */
object Redactor {
    fun redact(text: String, secrets: List<String>): String {
        var out = text
        for (s in secrets.filter { it.length >= 3 }) {
            val forms = linkedSetOf(
                s,
                URLEncoder.encode(s, "UTF-8"),
                Base64.getEncoder().encodeToString(s.toByteArray()),
                jsString(s).removeSurrounding("\""),
            )
            for (f in forms.sortedByDescending { it.length }) out = out.replace(f, "***")
        }
        return out
    }
}

package com.familyguard.child.router

/*
 * Router management, local mode: the parent's phone talks directly to the home router over Wi-Fi,
 * logging in with the router's own admin password (from the sticker). No exploits, no default-password
 * guessing. Everything in this file is pure Kotlin (unit-tested); network code lives in RouterNet.kt.
 */

/** What a router can do through FamilyGuard. A screen is shown only if its feature is supported. */
enum class RouterFeature { DEVICES, BLOCK, WIFI, WIFI_HIDE, MAX_CLIENTS, TX_POWER, DNS, LINE_INFO, REBOOT, SPEED_LIMIT, SCHEDULE }

/** Wi-Fi settings as the router reports them. Null = this router does not expose it. */
data class WifiSettings(
    val ssid: String,
    val password: String?,
    val hidden: Boolean?,
    val enabled: Boolean?,
    val maxClients: Int?,
    val band: String? = null, // "2.4GHz" | "5GHz" | null (single radio)
)

/** DNS servers the router gives to devices. */
data class RouterDns(val primary: String?, val secondary: String?, val automatic: Boolean)

/** A device seen by the router (phone, laptop, TV, ...). */
data class NetDevice(
    val mac: String,
    val ip: String?,
    val name: String?,
    val online: Boolean,
    val connection: String?, // "wifi" | "ethernet" | null
    val band: String?, // "2.4GHz" | "5GHz" | null
    val blocked: Boolean,
)

/** Who the router is, as far as we could tell. `adapterId == null` means "recognised, not supported yet". */
data class RouterIdentity(val vendor: String, val model: String?, val firmware: String?, val adapterId: String?)

/** Stable error codes; the screen translates them. Never a fake success. */
class RouterException(val code: Code, message: String? = null) : Exception(message ?: code.name) {
    enum class Code { NOT_ON_WIFI, UNREACHABLE, TIMEOUT, NOT_LAN_ADDRESS, UNSUPPORTED_ROUTER, BAD_CREDENTIALS, LOCKED_OUT, FEATURE_UNSUPPORTED, UNEXPECTED_RESPONSE }
}

/** First response from the router's web page, used to recognise it. */
data class RouterProbe(val status: Int, val serverHeader: String?, val title: String?, val body: String, val finalUrl: String)

/**
 * One implementation per router family / firmware generation. Implementations must only report
 * success after the router confirmed the change (read it back where possible).
 */
interface RouterAdapter {
    val id: String
    /** Returns an identity if this adapter can handle the router behind [probe]. */
    fun recognise(probe: RouterProbe): RouterIdentity?
    val features: Set<RouterFeature>
    val defaultUsername: String?
    fun login(session: RouterSession, username: String, password: String)
    fun devices(session: RouterSession): List<NetDevice> = throw RouterException(RouterException.Code.FEATURE_UNSUPPORTED)
    fun setBlocked(session: RouterSession, device: NetDevice, blocked: Boolean): Unit = throw RouterException(RouterException.Code.FEATURE_UNSUPPORTED)
    fun reboot(session: RouterSession): Unit = throw RouterException(RouterException.Code.FEATURE_UNSUPPORTED)
    fun wifi(session: RouterSession): List<WifiSettings> = throw RouterException(RouterException.Code.FEATURE_UNSUPPORTED)
    /** Changing the Wi-Fi name/password disconnects every device, this phone included: the screen warns first. */
    fun setWifi(session: RouterSession, settings: WifiSettings): Unit = throw RouterException(RouterException.Code.FEATURE_UNSUPPORTED)
    fun dns(session: RouterSession): RouterDns = throw RouterException(RouterException.Code.FEATURE_UNSUPPORTED)
    fun setDns(session: RouterSession, dns: RouterDns): Unit = throw RouterException(RouterException.Code.FEATURE_UNSUPPORTED)
    /** Limits the internet speed of the whole home (kbps), or removes the limit (null). */
    fun setSpeedLimit(session: RouterSession, downKbps: Int?, upKbps: Int?): Unit = throw RouterException(RouterException.Code.FEATURE_UNSUPPORTED)
}

/** Minimal HTTP abstraction so adapters can be unit-tested with recorded responses. */
interface RouterSession {
    val baseUrl: String
    fun get(path: String, headers: Map<String, String> = emptyMap()): HttpResult
    fun post(path: String, body: String, contentType: String, headers: Map<String, String> = emptyMap()): HttpResult
}

data class HttpResult(val status: Int, val body: String, val headers: Map<String, List<String>> = emptyMap())

object RouterAdapters {
    /** Supported routers. Each adapter is added only after it has been tested on a real unit. */
    val all: List<RouterAdapter> = listOf(RealtekBoaAdapter)

    fun find(probe: RouterProbe): RouterIdentity? =
        all.firstNotNullOfOrNull { runCatching { it.recognise(probe) }.getOrNull() } ?: Fingerprint.guess(probe)

    fun byId(id: String?): RouterAdapter? = all.firstOrNull { it.id == id }
}

/** Best-effort recognition of routers we do not support yet, so the parent gets an honest message. */
object Fingerprint {
    private val vendors = listOf(
        "huawei" to "Huawei",
        "echolife" to "Huawei",
        "zxhn" to "ZTE",
        "zte" to "ZTE",
        "tp-link" to "TP-Link",
        "tplink" to "TP-Link",
        "archer" to "TP-Link",
        "zyxel" to "Zyxel",
        "totolink" to "TOTOLINK",
        "d-link" to "D-Link",
        "dlink" to "D-Link",
        "tenda" to "Tenda",
        "nokia" to "Nokia",
        "luci" to "OpenWrt",
        "openwrt" to "OpenWrt",
        "mikrotik" to "MikroTik",
        "netgear" to "Netgear",
        "asus" to "ASUS",
        "xiaomi" to "Xiaomi",
        "mercusys" to "Mercusys",
        "dwr-" to "D-Link",
    )

    /** Model names seen on Egyptian ISP routers (helps the message; not a support claim). */
    private val models = Regex(
        """\b(DG8045|HG630\s?V2|HG633|HG531\s?V1|HG532[a-z]?|DN8245V|EG8145V5|HG8245[A-Z0-9]*|H188A|H168N|H108N|H268A|VN020-F3|TD-W\d{4}|VR\d{3,4}|VMG\d{4}|ND300|DWR-M?\d{3,4}[A-Z]?|Archer\s?[A-Z]+\d+)\b""",
        RegexOption.IGNORE_CASE,
    )

    fun guess(probe: RouterProbe): RouterIdentity? {
        val text = listOfNotNull(probe.serverHeader, probe.title, probe.body.take(20_000)).joinToString(" ").lowercase()
        val vendor = vendors.firstOrNull { text.contains(it.first) }?.second
        val model = models.find(listOfNotNull(probe.title, probe.body.take(20_000)).joinToString(" "))?.value?.uppercase()?.replace(Regex("\\s+"), " ")
        if (vendor == null && model == null) return null
        return RouterIdentity(vendor ?: "?", model, firmware = null, adapterId = null)
    }

    /** Path of a script / meta-refresh jump in a tiny start page ("/login.html"), or null. Same router only. */
    fun softRedirect(html: String): String? {
        if (html.length > 6000) return null
        val patterns = listOf(
            Regex("""http-equiv=["']?refresh["']?[^>]*content=["']?[^"'>]*url=([^"'>\s]+)""", RegexOption.IGNORE_CASE),
            Regex("""(?:window\.|document\.|top\.)?location(?:\.href)?\s*=\s*["']([^"']+)["']""", RegexOption.IGNORE_CASE),
            Regex("""location\.replace\(\s*["']([^"']+)["']""", RegexOption.IGNORE_CASE),
        )
        val target = patterns.firstNotNullOfOrNull { it.find(html)?.groupValues?.get(1) }?.trim() ?: return null
        val path = when {
            target.startsWith("http://") || target.startsWith("https://") -> {
                val rest = target.substringAfter("://")
                if (!LanAddress.isPrivate(rest.substringBefore('/').substringBefore(':'))) return null
                "/" + rest.substringAfter('/', "")
            }
            target.startsWith("/") -> target
            target.startsWith("javascript:", ignoreCase = true) -> return null
            else -> "/" + target.removePrefix("./")
        }
        return path.takeIf { it != "/" && it.length < 200 }
    }

    fun titleOf(html: String): String? =
        Regex("<title[^>]*>(.*?)</title>", setOf(RegexOption.IGNORE_CASE, RegexOption.DOT_MATCHES_ALL)).find(html)?.groupValues?.get(1)?.trim()?.take(120)
}

/** The router must be on the home network: never send the router password anywhere else. */
object LanAddress {
    fun isPrivate(host: String): Boolean {
        val p = host.trim().split('.')
        if (p.size != 4) return false
        val n = p.map { it.toIntOrNull() ?: return false }
        if (n.any { it !in 0..255 }) return false
        return n[0] == 10 || (n[0] == 172 && n[1] in 16..31) || (n[0] == 192 && n[1] == 168)
    }

    /** "192.168.1.1", "http://192.168.1.1/", "192.168.1.1:8080" -> "http://192.168.1.1[:port]" or null. */
    fun normalise(input: String): String? {
        var s = input.trim().removeSuffix("/")
        s = s.removePrefix("http://").removePrefix("https://")
        val host = s.substringBefore(':').substringBefore('/')
        val port = s.substringAfter(':', "").substringBefore('/').takeIf { it.isNotEmpty() }
        if (!isPrivate(host)) return null
        if (port != null && (port.toIntOrNull() ?: 0) !in 1..65535) return null
        return "http://$host" + (port?.let { ":$it" } ?: "")
    }

    /** Addresses ISP routers commonly use; tried after the Wi-Fi gateway. */
    val common = listOf("192.168.1.1", "192.168.0.1", "192.168.100.1", "192.168.8.1", "10.0.0.1", "192.168.1.254")
}

/** Normalises MAC addresses for comparison ("aa-bb-..." / "AABB..." -> "AA:BB:..."). */
fun normaliseMac(mac: String): String? {
    val hex = mac.filter { it.isLetterOrDigit() }.uppercase()
    if (hex.length != 12 || hex.any { it !in "0123456789ABCDEF" }) return null
    return hex.chunked(2).joinToString(":")
}

/** Phones and laptops often use a random ("private") MAC per Wi-Fi network: the 2nd bit of the first byte is set. */
fun isRandomMac(mac: String): Boolean = normaliseMac(mac)?.let { (it.substring(0, 2).toInt(16) and 0x02) != 0 } ?: false

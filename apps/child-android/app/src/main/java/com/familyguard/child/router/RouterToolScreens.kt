package com.familyguard.child.router

import android.text.format.Formatter
import androidx.activity.compose.BackHandler
import androidx.compose.animation.AnimatedContent
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.togetherWith
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableDoubleStateOf
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalLifecycleOwner
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.LifecycleEventObserver
import com.familyguard.child.Permissions
import com.familyguard.child.R
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale

internal enum class RouterTool { CONTROL, DEVICES, SPEED, PING, USAGE }

/** Router section home: the router card on top, network tools below. */
@Composable
internal fun RouterHome(token: String?, onClose: () -> Unit) {
    val ctx = LocalContext.current
    val vault = remember { RouterVault(ctx) }
    var tool by remember { mutableStateOf<RouterTool?>(null) }
    var conn by remember { mutableStateOf<Conn>(Conn.Searching) }
    var attempt by remember { mutableIntStateOf(0) }
    var manual by remember { mutableStateOf<String?>(null) }
    LaunchedEffect(attempt) {
        conn = Conn.Searching
        conn = withContext(Dispatchers.IO) { detectRouter(ctx, vault, manual, token) }
    }
    val retry: (String?) -> Unit = { manual = it; attempt++ }

    AnimatedContent(tool, transitionSpec = { fadeIn() togetherWith fadeOut() }, label = "tool") { t ->
        when (t) {
            null -> HomeMenu(conn, onPick = { tool = it }, onClose = onClose)
            RouterTool.CONTROL -> RouterControl(conn, onConn = { conn = it }, onRetry = retry, onBack = { tool = null })
            else -> {
                BackHandler { tool = null }
                Screen(stringResource(toolTitle(t)), onBack = { tool = null }) {
                    when (t) {
                        RouterTool.DEVICES -> NetworkDevicesTool()
                        RouterTool.SPEED -> SpeedTestTool()
                        RouterTool.PING -> PingTool()
                        RouterTool.USAGE -> DataUsageTool()
                        else -> Unit
                    }
                }
            }
        }
    }
}

private fun toolTitle(t: RouterTool) = when (t) {
    RouterTool.CONTROL -> R.string.rc_router
    RouterTool.DEVICES -> R.string.tool_devices
    RouterTool.SPEED -> R.string.tool_speed
    RouterTool.PING -> R.string.tool_ping
    RouterTool.USAGE -> R.string.tool_usage
}

@Composable
private fun HomeMenu(conn: Conn, onPick: (RouterTool) -> Unit, onClose: () -> Unit) {
    BackHandler { onClose() }
    Screen(stringResource(R.string.rc_network), onBack = onClose) {
        val found = conn as? Conn.Found
        RouterHeroCard(found?.link, found?.signedIn == true, searching = conn is Conn.Searching, notOnWifi = conn is Conn.NotOnWifi) { onPick(RouterTool.CONTROL) }
        val tiles = listOf(
            Triple(RouterTool.SPEED, FgIcons.SPEED, listOf(RC.cyan, RC.blue)),
            Triple(RouterTool.PING, FgIcons.PING, listOf(RC.violet, RC.blue)),
            Triple(RouterTool.DEVICES, FgIcons.DEVICES, listOf(RC.green, Color(0xFF0EA5E9))),
            Triple(RouterTool.USAGE, FgIcons.DATA, listOf(RC.amber, Color(0xFFF97316))),
        )
        tiles.chunked(2).forEach { row ->
            Row(horizontalArrangement = Arrangement.spacedBy(12.dp)) {
                row.forEach { (t, icon, colors) -> ToolTile(icon, colors, stringResource(toolTitle(t)), Modifier.weight(1f)) { onPick(t) } }
            }
        }
        Text(stringResource(R.string.rc_privacy_short), color = RC.muted, fontSize = 12.sp)
    }
}

// ---------- Devices on the Wi-Fi (scan) ----------

@Composable
internal fun NetworkDevicesTool() {
    val ctx = LocalContext.current
    val scope = rememberCoroutineScope()
    var hosts by remember { mutableStateOf<List<LanHost>?>(null) }
    var progress by remember { mutableStateOf(0f) }
    var running by remember { mutableStateOf(false) }
    fun start() {
        if (!HomeNetwork.onLocalNetwork(ctx)) return
        running = true
        progress = 0f
        scope.launch {
            hosts = LanScanner.scan(ctx) { done, total -> progress = done.toFloat() / total }
            running = false
        }
    }
    LaunchedEffect(Unit) { start() }
    if (!HomeNetwork.onLocalNetwork(ctx)) return Banner(stringResource(R.string.rc_not_on_wifi), ok = false)

    if (running) LinearProgressIndicator(progress = { progress }, modifier = Modifier.fillMaxWidth().clip(RoundedCornerShape(4.dp)), color = RC.cyan, trackColor = RC.surface2)
    hosts?.let { list ->
        Text(stringResource(R.string.devices_found, list.size), color = RC.text, fontSize = 18.sp, fontWeight = FontWeight.Bold)
        list.forEach { h ->
            Surface {
                Row(verticalAlignment = Alignment.CenterVertically) {
                    IconBadge(if (h.isRouter) FgIcons.ROUTER else FgIcons.DEVICES, if (h.isRouter) listOf(RC.cyan, RC.blue) else if (h.isThisPhone) listOf(RC.green, RC.cyan) else listOf(RC.surface2, RC.line), 40)
                    Spacer(Modifier.width(12.dp))
                    Column(Modifier.weight(1f)) {
                        Text(
                            when {
                                h.isRouter -> stringResource(R.string.devices_router)
                                h.isThisPhone -> stringResource(R.string.devices_this_phone)
                                else -> h.name ?: stringResource(R.string.router_unnamed)
                            },
                            color = RC.text, fontSize = 16.sp, fontWeight = FontWeight.Bold,
                        )
                        Text(h.ip, color = RC.muted, fontSize = 13.sp)
                    }
                }
            }
        }
    }
    if (!running) PrimaryButton(stringResource(R.string.devices_rescan)) { start() }
}

// ---------- Speed test ----------

@Composable
internal fun SpeedTestTool() {
    val scope = rememberCoroutineScope()
    var phase by remember { mutableIntStateOf(0) } // 0 idle, 1 ping, 2 down, 3 up, 4 done
    var down by remember { mutableStateOf<Double?>(null) }
    var up by remember { mutableStateOf<Double?>(null) }
    var ping by remember { mutableStateOf<Int?>(null) }
    var live by remember { mutableDoubleStateOf(0.0) }
    var error by remember { mutableStateOf(false) }

    fun run() {
        error = false; down = null; up = null; ping = null; live = 0.0
        scope.launch {
            try {
                phase = 1
                ping = PingTester.run(PingTester.gateway, 5).avgMs
                phase = 2
                down = SpeedTester.download { live = it }
                live = 0.0
                phase = 3
                up = SpeedTester.upload { live = it }
                phase = 4
            } catch (e: Exception) {
                error = true
                phase = 0
            }
        }
    }

    val label = stringResource(
        when (phase) {
            1 -> R.string.speed_ping
            2 -> R.string.speed_download
            3 -> R.string.speed_upload
            else -> R.string.speed_download
        },
    )
    SpeedGauge(if (phase in 2..3) live else down ?: 0.0, label)
    Row(horizontalArrangement = Arrangement.spacedBy(10.dp)) {
        Stat(FgIcons.PING, stringResource(R.string.speed_ping), ping?.let { "$it" }, "ms", phase == 1, Modifier.weight(1f))
        Stat(FgIcons.DOWN, stringResource(R.string.speed_download), down?.let { Speed.format(it) }, "Mbps", phase == 2, Modifier.weight(1f))
        Stat(FgIcons.UP, stringResource(R.string.speed_upload), up?.let { Speed.format(it) }, "Mbps", phase == 3, Modifier.weight(1f))
    }
    if (error) Banner(stringResource(R.string.speed_error), ok = false)
    if (phase == 0 || phase == 4) PrimaryButton(stringResource(if (phase == 4) R.string.speed_again else R.string.speed_start)) { run() }
}

@Composable
private fun Stat(icon: String, label: String, value: String?, unit: String, active: Boolean, modifier: Modifier) {
    Column(
        modifier.clip(RoundedCornerShape(18.dp)).background(if (active) RC.cyan.copy(alpha = 0.12f) else RC.surface).padding(vertical = 14.dp, horizontal = 8.dp),
        horizontalAlignment = Alignment.CenterHorizontally, verticalArrangement = Arrangement.spacedBy(4.dp),
    ) {
        RIcon(icon, if (active) RC.cyan else RC.muted, 20)
        Text(label, color = RC.muted, fontSize = 12.sp)
        Text(value ?: "—", color = RC.text, fontSize = 22.sp, fontWeight = FontWeight.Bold)
        Text(unit, color = RC.muted, fontSize = 11.sp)
    }
}

// ---------- Ping ----------

@Composable
internal fun PingTool() {
    val scope = rememberCoroutineScope()
    var results by remember { mutableStateOf<Map<String, LatencyStats>>(emptyMap()) }
    var running by remember { mutableStateOf(false) }
    fun run() {
        running = true
        results = emptyMap()
        scope.launch {
            for (t in PingTester.targets) results = results + (t.id to PingTester.run(t))
            running = false
        }
    }
    LaunchedEffect(Unit) { run() }
    PingTester.targets.forEach { t ->
        val r = results[t.id]
        Surface {
            Row(verticalAlignment = Alignment.CenterVertically) {
                BrandMark(t.id)
                Spacer(Modifier.width(14.dp))
                Column(Modifier.weight(1f)) {
                    Text(t.label, color = RC.text, fontSize = 17.sp, fontWeight = FontWeight.Bold)
                    r?.let { Text(qualityText(it.quality), color = qualityColor(it.quality), fontSize = 13.sp) }
                }
                if (r == null) {
                    Text("…", color = RC.muted, fontSize = 20.sp)
                } else {
                    Column(horizontalAlignment = Alignment.End) {
                        Text(r.avgMs?.let { "$it" } ?: "✕", color = RC.text, fontSize = 24.sp, fontWeight = FontWeight.Bold)
                        Text("ms", color = RC.muted, fontSize = 11.sp)
                    }
                    Spacer(Modifier.width(12.dp))
                    SignalBars(r.quality)
                }
            }
        }
    }
    if (!running) PrimaryButton(stringResource(R.string.speed_again)) { run() }
}

@Composable
private fun qualityText(q: LatencyStats.Quality) = stringResource(
    when (q) {
        LatencyStats.Quality.GOOD -> R.string.ping_good
        LatencyStats.Quality.OK -> R.string.ping_ok
        LatencyStats.Quality.WEAK -> R.string.ping_weak
        LatencyStats.Quality.BAD -> R.string.ping_bad
    },
)

private fun qualityColor(q: LatencyStats.Quality) = when (q) {
    LatencyStats.Quality.GOOD, LatencyStats.Quality.OK -> RC.green
    LatencyStats.Quality.WEAK -> RC.amber
    LatencyStats.Quality.BAD -> RC.red
}

// ---------- This phone's data usage ----------

@Composable
internal fun DataUsageTool() {
    val ctx = LocalContext.current
    var allowed by remember { mutableStateOf(Permissions.usageAccess(ctx)) }
    var today by remember { mutableStateOf<PhoneDataUsage.Totals?>(null) }
    var month by remember { mutableStateOf<PhoneDataUsage.Totals?>(null) }
    var days by remember { mutableStateOf<List<PhoneDataUsage.Day>>(emptyList()) }

    // Re-check when the parent comes back from the "Usage access" settings screen.
    val owner = LocalLifecycleOwner.current
    DisposableEffect(owner) {
        val obs = LifecycleEventObserver { _, e -> if (e == Lifecycle.Event.ON_RESUME) allowed = Permissions.usageAccess(ctx) }
        owner.lifecycle.addObserver(obs)
        onDispose { owner.lifecycle.removeObserver(obs) }
    }
    LaunchedEffect(allowed) {
        if (!allowed) return@LaunchedEffect
        withContext(Dispatchers.IO) {
            val now = System.currentTimeMillis()
            today = PhoneDataUsage.total(ctx, PhoneDataUsage.startOfToday(), now)
            month = PhoneDataUsage.total(ctx, PhoneDataUsage.startOfMonth(), now)
            days = PhoneDataUsage.daily(ctx, 7)
        }
    }

    if (!allowed) {
        Banner(stringResource(R.string.usage_need_access), ok = false)
        PrimaryButton(stringResource(R.string.usage_grant)) { ctx.startActivity(Permissions.usageAccessIntent()) }
        return
    }
    fun fmt(b: Long) = Formatter.formatShortFileSize(ctx, b)
    Row(horizontalArrangement = Arrangement.spacedBy(12.dp)) {
        UsageCard(stringResource(R.string.usage_today), today, ::fmt, Modifier.weight(1f))
        UsageCard(stringResource(R.string.usage_month), month, ::fmt, Modifier.weight(1f))
    }
    if (days.isNotEmpty()) {
        Surface {
            Text(stringResource(R.string.usage_last7), color = RC.text, fontSize = 17.sp, fontWeight = FontWeight.Bold)
            val df = SimpleDateFormat("EEE d/M", Locale.getDefault())
            val max = days.maxOf { it.totals.wifiBytes + it.totals.mobileBytes }.coerceAtLeast(1)
            days.forEach { d ->
                val total = d.totals.wifiBytes + d.totals.mobileBytes
                Row(verticalAlignment = Alignment.CenterVertically) {
                    Text(df.format(Date(d.startMillis)), color = RC.muted, fontSize = 13.sp, modifier = Modifier.width(72.dp))
                    Box(Modifier.weight(1f).height(10.dp).clip(RoundedCornerShape(5.dp)).background(RC.surface2)) {
                        Box(Modifier.fillMaxWidth((total.toFloat() / max).coerceIn(0.02f, 1f)).height(10.dp).clip(RoundedCornerShape(5.dp)).background(RC.accent))
                    }
                    Text(fmt(total), color = RC.text, fontSize = 13.sp, modifier = Modifier.padding(start = 10.dp).width(70.dp))
                }
            }
        }
    }
}

@Composable
private fun UsageCard(title: String, t: PhoneDataUsage.Totals?, fmt: (Long) -> String, modifier: Modifier) {
    Column(modifier.clip(RoundedCornerShape(20.dp)).background(RC.surface).padding(16.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
        Text(title, color = RC.muted, fontSize = 13.sp)
        Text(t?.let { fmt(it.wifiBytes + it.mobileBytes) } ?: "…", color = RC.text, fontSize = 24.sp, fontWeight = FontWeight.Bold)
        t?.let {
            Row(verticalAlignment = Alignment.CenterVertically) { RIcon(FgIcons.WIFI, RC.cyan, 14); Spacer(Modifier.width(6.dp)); Text(fmt(it.wifiBytes), color = RC.muted, fontSize = 12.sp) }
            Row(verticalAlignment = Alignment.CenterVertically) { RIcon(FgIcons.DATA, RC.amber, 14); Spacer(Modifier.width(6.dp)); Text(fmt(it.mobileBytes), color = RC.muted, fontSize = 12.sp) }
        }
    }
}

@Suppress("unused")
private val keep = Modifier.fillMaxSize().size(0.dp)

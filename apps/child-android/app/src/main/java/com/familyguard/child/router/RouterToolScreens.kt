package com.familyguard.child.router

import android.content.Context
import android.content.Intent
import android.text.format.Formatter
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Card
import androidx.compose.material3.CardDefaults
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalLifecycleOwner
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.LifecycleEventObserver
import androidx.compose.runtime.DisposableEffect
import com.familyguard.child.Permissions
import com.familyguard.child.R
import com.familyguard.child.ui.FgColors
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale

internal enum class RouterTool(val icon: String, val title: Int, val desc: Int) {
    SETTINGS("🛠️", R.string.tool_settings, R.string.tool_settings_desc),
    DEVICES("📱", R.string.tool_devices, R.string.tool_devices_desc),
    SPEED("🚀", R.string.tool_speed, R.string.tool_speed_desc),
    PING("📡", R.string.tool_ping, R.string.tool_ping_desc),
    USAGE("📊", R.string.tool_usage, R.string.tool_usage_desc),
}

/** The router's address: the one saved with the login, else the Wi-Fi gateway, else the most common one. */
internal fun routerAddress(ctx: Context): String =
    RouterVault(ctx).load()?.address ?: HomeNetwork.gateway(ctx)?.let { LanAddress.normalise(it) } ?: "http://192.168.1.1"

@Composable
internal fun RouterMenu(onPick: (RouterTool) -> Unit, onClose: () -> Unit) {
    val ctx = LocalContext.current
    var labConfirm by remember { mutableStateOf(false) }
    fun openPage(lab: Boolean) = ctx.startActivity(
        Intent(ctx, RouterPageActivity::class.java).putExtra(RouterPageActivity.EXTRA_ADDRESS, routerAddress(ctx)).putExtra(RouterPageActivity.EXTRA_LAB, lab),
    )
    Column(
        Modifier.fillMaxSize().verticalScroll(rememberScrollState()).padding(horizontal = 20.dp, vertical = 18.dp),
        verticalArrangement = Arrangement.spacedBy(14.dp),
    ) {
        TextButton(onClose) { Text("→ " + stringResource(R.string.back), fontSize = 16.sp) }
        Text("📶 " + stringResource(R.string.router_title), fontSize = 28.sp, fontWeight = FontWeight.Bold, color = TextMain)
        MenuCard(RouterTool.SETTINGS.icon, stringResource(R.string.tool_settings), stringResource(R.string.tool_settings_desc)) { onPick(RouterTool.SETTINGS) }
        MenuCard("🌐", stringResource(R.string.tool_page), stringResource(R.string.tool_page_desc)) { openPage(false) }
        listOf(RouterTool.DEVICES, RouterTool.USAGE, RouterTool.SPEED, RouterTool.PING).forEach { t ->
            MenuCard(t.icon, stringResource(t.title), stringResource(t.desc)) { onPick(t) }
        }
        MenuCard("🧪", stringResource(R.string.tool_lab), stringResource(R.string.tool_lab_desc)) { labConfirm = true }
        Small(stringResource(R.string.router_privacy))
    }
    if (labConfirm) {
        AlertDialog(
            onDismissRequest = { labConfirm = false },
            title = { Text(stringResource(R.string.tool_lab)) },
            text = { Text(stringResource(R.string.router_lab_explain), fontSize = 16.sp, lineHeight = 23.sp) },
            confirmButton = { TextButton({ labConfirm = false; openPage(true) }) { Text(stringResource(R.string.router_lab_start)) } },
            dismissButton = { TextButton({ labConfirm = false }) { Text(stringResource(R.string.role_switch_no)) } },
        )
    }
}

@Composable
private fun MenuCard(icon: String, title: String, desc: String, onClick: () -> Unit) {
    Card(
        colors = CardDefaults.cardColors(containerColor = FgColors.card),
        shape = RoundedCornerShape(18.dp),
        modifier = Modifier.fillMaxWidth().clickable(onClick = onClick),
    ) {
        Row(Modifier.padding(18.dp), verticalAlignment = Alignment.CenterVertically) {
            Text(icon, fontSize = 34.sp, modifier = Modifier.width(56.dp))
            Column(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(4.dp)) {
                Text(title, fontSize = 19.sp, fontWeight = FontWeight.Bold, color = TextMain)
                Text(desc, fontSize = 14.sp, color = TextMuted, lineHeight = 20.sp)
            }
        }
    }
}

@Composable
internal fun ToolFrame(tool: RouterTool, onBack: () -> Unit, content: @Composable () -> Unit) {
    Column(
        Modifier.fillMaxSize().verticalScroll(rememberScrollState()).padding(horizontal = 20.dp, vertical = 18.dp),
        verticalArrangement = Arrangement.spacedBy(14.dp),
    ) {
        TextButton(onBack) { Text("→ " + stringResource(R.string.back), fontSize = 16.sp) }
        Text(tool.icon + " " + stringResource(tool.title), fontSize = 26.sp, fontWeight = FontWeight.Bold, color = TextMain)
        content()
    }
}

// ---------- Network devices ----------

@Composable
internal fun NetworkDevicesTool() {
    val ctx = LocalContext.current
    val scope = rememberCoroutineScope()
    var hosts by remember { mutableStateOf<List<LanHost>?>(null) }
    var progress by remember { mutableStateOf(0f) }
    var running by remember { mutableStateOf(false) }
    fun start() {
        if (!HomeNetwork.onLocalNetwork(ctx)) { hosts = emptyList(); return }
        running = true
        progress = 0f
        scope.launch {
            hosts = LanScanner.scan(ctx) { done, total -> progress = done.toFloat() / total }
            running = false
        }
    }
    LaunchedEffect(Unit) { start() }

    if (!HomeNetwork.onLocalNetwork(ctx)) {
        Card2(WarnSoft) { Body(stringResource(R.string.router_not_on_wifi), TextMain) }
        return
    }
    Body(stringResource(R.string.devices_hint))
    if (running) {
        Body(stringResource(R.string.devices_scanning))
        LinearProgressIndicator(progress = { progress }, modifier = Modifier.fillMaxWidth())
    }
    hosts?.let { list ->
        Text(stringResource(R.string.devices_found, list.size), fontSize = 20.sp, fontWeight = FontWeight.Bold, color = TextMain)
        list.forEach { h ->
            Card2 {
                val label = when {
                    h.isRouter -> "📶 " + stringResource(R.string.devices_router)
                    h.isThisPhone -> "📱 " + stringResource(R.string.devices_this_phone)
                    else -> "💻 " + (h.name ?: stringResource(R.string.router_unnamed))
                }
                Text(label, fontSize = 18.sp, fontWeight = FontWeight.Bold, color = TextMain)
                Small(listOfNotNull(h.ip, h.name?.takeIf { h.isRouter || h.isThisPhone }).joinToString(" · "))
            }
        }
        Small(stringResource(R.string.devices_mac_note))
    }
    if (!running) Big("🔄 " + stringResource(R.string.devices_rescan)) { start() }
}

// ---------- Speed test ----------

@Composable
internal fun SpeedTestTool() {
    val scope = rememberCoroutineScope()
    var phase by remember { mutableIntStateOf(0) } // 0 idle, 1 ping, 2 down, 3 up, 4 done
    var down by remember { mutableStateOf<Double?>(null) }
    var up by remember { mutableStateOf<Double?>(null) }
    var ping by remember { mutableStateOf<LatencyStats?>(null) }
    var live by remember { mutableStateOf(0.0) }
    var error by remember { mutableStateOf(false) }

    fun run() {
        error = false; down = null; up = null; ping = null
        scope.launch {
            try {
                phase = 1
                ping = PingTester.run(PingTester.Target("Cloudflare", "speed.cloudflare.com"), 5)
                phase = 2
                down = SpeedTester.download { live = it }
                phase = 3
                up = SpeedTester.upload { live = it }
                phase = 4
            } catch (e: Exception) {
                error = true
                phase = 0
            }
        }
    }

    Body(stringResource(R.string.speed_hint))
    if (phase in 1..3) {
        Card2 {
            Body(stringResource(when (phase) { 1 -> R.string.speed_measuring_ping; 2 -> R.string.speed_measuring_down; else -> R.string.speed_measuring_up }), TextMain, bold = true)
            if (phase > 1) Text(Speed.format(live) + " Mbps", fontSize = 40.sp, fontWeight = FontWeight.Bold, color = Primary)
            LinearProgressIndicator(Modifier.fillMaxWidth())
        }
    }
    if (down != null || up != null || ping != null) {
        Card2(OkSoft) {
            down?.let { Result("⬇️ " + stringResource(R.string.speed_download), Speed.format(it) + " Mbps") }
            up?.let { Result("⬆️ " + stringResource(R.string.speed_upload), Speed.format(it) + " Mbps") }
            ping?.avgMs?.let { Result("⏱️ " + stringResource(R.string.speed_ping), "$it ms") }
        }
    }
    if (error) Card2(WarnSoft) { Body(stringResource(R.string.speed_error), TextMain) }
    if (phase == 0 || phase == 4) Big(stringResource(if (phase == 4) R.string.speed_again else R.string.speed_start)) { run() }
    Small(stringResource(R.string.speed_note))
}

@Composable
private fun Result(label: String, value: String) {
    Row(verticalAlignment = Alignment.CenterVertically) {
        Text(label, fontSize = 18.sp, color = TextMain, modifier = Modifier.weight(1f))
        Text(value, fontSize = 22.sp, fontWeight = FontWeight.Bold, color = TextMain)
    }
}

// ---------- Ping test ----------

@Composable
internal fun PingTool() {
    val scope = rememberCoroutineScope()
    var results by remember { mutableStateOf<Map<String, LatencyStats>>(emptyMap()) }
    var running by remember { mutableStateOf(false) }
    fun run() {
        running = true
        results = emptyMap()
        scope.launch {
            for (t in PingTester.targets) results = results + (t.label to PingTester.run(t))
            running = false
        }
    }
    LaunchedEffect(Unit) { run() }
    Body(stringResource(R.string.ping_hint))
    PingTester.targets.forEach { t ->
        val r = results[t.label]
        Card2(if (r == null) FgColors.card else if (r.quality == LatencyStats.Quality.GOOD || r.quality == LatencyStats.Quality.OK) OkSoft else WarnSoft) {
            Row(verticalAlignment = Alignment.CenterVertically) {
                Text(t.label, fontSize = 18.sp, fontWeight = FontWeight.Bold, color = TextMain, modifier = Modifier.weight(1f))
                Text(r?.avgMs?.let { "$it ms" } ?: if (r == null) "…" else "✕", fontSize = 20.sp, fontWeight = FontWeight.Bold, color = TextMain)
            }
            r?.let {
                Small(stringResource(R.string.ping_detail, it.minMs ?: 0, it.maxMs ?: 0, it.jitterMs ?: 0, it.lossPercent))
                Small(stringResource(when (it.quality) {
                    LatencyStats.Quality.GOOD -> R.string.ping_good
                    LatencyStats.Quality.OK -> R.string.ping_ok
                    LatencyStats.Quality.WEAK -> R.string.ping_weak
                    LatencyStats.Quality.BAD -> R.string.ping_bad
                }))
            }
        }
    }
    if (!running) Big("🔄 " + stringResource(R.string.speed_again)) { run() }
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
        Card2(WarnSoft) { Body(stringResource(R.string.usage_need_access), TextMain) }
        Big(stringResource(R.string.usage_grant)) { ctx.startActivity(Permissions.usageAccessIntent()) }
        return
    }
    fun fmt(b: Long) = Formatter.formatShortFileSize(ctx, b)
    @Composable
    fun Totals(title: String, t: PhoneDataUsage.Totals?) {
        Card2 {
            Text(title, fontSize = 19.sp, fontWeight = FontWeight.Bold, color = TextMain)
            if (t == null) Body("…") else {
                Result("📶 Wi-Fi", fmt(t.wifiBytes))
                Result("📱 " + stringResource(R.string.usage_mobile), fmt(t.mobileBytes))
            }
        }
    }
    Body(stringResource(R.string.usage_hint))
    Totals(stringResource(R.string.usage_today), today)
    Totals(stringResource(R.string.usage_month), month)
    if (days.isNotEmpty()) {
        Card2 {
            Text(stringResource(R.string.usage_last7), fontSize = 19.sp, fontWeight = FontWeight.Bold, color = TextMain)
            val df = SimpleDateFormat("EEE d/M", Locale.getDefault())
            days.forEach { d ->
                Row {
                    Text(df.format(Date(d.startMillis)), fontSize = 15.sp, color = TextMain, modifier = Modifier.weight(1f))
                    Text("Wi-Fi " + fmt(d.totals.wifiBytes) + "  ·  " + stringResource(R.string.usage_mobile) + " " + fmt(d.totals.mobileBytes), fontSize = 15.sp, color = TextMuted)
                }
            }
        }
    }
}

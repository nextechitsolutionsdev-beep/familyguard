package com.familyguard.child.router

import com.familyguard.child.ui.FgColors
import com.familyguard.child.ui.FamilyGuardTheme
import android.content.Intent
import android.os.Bundle
import androidx.activity.compose.setContent
import androidx.appcompat.app.AppCompatActivity
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.systemBarsPadding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.Card
import androidx.compose.material3.CardDefaults
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.text.input.PasswordVisualTransformation
import androidx.compose.ui.text.style.TextDirection
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.familyguard.child.R
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

internal val Primary get() = FgColors.primary
internal val Bg get() = FgColors.bg
internal val TextMain get() = FgColors.text
internal val TextMuted get() = FgColors.muted
internal val OkSoft get() = FgColors.okSoft
internal val Ok get() = FgColors.ok
internal val WarnSoft get() = FgColors.warnSoft
internal val Danger get() = FgColors.danger

/**
 * "Router" section of parent mode: manage the home router while on the home Wi-Fi.
 * Talks only to the router on the local network; the router password never leaves this phone.
 */
class RouterActivity : AppCompatActivity() {
    companion object {
        const val EXTRA_TOKEN = "access_token"
    }

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        val token = intent.getStringExtra(EXTRA_TOKEN)?.takeIf { it.isNotBlank() }
        setContent {
            FamilyGuardTheme {
                Box(Modifier.fillMaxSize().background(Bg).systemBarsPadding()) { RouterHome(token, onClose = { finish() }) }
            }
        }
    }
}

private sealed interface Stage {
    data object Detecting : Stage
    data object NotOnWifi : Stage
    data class NotFound(val tried: String?) : Stage
    data class Unsupported(val address: String, val identity: RouterIdentity?) : Stage
    data class Login(val address: String, val identity: RouterIdentity, val adapter: RouterAdapter) : Stage
    data class Ready(val address: String, val identity: RouterIdentity, val adapter: RouterAdapter, val session: OkRouterSession) : Stage
}

/** Router section start screen: one card per tool (like a toolbox). */
@Composable
private fun RouterHome(token: String?, onClose: () -> Unit) {
    var tool by remember { mutableStateOf<RouterTool?>(null) }
    androidx.activity.compose.BackHandler(enabled = tool != null) { tool = null }
    when (tool) {
        null -> RouterMenu(onPick = { tool = it }, onClose = onClose)
        RouterTool.SETTINGS -> RouterScreen(token, onClose = { tool = null })
        RouterTool.DEVICES -> ToolFrame(RouterTool.DEVICES, { tool = null }) { NetworkDevicesTool() }
        RouterTool.SPEED -> ToolFrame(RouterTool.SPEED, { tool = null }) { SpeedTestTool() }
        RouterTool.PING -> ToolFrame(RouterTool.PING, { tool = null }) { PingTool() }
        RouterTool.USAGE -> ToolFrame(RouterTool.USAGE, { tool = null }) { DataUsageTool() }
    }
}

@Composable
private fun RouterScreen(token: String?, onClose: () -> Unit) {
    val ctx = LocalContext.current
    val vault = remember { RouterVault(ctx) }
    var stage by remember { mutableStateOf<Stage>(Stage.Detecting) }
    var manualAddress by remember { mutableStateOf("") }
    var attempt by remember { mutableStateOf(0) }

    LaunchedEffect(attempt) {
        stage = Stage.Detecting
        stage = withContext(Dispatchers.IO) { detect(ctx, vault, manualAddress.ifBlank { null }, token) }
    }

    Column(
        Modifier.fillMaxSize().verticalScroll(rememberScrollState()).padding(horizontal = 20.dp, vertical = 18.dp),
        verticalArrangement = Arrangement.spacedBy(16.dp),
    ) {
        Row(verticalAlignment = Alignment.CenterVertically) {
            TextButton(onClose) { Text("→ " + stringResource(R.string.back), fontSize = 16.sp) }
        }
        Text("📶 " + stringResource(R.string.router_title), fontSize = 28.sp, fontWeight = FontWeight.Bold, color = TextMain)

        when (val s = stage) {
            Stage.Detecting -> Card2 { Body(stringResource(R.string.router_detecting)) }
            Stage.NotOnWifi -> {
                Card2(WarnSoft) { Body(stringResource(R.string.router_not_on_wifi), TextMain) }
                Big(stringResource(R.string.parent_retry)) { attempt++ }
            }
            is Stage.NotFound -> {
                Card2(WarnSoft) { Body(stringResource(R.string.router_not_found), TextMain) }
                AddressField(manualAddress) { manualAddress = it }
                Big(stringResource(R.string.router_try_address)) { attempt++ }
            }
            is Stage.Unsupported -> {
                Card2 {
                    Small(stringResource(R.string.router_found_at, s.address))
                    Body(describe(s.identity, stringResource(R.string.router_unknown_model)), TextMain, bold = true)
                }
                Card2(WarnSoft) { Body(stringResource(R.string.router_unsupported), TextMain) }
                OutlinedButton({ ctx.startActivity(Intent(ctx, RouterPageActivity::class.java).putExtra(RouterPageActivity.EXTRA_ADDRESS, s.address)) }, Modifier.fillMaxWidth().height(54.dp)) {
                    Text(stringResource(R.string.router_open_page), fontSize = 17.sp)
                }
                AddressField(manualAddress) { manualAddress = it }
                TextButton({ attempt++ }) { Text(stringResource(R.string.router_try_address), fontSize = 16.sp) }
            }
            is Stage.Login -> LoginCard(s, vault) { stage = it }
            is Stage.Ready -> DevicesCard(s, vault, onSignedOut = { vault.clear(); attempt++ })
        }
        Small(stringResource(R.string.router_privacy))
    }
}

/** Finds the router on the home network, recognises it and, if we have saved details, signs in. */
private fun detect(ctx: android.content.Context, vault: RouterVault, manual: String?, token: String?): Stage {
    if (manual == null && !HomeNetwork.onLocalNetwork(ctx)) return Stage.NotOnWifi
    val candidates = buildList {
        manual?.let { LanAddress.normalise(it)?.let(::add) ?: return Stage.NotFound(manual) }
        if (manual == null) {
            vault.load()?.address?.let(::add)
            HomeNetwork.gateway(ctx)?.let { LanAddress.normalise(it)?.let(::add) }
            LanAddress.common.forEach { LanAddress.normalise(it)?.let(::add) }
        }
    }.distinct()
    for (address in candidates) {
        val session = runCatching { OkRouterSession(address) }.getOrNull() ?: continue
        val probe = runCatching { session.probe() }.getOrNull() ?: continue
        val identity = RouterAdapters.find(probe)
        val adapter = RouterAdapters.byId(identity?.adapterId)
        RouterReport.send(token, identity, probe)
        if (identity == null || adapter == null) return Stage.Unsupported(address, identity)
        val saved = vault.load()?.takeIf { it.address == address }
        if (saved != null) {
            val ok = runCatching { adapter.login(session, saved.username, saved.password) }.isSuccess
            if (ok) return Stage.Ready(address, identity, adapter, session)
        }
        return Stage.Login(address, identity, adapter)
    }
    return Stage.NotFound(manual)
}

@Composable
private fun LoginCard(s: Stage.Login, vault: RouterVault, onReady: (Stage) -> Unit) {
    val scope = rememberCoroutineScope()
    var user by remember { mutableStateOf(s.adapter.defaultUsername ?: "") }
    var pass by remember { mutableStateOf("") }
    var busy by remember { mutableStateOf(false) }
    var error by remember { mutableStateOf<String?>(null) }
    val texts = errorTexts()
    Card2 {
        Small(stringResource(R.string.router_found_at, s.address))
        Body(describe(s.identity, ""), TextMain, bold = true)
    }
    Body(stringResource(R.string.router_login_hint), TextMain)
    OutlinedTextField(user, { user = it.trim() }, label = { Text(stringResource(R.string.router_username)) }, singleLine = true, modifier = Modifier.fillMaxWidth(),
        textStyle = MaterialTheme.typography.bodyLarge.copy(textDirection = TextDirection.Ltr))
    OutlinedTextField(pass, { pass = it }, label = { Text(stringResource(R.string.router_password)) }, singleLine = true, modifier = Modifier.fillMaxWidth(),
        visualTransformation = PasswordVisualTransformation(), keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Password),
        textStyle = MaterialTheme.typography.bodyLarge.copy(textDirection = TextDirection.Ltr))
    error?.let { Card2(WarnSoft) { Body(it, Danger) } }
    Big(if (busy) stringResource(R.string.connecting) else stringResource(R.string.router_sign_in), enabled = !busy && user.isNotEmpty() && pass.isNotEmpty()) {
        busy = true
        error = null
        scope.launch {
            val session = OkRouterSession(s.address)
            val result = withContext(Dispatchers.IO) { runCatching { s.adapter.login(session, user, pass) } }
            busy = false
            result.onSuccess {
                vault.save(RouterVault.Saved(s.address, user, pass))
                onReady(Stage.Ready(s.address, s.identity, s.adapter, session))
            }.onFailure { error = texts(it) }
        }
    }
}

@Composable
private fun DevicesCard(s: Stage.Ready, vault: RouterVault, onSignedOut: () -> Unit) {
    val scope = rememberCoroutineScope()
    var devices by remember { mutableStateOf<List<NetDevice>?>(null) }
    var error by remember { mutableStateOf<String?>(null) }
    var confirm by remember { mutableStateOf<NetDevice?>(null) }
    var busyMac by remember { mutableStateOf<String?>(null) }
    var refresh by remember { mutableStateOf(0) }
    val texts = errorTexts()

    LaunchedEffect(refresh) {
        error = null
        withContext(Dispatchers.IO) { runCatching { s.adapter.devices(s.session) } }
            .onSuccess { devices = it.sortedWith(compareBy({ it.blocked }, { !it.online }, { it.name ?: it.mac })) }
            .onFailure { error = texts(it) }
    }

    fun apply(d: NetDevice, block: Boolean) {
        busyMac = d.mac
        scope.launch {
            val r = withContext(Dispatchers.IO) { runCatching { s.adapter.setBlocked(s.session, d, block); s.adapter.devices(s.session) } }
            busyMac = null
            r.onSuccess { devices = it }.onFailure { error = texts(it) }
        }
    }

    Card2(OkSoft) {
        Body(describe(s.identity, ""), Ok, bold = true)
        Small(stringResource(R.string.router_found_at, s.address))
    }
    error?.let { Card2(WarnSoft) { Body(it, Danger) } }
    Row(horizontalArrangement = Arrangement.spacedBy(10.dp)) {
        Text(stringResource(R.string.router_devices), fontSize = 22.sp, fontWeight = FontWeight.Bold, color = TextMain, modifier = Modifier.weight(1f))
        TextButton({ refresh++ }) { Text("🔄 " + stringResource(R.string.router_refresh), fontSize = 16.sp) }
    }
    val list = devices
    if (list == null && error == null) Body(stringResource(R.string.router_loading_devices))
    list?.forEach { d ->
        Card2(if (d.blocked) WarnSoft else FgColors.card) {
            Text((if (d.blocked) "⛔ " else if (d.online) "🟢 " else "⚪ ") + (d.name?.takeIf { it.isNotBlank() } ?: stringResource(R.string.router_unnamed)),
                fontSize = 18.sp, fontWeight = FontWeight.Bold, color = TextMain)
            Small(listOfNotNull(d.ip, d.mac, d.connection?.let { if (it == "wifi") "Wi-Fi" + (d.band?.let { b -> " $b" } ?: "") else "Ethernet" }).joinToString(" · "))
            if (RouterFeature.BLOCK in s.adapter.features) {
                val busy = busyMac == d.mac
                if (d.blocked) {
                    Button({ apply(d, false) }, enabled = !busy, modifier = Modifier.fillMaxWidth()) { Text(stringResource(R.string.router_unblock), fontSize = 17.sp) }
                } else {
                    OutlinedButton({ confirm = d }, enabled = !busy, modifier = Modifier.fillMaxWidth(),
                        colors = ButtonDefaults.outlinedButtonColors(contentColor = Danger)) { Text(stringResource(R.string.router_block), fontSize = 17.sp) }
                }
            }
        }
    }
    if (list != null && list.isEmpty()) Body(stringResource(R.string.router_no_devices))
    TextButton(onSignedOut) { Text(stringResource(R.string.router_forget), fontSize = 15.sp, color = TextMuted) }

    confirm?.let { d ->
        AlertDialog(
            onDismissRequest = { confirm = null },
            text = { Text(stringResource(R.string.router_block_confirm, d.name ?: d.mac), fontSize = 17.sp) },
            confirmButton = { TextButton({ confirm = null; apply(d, true) }) { Text(stringResource(R.string.router_block), color = Danger) } },
            dismissButton = { TextButton({ confirm = null }) { Text(stringResource(R.string.role_switch_no)) } },
        )
    }
}

@Composable
private fun errorTexts(): (Throwable) -> String {
    val m = RouterException.Code.entries.associateWith { code ->
        when (code) {
            RouterException.Code.BAD_CREDENTIALS -> stringResource(R.string.router_err_credentials)
            RouterException.Code.LOCKED_OUT -> stringResource(R.string.router_err_locked)
            RouterException.Code.TIMEOUT, RouterException.Code.UNREACHABLE -> stringResource(R.string.router_err_unreachable)
            RouterException.Code.FEATURE_UNSUPPORTED -> stringResource(R.string.router_err_feature)
            else -> stringResource(R.string.router_err_generic, code.name)
        }
    }
    val generic = stringResource(R.string.router_err_generic, "?")
    return { t -> (t as? RouterException)?.let { m[it.code] } ?: generic }
}

private fun describe(id: RouterIdentity?, unknown: String): String =
    if (id == null) unknown else listOfNotNull(id.vendor.takeIf { it != "?" }, id.model, id.firmware).joinToString(" ").ifBlank { unknown }

@Composable
private fun AddressField(value: String, onChange: (String) -> Unit) {
    OutlinedTextField(value, { onChange(it.trim()) }, label = { Text(stringResource(R.string.router_address)) }, placeholder = { Text("192.168.1.1") },
        singleLine = true, modifier = Modifier.fillMaxWidth(), keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Uri),
        textStyle = MaterialTheme.typography.bodyLarge.copy(textDirection = TextDirection.Ltr))
}

@Composable
internal fun Card2(color: Color = FgColors.card, content: @Composable () -> Unit) {
    Card(colors = CardDefaults.cardColors(containerColor = color), shape = RoundedCornerShape(18.dp), modifier = Modifier.fillMaxWidth()) {
        Column(Modifier.padding(18.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) { content() }
    }
}

@Composable
internal fun Body(text: String, color: Color = TextMuted, bold: Boolean = false) =
    Text(text, fontSize = 18.sp, color = color, lineHeight = 27.sp, fontWeight = if (bold) FontWeight.Bold else FontWeight.Normal)

@Composable
internal fun Small(text: String) = Text(text, fontSize = 14.sp, color = TextMuted, lineHeight = 20.sp)

@Composable
internal fun Big(text: String, enabled: Boolean = true, onClick: () -> Unit) {
    Button(onClick, enabled = enabled, modifier = Modifier.fillMaxWidth().height(58.dp), shape = RoundedCornerShape(16.dp)) {
        Text(text, fontSize = 18.sp, fontWeight = FontWeight.Bold)
    }
}

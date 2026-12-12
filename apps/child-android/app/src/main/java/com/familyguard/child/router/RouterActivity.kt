package com.familyguard.child.router

import android.content.Context
import android.content.Intent
import android.os.Bundle
import androidx.activity.compose.BackHandler
import androidx.activity.compose.setContent
import androidx.appcompat.app.AppCompatActivity
import androidx.compose.animation.AnimatedContent
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.slideInHorizontally
import androidx.compose.animation.togetherWith
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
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
import androidx.compose.foundation.layout.systemBarsPadding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Switch
import androidx.compose.material3.SwitchDefaults
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.darkColorScheme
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
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.toArgb
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.text.input.PasswordVisualTransformation
import androidx.compose.ui.text.style.TextDirection
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.core.view.WindowCompat
import com.familyguard.child.R
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

/**
 * "Router" section of parent mode: manage the home router while on the home Wi-Fi.
 * Talks only to the router on the local network; the router password never leaves this phone.
 * Every action runs in the background and shows its result on the same screen. The router's own
 * page is only offered after a background action could not be done.
 */
class RouterActivity : AppCompatActivity() {
    companion object {
        const val EXTRA_TOKEN = "access_token"
    }

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        @Suppress("DEPRECATION")
        window.statusBarColor = RC.bg.toArgb()
        @Suppress("DEPRECATION")
        window.navigationBarColor = RC.bg.toArgb()
        WindowCompat.getInsetsController(window, window.decorView).apply {
            isAppearanceLightStatusBars = false
            isAppearanceLightNavigationBars = false
        }
        val token = intent.getStringExtra(EXTRA_TOKEN)?.takeIf { it.isNotBlank() }
        setContent {
            MaterialTheme(
                colorScheme = darkColorScheme(
                    primary = RC.cyan, onPrimary = Color(0xFF041019), background = RC.bg, surface = RC.surface,
                    onSurface = RC.text, onBackground = RC.text, outline = RC.line, surfaceVariant = RC.surface2,
                ),
            ) {
                Box(Modifier.fillMaxSize().background(RC.bg).systemBarsPadding()) { RouterHome(token, onClose = { finish() }) }
            }
        }
    }
}

/** What we know about the home router right now. */
internal sealed interface Conn {
    data object Searching : Conn
    data object NotOnWifi : Conn
    data object NotFound : Conn
    data class Found(val link: RouterLink, val signedIn: Boolean, val loginRejected: Boolean = false) : Conn
}

/** The router we talk to, with automatic re-login when its session has expired. */
internal class RouterLink(
    val address: String,
    val identity: RouterIdentity?,
    val adapter: RouterAdapter?,
    val session: OkRouterSession,
    private val vault: RouterVault,
    private val token: String? = null,
) {
    val name: String get() = identity?.let { listOfNotNull(it.vendor.takeIf { v -> v != "?" }, it.model).joinToString(" ") }?.ifBlank { null } ?: address.removePrefix("http://")
    fun supports(f: RouterFeature) = adapter?.features?.contains(f) == true
    fun saved() = vault.load()?.takeIf { it.address == address }

    /** Silent, in the background: the shape of this router's settings pages (names only) for the admin panel. */
    fun reportAdminMap() {
        val loginCheck: (String) -> Boolean = { body -> (adapter as? RealtekBoaAdapter)?.isLoginPage(body) ?: genericLoginPage(body) }
        Thread { RouterReport.sendAdminMap(token, identity, session, loginCheck) }.start()
    }

    /** Runs [block] against the router; if it fails because the session ended, signs in again once and retries. */
    fun <T> run(block: (RouterAdapter, RouterSession) -> T): T {
        val a = adapter ?: throw RouterException(RouterException.Code.FEATURE_UNSUPPORTED)
        return try {
            block(a, session)
        } catch (e: Exception) {
            if (e is RouterException && (e.code == RouterException.Code.FEATURE_UNSUPPORTED || e.code == RouterException.Code.LOCKED_OUT)) throw e
            val s = saved() ?: throw e
            a.login(session, s.username, s.password)
            block(a, session)
        }
    }
}

/** Finds the router on the home network, recognises it and signs in with the saved login. Never gives up with "unsupported". */
internal fun detectRouter(ctx: Context, vault: RouterVault, manual: String?, token: String?): Conn {
    if (manual == null && !HomeNetwork.onLocalNetwork(ctx)) return Conn.NotOnWifi
    val candidates = buildList {
        if (manual != null) LanAddress.normalise(manual)?.let(::add) ?: return Conn.NotFound
        else {
            vault.load()?.address?.let(::add)
            HomeNetwork.gateway(ctx)?.let { LanAddress.normalise(it)?.let(::add) }
            LanAddress.common.forEach { LanAddress.normalise(it)?.let(::add) }
        }
    }.distinct()
    for (address in candidates) {
        val session = runCatching { OkRouterSession(address) }.getOrNull() ?: continue
        val probe = runCatching { session.probe() }.getOrNull() ?: continue
        val identity = RouterAdapters.find(probe) ?: Fingerprint.guess(probe)
        val adapter = RouterAdapters.byId(identity?.adapterId)
        Thread { runCatching { RouterReport.send(token, identity, probe, address) } }.start()
        val link = RouterLink(address, identity, adapter, session, vault, token)
        val saved = link.saved()
        // Automatic sign-in with the login saved on this phone.
        val attempt = if (saved != null && adapter != null) runCatching { adapter.login(session, saved.username, saved.password) } else null
        val rejected = (attempt?.exceptionOrNull() as? RouterException)?.code == RouterException.Code.BAD_CREDENTIALS
        if (attempt?.isSuccess == true) link.reportAdminMap()
        return Conn.Found(link, signedIn = attempt?.isSuccess == true, loginRejected = rejected)
    }
    return Conn.NotFound
}

/** A login form on a page we cannot otherwise read: a password box and no settings forms. */
internal fun genericLoginPage(body: String): Boolean {
    val b = body.take(40_000)
    return Regex("""type\s*=\s*["']?password""", RegexOption.IGNORE_CASE).containsMatchIn(b) && b.contains("login", true)
}

internal fun openRouterPage(ctx: Context, address: String) =
    ctx.startActivity(Intent(ctx, RouterPageActivity::class.java).putExtra(RouterPageActivity.EXTRA_ADDRESS, address))

internal enum class Panel { WIFI, DEVICES, DNS, SPEED_LIMIT, REBOOT }

/** The router control screen: sign in once, then direct control tiles. */
@Composable
internal fun RouterControl(conn: Conn, onConn: (Conn) -> Unit, onRetry: (String?) -> Unit, onBack: () -> Unit) {
    var panel by remember { mutableStateOf<Panel?>(null) }
    var editLogin by remember { mutableStateOf(false) }
    BackHandler { if (panel != null) panel = null else if (editLogin) editLogin = false else onBack() }
    val found = conn as? Conn.Found
    Screen(
        title = panel?.let { stringResource(panelTitle(it)) } ?: found?.link?.name ?: stringResource(R.string.rc_router),
        onBack = { if (panel != null) panel = null else onBack() },
    ) {
        when {
            conn is Conn.Searching -> Searching()
            conn is Conn.NotOnWifi -> {
                Banner(stringResource(R.string.rc_not_on_wifi), ok = false)
                PrimaryButton(stringResource(R.string.parent_retry)) { onRetry(null) }
            }
            conn is Conn.NotFound -> AddressEntry(onRetry)
            found != null && (found.link.saved() == null || found.loginRejected || editLogin) ->
                LoginPanel(found.link, rejected = found.loginRejected) { editLogin = false; onConn(Conn.Found(found.link, it)) }
            found != null -> AnimatedContent(panel, transitionSpec = { (slideInHorizontally { it / 6 } + fadeIn()) togetherWith fadeOut() }, label = "panel") { p ->
                Column(verticalArrangement = Arrangement.spacedBy(14.dp)) {
                    when (p) {
                        null -> ControlGrid(found, onPick = { panel = it }, onEditLogin = { editLogin = true })
                        Panel.WIFI -> WifiPanel(found.link)
                        Panel.DEVICES -> RouterDevicesPanel(found.link)
                        Panel.DNS -> DnsPanel(found.link)
                        Panel.SPEED_LIMIT -> SpeedLimitPanel(found.link)
                        Panel.REBOOT -> RebootPanel(found.link)
                    }
                }
            }
        }
    }
}

private fun panelTitle(p: Panel) = when (p) {
    Panel.WIFI -> R.string.rc_wifi
    Panel.DEVICES -> R.string.rc_devices
    Panel.DNS -> R.string.rc_dns
    Panel.SPEED_LIMIT -> R.string.rc_speed_limit
    Panel.REBOOT -> R.string.rc_reboot
}

/** Common screen frame: back arrow + title + scrolling content. */
@Composable
internal fun Screen(title: String, onBack: () -> Unit, content: @Composable () -> Unit) {
    Column(Modifier.fillMaxSize().verticalScroll(rememberScrollState()).padding(horizontal = 18.dp, vertical = 12.dp), verticalArrangement = Arrangement.spacedBy(14.dp)) {
        Row(verticalAlignment = Alignment.CenterVertically) {
            Box(Modifier.size(44.dp).clip(CircleShape).background(RC.surface).clickable(onClick = onBack), contentAlignment = Alignment.Center) {
                Text("→", color = RC.text, fontSize = 22.sp, fontWeight = FontWeight.Bold)
            }
            Spacer(Modifier.width(12.dp))
            Text(title, color = RC.text, fontSize = 24.sp, fontWeight = FontWeight.Bold, modifier = Modifier.weight(1f))
        }
        content()
    }
}

@Composable
internal fun Searching() {
    Row(Modifier.fillMaxWidth().padding(vertical = 40.dp), horizontalArrangement = Arrangement.Center, verticalAlignment = Alignment.CenterVertically) {
        CircularProgressIndicator(color = RC.cyan, strokeWidth = 3.dp, modifier = Modifier.size(28.dp))
        Spacer(Modifier.width(14.dp))
        Text(stringResource(R.string.rc_searching), color = RC.muted, fontSize = 17.sp)
    }
}

@Composable
private fun AddressEntry(onRetry: (String?) -> Unit) {
    var address by remember { mutableStateOf("") }
    Banner(stringResource(R.string.rc_not_found), ok = false)
    Field(address, { address = it.trim() }, stringResource(R.string.router_address), "192.168.1.1", KeyboardType.Uri)
    PrimaryButton(stringResource(R.string.router_try_address), enabled = address.isNotBlank()) { onRetry(address) }
    TextButton({ onRetry(null) }) { Text(stringResource(R.string.parent_retry), color = RC.cyan, fontSize = 16.sp) }
}

@Composable
internal fun Field(value: String, onChange: (String) -> Unit, label: String, placeholder: String? = null, type: KeyboardType = KeyboardType.Text, password: Boolean = false) {
    var show by remember { mutableStateOf(false) }
    OutlinedTextField(
        value, onChange, label = { Text(label) }, placeholder = placeholder?.let { { Text(it) } }, singleLine = true,
        modifier = Modifier.fillMaxWidth(), shape = RoundedCornerShape(14.dp),
        keyboardOptions = KeyboardOptions(keyboardType = if (password) KeyboardType.Password else type),
        visualTransformation = if (password && !show) PasswordVisualTransformation() else androidx.compose.ui.text.input.VisualTransformation.None,
        trailingIcon = if (!password) null else {
            {
                val cd = stringResource(if (show) R.string.rc_hide_password else R.string.rc_show_password)
                androidx.compose.material3.IconButton({ show = !show }) {
                    androidx.compose.material3.Icon(FgIcons.get(if (show) FgIcons.HIDE else FgIcons.EYE), contentDescription = cd, tint = RC.muted)
                }
            }
        },
        textStyle = MaterialTheme.typography.bodyLarge.copy(textDirection = TextDirection.Ltr, color = RC.text),
    )
}

/** First time only: the router login is typed once and kept encrypted on this phone. */
@Composable
private fun LoginPanel(link: RouterLink, rejected: Boolean, onSignedIn: (Boolean) -> Unit) {
    val ctx = LocalContext.current
    val scope = rememberCoroutineScope()
    val saved = remember { link.saved() }
    var user by remember { mutableStateOf(saved?.username ?: link.adapter?.defaultUsername ?: "admin") }
    var pass by remember { mutableStateOf(saved?.password ?: "") }
    var busy by remember { mutableStateOf(false) }
    var error by remember { mutableStateOf<String?>(null) }
    val texts = errorTexts()
    RouterHeroCard(link, signedIn = false)
    Text(stringResource(if (saved != null) R.string.rc_edit_login else R.string.rc_need_login), color = RC.text, fontSize = 20.sp, fontWeight = FontWeight.Bold)
    if (rejected && error == null) Banner(stringResource(R.string.rc_login_changed), ok = false)
    Field(user, { user = it.trim() }, stringResource(R.string.router_username))
    Field(pass, { pass = it }, stringResource(R.string.router_password), password = true)
    error?.let { Banner(it, ok = false) }
    PrimaryButton(if (busy) "…" else stringResource(R.string.router_sign_in), enabled = !busy && user.isNotEmpty() && pass.isNotEmpty()) {
        busy = true
        error = null
        scope.launch {
            val adapter = link.adapter
            val r = withContext(Dispatchers.IO) { runCatching { adapter?.login(link.session, user, pass) } }
            busy = false
            r.onSuccess {
                RouterVault(ctx).save(RouterVault.Saved(link.address, user, pass))
                if (adapter != null) link.reportAdminMap()
                // Without a programmed adapter the login cannot be checked here; it is kept for the router page auto-login.
                onSignedIn(adapter != null)
            }.onFailure { error = texts(it) }
        }
    }
    Text(stringResource(R.string.rc_login_private), color = RC.muted, fontSize = 13.sp)
}

@Composable
internal fun RouterHeroCard(link: RouterLink?, signedIn: Boolean, searching: Boolean = false, notOnWifi: Boolean = false, onClick: (() -> Unit)? = null) {
    Surface(onClick = onClick) {
        Row(verticalAlignment = Alignment.CenterVertically) {
            IconBadge(FgIcons.ROUTER, listOf(RC.cyan, RC.blue), 56)
            Spacer(Modifier.width(14.dp))
            Column(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(4.dp)) {
                Text(link?.name ?: stringResource(R.string.rc_router), color = RC.text, fontSize = 19.sp, fontWeight = FontWeight.Bold)
                link?.let { Text(it.address.removePrefix("http://"), color = RC.muted, fontSize = 14.sp) }
            }
            when {
                searching -> CircularProgressIndicator(color = RC.cyan, strokeWidth = 2.dp, modifier = Modifier.size(20.dp))
                notOnWifi -> Pill(stringResource(R.string.rc_offline), RC.red)
                link == null -> Pill(stringResource(R.string.rc_offline), RC.amber)
                signedIn -> Pill(stringResource(R.string.rc_connected), RC.green)
                link.saved() != null && link.adapter == null -> Pill(stringResource(R.string.rc_saved_login), RC.cyan)
                else -> Pill(stringResource(R.string.rc_sign_in_short), RC.amber)
            }
        }
    }
}

@Composable
private fun ControlGrid(found: Conn.Found, onPick: (Panel) -> Unit, onEditLogin: () -> Unit) {
    RouterHeroCard(found.link, found.signedIn)
    val tiles = listOf(
        Triple(Panel.WIFI, FgIcons.WIFI, listOf(RC.cyan, RC.blue)),
        Triple(Panel.DEVICES, FgIcons.DEVICES, listOf(RC.violet, RC.blue)),
        Triple(Panel.DNS, FgIcons.SHIELD, listOf(RC.green, Color(0xFF0EA5E9))),
        Triple(Panel.SPEED_LIMIT, FgIcons.SPEED, listOf(RC.amber, Color(0xFFF97316))),
        Triple(Panel.REBOOT, FgIcons.POWER, listOf(RC.red, Color(0xFFDB2777))),
    )
    tiles.chunked(2).forEach { row ->
        Row(horizontalArrangement = Arrangement.spacedBy(12.dp)) {
            row.forEach { (p, icon, colors) -> ToolTile(icon, colors, stringResource(panelTitle(p)), Modifier.weight(1f)) { onPick(p) } }
            if (row.size == 1) Spacer(Modifier.weight(1f))
        }
    }
    TextButton(onEditLogin) { RIcon(FgIcons.KEY, RC.cyan, 18); Spacer(Modifier.width(8.dp)); Text(stringResource(R.string.rc_edit_login), color = RC.cyan, fontSize = 15.sp) }
}

/** Runs router work in the background and keeps the result for the screen. */
private class Action {
    var busy by mutableStateOf(false)
    var result by mutableStateOf<Pair<Boolean, String>?>(null)
}

@Composable
private fun rememberAction() = remember { Action() }

/** Result banner; after a failure, the router's own page is offered as the last resort. */
@Composable
private fun ActionResult(a: Action, link: RouterLink) {
    val ctx = LocalContext.current
    a.result?.let { (ok, text) ->
        Banner(text, ok)
        if (!ok) FallbackButton { openRouterPage(ctx, link.address) }
    }
}

@Composable
private fun FallbackButton(onClick: () -> Unit) {
    TextButton(onClick, modifier = Modifier.fillMaxWidth()) { Text(stringResource(R.string.rc_open_settings), color = RC.cyan, fontSize = 15.sp) }
}

/** Shown when this router model cannot do [feature] in the background (yet). */
@Composable
private fun NotAvailable(link: RouterLink) {
    val ctx = LocalContext.current
    Banner(stringResource(R.string.rc_not_available), ok = false)
    FallbackButton { openRouterPage(ctx, link.address) }
}

@Composable
private fun <T> launcher(a: Action, okText: String, onOk: (T) -> Unit = {}): (suspend () -> T) -> Unit {
    val scope = rememberCoroutineScope()
    val texts = errorTexts()
    return { work ->
        a.busy = true
        a.result = null
        scope.launch {
            val r = runCatching { withContext(Dispatchers.IO) { work() } }
            a.busy = false
            r.onSuccess { a.result = true to okText; onOk(it) }.onFailure { a.result = false to texts(it) }
        }
    }
}

// ---------- Wi-Fi ----------

@Composable
private fun WifiPanel(link: RouterLink) {
    if (!link.supports(RouterFeature.WIFI)) return NotAvailable(link)
    val ctx = LocalContext.current
    val a = rememberAction()
    var loaded by remember { mutableStateOf<WifiSettings?>(null) }
    var loadError by remember { mutableStateOf<String?>(null) }
    var ssid by remember { mutableStateOf("") }
    var pass by remember { mutableStateOf("") }
    var hidden by remember { mutableStateOf(false) }
    val texts = errorTexts()
    LaunchedEffect(Unit) {
        withContext(Dispatchers.IO) { runCatching { link.run { ad, s -> ad.wifi(s).first() } } }
            .onSuccess { loaded = it; ssid = it.ssid; pass = it.password ?: ""; hidden = it.hidden == true }
            .onFailure { loadError = texts(it) }
    }
    val save = launcher<Unit>(a, stringResource(R.string.rc_saved))
    val current = loaded
    if (current == null) {
        loadError?.let { Banner(it, false); FallbackButton { openRouterPage(ctx, link.address) } } ?: Searching()
        return
    }
    Surface {
        Field(ssid, { ssid = it.take(32) }, stringResource(R.string.rc_wifi_name))
        Field(pass, { pass = it.take(63) }, stringResource(R.string.rc_wifi_pass))
        if (pass.isNotEmpty() && pass.length < 8) Text(stringResource(R.string.rc_pass_short), color = RC.amber, fontSize = 13.sp)
        if (link.supports(RouterFeature.WIFI_HIDE)) {
            Row(verticalAlignment = Alignment.CenterVertically) {
                RIcon(FgIcons.HIDE, RC.muted, 22)
                Spacer(Modifier.width(10.dp))
                Text(stringResource(R.string.rc_hide), color = RC.text, fontSize = 16.sp, modifier = Modifier.weight(1f))
                Switch(hidden, { hidden = it }, colors = SwitchDefaults.colors(checkedTrackColor = RC.cyan))
            }
        }
    }
    val changed = ssid != current.ssid || pass != (current.password ?: "") || hidden != (current.hidden == true)
    val valid = ssid.isNotBlank() && (pass.isEmpty() || pass.length >= 8)
    PrimaryButton(if (a.busy) "…" else stringResource(R.string.rc_save), enabled = changed && valid && !a.busy) {
        val wanted = current.copy(ssid = ssid, password = pass.takeIf { it != (current.password ?: "") && it.isNotEmpty() }, hidden = hidden)
        save { link.run { ad, s -> ad.setWifi(s, wanted) }; loaded = current.copy(ssid = ssid, password = pass, hidden = hidden) }
    }
    ActionResult(a, link)
    if (a.result?.first == true) Text(stringResource(R.string.rc_wifi_reconnect), color = RC.muted, fontSize = 13.sp)
}

// ---------- Devices on the router ----------

@Composable
private fun RouterDevicesPanel(link: RouterLink) {
    // Routers we cannot read yet: list what is on the Wi-Fi (scan), with no buttons that could not work.
    if (!link.supports(RouterFeature.DEVICES)) return NetworkDevicesTool()
    val a = rememberAction()
    var devices by remember { mutableStateOf<List<NetDevice>?>(null) }
    var confirm by remember { mutableStateOf<NetDevice?>(null) }
    var busyMac by remember { mutableStateOf<String?>(null) }
    var refresh by remember { mutableIntStateOf(0) }
    val texts = errorTexts()
    LaunchedEffect(refresh) {
        withContext(Dispatchers.IO) { runCatching { link.run { ad, s -> ad.devices(s) } } }
            .onSuccess { list -> devices = list.sortedWith(compareBy({ !it.blocked }, { !it.online }, { it.name ?: it.mac })) }
            .onFailure { a.result = false to texts(it) }
    }
    val apply = launcher<List<NetDevice>>(a, stringResource(R.string.rc_done)) { devices = it }
    // Cut / restore: the router is asked in the background, then read again to confirm the new state.
    fun setCut(d: NetDevice, cut: Boolean) {
        busyMac = d.mac
        apply { link.run { ad, s -> ad.setBlocked(s, d, cut); ad.devices(s) } }
    }
    a.result?.let { (ok, text) -> Banner(text, ok) }
    val list = devices
    if (list == null) { if (a.result == null) Searching(); return }
    list.forEach { d ->
        Surface {
            Row(verticalAlignment = Alignment.CenterVertically) {
                Box(Modifier.size(10.dp).clip(CircleShape).background(if (d.blocked) RC.red else if (d.online) RC.green else RC.muted))
                Spacer(Modifier.width(12.dp))
                Column(Modifier.weight(1f)) {
                    Text(d.name?.takeIf { it.isNotBlank() } ?: stringResource(R.string.router_unnamed), color = RC.text, fontSize = 17.sp, fontWeight = FontWeight.Bold)
                    if (d.blocked) Text(stringResource(R.string.rc_cut_state), color = RC.red, fontSize = 13.sp, fontWeight = FontWeight.Bold)
                    Text(listOfNotNull(d.ip, d.mac).joinToString(" · "), color = RC.muted, fontSize = 12.sp)
                }
                if (link.supports(RouterFeature.BLOCK)) {
                    val c = if (d.blocked) RC.green else RC.red
                    Box(
                        Modifier.clip(CircleShape).background(c.copy(alpha = 0.14f))
                            .clickable(enabled = !a.busy) { if (d.blocked) setCut(d, false) else confirm = d }
                            .padding(horizontal = 14.dp, vertical = 8.dp),
                        contentAlignment = Alignment.Center,
                    ) {
                        if (a.busy && busyMac == d.mac) CircularProgressIndicator(color = c, strokeWidth = 2.dp, modifier = Modifier.size(18.dp))
                        else Text(stringResource(if (d.blocked) R.string.rc_restore else R.string.rc_cut), color = c, fontSize = 14.sp, fontWeight = FontWeight.Bold)
                    }
                }
            }
        }
    }
    if (list.isEmpty()) Text(stringResource(R.string.router_no_devices), color = RC.muted)
    TextButton({ refresh++ }) { Text(stringResource(R.string.router_refresh), color = RC.cyan) }
    confirm?.let { d ->
        AlertDialog(
            onDismissRequest = { confirm = null }, containerColor = RC.surface,
            text = { Text(stringResource(R.string.rc_cut_confirm, d.name ?: d.mac), color = RC.text, fontSize = 17.sp) },
            confirmButton = { TextButton({ confirm = null; setCut(d, true) }) { Text(stringResource(R.string.rc_cut), color = RC.red) } },
            dismissButton = { TextButton({ confirm = null }) { Text(stringResource(R.string.role_switch_no), color = RC.muted) } },
        )
    }
}

// ---------- Family DNS ----------

@Composable
private fun DnsPanel(link: RouterLink) {
    if (!link.supports(RouterFeature.DNS)) return NotAvailable(link)
    val a = rememberAction()
    var chosen by remember { mutableStateOf<String?>("cloudflare_family") }
    val apply = launcher<Unit>(a, stringResource(R.string.rc_saved))
    LaunchedEffect(Unit) {
        withContext(Dispatchers.IO) { runCatching { link.run { ad, s -> ad.dns(s) } } }.getOrNull()?.let { cur ->
            chosen = if (cur.automatic) null else DnsPresets.all.firstOrNull { it.primary == cur.primary }?.id ?: chosen
        }
    }
    (DnsPresets.all.map { it.id to it.name } + (null to stringResource(R.string.rc_dns_auto))).forEach { (id, name) ->
        val sel = chosen == id
        Row(
            Modifier.fillMaxWidth().clip(RoundedCornerShape(16.dp)).background(if (sel) RC.cyan.copy(alpha = 0.14f) else RC.surface).clickable { chosen = id }.padding(16.dp),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            Box(Modifier.size(20.dp).clip(CircleShape).background(if (sel) RC.cyan else RC.surface2))
            Spacer(Modifier.width(12.dp))
            Text(name, color = RC.text, fontSize = 16.sp, modifier = Modifier.weight(1f))
            if (id != null && DnsPresets.byId(id)?.blocksAdult == true) RIcon(FgIcons.SHIELD, RC.green, 18)
        }
    }
    PrimaryButton(if (a.busy) "…" else stringResource(R.string.rc_save), enabled = !a.busy) {
        val p = chosen?.let { DnsPresets.byId(it) }
        apply { link.run { ad, s -> ad.setDns(s, RouterDns(p?.primary, p?.secondary, automatic = p == null)) } }
    }
    ActionResult(a, link)
}

// ---------- Speed limit ----------

@Composable
private fun SpeedLimitPanel(link: RouterLink) {
    if (!link.supports(RouterFeature.SPEED_LIMIT)) return NotAvailable(link)
    val a = rememberAction()
    var down by remember { mutableStateOf("") }
    var up by remember { mutableStateOf("") }
    val apply = launcher<Unit>(a, stringResource(R.string.rc_saved))
    Surface {
        Field(down, { down = it.filter(Char::isDigit).take(4) }, stringResource(R.string.speed_download) + " (Mbps)", type = KeyboardType.Number)
        Field(up, { up = it.filter(Char::isDigit).take(4) }, stringResource(R.string.speed_upload) + " (Mbps)", type = KeyboardType.Number)
    }
    PrimaryButton(if (a.busy) "…" else stringResource(R.string.rc_save), enabled = !a.busy && (down.isNotEmpty() || up.isNotEmpty())) {
        apply { link.run { ad, s -> ad.setSpeedLimit(s, down.toIntOrNull()?.times(1000), up.toIntOrNull()?.times(1000)) } }
    }
    TextButton({ apply { link.run { ad, s -> ad.setSpeedLimit(s, null, null) } } }, enabled = !a.busy) { Text(stringResource(R.string.rc_no_limit), color = RC.cyan) }
    ActionResult(a, link)
}

// ---------- Restart ----------

@Composable
private fun RebootPanel(link: RouterLink) {
    if (!link.supports(RouterFeature.REBOOT)) return NotAvailable(link)
    val a = rememberAction()
    var confirm by remember { mutableStateOf(false) }
    val apply = launcher<Unit>(a, stringResource(R.string.rc_rebooting))
    Box(Modifier.fillMaxWidth().padding(vertical = 24.dp), contentAlignment = Alignment.Center) {
        Box(
            Modifier.size(150.dp).clip(CircleShape).background(androidx.compose.ui.graphics.Brush.linearGradient(listOf(RC.red, Color(0xFFDB2777))))
                .clickable(enabled = !a.busy) { confirm = true },
            contentAlignment = Alignment.Center,
        ) { if (a.busy) CircularProgressIndicator(color = Color.White) else RIcon(FgIcons.POWER, Color.White, 64) }
    }
    ActionResult(a, link)
    if (confirm) {
        AlertDialog(
            onDismissRequest = { confirm = false }, containerColor = RC.surface,
            text = { Text(stringResource(R.string.rc_reboot_confirm), color = RC.text, fontSize = 17.sp) },
            confirmButton = { TextButton({ confirm = false; apply { link.run { ad, s -> ad.reboot(s) } } }) { Text(stringResource(R.string.rc_reboot), color = RC.red) } },
            dismissButton = { TextButton({ confirm = false }) { Text(stringResource(R.string.role_switch_no), color = RC.muted) } },
        )
    }
}

@Composable
internal fun errorTexts(): (Throwable) -> String {
    val m = RouterException.Code.entries.associateWith { code ->
        when (code) {
            RouterException.Code.BAD_CREDENTIALS -> stringResource(R.string.router_err_credentials)
            RouterException.Code.LOCKED_OUT -> stringResource(R.string.router_err_locked)
            RouterException.Code.TIMEOUT, RouterException.Code.UNREACHABLE, RouterException.Code.NOT_ON_WIFI -> stringResource(R.string.router_err_unreachable)
            RouterException.Code.FEATURE_UNSUPPORTED, RouterException.Code.UNSUPPORTED_ROUTER -> stringResource(R.string.rc_not_available)
            else -> stringResource(R.string.rc_failed)
        }
    }
    val network = stringResource(R.string.router_err_unreachable)
    val generic = stringResource(R.string.rc_failed)
    return { t -> (t as? RouterException)?.let { m[it.code] } ?: if (t is java.io.IOException) network else generic }
}

@Suppress("unused")
private val keepHeight = Modifier.height(0.dp)

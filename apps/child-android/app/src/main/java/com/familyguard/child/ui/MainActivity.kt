package com.familyguard.child.ui

import android.Manifest
import android.content.Context
import android.content.Intent
import android.net.VpnService
import android.os.Build
import android.os.Bundle
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.compose.setContent
import androidx.activity.result.contract.ActivityResultContracts
import androidx.appcompat.app.AppCompatActivity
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
import androidx.compose.foundation.layout.systemBarsPadding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.Card
import androidx.compose.material3.CardDefaults
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.lightColorScheme
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.MutableState
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalLifecycleOwner
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.KeyboardCapitalization
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextDirection
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.LifecycleEventObserver
import com.familyguard.child.BuildConfigInfo
import com.familyguard.child.Localized
import com.familyguard.child.Permissions
import com.familyguard.child.R
import com.familyguard.child.data.ApiClient
import com.familyguard.child.data.ApiException
import com.familyguard.child.data.DeviceInfo
import com.familyguard.child.data.EnrollRequest
import com.familyguard.child.data.GoogleEnrollRequest
import com.familyguard.child.data.PairingInfo
import com.familyguard.child.data.PairingLink
import com.familyguard.child.data.Prefs
import com.familyguard.child.owner.OwnerEnforcer
import com.familyguard.child.policy.InternetBlockReason
import com.familyguard.child.policy.PolicyEngine
import com.familyguard.child.policy.Rules
import com.familyguard.child.service.DeviceHealth
import com.familyguard.child.service.EnforcementService
import com.familyguard.child.service.StatusStore
import com.familyguard.child.usage.AppCatalog
import com.google.mlkit.vision.barcode.common.Barcode
import com.google.mlkit.vision.codescanner.GmsBarcodeScannerOptions
import com.google.mlkit.vision.codescanner.GmsBarcodeScanning
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import java.text.DateFormat
import java.time.Instant
import java.util.Date

// Calm, high-contrast palette (matches the parent dashboard).
private val Primary = Color(0xFF2563C9)
private val Bg = Color(0xFFF3F6F9)
private val TextMain = Color(0xFF102033)
private val TextMuted = Color(0xFF4A5A6E)
private val Ok = Color(0xFF157347)
private val OkSoft = Color(0xFFE3F4EA)
private val Warn = Color(0xFFA35200)
private val WarnSoft = Color(0xFFFFF1DC)
private val Danger = Color(0xFFB4232F)

class MainActivity : AppCompatActivity() {
    /** A pairing link that opened the app (QR scanned with the phone's normal camera). */
    private val incomingLink = mutableStateOf<PairingInfo?>(null)

    override fun onCreate(savedInstanceState: Bundle?) {
        val prefs = Prefs(this)
        // Arabic is the default language the very first time.
        if (!prefs.languageChosen && androidx.appcompat.app.AppCompatDelegate.getApplicationLocales().isEmpty) Localized.apply(prefs.language)
        super.onCreate(savedInstanceState)
        readLink(intent)
        // A parent's phone goes straight to the dashboard (unless a pairing link opened the app).
        if (prefs.role == "parent" && !prefs.isEnrolled && !prefs.uninstallRequested && incomingLink.value == null) {
            startActivity(Intent(this, ParentActivity::class.java))
            finish()
            return
        }
        setContent {
            MaterialTheme(colorScheme = lightColorScheme(primary = Primary, background = Bg)) {
                Box(Modifier.fillMaxSize().background(Bg).systemBarsPadding()) { App(prefs, incomingLink) }
            }
        }
    }

    override fun onNewIntent(intent: Intent) {
        super.onNewIntent(intent)
        readLink(intent)
    }

    private fun readLink(intent: Intent?) {
        PairingLink.parse(intent?.dataString)?.let { incomingLink.value = it }
    }

    override fun onResume() {
        super.onResume()
        EnforcementService.start(this, syncNow = true)
    }
}

private enum class Screen { Uninstall, Role, Pair, Permissions, Status }

/** Lets the child continue to the status screen even if optional items are off. */
private var permissionsSkipped = false

/** The scanner opens by itself only once per app launch. */

@Composable
private fun App(prefs: Prefs, incomingLink: MutableState<PairingInfo?>) {
    var tick by remember { mutableIntStateOf(0) }
    val ctx = LocalContext.current
    @Suppress("UNUSED_EXPRESSION") tick
    val screen = when {
        prefs.uninstallRequested -> Screen.Uninstall
        !prefs.isEnrolled && prefs.role == null && incomingLink.value == null -> Screen.Role
        !prefs.isEnrolled -> Screen.Pair
        !Permissions.essentialGranted(ctx) && !permissionsSkipped -> Screen.Permissions
        else -> Screen.Status
    }
    val next: () -> Unit = { tick++ }
    when (screen) {
        Screen.Uninstall -> UninstallScreen()
        Screen.Role -> RoleScreen(prefs, next)
        Screen.Pair -> PairScreen(prefs, incomingLink, next)
        Screen.Permissions -> PermissionsScreen(onDone = { permissionsSkipped = true; next() })
        Screen.Status -> StatusScreen(prefs, onFixPermissions = { permissionsSkipped = false; next() }, onChanged = next)
    }
}

// ---------------------------------------------------------------- shared UI pieces

@Composable
private fun Page(content: @Composable () -> Unit) {
    Column(
        Modifier.fillMaxSize().verticalScroll(rememberScrollState()).padding(horizontal = 22.dp, vertical = 20.dp),
        verticalArrangement = Arrangement.spacedBy(18.dp),
    ) { content() }
}

@Composable
private fun Title(text: String) = Text(text, fontSize = 28.sp, fontWeight = FontWeight.Bold, color = TextMain, lineHeight = 36.sp)

@Composable
private fun Body(text: String, color: Color = TextMuted) = Text(text, fontSize = 18.sp, color = color, lineHeight = 28.sp)

@Composable
private fun BigButton(text: String, enabled: Boolean = true, onClick: () -> Unit) {
    Button(onClick, enabled = enabled, modifier = Modifier.fillMaxWidth().height(62.dp), shape = RoundedCornerShape(16.dp)) {
        Text(text, fontSize = 19.sp, fontWeight = FontWeight.Bold)
    }
}

@Composable
private fun SoftCard(color: Color = Color.White, content: @Composable () -> Unit) {
    Card(colors = CardDefaults.cardColors(containerColor = color), shape = RoundedCornerShape(20.dp), modifier = Modifier.fillMaxWidth()) {
        Column(Modifier.padding(20.dp), verticalArrangement = Arrangement.spacedBy(10.dp)) { content() }
    }
}

@Composable
private fun LanguageRow(prefs: Prefs) {
    Row(horizontalArrangement = Arrangement.spacedBy(8.dp), verticalAlignment = Alignment.CenterVertically) {
        Text("🌐", fontSize = 20.sp)
        for ((code, label) in listOf("ar" to "العربية", "en" to "English")) {
            val selected = prefs.language == code
            OutlinedButton(
                onClick = {
                    prefs.language = code
                    prefs.languageChosen = true
                    Localized.apply(code) // recreates the screen in the chosen language
                },
                colors = if (selected) ButtonDefaults.outlinedButtonColors(containerColor = Color(0xFFE6EEFB), contentColor = Primary) else ButtonDefaults.outlinedButtonColors(),
            ) { Text(label, fontSize = 16.sp, fontWeight = if (selected) FontWeight.Bold else FontWeight.Normal) }
        }
    }
}

// ---------------------------------------------------------------- pairing (first screen)

private suspend fun enroll(ctx: Context, prefs: Prefs, server: String, code: String): String? =
    enrollWith(ctx, prefs, server) { api, url, mode, device ->
        api.enroll(url, EnrollRequest(pairingCode = code, mode = mode, device = device, capabilities = DeviceHealth.CAPABILITIES))
    }

/** Links this phone by the child signing in with their own Google account. Returns an error text, or null. */
private suspend fun enrollWithGoogle(activity: android.app.Activity, prefs: Prefs, server: String): String? {
    val options = try {
        withContext(Dispatchers.IO) { ApiClient(prefs).authOptions(server) }
    } catch (e: Exception) {
        return if (ApiClient.isNetworkError(e)) activity.getString(R.string.err_network) else activity.getString(R.string.err_generic, e.javaClass.simpleName)
    }
    val clientId = options.google?.clientId ?: return activity.getString(R.string.google_not_ready)
    val picked = pickGoogleAccount(activity, clientId)
    val token = picked.idToken ?: return when (picked.code) {
        "CANCELLED" -> ""
        "GOOGLE_UNAVAILABLE" -> activity.getString(R.string.google_no_account)
        else -> activity.getString(R.string.google_failed)
    }
    return enrollWith(activity, prefs, server) { api, url, mode, device ->
        api.enrollWithGoogle(url, GoogleEnrollRequest(credential = token, mode = mode, device = device, capabilities = DeviceHealth.CAPABILITIES))
    }
}

private suspend fun enrollWith(
    ctx: Context,
    prefs: Prefs,
    server: String,
    call: (ApiClient, String, String, DeviceInfo) -> com.familyguard.child.data.EnrollResponse,
): String? {
    return try {
        val url = ApiClient.normalize(server)
        val mode = if (OwnerEnforcer(ctx).isActive) "protected" else "standard"
        val device = DeviceInfo(Build.MODEL, Build.MANUFACTURER, Build.VERSION.RELEASE, Build.VERSION.SDK_INT, BuildConfigInfo.versionName(ctx))
        val res = withContext(Dispatchers.IO) { call(ApiClient(prefs), url, mode, device) }
        prefs.saveEnrollment(url, res.deviceToken, res.child.name)
        prefs.wasUnlinked = false
        DeviceHealth.noteBootIfNew(prefs)
        EnforcementService.start(ctx, syncNow = true)
        null
    } catch (e: ApiException) {
        when (e.code) {
            "INVALID_PAIRING_CODE" -> ctx.getString(R.string.err_code)
            "CHILD_EMAIL_NOT_FOUND" -> ctx.getString(R.string.google_child_not_found)
            "GOOGLE_TOKEN_INVALID", "GOOGLE_EMAIL_UNVERIFIED" -> ctx.getString(R.string.google_failed)
            "GOOGLE_NOT_CONFIGURED" -> ctx.getString(R.string.google_not_ready)
            else -> ctx.getString(R.string.err_generic, e.code)
        }
    } catch (e: Exception) {
        if (ApiClient.isNetworkError(e)) ctx.getString(R.string.err_network) else ctx.getString(R.string.err_generic, e.javaClass.simpleName)
    }
}

@Composable
private fun PairScreen(prefs: Prefs, incomingLink: MutableState<PairingInfo?>, onDone: () -> Unit) {
    val ctx = LocalContext.current
    val scope = rememberCoroutineScope()
    var busy by remember { mutableStateOf(false) }
    var error by remember { mutableStateOf<String?>(null) }
    var manual by remember { mutableStateOf(false) }
    var server by remember { mutableStateOf(prefs.serverUrl ?: com.familyguard.child.BuildConfig.DEFAULT_SERVER_URL) }
    var code by remember { mutableStateOf("") }
    val invalidQr = stringResource(R.string.scan_invalid)
    val unavailable = stringResource(R.string.scan_unavailable)

    fun link(info: PairingInfo) {
        busy = true
        error = null
        scope.launch {
            error = enroll(ctx, prefs, info.server, info.code)
            busy = false
            if (error == null) {
                incomingLink.value = null
                onDone()
            }
        }
    }

    fun linkWithGoogle() {
        val activity = ctx as? android.app.Activity ?: return
        busy = true
        error = null
        scope.launch {
            val err = enrollWithGoogle(activity, prefs, server)
            busy = false
            if (err == null) onDone() else if (err.isNotEmpty()) error = err
        }
    }

    fun scan() {
        error = null
        val options = GmsBarcodeScannerOptions.Builder().setBarcodeFormats(Barcode.FORMAT_QR_CODE).enableAutoZoom().build()
        GmsBarcodeScanning.getClient(ctx, options).startScan()
            .addOnSuccessListener { barcode ->
                // Scanning inside the app is a deliberate action, so we link straight away.
                val info = PairingLink.parse(barcode.rawValue)
                if (info == null) error = invalidQr else link(info)
            }
            .addOnFailureListener {
                // e.g. no Google Play services (some Huawei phones): fall back to typing.
                error = unavailable
                manual = true
            }
    }

    Page {
        LanguageRow(prefs)
        Text("🛡️", fontSize = 60.sp, modifier = Modifier.fillMaxWidth(), textAlign = TextAlign.Center)
        if (prefs.wasUnlinked) Body(stringResource(R.string.unlinked), Warn)

        val pending = incomingLink.value
        if (pending != null) {
            // Opened from a link outside the app: always ask before linking.
            Title(stringResource(R.string.confirm_link_title))
            SoftCard(WarnSoft) { Body(stringResource(R.string.confirm_link_body, pending.server), TextMain) }
            error?.let { Body(it, Danger) }
            BigButton(if (busy) stringResource(R.string.connecting) else stringResource(R.string.connect), enabled = !busy) { link(pending) }
            TextButton({ incomingLink.value = null }) { Text(stringResource(R.string.back), fontSize = 17.sp) }
            return@Page
        }

        Title(stringResource(R.string.scan_title))
        Body(stringResource(R.string.scan_body), TextMain)
        error?.let { SoftCard(WarnSoft) { Body(it, Danger) } }
        BigButton(if (busy) stringResource(R.string.connecting) else "G  " + stringResource(R.string.google_child_button), enabled = !busy) { linkWithGoogle() }
        Text(stringResource(R.string.google_child_hint), fontSize = 14.sp, color = TextMuted, modifier = Modifier.fillMaxWidth(), textAlign = TextAlign.Center)
        OutlinedButton({ scan() }, enabled = !busy, modifier = Modifier.fillMaxWidth().height(56.dp)) {
            Text("📷  " + stringResource(R.string.scan_button), fontSize = 18.sp)
        }
        TextButton({ manual = !manual }, modifier = Modifier.fillMaxWidth()) {
            Text((if (manual) "▾ " else "▸ ") + stringResource(R.string.scan_manual), fontSize = 17.sp)
        }
        if (manual) {
            OutlinedTextField(
                value = server, onValueChange = { server = it.trim() }, label = { Text(stringResource(R.string.server_address)) },
                singleLine = true, modifier = Modifier.fillMaxWidth(),
                textStyle = MaterialTheme.typography.bodyLarge.copy(textDirection = TextDirection.Ltr, fontSize = 18.sp),
                keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Uri),
            )
            OutlinedTextField(
                value = code, onValueChange = { code = it.uppercase().take(12) }, label = { Text(stringResource(R.string.pairing_code)) },
                singleLine = true, modifier = Modifier.fillMaxWidth(),
                textStyle = MaterialTheme.typography.headlineSmall.copy(textDirection = TextDirection.Ltr),
                keyboardOptions = KeyboardOptions(capitalization = KeyboardCapitalization.Characters, keyboardType = KeyboardType.Ascii),
            )
            BigButton(stringResource(R.string.connect), enabled = !busy && code.replace("-", "").length >= 8 && server.length > 8) {
                link(PairingInfo(server, code))
            }
        }
        SoftCard(Color(0xFFEAF2FB)) { Text(stringResource(R.string.transparency_short), fontSize = 15.sp, color = TextMuted, lineHeight = 22.sp) }
        TextButton({ prefs.role = null; onDone() }, modifier = Modifier.fillMaxWidth()) {
            Text(stringResource(R.string.role_back), fontSize = 15.sp, color = TextMuted)
        }
    }
}

// ---------------------------------------------------------------- first screen: parent or child?

@Composable
private fun RoleScreen(prefs: Prefs, onChild: () -> Unit) {
    val ctx = LocalContext.current
    Page {
        LanguageRow(prefs)
        Text("🛡️", fontSize = 60.sp, modifier = Modifier.fillMaxWidth(), textAlign = TextAlign.Center)
        Title(stringResource(R.string.role_title))
        RoleCard("👨‍👩‍👧", stringResource(R.string.role_parent), stringResource(R.string.role_parent_desc)) {
            prefs.role = "parent"
            ctx.startActivity(Intent(ctx, ParentActivity::class.java))
            (ctx as? android.app.Activity)?.finish()
        }
        RoleCard("🧒", stringResource(R.string.role_child), stringResource(R.string.role_child_desc)) {
            prefs.role = "child"
            onChild()
        }
        Text(stringResource(R.string.role_hint), fontSize = 14.sp, color = TextMuted, modifier = Modifier.fillMaxWidth(), textAlign = TextAlign.Center)
    }
}

@Composable
private fun RoleCard(icon: String, title: String, desc: String, onClick: () -> Unit) {
    Card(
        onClick = onClick,
        colors = CardDefaults.cardColors(containerColor = Color.White),
        shape = RoundedCornerShape(20.dp),
        modifier = Modifier.fillMaxWidth(),
    ) {
        Row(Modifier.padding(22.dp), verticalAlignment = Alignment.CenterVertically) {
            Text(icon, fontSize = 44.sp, modifier = Modifier.padding(end = 16.dp))
            Column(Modifier.weight(1f)) {
                Text(title, fontSize = 21.sp, fontWeight = FontWeight.Bold, color = TextMain)
                Text(desc, fontSize = 15.sp, color = TextMuted, lineHeight = 21.sp)
            }
        }
    }
}

// ---------------------------------------------------------------- removal requested by the parent

@Composable
private fun UninstallScreen() {
    val ctx = LocalContext.current
    Page {
        Text("👋", fontSize = 60.sp, modifier = Modifier.fillMaxWidth(), textAlign = TextAlign.Center)
        Title(stringResource(R.string.uninstall_title))
        Body(stringResource(R.string.uninstall_body), TextMain)
        BigButton(stringResource(R.string.uninstall_button)) { ctx.startActivity(com.familyguard.child.service.SelfRemoval.deleteIntent(ctx)) }
    }
}

// ---------------------------------------------------------------- permissions

@Composable
private fun PermissionsScreen(onDone: () -> Unit) {
    val ctx = LocalContext.current
    var refresh by remember { mutableIntStateOf(0) }
    val owner = LocalLifecycleOwner.current
    DisposableEffect(owner) {
        val obs = LifecycleEventObserver { _, e -> if (e == Lifecycle.Event.ON_RESUME) refresh++ }
        owner.lifecycle.addObserver(obs)
        onDispose { owner.lifecycle.removeObserver(obs) }
    }
    val launcher = rememberLauncherForActivityResult(ActivityResultContracts.StartActivityForResult()) { refresh++ }
    val notifLauncher = rememberLauncherForActivityResult(ActivityResultContracts.RequestPermission()) { refresh++ }

    @Suppress("UNUSED_EXPRESSION") refresh
    val usage = Permissions.usageAccess(ctx)
    val overlay = Permissions.overlay(ctx)
    val vpn = Permissions.vpnConsent(ctx)
    val notif = Permissions.notifications(ctx)
    val uninstall = Permissions.uninstallProtection(ctx)
    val battery = Permissions.batteryUnrestricted(ctx)
    val adminText = stringResource(R.string.admin_explanation)

    Page {
        SoftCard(OkSoft) { Body("✓ " + stringResource(R.string.linked_ok), Ok) }
        Title(stringResource(R.string.perm_title))
        Body(stringResource(R.string.perm_body))
        PermissionItem("1", stringResource(R.string.perm_usage), stringResource(R.string.perm_usage_desc), usage) { ctx.startActivity(Permissions.usageAccessIntent()) }
        PermissionItem("2", stringResource(R.string.perm_overlay), stringResource(R.string.perm_overlay_desc), overlay) { ctx.startActivity(Permissions.overlayIntent(ctx)) }
        PermissionItem("3", stringResource(R.string.perm_vpn), stringResource(R.string.perm_vpn_desc), vpn) {
            VpnService.prepare(ctx)?.let { launcher.launch(it) }
        }
        PermissionItem("4", stringResource(R.string.perm_notifications), stringResource(R.string.perm_notifications_desc), notif) {
            if (Build.VERSION.SDK_INT >= 33) notifLauncher.launch(Manifest.permission.POST_NOTIFICATIONS)
            else ctx.startActivity(Permissions.notificationSettingsIntent(ctx))
        }
        PermissionItem("5", stringResource(R.string.perm_uninstall), stringResource(R.string.perm_uninstall_desc), uninstall) {
            launcher.launch(Permissions.uninstallProtectionIntent(ctx, adminText))
        }
        PermissionItem("6", stringResource(R.string.perm_battery), stringResource(R.string.perm_battery_desc) + " (" + stringResource(R.string.optional) + ")", battery) {
            runCatching { ctx.startActivity(Permissions.batteryIntent()) }
        }
        BigButton(stringResource(R.string.continue_), enabled = usage && overlay) {
            EnforcementService.start(ctx, syncNow = true)
            onDone()
        }
    }
}

@Composable
private fun PermissionItem(number: String, title: String, desc: String, granted: Boolean, onGrant: () -> Unit) {
    SoftCard(if (granted) OkSoft else Color.White) {
        Row(verticalAlignment = Alignment.CenterVertically) {
            Text(if (granted) "✓" else number, fontSize = 22.sp, fontWeight = FontWeight.Bold, color = if (granted) Ok else Primary, modifier = Modifier.padding(end = 14.dp))
            Column(Modifier.weight(1f)) {
                Text(title, fontWeight = FontWeight.Bold, fontSize = 18.sp, color = TextMain)
                Text(desc, fontSize = 15.sp, color = TextMuted, lineHeight = 21.sp)
            }
        }
        if (granted) Text(stringResource(R.string.granted), color = Ok, fontWeight = FontWeight.Bold, fontSize = 17.sp)
        else Button(onGrant, shape = RoundedCornerShape(14.dp), modifier = Modifier.fillMaxWidth().height(52.dp)) { Text(stringResource(R.string.grant), fontSize = 17.sp) }
    }
}

// ---------------------------------------------------------------- status ("My rules today")

@Composable
private fun StatusScreen(prefs: Prefs, onFixPermissions: () -> Unit, onChanged: () -> Unit) {
    val ctx = LocalContext.current
    val live by StatusStore.state.collectAsState()
    var now by remember { mutableStateOf(System.currentTimeMillis()) }
    LaunchedEffect(Unit) { while (true) { delay(5_000); now = System.currentTimeMillis() } }
    if (!prefs.isEnrolled) { LaunchedEffect(Unit) { onChanged() }; return }

    val policy = prefs.policy
    val catalog = remember { AppCatalog(ctx) }
    val engine = PolicyEngine(policy, emptySet())
    val allGood = Permissions.essentialGranted(ctx)
    val time = { ms: Long -> DateFormat.getTimeInstance(DateFormat.SHORT).format(Date(ms)) }

    Page {
        Title(stringResource(R.string.status_title))
        Body(stringResource(R.string.linked_as, prefs.childName ?: ""))
        SoftCard(if (allGood) OkSoft else WarnSoft) {
            Row(verticalAlignment = Alignment.CenterVertically) {
                Text(if (allGood) "✅" else "⚠️", fontSize = 34.sp, modifier = Modifier.padding(end = 14.dp))
                Column {
                    Text(
                        if (allGood) stringResource(R.string.protection_ok) else stringResource(R.string.protection_missing),
                        color = if (allGood) Ok else Warn, fontWeight = FontWeight.Bold, fontSize = 19.sp, lineHeight = 26.sp,
                    )
                }
            }
            if (!allGood) BigButton(stringResource(R.string.fix_permissions), onClick = onFixPermissions)
        }
        if (policy != null) {
            if (engine.isDevicePaused(now)) Notice("🔒 " + stringResource(R.string.device_paused))
            val internet = engine.decideInternet(now, live.bytesToday)
            if (internet.blocked) {
                val until = policy.internet.pausedUntil
                Notice(
                    "🌐 " + when {
                        internet.reason == InternetBlockReason.QUOTA -> stringResource(R.string.internet_quota_used)
                        until != null -> stringResource(R.string.internet_paused_until, time(Instant.parse(until).toEpochMilli()))
                        else -> stringResource(R.string.internet_paused)
                    },
                )
            }
            if (policy.web.isActive && !internet.blocked) {
                SoftCard(Color(0xFFEAF2FB)) { Text("🛡️  " + stringResource(R.string.web_filter_on), fontSize = 17.sp, color = TextMain, lineHeight = 24.sp) }
            }
            policy.internet.dailyQuotaMb?.let { mb -> Body(stringResource(R.string.internet_quota, formatMb(live.bytesToday), formatMb(mb * 1024L * 1024L)), TextMain) }
            RuleSection(stringResource(R.string.blocked_apps), policy.apps.filter { it.action == Rules.BLOCK }.map { "⛔  " + catalog.label(it.packageName) })
            RuleSection(stringResource(R.string.limited_apps), policy.apps.filter { it.action == Rules.LIMIT }.map {
                val used = ((live.usedSeconds[it.packageName] ?: 0L) / 60).toInt()
                "⏱  " + stringResource(R.string.limit_line, catalog.label(it.packageName), used, it.dailyLimitMinutes ?: 0)
            })
            RuleSection(stringResource(R.string.always_allowed_apps), policy.apps.filter { it.action == Rules.ALWAYS_ALLOW }.map { "✅  " + catalog.label(it.packageName) })
            if (policy.apps.isEmpty()) Body(stringResource(R.string.no_rules))
        }
        val last = prefs.lastSyncAt
        Text(stringResource(R.string.last_sync, if (last == 0L) stringResource(R.string.never) else time(last)), fontSize = 15.sp, color = TextMuted)
        Spacer(Modifier.size(4.dp))
        LanguageRow(prefs)
    }
}

@Composable
private fun Notice(text: String) {
    SoftCard(WarnSoft) { Text(text, color = Warn, fontWeight = FontWeight.Bold, fontSize = 18.sp, lineHeight = 26.sp) }
}

@Composable
private fun RuleSection(title: String, lines: List<String>) {
    if (lines.isEmpty()) return
    SoftCard {
        Text(title, fontWeight = FontWeight.Bold, fontSize = 19.sp, color = TextMain)
        lines.forEach { Text(it, fontSize = 17.sp, color = TextMain, lineHeight = 24.sp) }
    }
}

private fun formatMb(bytes: Long): String {
    val mb = bytes / (1024.0 * 1024.0)
    return if (mb >= 1024) String.format("%.2f GB", mb / 1024) else String.format("%.0f MB", mb)
}

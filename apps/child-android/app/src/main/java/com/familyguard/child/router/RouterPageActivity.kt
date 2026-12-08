package com.familyguard.child.router

import android.annotation.SuppressLint
import android.content.Intent
import android.graphics.Bitmap
import android.graphics.Color
import android.graphics.Typeface
import android.os.Build
import android.os.Bundle
import android.view.Gravity
import android.view.ViewGroup
import android.webkit.JavascriptInterface
import android.webkit.WebChromeClient
import android.webkit.WebResourceRequest
import android.webkit.WebView
import android.webkit.WebViewClient
import android.widget.Button
import android.widget.LinearLayout
import android.widget.TextView
import android.widget.Toast
import androidx.appcompat.app.AlertDialog
import androidx.appcompat.app.AppCompatActivity
import androidx.core.content.FileProvider
import com.familyguard.child.R
import java.io.File
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale

/**
 * The router's own settings page inside the app (works with any router, even ones FamilyGuard does not
 * support yet). Only home-network addresses can be opened. "Fill login" types the saved router login into
 * the page; the parent still presses the router's own login button.
 *
 * "Router Lab" (optional, off by default): records what the router page sends and receives while the
 * parent uses it, with the router password removed, so the FamilyGuard team can add easy screens for that
 * router model. The recording stays on the phone until the parent chooses to share it.
 */
class RouterPageActivity : AppCompatActivity() {
    companion object {
        const val EXTRA_ADDRESS = "address"
        const val EXTRA_LAB = "lab"
        private const val MAX_ENTRIES = 400
    }

    private lateinit var web: WebView
    private lateinit var vault: RouterVault
    private lateinit var address: String
    private var lab = false
    private val entries = ArrayList<String>()
    private lateinit var labCount: TextView

    @SuppressLint("SetJavaScriptEnabled", "JavascriptInterface")
    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        vault = RouterVault(this)
        address = LanAddress.normalise(intent.getStringExtra(EXTRA_ADDRESS) ?: "") ?: run { finish(); return }
        lab = intent.getBooleanExtra(EXTRA_LAB, false)

        web = WebView(this).apply {
            settings.javaScriptEnabled = true
            settings.domStorageEnabled = true
            settings.useWideViewPort = true
            settings.loadWithOverviewMode = true
            settings.builtInZoomControls = true
            settings.displayZoomControls = false
            settings.setSupportMultipleWindows(false)
            settings.allowFileAccess = false
            settings.allowContentAccess = false
            webChromeClient = WebChromeClient()
            webViewClient = object : WebViewClient() {
                // Never leave the home network (a router page that links to the internet opens nothing).
                override fun shouldOverrideUrlLoading(view: WebView, request: WebResourceRequest): Boolean {
                    val host = request.url.host ?: return true
                    return !LanAddress.isPrivate(host)
                }

                override fun onPageStarted(view: WebView, url: String, favicon: Bitmap?) {
                    if (lab) record("""{"t":"nav","u":${jsString(url)}}""")
                }

                override fun onPageFinished(view: WebView, url: String) {
                    if (lab) view.evaluateJavascript(LAB_HOOK, null)
                }
            }
            if (lab) addJavascriptInterface(LabBridge(), "FgLab")
        }

        val bar = LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
            setPadding(dp(8), dp(6), dp(8), dp(6))
            setBackgroundColor(Color.parseColor("#2563C9"))
            addView(barButton(getString(R.string.back)) { finish() })
            addView(barButton(getString(R.string.router_page_fill)) { fillLogin() })
            addView(barButton("🔄") { web.reload() })
            if (lab) {
                labCount = TextView(context).apply { setTextColor(Color.WHITE); textSize = 13f; setPadding(dp(8), 0, dp(8), 0) }
                addView(labCount)
                addView(barButton(getString(R.string.router_lab_send)) { shareLab() })
            }
        }
        val root = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            fitsSystemWindows = true
            addView(bar, LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT))
            if (lab) addView(TextView(context).apply {
                text = getString(R.string.router_lab_banner)
                textSize = 14f
                setTypeface(typeface, Typeface.BOLD)
                setTextColor(Color.parseColor("#A35200"))
                setBackgroundColor(Color.parseColor("#FFF1DC"))
                setPadding(dp(12), dp(8), dp(12), dp(8))
            })
            addView(web, LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, 0, 1f))
        }
        setContentView(root)
        updateLabCount()
        web.loadUrl(address)
    }

    private fun fillLogin() {
        val saved = vault.load()?.takeIf { it.address == address }
        if (saved == null) {
            askLogin()
            return
        }
        web.evaluateJavascript(RouterPageJs.fillLogin(saved.username, saved.password)) { result ->
            if (result != "true") Toast.makeText(this, R.string.router_page_no_login_form, Toast.LENGTH_LONG).show()
        }
    }

    /** First time: the parent types the router login once; it is kept encrypted on this phone only. */
    private fun askLogin() {
        val user = android.widget.EditText(this).apply { hint = getString(R.string.router_username); setText("admin"); textDirection = android.view.View.TEXT_DIRECTION_LTR }
        val pass = android.widget.EditText(this).apply {
            hint = getString(R.string.router_password)
            inputType = android.text.InputType.TYPE_CLASS_TEXT or android.text.InputType.TYPE_TEXT_VARIATION_PASSWORD
            textDirection = android.view.View.TEXT_DIRECTION_LTR
        }
        val box = LinearLayout(this).apply { orientation = LinearLayout.VERTICAL; setPadding(dp(20), dp(8), dp(20), 0); addView(user); addView(pass) }
        AlertDialog.Builder(this)
            .setTitle(R.string.router_page_save_title)
            .setMessage(R.string.router_login_hint)
            .setView(box)
            .setPositiveButton(R.string.router_page_save) { _, _ ->
                if (pass.text.isNotEmpty()) {
                    vault.save(RouterVault.Saved(address, user.text.toString().trim(), pass.text.toString()))
                    fillLogin()
                }
            }
            .setNegativeButton(R.string.role_switch_no, null)
            .show()
    }

    private fun record(json: String) {
        synchronized(entries) {
            if (entries.size >= MAX_ENTRIES) entries.removeAt(0)
            entries.add(json)
        }
        runOnUiThread { updateLabCount() }
    }

    private fun updateLabCount() {
        if (lab) labCount.text = getString(R.string.router_lab_count, synchronized(entries) { entries.size })
    }

    /** Saves the recording (router password removed) and opens Android's share menu; nothing is sent automatically. */
    private fun shareLab() {
        val secrets = listOfNotNull(vault.load()?.password)
        val header = buildString {
            appendLine("FamilyGuard Router Lab")
            appendLine("time: " + SimpleDateFormat("yyyy-MM-dd HH:mm", Locale.US).format(Date()))
            appendLine("router: $address")
            appendLine("phone: ${Build.MANUFACTURER} ${Build.MODEL}, Android ${Build.VERSION.RELEASE}")
            appendLine("password removed: " + if (secrets.isEmpty()) "NO (no saved login)" else "yes")
            appendLine()
        }
        val body = synchronized(entries) { entries.joinToString("\n") }
        web.evaluateJavascript("document.documentElement ? document.documentElement.outerHTML.slice(0, 300000) : ''") { html ->
            val text = Redactor.redact(header + body + "\n\n--- current page ---\n" + html, secrets)
            val file = File(cacheDir, "shared/router-lab.txt").apply { parentFile?.mkdirs(); writeText(text) }
            val uri = FileProvider.getUriForFile(this, "$packageName.files", file)
            startActivity(Intent.createChooser(Intent(Intent.ACTION_SEND).apply {
                type = "text/plain"
                putExtra(Intent.EXTRA_STREAM, uri)
                addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION)
            }, getString(R.string.router_lab_send)))
        }
    }

    private inner class LabBridge {
        @JavascriptInterface
        fun log(json: String) {
            if (json.length <= 20_000) record(json)
        }
    }

    private fun barButton(label: String, onClick: () -> Unit) = Button(this).apply {
        text = label
        isAllCaps = false
        textSize = 14f
        setTextColor(Color.WHITE)
        setBackgroundColor(Color.TRANSPARENT)
        setOnClickListener { onClick() }
    }

    private fun dp(v: Int) = (v * resources.displayMetrics.density).toInt()

    @Deprecated("Deprecated in Java")
    override fun onBackPressed() {
        if (web.canGoBack()) web.goBack() else @Suppress("DEPRECATION") super.onBackPressed()
    }
}

/** Records XHR / fetch / form traffic of the router page (Router Lab). Password fields are masked in forms. */
private val LAB_HOOK = """
(function () {
  if (window.__fgLab) return; window.__fgLab = 1;
  function log(o) { try { FgLab.log(JSON.stringify(o)); } catch (e) {} }
  function cut(v) { return v == null ? null : String(v).slice(0, 4000); }
  var X = XMLHttpRequest.prototype, open = X.open, send = X.send, setH = X.setRequestHeader;
  X.open = function (m, u) { this.__fg = { m: m, u: String(u), h: {} }; return open.apply(this, arguments); };
  X.setRequestHeader = function (k, v) { if (this.__fg) this.__fg.h[k] = v; return setH.apply(this, arguments); };
  X.send = function (b) {
    var x = this, r = x.__fg || {};
    x.addEventListener('loadend', function () {
      var resp = (x.responseType === '' || x.responseType === 'text') ? cut(x.responseText) : '[' + x.responseType + ']';
      log({ t: 'xhr', m: r.m, u: r.u, h: r.h, body: cut(b), status: x.status, resp: resp });
    });
    return send.apply(this, arguments);
  };
  if (window.fetch) {
    var f = window.fetch;
    window.fetch = function (i, o) {
      var u = typeof i === 'string' ? i : (i && i.url), m = (o && o.method) || 'GET', b = o && o.body;
      return f.apply(this, arguments).then(function (res) {
        try { res.clone().text().then(function (t) { log({ t: 'fetch', m: m, u: String(u), body: cut(b), status: res.status, resp: cut(t) }); }); } catch (e) {}
        return res;
      });
    };
  }
  document.addEventListener('submit', function (e) {
    var fm = e.target, d = [];
    try { for (var i = 0; i < fm.elements.length; i++) { var el = fm.elements[i]; if (el.name) d.push(el.name + '=' + (el.type === 'password' ? '***' : el.value)); } } catch (x) {}
    log({ t: 'form', m: fm.method, u: fm.action, body: d.join('&') });
  }, true);
  log({ t: 'page', u: location.href, title: document.title });
})();
""".trimIndent()

package com.familyguard.child.router

import android.annotation.SuppressLint
import android.graphics.Color
import android.os.Bundle
import android.view.Gravity
import android.view.ViewGroup
import android.webkit.WebChromeClient
import android.webkit.WebResourceRequest
import android.webkit.WebView
import android.webkit.WebViewClient
import android.widget.Button
import android.widget.LinearLayout
import android.widget.Toast
import androidx.appcompat.app.AlertDialog
import androidx.appcompat.app.AppCompatActivity
import com.familyguard.child.R

/**
 * The router's own settings page inside the app (works with any router, even ones FamilyGuard does not
 * support yet). Only home-network addresses can be opened. "Fill login" types the saved router login into
 * the page; the parent still presses the router's own login button.
 * It is a fallback only: the app's own screens do the work in the background whenever the router allows.
 */
class RouterPageActivity : AppCompatActivity() {
    companion object {
        const val EXTRA_ADDRESS = "address"
    }

    private lateinit var web: WebView
    private lateinit var vault: RouterVault
    private lateinit var address: String
    private var autoFilled = false

    @SuppressLint("SetJavaScriptEnabled")
    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        vault = RouterVault(this)
        address = LanAddress.normalise(intent.getStringExtra(EXTRA_ADDRESS) ?: "") ?: run { finish(); return }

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

                override fun onPageFinished(view: WebView, url: String) {
                    // Auto-login: type the saved login once, on the first page that has a login box.
                    if (!autoFilled) vault.load()?.takeIf { it.address == address }?.let { saved ->
                        view.evaluateJavascript(RouterPageJs.fillLogin(saved.username, saved.password)) { r -> if (r == "true") autoFilled = true }
                    }
                }
            }
        }

        val bar = LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
            setPadding(dp(8), dp(6), dp(8), dp(6))
            setBackgroundColor(Color.parseColor("#0B1220"))
            addView(barButton(getString(R.string.back)) { finish() })
            addView(barButton(getString(R.string.router_page_fill)) { fillLogin() })
            addView(barButton("🔄") { web.reload() })
        }
        val root = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            fitsSystemWindows = true
            addView(bar, LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT))
            addView(web, LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, 0, 1f))
        }
        setContentView(root)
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

package com.familyguard.child.ui

import android.annotation.SuppressLint
import android.content.Intent
import android.graphics.Color
import android.graphics.Typeface
import android.graphics.drawable.GradientDrawable
import android.net.Uri
import android.os.Bundle
import android.util.TypedValue
import android.view.Gravity
import android.view.View
import android.webkit.JavascriptInterface
import android.webkit.WebChromeClient
import android.webkit.WebResourceError
import android.webkit.WebResourceRequest
import android.webkit.WebView
import android.webkit.WebViewClient
import android.widget.Button
import android.widget.FrameLayout
import android.widget.LinearLayout
import android.widget.TextView
import androidx.activity.addCallback
import androidx.appcompat.app.AlertDialog
import androidx.appcompat.app.AppCompatActivity
import androidx.core.view.ViewCompat
import androidx.core.view.WindowInsetsCompat
import androidx.credentials.CredentialManager
import androidx.credentials.CustomCredential
import androidx.credentials.GetCredentialRequest
import androidx.credentials.exceptions.GetCredentialCancellationException
import androidx.credentials.exceptions.GetCredentialException
import androidx.credentials.exceptions.NoCredentialException
import androidx.lifecycle.lifecycleScope
import com.google.android.libraries.identity.googleid.GetSignInWithGoogleOption
import com.google.android.libraries.identity.googleid.GoogleIdTokenCredential
import kotlinx.coroutines.launch
import org.json.JSONObject
import com.familyguard.child.BuildConfig
import com.familyguard.child.BuildConfigInfo
import com.familyguard.child.R
import com.familyguard.child.data.Prefs

/**
 * Parent mode: the parent dashboard inside the app (same account, same features as the website).
 * Only FamilyGuard's own pages open inside; any other link opens in the phone's browser.
 * Nothing here monitors this phone: no permissions, no VPN, no background service.
 */
class ParentActivity : AppCompatActivity() {
    private lateinit var web: WebView
    private lateinit var errorView: View
    private val server: String get() = BuildConfig.DEFAULT_SERVER_URL

    @SuppressLint("SetJavaScriptEnabled")
    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        val root = FrameLayout(this).apply { setBackgroundColor(Color.parseColor("#F3F6F9")) }
        // Keep the page below the status bar and above the navigation bar (Android 15 draws edge-to-edge).
        ViewCompat.setOnApplyWindowInsetsListener(root) { v, insets ->
            val bars = insets.getInsets(WindowInsetsCompat.Type.systemBars() or WindowInsetsCompat.Type.ime())
            v.setPadding(bars.left, bars.top, bars.right, bars.bottom)
            insets
        }

        web = WebView(this).apply {
            settings.javaScriptEnabled = true
            settings.domStorageEnabled = true // keeps the parent signed in
            settings.userAgentString = settings.userAgentString + " FamilyGuardApp/" + BuildConfigInfo.versionName(this@ParentActivity)
            webChromeClient = WebChromeClient()
            webViewClient = object : WebViewClient() {
                override fun shouldOverrideUrlLoading(view: WebView, request: WebResourceRequest): Boolean {
                    val url = request.url.toString()
                    if (ParentLinks.isInternal(url, server)) return false
                    runCatching { startActivity(Intent(Intent.ACTION_VIEW, request.url)) }
                    return true
                }

                override fun onReceivedError(view: WebView, request: WebResourceRequest, error: WebResourceError) {
                    if (request.isForMainFrame) showError(true)
                }

                override fun onPageFinished(view: WebView, url: String) {
                    if (ParentLinks.isInternal(url, server)) showError(false)
                }
            }
            setDownloadListener { url, _, _, _, _ -> runCatching { startActivity(Intent(Intent.ACTION_VIEW, Uri.parse(url))) } }
            addJavascriptInterface(Bridge(), "FamilyGuardApp")
        }
        errorView = buildErrorView()
        root.addView(web, FrameLayout.LayoutParams(FrameLayout.LayoutParams.MATCH_PARENT, FrameLayout.LayoutParams.MATCH_PARENT))
        root.addView(errorView, FrameLayout.LayoutParams(FrameLayout.LayoutParams.MATCH_PARENT, FrameLayout.LayoutParams.MATCH_PARENT))
        showError(false)
        setContentView(root)

        if (savedInstanceState != null) web.restoreState(savedInstanceState) else web.loadUrl(server)
        onBackPressedDispatcher.addCallback(this) { if (web.canGoBack()) web.goBack() else finish() }
    }

    override fun onSaveInstanceState(outState: Bundle) {
        super.onSaveInstanceState(outState)
        web.saveState(outState)
    }

    private fun showError(show: Boolean) {
        errorView.visibility = if (show) View.VISIBLE else View.GONE
        web.visibility = if (show) View.INVISIBLE else View.VISIBLE
    }

    private fun switchToChildMode() {
        AlertDialog.Builder(this)
            .setMessage(R.string.role_switch_confirm)
            .setPositiveButton(R.string.role_switch_yes) { _, _ ->
                Prefs(this).role = null
                startActivity(Intent(this, MainActivity::class.java))
                finish()
            }
            .setNegativeButton(R.string.role_switch_no, null)
            .show()
    }

    /**
     * "Continue with Google": shows the phone's Google account picker and hands the resulting
     * ID token to the dashboard page, which sends it to our server for verification.
     */
    private fun googleSignIn(clientId: String) {
        lifecycleScope.launch {
            val (token, code) = try {
                val option = GetSignInWithGoogleOption.Builder(clientId).build()
                val request = GetCredentialRequest.Builder().addCredentialOption(option).build()
                val credential = CredentialManager.create(this@ParentActivity).getCredential(this@ParentActivity, request).credential
                if (credential is CustomCredential && credential.type == GoogleIdTokenCredential.TYPE_GOOGLE_ID_TOKEN_CREDENTIAL) {
                    GoogleIdTokenCredential.createFrom(credential.data).idToken to null
                } else {
                    null to "GOOGLE_TOKEN_INVALID"
                }
            } catch (e: GetCredentialCancellationException) {
                null to "CANCELLED"
            } catch (e: NoCredentialException) {
                null to "GOOGLE_UNAVAILABLE"
            } catch (e: GetCredentialException) {
                android.util.Log.w("FamilyGuard", "Google sign-in failed: ${e.type} ${e.message}")
                null to "GOOGLE_TOKEN_INVALID"
            }
            // Only hand the token to FamilyGuard's own page.
            if (!ParentLinks.isInternal(web.url ?: "", server)) return@launch
            val t = if (token == null) "null" else JSONObject.quote(token)
            val c = if (code == null) "null" else JSONObject.quote(code)
            web.evaluateJavascript("window.fgGoogleResult && window.fgGoogleResult($t, $c)", null)
        }
    }

    /** Called from the dashboard page. */
    inner class Bridge {
        /** Settings > "This is a child's phone?" */
        @JavascriptInterface
        fun switchToChildMode() = runOnUiThread { this@ParentActivity.switchToChildMode() }

        /** Sign-in page > "Continue with Google". The client ID comes from our server (/v1/auth/options). */
        @JavascriptInterface
        fun googleSignIn(clientId: String) = runOnUiThread {
            if (clientId.endsWith(".apps.googleusercontent.com")) this@ParentActivity.googleSignIn(clientId)
        }
    }

    private fun dp(v: Int) = TypedValue.applyDimension(TypedValue.COMPLEX_UNIT_DIP, v.toFloat(), resources.displayMetrics).toInt()

    private fun buildErrorView(): View = LinearLayout(this).apply {
        orientation = LinearLayout.VERTICAL
        gravity = Gravity.CENTER
        setPadding(dp(32), dp(32), dp(32), dp(32))
        setBackgroundColor(Color.parseColor("#F3F6F9"))
        addView(TextView(context).apply { text = "📶"; textSize = 56f; gravity = Gravity.CENTER })
        addView(TextView(context).apply {
            setText(R.string.parent_offline)
            textSize = 19f
            setTypeface(typeface, Typeface.BOLD)
            setTextColor(Color.parseColor("#102033"))
            gravity = Gravity.CENTER
            setPadding(0, dp(12), 0, dp(24))
        })
        addView(Button(context).apply {
            setText(R.string.parent_retry)
            textSize = 18f
            isAllCaps = false
            setTextColor(Color.WHITE)
            background = GradientDrawable().apply { setColor(Color.parseColor("#2563C9")); cornerRadius = dp(14).toFloat() }
            setPadding(dp(32), dp(14), dp(32), dp(14))
            setOnClickListener { showError(false); web.loadUrl(server) }
        })
        addView(Button(context).apply {
            setText(R.string.role_switch_link)
            textSize = 15f
            isAllCaps = false
            setTextColor(Color.parseColor("#4A5A6E"))
            setBackgroundColor(Color.TRANSPARENT)
            setOnClickListener { switchToChildMode() }
        })
    }
}

/** Which URLs belong to FamilyGuard (open inside the app). Pure Kotlin, unit-tested. */
object ParentLinks {
    fun isInternal(url: String, server: String): Boolean {
        val u = runCatching { java.net.URI(url) }.getOrNull() ?: return false
        val s = runCatching { java.net.URI(server) }.getOrNull() ?: return false
        return u.scheme == s.scheme && u.host.equals(s.host, ignoreCase = true) && u.port == s.port
    }
}

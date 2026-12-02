package com.familyguard.child.block

import android.content.Context
import android.content.Intent
import android.graphics.Color
import android.graphics.PixelFormat
import android.graphics.Typeface
import android.graphics.drawable.GradientDrawable
import android.os.Build
import android.util.TypedValue
import android.view.Gravity
import android.view.View
import android.view.WindowManager
import android.widget.Button
import android.widget.LinearLayout
import android.widget.TextView
import com.familyguard.child.Localized
import com.familyguard.child.R
import com.familyguard.child.policy.BlockReason

/**
 * Full-screen block screen drawn over a disallowed app ("Display over other apps" permission).
 * A window overlay is used instead of launching an Activity because Android 10+ restricts
 * starting activities from the background.
 */
class BlockOverlay(private val appContext: Context) {
    private val wm = appContext.getSystemService(Context.WINDOW_SERVICE) as WindowManager
    private var view: View? = null
    private var shownKey: String? = null

    val isShowing get() = view != null

    fun show(appLabel: String, reason: BlockReason, limitMinutes: Int?) {
        val key = "$appLabel|$reason"
        if (view != null && shownKey == key) return
        hide()
        val ctx = Localized.context(appContext)
        val message = when (reason) {
            BlockReason.APP_BLOCKED -> ctx.getString(R.string.block_app, appLabel)
            BlockReason.TIME_LIMIT -> ctx.getString(R.string.block_limit, appLabel, limitMinutes ?: 0)
            BlockReason.DEVICE_PAUSED -> ctx.getString(R.string.block_paused)
        }
        val v = build(ctx, message)
        val type = if (Build.VERSION.SDK_INT >= 26) WindowManager.LayoutParams.TYPE_APPLICATION_OVERLAY else @Suppress("DEPRECATION") WindowManager.LayoutParams.TYPE_PHONE
        val params = WindowManager.LayoutParams(
            WindowManager.LayoutParams.MATCH_PARENT,
            WindowManager.LayoutParams.MATCH_PARENT,
            type,
            WindowManager.LayoutParams.FLAG_LAYOUT_IN_SCREEN or WindowManager.LayoutParams.FLAG_NOT_FOCUSABLE,
            PixelFormat.OPAQUE,
        )
        try {
            wm.addView(v, params)
            view = v
            shownKey = key
        } catch (e: Exception) {
            // Overlay permission was revoked; the service reports it in the next heartbeat.
            view = null
        }
    }

    fun hide() {
        view?.let { runCatching { wm.removeView(it) } }
        view = null
        shownKey = null
    }

    private fun goHome() {
        val home = Intent(Intent.ACTION_MAIN).addCategory(Intent.CATEGORY_HOME).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
        runCatching { appContext.startActivity(home) }
    }

    private fun dp(ctx: Context, v: Int) = TypedValue.applyDimension(TypedValue.COMPLEX_UNIT_DIP, v.toFloat(), ctx.resources.displayMetrics).toInt()

    private fun build(ctx: Context, message: String): View {
        val rtl = Localized.isRtl(ctx)
        return LinearLayout(ctx).apply {
            orientation = LinearLayout.VERTICAL
            gravity = Gravity.CENTER
            setBackgroundColor(Color.parseColor("#F4F6FB"))
            layoutDirection = if (rtl) View.LAYOUT_DIRECTION_RTL else View.LAYOUT_DIRECTION_LTR
            setPadding(dp(ctx, 32), dp(ctx, 32), dp(ctx, 32), dp(ctx, 32))
            isClickable = true // swallow all touches so the app underneath can't be used

            addView(TextView(ctx).apply {
                text = "🛡️"
                textSize = 64f
                gravity = Gravity.CENTER
            })
            addView(TextView(ctx).apply {
                text = ctx.getString(R.string.block_title)
                textSize = 26f
                setTypeface(typeface, Typeface.BOLD)
                setTextColor(Color.parseColor("#1B2236"))
                gravity = Gravity.CENTER
                setPadding(0, dp(ctx, 16), 0, dp(ctx, 8))
            })
            addView(TextView(ctx).apply {
                text = message
                textSize = 18f
                setTextColor(Color.parseColor("#4A5368"))
                gravity = Gravity.CENTER
            })
            addView(Button(ctx).apply {
                text = ctx.getString(R.string.block_home)
                textSize = 17f
                isAllCaps = false
                setTextColor(Color.WHITE)
                background = GradientDrawable().apply {
                    setColor(Color.parseColor("#3557E6"))
                    cornerRadius = dp(ctx, 14).toFloat()
                }
                setPadding(dp(ctx, 28), dp(ctx, 14), dp(ctx, 28), dp(ctx, 14))
                setOnClickListener { goHome() }
                layoutParams = LinearLayout.LayoutParams(LinearLayout.LayoutParams.WRAP_CONTENT, LinearLayout.LayoutParams.WRAP_CONTENT).apply {
                    topMargin = dp(ctx, 32)
                }
            })
            addView(TextView(ctx).apply {
                text = ctx.getString(R.string.block_hint)
                textSize = 14f
                setTextColor(Color.parseColor("#6B7489"))
                gravity = Gravity.CENTER
                setPadding(0, dp(ctx, 20), 0, 0)
            })
        }
    }
}

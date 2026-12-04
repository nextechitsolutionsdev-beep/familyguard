package com.familyguard.child.ui

import android.content.Context
import androidx.compose.foundation.isSystemInDarkTheme
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.darkColorScheme
import androidx.compose.material3.lightColorScheme
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalContext

/**
 * Light / dark theme for the native screens. Default "system" follows the phone. The parent can pick
 * light or dark in the dashboard Settings; the dashboard passes the choice here (FamilyGuardApp.setTheme).
 */
object FgTheme {
    private const val PREFS = "fg_ui"
    private const val KEY = "theme"
    val CHOICES = setOf("system", "light", "dark")

    /** Read by the colour getters below, so a change recomposes every screen. */
    var dark by mutableStateOf(false)
        internal set

    fun choice(ctx: Context): String = ctx.getSharedPreferences(PREFS, Context.MODE_PRIVATE).getString(KEY, "system") ?: "system"

    fun setChoice(ctx: Context, choice: String) {
        if (choice in CHOICES) ctx.getSharedPreferences(PREFS, Context.MODE_PRIVATE).edit().putString(KEY, choice).apply()
    }
}

/** Light and dark values of the same colours the dashboard uses. */
object FgColors {
    val primary get() = if (FgTheme.dark) Color(0xFF6D9BF0) else Color(0xFF2563C9)
    val primarySoft get() = if (FgTheme.dark) Color(0xFF1D2D47) else Color(0xFFE6EEFB)
    val bg get() = if (FgTheme.dark) Color(0xFF0F1722) else Color(0xFFF3F6F9)
    val card get() = if (FgTheme.dark) Color(0xFF18222F) else Color.White
    val text get() = if (FgTheme.dark) Color(0xFFE7EDF5) else Color(0xFF102033)
    val muted get() = if (FgTheme.dark) Color(0xFF9FB0C3) else Color(0xFF4A5A6E)
    val ok get() = if (FgTheme.dark) Color(0xFF4CC68A) else Color(0xFF157347)
    val okSoft get() = if (FgTheme.dark) Color(0xFF173426) else Color(0xFFE3F4EA)
    val warn get() = if (FgTheme.dark) Color(0xFFF0A94B) else Color(0xFFA35200)
    val warnSoft get() = if (FgTheme.dark) Color(0xFF3A2A14) else Color(0xFFFFF1DC)
    val danger get() = if (FgTheme.dark) Color(0xFFF06B75) else Color(0xFFB4232F)
    val infoSoft get() = if (FgTheme.dark) Color(0xFF1A2B42) else Color(0xFFEAF2FB)
}

@Composable
fun FamilyGuardTheme(content: @Composable () -> Unit) {
    val system = isSystemInDarkTheme()
    val dark = when (FgTheme.choice(LocalContext.current)) {
        "dark" -> true
        "light" -> false
        else -> system
    }
    FgTheme.dark = dark
    val scheme = if (dark) {
        darkColorScheme(primary = FgColors.primary, background = FgColors.bg, surface = FgColors.card, onBackground = FgColors.text, onSurface = FgColors.text)
    } else {
        lightColorScheme(primary = FgColors.primary, background = FgColors.bg, surface = FgColors.card)
    }
    MaterialTheme(colorScheme = scheme, content = content)
}

package com.familyguard.child

import android.content.Context
import android.content.res.Configuration
import androidx.appcompat.app.AppCompatDelegate
import androidx.core.os.LocaleListCompat
import com.familyguard.child.data.Prefs
import java.util.Locale

/**
 * The child app has its own language (independent of the parent dashboard and the phone).
 * Activities use AppCompat per-app locales; services/overlays use [context] to get the same strings.
 */
object Localized {
    fun apply(lang: String) {
        AppCompatDelegate.setApplicationLocales(LocaleListCompat.forLanguageTags(lang))
    }

    fun context(base: Context): Context {
        val lang = Prefs(base).language
        val config = Configuration(base.resources.configuration)
        val locale = Locale.forLanguageTag(lang)
        config.setLocale(locale)
        config.setLayoutDirection(locale)
        return base.createConfigurationContext(config)
    }

    fun isRtl(base: Context) = Prefs(base).language == "ar"
}

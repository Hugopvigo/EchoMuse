package io.echomuse.app.service

import android.content.Context
import android.content.res.Configuration
import java.util.Locale

/**
 * Zero-dependency EN/ES in-app language manager.
 * Supports "" (system default), "es" (Español de España), and "en" (English).
 */
object AppLocale {
    const val SYSTEM = ""
    const val SPANISH = "es"
    const val ENGLISH = "en"

    private const val PREFS_NAME = "echomuse_integrations"
    private const val KEY_APP_LANGUAGE = "app_language"

    fun normalize(raw: String?): String = when (raw?.trim()?.lowercase(Locale.ROOT)) {
        "es", "es-es", "es_es" -> SPANISH
        "en", "en-us", "en-gb", "en_us", "en_gb" -> ENGLISH
        else -> SYSTEM
    }

    fun readSavedLanguage(context: Context): String {
        val prefs = context.getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE)
        return normalize(prefs.getString(KEY_APP_LANGUAGE, SYSTEM))
    }

    fun localeFor(code: String, fallback: Locale = Locale.getDefault()): Locale = when (normalize(code)) {
        SPANISH -> Locale("es", "ES")
        ENGLISH -> Locale.US
        else -> fallback
    }

    fun wrapContext(base: Context): Context {
        val code = readSavedLanguage(base)
        if (code == SYSTEM) return base
        val target = localeFor(code)
        Locale.setDefault(target)
        val config = Configuration(base.resources.configuration)
        config.setLocale(target)
        return base.createConfigurationContext(config)
    }

    fun localizedContext(context: Context): Context {
        val app = context.applicationContext ?: context
        val code = readSavedLanguage(app)
        if (code == SYSTEM) {
            val sysLocale = app.resources.configuration.locales[0] ?: Locale.getDefault()
            Locale.setDefault(sysLocale)
            return app
        }
        val target = localeFor(code)
        Locale.setDefault(target)
        val config = Configuration(app.resources.configuration)
        config.setLocale(target)
        return app.createConfigurationContext(config)
    }
}

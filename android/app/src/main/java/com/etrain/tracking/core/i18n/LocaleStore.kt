package com.etrain.tracking.core.i18n

import android.content.Context
import android.content.res.Configuration
import java.util.Locale

/**
 * Persists the chosen UI language and applies it to a Context.
 *
 * Read synchronously so Activity.attachBaseContext can use it before any
 * coroutine runs. The value is a single short string, so this is cheap.
 */
object LocaleStore {
    private const val PREFS = "etrain_locale"
    private const val KEY_LANG = "language_tag"

    fun savedTag(context: Context): String? =
        context.getSharedPreferences(PREFS, Context.MODE_PRIVATE)
            .getString(KEY_LANG, null)

    /** Explicit choice, or device language if the user never picked one. */
    fun effective(context: Context): AppLanguage =
        AppLanguage.fromTag(savedTag(context))
            ?: AppLanguage.fromDevice(Locale.getDefault().language)

    fun save(context: Context, language: AppLanguage) {
        context.getSharedPreferences(PREFS, Context.MODE_PRIVATE)
            .edit().putString(KEY_LANG, language.tag).apply()
    }

    fun clear(context: Context) {
        context.getSharedPreferences(PREFS, Context.MODE_PRIVATE)
            .edit().remove(KEY_LANG).apply()
    }

    /** Returns a context whose resources resolve strings in [AppLanguage]. */
    fun wrap(base: Context, language: AppLanguage): Context {
        val config = Configuration(base.resources.configuration)
        Locale.setDefault(language.locale)
        config.setLocale(language.locale)
        config.setLayoutDirection(language.locale)
        return base.createConfigurationContext(config)
    }

    fun wrapWithSaved(base: Context): Context = wrap(base, effective(base))
}

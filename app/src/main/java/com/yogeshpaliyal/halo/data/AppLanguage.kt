package com.yogeshpaliyal.halo.data

import android.app.LocaleManager
import android.content.Context
import android.content.res.Configuration
import android.os.Build
import android.os.LocaleList
import androidx.annotation.StringRes
import com.yogeshpaliyal.halo.R
import java.util.Locale

/** Languages the app is translated into, offered in its own settings. */
enum class AppLanguage(val tag: String, @StringRes val labelRes: Int) {
    ENGLISH("en", R.string.lang_english),
    UKRAINIAN("uk", R.string.lang_ukrainian),
}

/**
 * The app's language, separate from the phone's. English unless chosen otherwise, even on a phone
 * set to Ukrainian. Android 13+ keeps the choice itself (it also shows in Settings > Apps >
 * Language); before that it lives in our preferences and [wrap] applies it.
 */
object Languages {
    private const val FILE = "halo"
    private const val KEY_LANGUAGE = "app_language"
    private const val KEY_DEFAULT_SET = "app_language_default_set"

    private fun sp(context: Context) = context.getSharedPreferences(FILE, Context.MODE_PRIVATE)

    fun current(context: Context): AppLanguage {
        val tag = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
            context.getSystemService(LocaleManager::class.java)?.applicationLocales
                ?.takeIf { !it.isEmpty }?.get(0)?.language
        } else {
            sp(context).getString(KEY_LANGUAGE, null)
        }
        return AppLanguage.entries.firstOrNull { it.tag == tag } ?: AppLanguage.ENGLISH
    }

    /** Switches the app's language. On Android 13+ the system restarts the screens on its own. */
    fun set(context: Context, language: AppLanguage) {
        sp(context).edit().putString(KEY_LANGUAGE, language.tag).putBoolean(KEY_DEFAULT_SET, true).apply()
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
            context.getSystemService(LocaleManager::class.java)?.applicationLocales =
                LocaleList.forLanguageTags(language.tag)
        }
    }

    /** First start: English, whatever the phone's language, until the user picks another. */
    fun applyDefault(context: Context) {
        if (sp(context).getBoolean(KEY_DEFAULT_SET, false)) return
        sp(context).edit().putBoolean(KEY_DEFAULT_SET, true).apply()
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
            val lm = context.getSystemService(LocaleManager::class.java) ?: return
            if (lm.applicationLocales.isEmpty) lm.applicationLocales = LocaleList.forLanguageTags(AppLanguage.ENGLISH.tag)
        }
    }

    /** Before Android 13: a context in the chosen language (English by default). */
    fun wrap(base: Context): Context {
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) return base
        val tag = sp(base).getString(KEY_LANGUAGE, null) ?: AppLanguage.ENGLISH.tag
        val config = Configuration(base.resources.configuration)
        config.setLocale(Locale.forLanguageTag(tag))
        return base.createConfigurationContext(config)
    }
}

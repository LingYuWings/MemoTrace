package com.lingyuwings.memotrace

import android.app.Activity
import android.app.LocaleManager
import android.content.Context
import android.content.res.Configuration
import android.os.Build
import android.os.LocaleList
import androidx.annotation.StringRes
import androidx.core.content.edit
import java.util.Locale

internal enum class AppLanguage(val tag: String, @param:StringRes val label: Int) {
    System("", R.string.language_system),
    Chinese("zh-CN", R.string.language_zh),
    English("en", R.string.language_en),
}

private const val LANGUAGE_KEY = "app_language"

private fun languageFor(locale: Locale?): AppLanguage = when (locale?.language) {
    "zh" -> AppLanguage.Chinese
    "en" -> AppLanguage.English
    else -> AppLanguage.System
}

private fun Context.legacyLanguage(): AppLanguage {
    val tag = getSharedPreferences("settings", Context.MODE_PRIVATE).getString(LANGUAGE_KEY, null)
    return AppLanguage.entries.firstOrNull { it.tag == tag } ?: AppLanguage.System
}

internal fun Context.appLanguage(): AppLanguage =
    if (Build.VERSION.SDK_INT >= 33) {
        languageFor(getSystemService(LocaleManager::class.java).applicationLocales[0])
    } else {
        legacyLanguage()
    }

internal fun Activity.selectLanguage(language: AppLanguage) {
    if (language == appLanguage()) return
    if (Build.VERSION.SDK_INT >= 33) {
        getSystemService(LocaleManager::class.java).applicationLocales = LocaleList.forLanguageTags(language.tag)
    } else {
        getSharedPreferences("settings", Context.MODE_PRIVATE).edit {
            if (language == AppLanguage.System) remove(LANGUAGE_KEY) else putString(LANGUAGE_KEY, language.tag)
        }
        recreate()
    }
}

/** Keep the locale override scoped to the UI. Never change process defaults or stored timestamps. */
internal fun Context.localizedActivityContext(): Context {
    if (Build.VERSION.SDK_INT >= 33) {
        // After an OS upgrade, hand the old preference to Android exactly once.
        val settings = getSharedPreferences("settings", Context.MODE_PRIVATE)
        if (settings.contains(LANGUAGE_KEY)) {
            val manager = getSystemService(LocaleManager::class.java)
            val previous = legacyLanguage()
            if (manager.applicationLocales.isEmpty && previous != AppLanguage.System) {
                manager.applicationLocales = LocaleList.forLanguageTags(previous.tag)
            }
            settings.edit { remove(LANGUAGE_KEY) }
        }
    }
    val locales = resources.configuration.locales
    val available = (0 until locales.size()).asSequence().map { locales[it] }
    val preferred = when (appLanguage()) {
        AppLanguage.Chinese -> Locale.SIMPLIFIED_CHINESE
        AppLanguage.English -> available.firstOrNull { it.language == "en" }
            ?: Locale.ENGLISH
        AppLanguage.System -> available.firstOrNull { languageFor(it) != AppLanguage.System } ?: Locale.SIMPLIFIED_CHINESE
    }
    // Chinese is the unqualified resource set. Do not let a secondary English locale win
    // over a primary Chinese locale when Android looks up individual strings.
    val locale = if (preferred.language == "zh") Locale.SIMPLIFIED_CHINESE else preferred
    if (locales.size() == 1 && locales[0] == locale) return this
    return createConfigurationContext(Configuration().apply { setLocale(locale) })
}

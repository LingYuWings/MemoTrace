package com.lingyuwings.memotrace

import android.app.LocaleManager
import android.content.Context
import android.content.res.Configuration
import android.os.LocaleList
import org.junit.Assert.assertEquals
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.Robolectric
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment
import org.robolectric.annotation.Config
import org.xmlpull.v1.XmlPullParser

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [29, 33], qualifiers = "en-rUS")
class AppLanguageTest {
    private fun launch() = Robolectric.buildActivity(MainActivity::class.java).get()

    @Test fun englishSystemUsesEnglishActionsAndPhotoPlurals() {
        val activity = launch()
        assertEquals("Settings", activity.getString(R.string.settings_title))
        assertEquals("Play", activity.getString(R.string.map_playback_play))
        assertEquals("0 photos", activity.resources.getQuantityString(R.plurals.home_photo_count, 0, 0))
        assertEquals("1 photo", activity.resources.getQuantityString(R.plurals.home_photo_count, 1, 1))
        assertEquals("2 photos", activity.resources.getQuantityString(R.plurals.home_photo_count, 2, 2))
    }

    @Test @Config(sdk = [33, 35])
    fun systemPickerAdvertisesTheSameLanguagesAsSettings() {
        val activity = launch()
        val android = "http://schemas.android.com/apk/res/android"
        // Robolectric's legacy PackageParser drops localeConfig from ApplicationInfo.
        // Follow the actual reference in the compiled manifest instead.
        val configId = activity.assets.openXmlResourceParser("AndroidManifest.xml").use { manifest ->
            while (manifest.next() != XmlPullParser.END_DOCUMENT) {
                if (manifest.eventType == XmlPullParser.START_TAG && manifest.name == "application") break
            }
            manifest.getAttributeResourceValue(android, "localeConfig", 0)
        }
        assertEquals(R.xml.locales_config, configId)
        val supported = mutableSetOf<String>()
        activity.resources.getXml(configId).use { config ->
            while (config.next() != XmlPullParser.END_DOCUMENT) {
                if (config.eventType != XmlPullParser.START_TAG) continue
                if (config.depth == 1) {
                    assertEquals("locale-config", config.name)
                } else {
                    assertEquals("locale", config.name)
                    supported += config.getAttributeValue(android, "name")
                }
            }
        }
        assertEquals(AppLanguage.entries.filterNot { it == AppLanguage.System }.map { it.tag }.toSet(), supported)
    }

    @Test @Config(sdk = [33], qualifiers = "zh-rCN")
    fun systemAppLanguageOverridesDeviceLanguageUntilCleared() {
        val manager = RuntimeEnvironment.getApplication().getSystemService(LocaleManager::class.java)
        manager.applicationLocales = LocaleList.forLanguageTags("en")
        assertEquals("Settings", launch().getString(R.string.settings_title))
        manager.applicationLocales = LocaleList.getEmptyLocaleList()
        assertEquals("设置", launch().getString(R.string.settings_title))
    }

    @Test fun followingSystemReevaluatesLanguagesWhenDevicePreferencesChange() {
        val app = RuntimeEnvironment.getApplication()
        fun withLocales(tags: String) = app.createConfigurationContext(Configuration().apply {
            setLocales(LocaleList.forLanguageTags(tags))
        }).localizedActivityContext()
        assertEquals("设置", withLocales("zh-CN,en-US").getString(R.string.settings_title))
        assertEquals("Settings", withLocales("en-GB,zh-CN").getString(R.string.settings_title))
        assertEquals("Settings", withLocales("fr-FR,en-GB").getString(R.string.settings_title))
        assertEquals("设置", withLocales("fr-FR,ja-JP").getString(R.string.settings_title))
    }

    @Test @Config(qualifiers = "fr-rFR")
    fun unsupportedSystemLanguageFallsBackToChineseForTextAndFormatting() {
        val activity = launch()
        assertEquals("设置", activity.getString(R.string.settings_title))
        assertEquals("zh", activity.resources.configuration.locales[0].language)
    }

    @Test @Config(sdk = [29], qualifiers = "en-rUS")
    fun legacyChoiceSurvivesRelaunchAndFollowSystemRemovesIt() {
        val first = launch()
        first.selectLanguage(AppLanguage.Chinese)
        val second = launch()
        assertEquals("设置", second.getString(R.string.settings_title))
        assertEquals(AppLanguage.Chinese, second.appLanguage())
        second.selectLanguage(AppLanguage.System)
        assertEquals("Settings", launch().getString(R.string.settings_title))
    }

    @Test @Config(sdk = [33], qualifiers = "en-rUS")
    fun legacyChoiceMigratesOnceAndNeverReplacesALaterSystemSelection() {
        val app = RuntimeEnvironment.getApplication()
        val prefs = app.getSharedPreferences("settings", Context.MODE_PRIVATE)
        prefs.edit().putString("app_language", "zh-CN").apply()
        val first = launch()
        val manager = app.getSystemService(LocaleManager::class.java)
        assertEquals("zh", manager.applicationLocales[0].language)
        assertEquals("设置", first.getString(R.string.settings_title))
        manager.applicationLocales = LocaleList.getEmptyLocaleList()
        assertEquals("Settings", launch().getString(R.string.settings_title))
        prefs.edit().putString("app_language", "zh-CN").apply()
        manager.applicationLocales = LocaleList.forLanguageTags("en")
        assertEquals(AppLanguage.English, launch().appLanguage())
    }

    @Test @Config(sdk = [33], qualifiers = "zh-rCN")
    fun selectingInAppUpdatesTheSystemPreference() {
        val activity = launch()
        val manager = activity.getSystemService(LocaleManager::class.java)
        activity.selectLanguage(AppLanguage.English)
        assertEquals("en", manager.applicationLocales[0].language)
        assertEquals("Settings", launch().getString(R.string.settings_title))
        activity.selectLanguage(AppLanguage.System)
        assertEquals(LocaleList.getEmptyLocaleList(), manager.applicationLocales)
        assertEquals("设置", launch().getString(R.string.settings_title))
    }
}

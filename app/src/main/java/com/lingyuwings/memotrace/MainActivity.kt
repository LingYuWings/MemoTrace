package com.lingyuwings.memotrace

import android.content.Context
import android.os.Bundle
import androidx.activity.ComponentActivity
import androidx.activity.SystemBarStyle
import androidx.activity.compose.setContent
import androidx.activity.enableEdgeToEdge
import androidx.compose.foundation.isSystemInDarkTheme
import androidx.compose.runtime.SideEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import com.lingyuwings.memotrace.map.MapApiKeys
import com.lingyuwings.memotrace.map.MapProvider
import com.lingyuwings.memotrace.map.MapTileStyle
import com.lingyuwings.memotrace.map.normalizeMapApiKey
import com.lingyuwings.memotrace.map.revokeAmapConsent
import com.lingyuwings.memotrace.ui.MemoTraceApp
import com.lingyuwings.memotrace.ui.theme.MemoTraceTheme
import com.lingyuwings.memotrace.ui.theme.ThemeMode

class MainActivity : ComponentActivity() {
    override fun attachBaseContext(newBase: Context) {
        super.attachBaseContext(newBase.localizedActivityContext())
    }

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        val settings = getSharedPreferences("settings", MODE_PRIVATE)
        setContent {
            var theme by remember {
                mutableStateOf(ThemeMode.entries.firstOrNull { it.name == settings.getString("theme", null) }
                    ?: ThemeMode.System)
            }
            var onlineMapEnabled by remember { mutableStateOf(settings.getBoolean("amap_consent", false)) }
            var mapProvider by remember {
                mutableStateOf(MapProvider.fromName(settings.getString("map_provider", null)))
            }
            var mapTileStyle by remember {
                mutableStateOf(MapTileStyle.fromName(settings.getString("map_tile_style", null)))
            }
            var userApiKeys by remember {
                mutableStateOf(
                    MapApiKeys(
                        amap = settings.getString("amap_api_key", "").orEmpty(),
                        google = settings.getString("google_api_key", "").orEmpty(),
                    ),
                )
            }
            val dark = if (theme == ThemeMode.System) isSystemInDarkTheme() else theme == ThemeMode.Dark
            SideEffect {
                val style = if (dark) SystemBarStyle.dark(0) else SystemBarStyle.light(0, 0)
                enableEdgeToEdge(statusBarStyle = style, navigationBarStyle = style)
            }
            MemoTraceTheme(theme) {
                MemoTraceApp(
                    themeMode = theme,
                    onThemeModeChange = {
                        theme = it
                        settings.edit().putString("theme", it.name).apply()
                    },
                    onlineMapEnabled = onlineMapEnabled,
                    onOnlineMapEnabledChange = {
                        onlineMapEnabled = it
                        settings.edit().putBoolean("amap_consent", it).apply()
                        if (!it) revokeAmapConsent(this)
                    },
                    mapProvider = mapProvider,
                    onMapProviderChange = {
                        mapProvider = it
                        settings.edit().putString("map_provider", it.name).apply()
                        if (it != MapProvider.Amap) {
                            revokeAmapConsent(this)
                        }
                    },
                    mapTileStyle = mapTileStyle,
                    onMapTileStyleChange = {
                        mapTileStyle = it
                        settings.edit().putString("map_tile_style", it.name).apply()
                    },
                    userApiKeys = userApiKeys,
                    onMapApiKeyChange = { provider, rawKey ->
                        val cleaned = normalizeMapApiKey(rawKey)
                        userApiKeys = userApiKeys.withKey(provider, cleaned)
                        val prefKey = when (provider) {
                            MapProvider.Amap -> "amap_api_key"
                            MapProvider.Google -> "google_api_key"
                            MapProvider.Esri, MapProvider.OpenStreetMap -> return@MemoTraceApp
                        }
                        settings.edit().apply {
                            if (cleaned.isEmpty()) remove(prefKey) else putString(prefKey, cleaned)
                        }.apply()
                    },
                )
            }
        }
    }
}

package com.lingyuwings.memotrace

import android.os.Bundle
import androidx.activity.ComponentActivity
import androidx.activity.compose.setContent
import androidx.activity.enableEdgeToEdge
import androidx.activity.SystemBarStyle
import androidx.compose.foundation.isSystemInDarkTheme
import androidx.compose.runtime.SideEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import com.lingyuwings.memotrace.map.revokeAmapConsent
import com.lingyuwings.memotrace.ui.MemoTraceApp
import com.lingyuwings.memotrace.ui.theme.MemoTraceTheme
import com.lingyuwings.memotrace.ui.theme.ThemeMode

class MainActivity : ComponentActivity() {
    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        val settings = getSharedPreferences("settings", MODE_PRIVATE)
        setContent {
            var theme by remember {
                mutableStateOf(ThemeMode.entries.firstOrNull { it.name == settings.getString("theme", null) }
                    ?: ThemeMode.System)
            }
            var onlineMapEnabled by remember { mutableStateOf(settings.getBoolean("amap_consent", false)) }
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
                )
            }
        }
    }
}

package com.lingyuwings.memotrace.ui.theme

import android.os.Build
import androidx.compose.foundation.isSystemInDarkTheme
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.darkColorScheme
import androidx.compose.material3.dynamicDarkColorScheme
import androidx.compose.material3.dynamicLightColorScheme
import androidx.compose.material3.lightColorScheme
import androidx.compose.runtime.Composable
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalContext

private val lightColors = lightColorScheme(
    primary = Color(0xFF006A61),
    onPrimary = Color.White,
    primaryContainer = Color(0xFF9CF2E5),
    onPrimaryContainer = Color(0xFF00201C),
    secondaryContainer = Color(0xFFCCE8E2),
    onSecondaryContainer = Color(0xFF09201C),
    surface = Color(0xFFF6FAF8),
    onSurface = Color(0xFF18211F),
    surfaceVariant = Color(0xFFD9E5E1),
    onSurfaceVariant = Color(0xFF3D4946),
    surfaceContainer = Color(0xFFE7EFEB),
)

private val darkColors = darkColorScheme(
    primary = Color(0xFF80D5C9),
    onPrimary = Color(0xFF003731),
    primaryContainer = Color(0xFF005049),
    onPrimaryContainer = Color(0xFF9CF2E5),
    secondaryContainer = Color(0xFF2D4A44),
    onSecondaryContainer = Color(0xFFCCE8E2),
    surface = Color(0xFF111917),
    onSurface = Color(0xFFDDE5E1),
    surfaceVariant = Color(0xFF3D4946),
    onSurfaceVariant = Color(0xFFCAD7D2),
    surfaceContainer = Color(0xFF1D2623),
)

enum class ThemeMode { System, Light, Dark }

@Composable
fun MemoTraceTheme(mode: ThemeMode, content: @Composable () -> Unit) {
    val context = LocalContext.current
    val dark = when (mode) {
        ThemeMode.System -> isSystemInDarkTheme()
        ThemeMode.Light -> false
        ThemeMode.Dark -> true
    }
    val colors = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.S) {
        if (dark) dynamicDarkColorScheme(context) else dynamicLightColorScheme(context)
    } else {
        if (dark) darkColors else lightColors
    }

    MaterialTheme(colorScheme = colors, content = content)
}

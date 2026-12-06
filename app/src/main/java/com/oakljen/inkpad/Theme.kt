package com.oakljen.inkpad

import android.content.Context
import androidx.compose.material3.ColorScheme
import androidx.compose.material3.darkColorScheme
import androidx.compose.material3.lightColorScheme
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.ui.graphics.Color

const val THEME_SYSTEM = 0
const val THEME_LIGHT = 1
const val THEME_DARK = 2
val THEME_NAMES = listOf("System", "Light", "Dark")

/** Whether the app UI is dark: System follows the device, Light and Dark force it. (Page paper is a separate choice.) */
fun isDarkTheme(mode: Int, systemDark: Boolean): Boolean = when (mode) {
    THEME_LIGHT -> false
    THEME_DARK -> true
    else -> systemDark
}

/** The app's light/dark choice, remembered across launches. */
object AppTheme {
    private const val PREFS = "app_theme"
    var mode by mutableIntStateOf(THEME_SYSTEM)
        private set
    var dark by mutableStateOf(false)

    fun load(ctx: Context) {
        mode = ctx.getSharedPreferences(PREFS, Context.MODE_PRIVATE).getInt("mode", THEME_SYSTEM).coerceIn(0, 2)
    }

    fun setMode(ctx: Context, m: Int) {
        ctx.getSharedPreferences(PREFS, Context.MODE_PRIVATE).edit().putInt("mode", m).apply()
        mode = m
    }
}

// The app's own colours follow the theme: every read recomposes when it changes.
val UiSurface: Color get() = if (AppTheme.dark) Color(0xFF1F1F23) else Color(0xFFFAF9F6)
val UiSubtle: Color get() = if (AppTheme.dark) Color(0xFF2E2E34) else Color(0xFFECEAE4)
val UiInk: Color get() = if (AppTheme.dark) Color(0xFFE8E8EC) else Color(0xFF1F1F23)
val UiMuted: Color get() = if (AppTheme.dark) Color(0xFFA6A6B0) else Color(0xFF6B6B73)
val UiBackdrop: Color get() = if (AppTheme.dark) Color(0xFF111114) else Color(0xFFD9D7D1)
val UiOutline: Color get() = if (AppTheme.dark) Color(0x33FFFFFF) else Color(0x1F000000)
val UiBorder: Color get() = if (AppTheme.dark) Color(0x55FFFFFF) else Color(0x33000000)
val UiLibraryBg: Color get() = if (AppTheme.dark) Color(0xFF161618) else Color(0xFFF1EFEA)
val UiCanvasSurround: Color get() = if (AppTheme.dark) Color(0xFF2A2A2F) else Color(0xFFCFCDC7)
val UiWarn: Color get() = if (AppTheme.dark) Color(0xFFFF8A80) else Color(0xFFB3261E)
val UiWarnBg: Color get() = if (AppTheme.dark) Color(0xFF4A2424) else Color(0xFFFDE7E7)

fun appColorScheme(dark: Boolean): ColorScheme =
    if (dark) darkColorScheme(
        primary = Color(0xFFAAB4F0), onPrimary = Color(0xFF14183A),
        surface = Color(0xFF1F1F23), onSurface = Color(0xFFE8E8EC), onSurfaceVariant = Color(0xFFA6A6B0),
        surfaceContainer = Color(0xFF26262B), surfaceContainerHigh = Color(0xFF2E2E34), surfaceContainerHighest = Color(0xFF35353B),
        outline = Color(0xFF8A8A94), outlineVariant = Color(0xFF45454C), background = Color(0xFF161618),
    ) else lightColorScheme(primary = ACCENT)

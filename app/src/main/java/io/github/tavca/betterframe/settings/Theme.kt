package io.github.tavca.betterframe.settings

import android.app.Activity
import android.content.Context
import android.os.Build
import androidx.compose.foundation.isSystemInDarkTheme
import androidx.compose.material3.ColorScheme
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.darkColorScheme
import androidx.compose.material3.dynamicDarkColorScheme
import androidx.compose.material3.dynamicLightColorScheme
import androidx.compose.material3.lightColorScheme
import androidx.compose.runtime.Composable
import androidx.compose.runtime.SideEffect
import androidx.compose.runtime.remember
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalView
import androidx.core.view.WindowCompat
import io.github.tavca.betterframe.data.AccentColor
import io.github.tavca.betterframe.data.ThemeMode

// Neutral surfaces shared by every accent (Material 3 tonal palette of the brand blue).
private val LightColors = lightColorScheme(
    primary = Color(0xFF415F91), onPrimary = Color.White,
    primaryContainer = Color(0xFFD6E3FF), onPrimaryContainer = Color(0xFF001B3E),
    secondary = Color(0xFF565F71), secondaryContainer = Color(0xFFDAE2F9), onSecondaryContainer = Color(0xFF131C2B),
    tertiary = Color(0xFF705575), tertiaryContainer = Color(0xFFFAD8FD), onTertiaryContainer = Color(0xFF28132E),
    error = Color(0xFFBA1A1A),
    background = Color(0xFFF9F9FF), surface = Color(0xFFF9F9FF), onSurface = Color(0xFF191C20), onSurfaceVariant = Color(0xFF44474E),
    outline = Color(0xFF74777F), outlineVariant = Color(0xFFC4C6D0),
    surfaceContainerLowest = Color.White, surfaceContainerLow = Color(0xFFF3F3FA), surfaceContainer = Color(0xFFEDEDF4),
    surfaceContainerHigh = Color(0xFFE7E8EE), surfaceContainerHighest = Color(0xFFE2E2E9),
)
private val DarkColors = darkColorScheme(
    primary = Color(0xFFAAC7FF), onPrimary = Color(0xFF0A305F),
    primaryContainer = Color(0xFF284777), onPrimaryContainer = Color(0xFFD6E3FF),
    secondary = Color(0xFFBEC6DC), secondaryContainer = Color(0xFF3E4759), onSecondaryContainer = Color(0xFFDAE2F9),
    tertiary = Color(0xFFDDBCE0), tertiaryContainer = Color(0xFF573E5C), onTertiaryContainer = Color(0xFFFAD8FD),
    error = Color(0xFFFFB4AB),
    background = Color(0xFF111318), surface = Color(0xFF111318), onSurface = Color(0xFFE2E2E9), onSurfaceVariant = Color(0xFFC4C6D0),
    outline = Color(0xFF8E9099), outlineVariant = Color(0xFF44474E),
    surfaceContainerLowest = Color(0xFF0C0E13), surfaceContainerLow = Color(0xFF191C20), surfaceContainer = Color(0xFF1D2024),
    surfaceContainerHigh = Color(0xFF282A2F), surfaceContainerHighest = Color(0xFF33353A),
)

/** The accent roles of one colour, light and dark: primary, onPrimary, primaryContainer, onPrimaryContainer, secondaryContainer, onSecondaryContainer. */
private class Accent(val light: LongArray, val dark: LongArray)

private val accents = mapOf(
    AccentColor.BLUE to Accent(
        longArrayOf(0xFF415F91, 0xFFFFFFFF, 0xFFD6E3FF, 0xFF001B3E, 0xFFDAE2F9, 0xFF131C2B),
        longArrayOf(0xFFAAC7FF, 0xFF0A305F, 0xFF284777, 0xFFD6E3FF, 0xFF3E4759, 0xFFDAE2F9),
    ),
    AccentColor.TEAL to Accent(
        longArrayOf(0xFF006A6A, 0xFFFFFFFF, 0xFF9CF1F0, 0xFF002020, 0xFFCCE8E7, 0xFF051F1F),
        longArrayOf(0xFF80D5D4, 0xFF003737, 0xFF004F4F, 0xFF9CF1F0, 0xFF324B4B, 0xFFCCE8E7),
    ),
    AccentColor.GREEN to Accent(
        longArrayOf(0xFF3B6939, 0xFFFFFFFF, 0xFFBCF0B4, 0xFF002204, 0xFFD4E8CF, 0xFF111F0F),
        longArrayOf(0xFFA1D39A, 0xFF0A390F, 0xFF235024, 0xFFBCF0B4, 0xFF3A4B37, 0xFFD4E8CF),
    ),
    AccentColor.ORANGE to Accent(
        longArrayOf(0xFF8B5000, 0xFFFFFFFF, 0xFFFFDCBE, 0xFF2C1600, 0xFFF2DFD1, 0xFF251A11),
        longArrayOf(0xFFFFB870, 0xFF4A2800, 0xFF693C00, 0xFFFFDCBE, 0xFF51443A, 0xFFF2DFD1),
    ),
    AccentColor.ROSE to Accent(
        longArrayOf(0xFF8F4A4E, 0xFFFFFFFF, 0xFFFFDADA, 0xFF3B080F, 0xFFFFDAD9, 0xFF2C1516),
        longArrayOf(0xFFFFB3B5, 0xFF561D23, 0xFF723338, 0xFFFFDADA, 0xFF5D3F40, 0xFFFFDAD9),
    ),
    AccentColor.PURPLE to Accent(
        longArrayOf(0xFF6750A4, 0xFFFFFFFF, 0xFFEADDFF, 0xFF21005D, 0xFFE8DEF8, 0xFF1D192B),
        longArrayOf(0xFFD0BCFF, 0xFF381E72, 0xFF4F378B, 0xFFEADDFF, 0xFF4A4458, 0xFFE8DEF8),
    ),
)

/** Wallpaper colours exist from Android 12 on. */
val wallpaperColorsAvailable: Boolean get() = Build.VERSION.SDK_INT >= 31

/** The accent that is really used: WALLPAPER falls back to BLUE before Android 12. */
fun effectiveAccent(accent: AccentColor): AccentColor =
    if (accent == AccentColor.WALLPAPER && !wallpaperColorsAvailable) AccentColor.BLUE else accent

/** The primary colour of an accent, for swatches; null for WALLPAPER. */
fun accentSwatch(accent: AccentColor, dark: Boolean): Color? =
    accents[accent]?.let { Color((if (dark) it.dark else it.light)[0]) }

fun colorScheme(context: Context, accent: AccentColor, dark: Boolean): ColorScheme {
    val a = effectiveAccent(accent)
    if (a == AccentColor.WALLPAPER && Build.VERSION.SDK_INT >= 31) {
        return if (dark) dynamicDarkColorScheme(context) else dynamicLightColorScheme(context)
    }
    val base = if (dark) DarkColors else LightColors
    val c = accents.getValue(a)
    val v = if (dark) c.dark else c.light
    return base.copy(
        primary = Color(v[0]), onPrimary = Color(v[1]),
        primaryContainer = Color(v[2]), onPrimaryContainer = Color(v[3]),
        secondaryContainer = Color(v[4]), onSecondaryContainer = Color(v[5]),
        inversePrimary = Color((if (dark) c.light else c.dark)[0]),
        surfaceTint = Color(v[0]),
    )
}

@Composable
fun isDark(mode: ThemeMode): Boolean = when (mode) {
    ThemeMode.SYSTEM -> isSystemInDarkTheme()
    ThemeMode.LIGHT -> false
    ThemeMode.DARK -> true
}

/** The menus' theme: light or dark as chosen, in the chosen accent colour. */
@Composable
fun BetterFrameTheme(
    mode: ThemeMode = ThemeMode.SYSTEM,
    accent: AccentColor = AccentColor.WALLPAPER,
    content: @Composable () -> Unit,
) {
    val dark = isDark(mode)
    val context = LocalContext.current
    val colors = remember(accent, dark) { colorScheme(context, accent, dark) }
    val view = LocalView.current
    if (!view.isInEditMode) {
        SideEffect {
            val window = (view.context as? Activity)?.window ?: return@SideEffect
            WindowCompat.getInsetsController(window, view).apply {
                isAppearanceLightStatusBars = !dark
                isAppearanceLightNavigationBars = !dark
            }
        }
    }
    MaterialTheme(colorScheme = colors, content = content)
}

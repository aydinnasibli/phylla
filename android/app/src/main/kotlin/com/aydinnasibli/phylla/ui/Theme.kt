// App-wide colours for everything outside the reading page (the page uses the
// reader themes in core's Settings). Text in them is at least 4.5:1 against
// what it's drawn on.
package com.aydinnasibli.phylla.ui

import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.isSystemInDarkTheme
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.ProvideTextStyle
import androidx.compose.material3.Typography
import androidx.compose.material3.darkColorScheme
import androidx.compose.material3.lightColorScheme
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.Immutable
import androidx.compose.runtime.staticCompositionLocalOf
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.toArgb
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.sp
import com.aydinnasibli.phylla.core.library.HighlightColor
import com.aydinnasibli.phylla.core.library.Theme
import com.aydinnasibli.phylla.core.library.highlightColor

@Immutable
data class AppColors(
    val bg: Color,
    val card: Color,
    val elevated: Color,
    val text: Color,
    val secondary: Color,
    val border: Color,
    val accent: Color,
    /** Text on an accent-coloured button. */
    val accentText: Color,
    val danger: Color,
    /** Text on a danger-coloured badge. */
    val dangerText: Color,
    val chip: Color,
    val dark: Boolean,
    /** A shelf's board and the edge under it. */
    val board: Color,
    val edge: Color,
) {
    /** The current book's ribbon, and what's written on it. */
    val ribbon: Color get() = if (dark) accent else text
    val ribbonText: Color get() = if (dark) accentText else bg

    /** A switch that's on: its knob is white. */
    val switchOn: Color get() = if (dark) Color(0xFF5F8FD6) else text
}

val LightColors = AppColors(
    bg = Color(0xFFF6F5F2),
    card = Color(0xFFFFFFFF),
    elevated = Color(0xFFFFFFFF),
    text = Color(0xFF14233D),
    secondary = Color(0xFF565B6B),
    border = Color(0xFFE8E5DE),
    accent = Color(0xFFC4371F),
    accentText = Color(0xFFFFFFFF),
    danger = Color(0xFFB42318),
    dangerText = Color(0xFFFFFFFF),
    chip = Color(0xFFE8E5DE),
    dark = false,
    board = Color(0xFFDDD8CB),
    edge = Color(0xFFBDB6A5),
)

// Dark text on the light accent and danger fills: white on them is under 3:1.
val DarkColors = AppColors(
    bg = Color(0xFF14233D),
    card = Color(0xFF0B1629),
    elevated = Color(0xFF0B1629),
    text = Color(0xFFEAF2FB),
    secondary = Color(0xFFB0C4DE),
    border = Color(0xFF26395A),
    accent = Color(0xFFFFD24A),
    accentText = Color(0xFF14233D),
    danger = Color(0xFFFF8A7E),
    dangerText = Color(0xFF14233D),
    chip = Color(0xFF26395A),
    dark = true,
    board = Color(0xFF3E5A85),
    edge = Color(0xFF0B1629),
)

/** A friend's note, and the ink on it: the same yellow in light and dark. */
val STICKY = Color(0xFFFFD24A)
val STICKY_INK = Color(0xFF14233D)

val LocalAppColors = staticCompositionLocalOf { LightColors }

/** The app's colours for the phone's light or dark mode. */
@Composable
fun appColors(): AppColors = LocalAppColors.current

private val AppTypography by lazy {
    val t = Typography()
    fun TextStyle.app(weight: FontWeight? = fontWeight) = copy(fontFamily = Gabarito, fontWeight = weight, letterSpacing = 0.sp)
    // The styles Material's own dialogs and buttons use.
    t.copy(headlineSmall = t.headlineSmall.app(FontWeight.Bold), bodyLarge = t.bodyLarge.app(), bodyMedium = t.bodyMedium.app().copy(fontSize = 16.sp, lineHeight = 22.sp), labelLarge = t.labelLarge.app().copy(fontSize = 16.sp))
}

@Composable
fun PhyllaTheme(content: @Composable () -> Unit) {
    val c = if (isSystemInDarkTheme()) DarkColors else LightColors
    val scheme = if (c.dark) {
        darkColorScheme(primary = c.text, onPrimary = c.bg, background = c.bg, surface = c.elevated, onSurface = c.text, onBackground = c.text, error = c.danger)
    } else {
        lightColorScheme(primary = c.text, onPrimary = c.bg, background = c.bg, surface = c.elevated, onSurface = c.text, onBackground = c.text, error = c.danger)
    }
    CompositionLocalProvider(LocalAppColors provides c) {
        MaterialTheme(colorScheme = scheme, typography = AppTypography) { ProvideTextStyle(AppText.copy(fontFamily = Gabarito), content) }
    }
}

/** "#RGB" / "#RRGGBB" / "#RRGGBBAA" (CSS order) as a colour; black if it isn't one. */
fun hexColor(hex: String): Color {
    val h = hex.removePrefix("#")
    val full = when (h.length) {
        3 -> h.map { "$it$it" }.joinToString("")
        4 -> h.map { "$it$it" }.joinToString("")
        else -> h
    }
    return when (full.length) {
        6 -> full.toLongOrNull(16)?.let { Color(0xFF000000 or it) } ?: Color.Black
        8 -> full.toLongOrNull(16)?.let { v -> Color(((v and 0xFF) shl 24) or (v shr 8)) } ?: Color.Black
        else -> Color.Black
    }
}

/** A highlight colour as drawn on a light or dark page. */
fun highlightComposeColor(color: HighlightColor, dark: Boolean): Color = hexColor(highlightColor(color, dark))

/** The colour as the page takes it. */
fun Color.hex(): String = "#%06X".format(toArgb() and 0xFFFFFF)

/** Text on a button in a reader theme's accent. */
fun onAccent(t: Theme): Color = if (t.accent == "#FFD24A") STICKY_INK else Color.White

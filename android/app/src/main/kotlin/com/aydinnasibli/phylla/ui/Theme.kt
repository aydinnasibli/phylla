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
import com.aydinnasibli.phylla.core.library.BARS_PALE_GREEN
import com.aydinnasibli.phylla.core.library.HighlightColor
import com.aydinnasibli.phylla.core.library.INK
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
    val switchOn: Color get() = if (dark) SWITCH_GREEN else text
}

val LightColors = AppColors(
    bg = Color(0xFFFBF4E2),
    card = Color(0xFFFFFDF7),
    elevated = Color(0xFFFFFDF7),
    text = Color(0xFF000000 or INK.toLong()),
    secondary = Color(0xFF5F634D),
    border = Color(0xFFEFE5CB),
    accent = Color(0xFF2F6B3F),
    accentText = Color(0xFFFFFFFF),
    danger = Color(0xFFB42318),
    dangerText = Color(0xFFFFFFFF),
    chip = Color(0xFFEFE5CB),
    dark = false,
    board = Color(0xFFE8D5A9),
    edge = Color(0xFFC9AE76),
)

// Dark text on the light accent and danger fills: white on them is under 3:1.
val DarkColors = AppColors(
    bg = Color(0xFF1D1F16),
    card = Color(0xFF12130D),
    elevated = Color(0xFF12130D),
    text = Color(0xFFF6EFDC),
    secondary = Color(0xFFBDB69D),
    border = Color(0xFF38392A),
    accent = Color(0xFFA9CF8F),
    accentText = Color(0xFF12130D),
    danger = Color(0xFFFF8A7E),
    dangerText = Color(0xFF12130D),
    chip = Color(0xFF38392A),
    dark = true,
    board = Color(0xFF6B5D3C),
    edge = Color(0xFF12130D),
)

/** A switch that's on where the accent is too pale for its white knob. */
val SWITCH_GREEN = Color(0xFF5F9150)

/** A friend's note, and the ink on it: the same yellow in light and dark. */
val STICKY = Color(0xFFF3CF72)
val STICKY_INK = Color(0xFF000000 or INK.toLong())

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
fun onAccent(t: Theme): Color = if (t.accent == BARS_PALE_GREEN) STICKY_INK else Color.White

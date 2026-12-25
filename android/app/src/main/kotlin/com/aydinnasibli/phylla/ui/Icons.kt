// Icons: the same Ionicons glyphs the React Native app drew (its icon font,
// MIT licensed, bundled as res/font/ionicons.ttf), named as there.
package com.aydinnasibli.phylla.ui

import androidx.compose.foundation.layout.size
import androidx.compose.foundation.text.BasicText
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.semantics.clearAndSetSemantics
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.font.Font
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.style.LineHeightStyle
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import com.aydinnasibli.phylla.R

private val IonFont = FontFamily(Font(R.font.ionicons))

private val GLYPHS: Map<String, Int> = mapOf(
    "add" to 0xF103,
    "albums-outline" to 0xF110,
    "alert-circle-outline" to 0xF114,
    "arrow-back" to 0xF127,
    "arrow-forward" to 0xF133,
    "arrow-undo" to 0xF13F,
    "arrow-undo-outline" to 0xF143,
    "arrow-up" to 0xF145,
    "book" to 0xF1A5,
    "book-outline" to 0xF1A6,
    "bookmark" to 0xF1A8,
    "bookmark-outline" to 0xF1A9,
    "bookmarks" to 0xF1AB,
    "bookmarks-outline" to 0xF1AC,
    "brush-outline" to 0xF1B8,
    "bug-outline" to 0xF1BB,
    "calendar-outline" to 0xF1D6,
    "chatbubble-ellipses-outline" to 0xF213,
    "checkmark" to 0xF21D,
    "checkmark-circle" to 0xF21E,
    "checkmark-circle-outline" to 0xF21F,
    "checkmark-done" to 0xF221,
    "checkmark-done-outline" to 0xF225,
    "chevron-back" to 0xF229,
    "chevron-down" to 0xF232,
    "chevron-forward" to 0xF23B,
    "chevron-up" to 0xF241,
    "close" to 0xF24A,
    "close-circle" to 0xF24B,
    "cloud-download-outline" to 0xF258,
    "cloud-upload-outline" to 0xF260,
    "color-wand-outline" to 0xF281,
    "copy-outline" to 0xF290,
    "create" to 0xF292,
    "create-outline" to 0xF293,
    "document-text-outline" to 0xF2B4,
    "ellipsis-horizontal" to 0xF2CE,
    "eye-off-outline" to 0xF2E8,
    "eye-outline" to 0xF2EA,
    "folder-open-outline" to 0xF327,
    "globe-outline" to 0xF350,
    "grid" to 0xF355,
    "grid-outline" to 0xF356,
    "information-circle-outline" to 0xF399,
    "keypad-outline" to 0xF3A7,
    "language-outline" to 0xF3AA,
    "library-outline" to 0xF3B6,
    "link" to 0xF3B8,
    "list" to 0xF3BB,
    "list-outline" to 0xF3BF,
    "lock-closed-outline" to 0xF3C8,
    "log-out-outline" to 0xF3D1,
    "menu" to 0xF451,
    "menu-outline" to 0xF452,
    "moon-outline" to 0xF461,
    "options-outline" to 0xF48B,
    "pause" to 0xF493,
    "pencil" to 0xF49C,
    "pencil-outline" to 0xF49D,
    "people" to 0xF49F,
    "people-outline" to 0xF4A3,
    "person-add-outline" to 0xF4A7,
    "person-outline" to 0xF4AC,
    "play" to 0xF4C6,
    "play-circle-outline" to 0xF4CE,
    "play-skip-back-outline" to 0xF4DC,
    "play-skip-forward-outline" to 0xF4E2,
    "reader" to 0xF50B,
    "reader-outline" to 0xF50C,
    "refresh" to 0xF514,
    "reload" to 0xF51A,
    "remove" to 0xF520,
    "reorder-four-outline" to 0xF527,
    "resize" to 0xF532,
    "scale" to 0xF553,
    "search" to 0xF55F,
    "search-outline" to 0xF563,
    "settings-outline" to 0xF56C,
    "share-outline" to 0xF572,
    "stats-chart-outline" to 0xF59C,
    "sunny-outline" to 0xF5AE,
    "swap-vertical-outline" to 0xF5B4,
    "text" to 0xF5CB,
    "text-outline" to 0xF5CC,
    "time-outline" to 0xF5DE,
    "trash-outline" to 0xF5F6,
    "volume-high-outline" to 0xF614,
)

/** Whether `name` is an icon this app bundles. */
fun hasIcon(name: String): Boolean = name in GLYPHS

/**
 * An Ionicons glyph `size` tall. Decorative: give the button around it the
 * label. An unknown name draws nothing (and fails in debug builds).
 */
@Composable
fun Icon(name: String, size: Dp, color: Color, modifier: Modifier = Modifier) {
    val code = GLYPHS[name]
    check(code != null || !com.aydinnasibli.phylla.BuildConfig.DEBUG) { "Unknown icon $name" }
    val px = with(LocalDensity.current) { size.toSp() }
    BasicText(
        text = code?.let { String(Character.toChars(it)) } ?: "",
        modifier = modifier.size(size).clearAndSetSemantics {},
        style = TextStyle(
            fontFamily = IonFont,
            fontSize = px,
            lineHeight = px,
            color = color,
            textAlign = TextAlign.Center,
            lineHeightStyle = LineHeightStyle(LineHeightStyle.Alignment.Center, LineHeightStyle.Trim.Both),
        ),
        softWrap = false,
    )
}

/** Icon at the RN default box of 24. */
@Composable
fun Icon(name: String, color: Color, modifier: Modifier = Modifier) = Icon(name, 24.dp, color, modifier)

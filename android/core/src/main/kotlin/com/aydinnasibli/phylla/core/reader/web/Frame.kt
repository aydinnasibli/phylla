// Where the text goes in the reader's WebView, for a window, its safe-area
// insets, the margin and the text. Pure, so it's tested.
package com.aydinnasibli.phylla.core.reader.web

import com.aydinnasibli.phylla.core.library.ReadMode
import kotlin.math.floor

const val HEADER = 30.0
const val FOOTER = 30.0
/** The header and footer have a fixed height: their text grows with the phone's text size only this far. */
const val META_SCALE = 1.4
/** A finger's reach: the highlight tool's buttons are touched this far up, where the screen has the room. */
private const val REACH = 44.0

data class ToolBar(val height: Double, val row: Double, val reach: Double)

/**
 * The highlight tool's bar, across the top of the screen down to `height`,
 * its buttons drawn in a row `row` high at its foot. Page mode: over the
 * header, the room above the text, so no text is under it; its buttons are
 * touched from higher up, over the notch's strip, as far as REACH. Scroll
 * mode: the text has no room above it, so it's moved down below the bar.
 */
fun toolBar(top: Double, mode: ReadMode): ToolBar {
    if (mode == ReadMode.SCROLL) return ToolBar(top + REACH, REACH, REACH)
    return ToolBar(top + HEADER, HEADER, minOf(top + HEADER, REACH))
}

data class Insets(val top: Double, val bottom: Double, val left: Double, val right: Double)

data class WindowSize(val width: Double, val height: Double)

/** What decides how long a line of the book's text is. */
data class Type(val fontSize: Double, val font: String? = null, val letterSpacing: Double? = null)

/** A line holds at most about this many characters, as in a printed book; wider screens get wider margins. */
const val MEASURE = 70
/** Screens at least this wide are kept to MEASURE; a phone held upright is narrower, and keeps its lines as they are. */
private const val WIDE = 600
/** Two pages side by side on a screen held upright only when each line still holds this many. */
private const val TWO_PAGES = 50
/** Characters a line holds per em of its width, by reading font (measured on English and Turkish prose). */
private val CHARS_PER_EM = mapOf(
    "literata" to 2.0, "merriweather" to 1.98, "lora" to 2.05, "opensans" to 2.06, "ptserif" to 2.16, "garamond" to 2.54, "atkinson" to 2.18,
)
private const val CHARS_PER_EM_ELSE = 2.2

/** The average width of a character of the book's text, in points. */
fun charWidth(t: Type): Double = t.fontSize / (CHARS_PER_EM[t.font ?: ""] ?: CHARS_PER_EM_ELSE) + (t.letterSpacing ?: 0.0)

/**
 * Where the text goes in the WebView. Page mode: between the header and the
 * footer, one page a screen, or two side by side in landscape (and on an
 * upright screen wide enough for two good lines). Pages are laid out between
 * the notch and the camera, each with the margin at both sides, so the middle
 * of a spread is twice the margin. Scroll mode: the whole screen. Given the
 * text (`type`), a line on a wide screen is kept to about MEASURE characters:
 * the column is centred, with wider margins.
 */
fun webFrame(win: WindowSize, insets: Insets, margin: Double, mode: ReadMode, type: Type? = null): PageFrame {
    val safe = win.width - insets.left - insets.right
    val cw = if (type != null && win.width >= WIDE) charWidth(type) else 0.0
    val cap = if (cw != 0.0) MEASURE * cw else Double.POSITIVE_INFINITY
    if (mode == ReadMode.SCROLL) {
        val column = minOf(safe - 2 * margin, cap)
        val side = (safe - column) / 2
        return PageFrame(
            width = win.width, height = win.height, left = insets.left + side, right = insets.right + side,
            top = insets.top + 12, bottom = insets.bottom + 40, column = column, gap = 0.0, spread = false,
        )
    }
    val one = safe - 2 * margin
    val two = safe / 2 - 2 * margin
    val spread = (win.width > win.height && win.width >= 640) || (one > cap && two >= TWO_PAGES * cw)
    val pitch = if (spread) safe / 2 else safe
    val column = minOf(pitch - 2 * margin, cap)
    val side = (pitch - column) / 2
    return PageFrame(
        width = win.width,
        height = floor(win.height - insets.top - insets.bottom - HEADER - FOOTER),
        left = insets.left + side,
        right = insets.right + side,
        top = 0.0,
        bottom = 0.0,
        column = column,
        gap = pitch - column,
        spread = spread,
        inset = PageInset(insets.left, insets.right),
    )
}

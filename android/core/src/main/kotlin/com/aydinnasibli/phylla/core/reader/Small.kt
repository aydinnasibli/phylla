// The reader's small pure rules: marks, what back closes, auto page turn
// timing, taps and swipes. Pure, so they're tested.
package com.aydinnasibli.phylla.core.reader

import com.aydinnasibli.phylla.core.engine.jsRound
import com.aydinnasibli.phylla.core.reader.web.PageBadge
import kotlin.math.abs
import kotlin.math.sign

// ---------- marks.ts ----------

/**
 * A background mark (highlight, search hit) over a block's text, [s, e) in
 * the block's own text (without the indent prefix). The reader page draws them.
 */
data class Mark(
    val s: Int,
    val e: Int,
    val color: String,
    /** A tap on it is told. */
    val id: String? = null,
    /** The line under it, when something is written on it. */
    val line: String? = null,
    /** Drawn in the margin beside its end. */
    val badge: PageBadge? = null,
)

// ---------- backLayer.ts ----------

/**
 * What Android's back button closes in the reader. Sheets and dialogs are
 * modals and close themselves; these are the layers drawn over the page,
 * closed one at a time, top first, before back leaves the book.
 */
enum class BackLayer(val code: String) {
    SELECTION("selection"), DISPLAY("display"), HIGHLIGHT("highlight"), MENU("menu"), AUTO("auto"), GUIDE("guide")
}

data class Layers(
    /** Text selected on the page. */
    val selection: Boolean = false,
    val display: Boolean = false,
    val highlighting: Boolean = false,
    val menu: Boolean = false,
    val auto: Boolean = false,
    val guide: Boolean = false,
)

/** The layer back should close now, or null to leave the book. */
fun backLayer(l: Layers): BackLayer? = when {
    l.selection -> BackLayer.SELECTION
    l.display -> BackLayer.DISPLAY
    l.highlighting -> BackLayer.HIGHLIGHT
    l.menu -> BackLayer.MENU
    l.auto -> BackLayer.AUTO
    l.guide -> BackLayer.GUIDE
    else -> null
}

// ---------- autoRead.ts ----------

/** Characters per word, to talk about speed in words per minute. */
const val CHARS_PER_WORD = 6
const val MIN_WPM = 60
const val MAX_WPM = 1000

/** Speed steps for the − / + buttons: about 10% each, rounded to 10 wpm. */
fun stepWpm(wpm: Int, dir: Int): Int {
    val next = (jsRound(wpm * (if (dir > 0) 1.1 else 1 / 1.1) / 10) * 10).toInt()
    val moved = if (next == wpm) wpm + dir * 10 else next
    return minOf(MAX_WPM, maxOf(MIN_WPM, moved))
}

/** How long a page of `chars` characters stays before turning, in ms (at least 2 s). */
fun pageDelay(chars: Double, wpm: Double): Double = maxOf(2000.0, chars / (wpm * CHARS_PER_WORD) * 60_000)

/**
 * Scroll speed in points per second for a reading speed, from the text size:
 * characters per line (roughly half an em each) over the line height.
 */
fun scrollSpeed(wpm: Double, textWidth: Double, fontSize: Double, lineHeight: Double): Double {
    val charsPerLine = maxOf(10.0, textWidth / (fontSize * 0.5))
    val charsPerSecond = wpm * CHARS_PER_WORD / 60
    return charsPerSecond / charsPerLine * lineHeight
}

// ---------- gestures.ts ----------

/** Fraction of the screen width at each side that turns pages; the middle opens the menu. */
const val TAP_EDGE = 0.25

enum class TapZone(val code: String) { PREV("prev"), MENU("menu"), NEXT("next") }

/** Which zone a tap at `x` (screen coordinates) falls in. */
fun tapZone(x: Double, width: Double): TapZone = when {
    x < width * TAP_EDGE -> TapZone.PREV
    x > width * (1 - TAP_EDGE) -> TapZone.NEXT
    else -> TapZone.MENU
}

/** Movement below this (points) is a tap that wobbled, not a swipe. */
const val TAP_SLOP = 24.0

enum class SwipeOutcome(val code: String) { NEXT("next"), PREV("prev"), TAP("tap"), NONE("none") }

/**
 * What a horizontal drag that ended with movement `dx` and velocity `vx`
 * (points/ms) means. A swipe has to travel: a short, fast flick of a tapping
 * finger used to turn pages by accident.
 */
fun swipeOutcome(dx: Double, vx: Double, width: Double): SwipeOutcome {
    val dist = abs(dx)
    if (dist < TAP_SLOP) return SwipeOutcome.TAP
    val far = dist > maxOf(48.0, width * 0.12)
    val flick = dist >= 32 && abs(vx) > 0.5 && sign(vx) == sign(dx)
    if (!far && !flick) return SwipeOutcome.NONE
    return if (dx < 0) SwipeOutcome.NEXT else SwipeOutcome.PREV
}

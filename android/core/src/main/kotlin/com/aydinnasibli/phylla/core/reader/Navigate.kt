// Moving around a book from the menu: chapter by chapter, or to a page or
// percentage typed in. Pure, so it's tested.
package com.aydinnasibli.phylla.core.reader

import com.aydinnasibli.phylla.core.engine.JS_SPACE_CLASS
import com.aydinnasibli.phylla.core.engine.Position
import com.aydinnasibli.phylla.core.engine.TocEntry

/**
 * Block to go to for the previous (-1) or next (1) chapter from `pos`, or
 * null if there is none. "Previous" first goes back to the start of the
 * current chapter, like turning to its first page.
 */
fun chapterTarget(toc: List<TocEntry>, pos: Position, dir: Int): Int? {
    val b = pos.b
    // Contents entries can be nested or share a block (a part and its first chapter): starts only.
    val starts = toc.map { it.b }.distinct().sorted()
    if (dir == 1) return starts.firstOrNull { it > b }
    val before = starts.filter { it <= b }
    val current = before.lastOrNull() ?: return null
    if (current < b || pos.o > 0) return current
    return before.getOrNull(before.size - 2)
}

private val GO_TO = Regex("^$JS_SPACE_CLASS*(\\d+(?:[.,]\\d+)?)$JS_SPACE_CLASS*(%?)$JS_SPACE_CLASS*$")

/**
 * Fraction of the book (0..1) for what was typed: a page number ("45", when
 * pages are counted) or a percentage ("45%", or "45" without pages). Null if
 * it isn't one. A page is aimed at its middle: its start is right on the
 * edge with the page before.
 */
fun parseGoTo(input: String, totalPages: Int?): Double? {
    val m = GO_TO.find(input) ?: return null
    val n = m.groupValues[1].replace(',', '.').toDouble()
    if (m.groupValues[2].isNotEmpty() || totalPages == null) return if (n in 0.0..100.0) n / 100 else null
    if (n != kotlin.math.floor(n) || n < 1 || n > totalPages) return null
    return (n - 0.5) / totalPages
}

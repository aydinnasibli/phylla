// How a book looks standing on a shelf: as wide as it is long, in its cover's
// colour, and always as tall as last time. The same numbers on both phones.
package com.aydinnasibli.phylla.core.library

import com.aydinnasibli.phylla.core.engine.TocEntry
import kotlin.math.abs
import kotlin.math.floor
import kotlin.math.pow

/** The app's ink: text, and the dark half of what can be read on a colour. */
const val INK = 0x14233D

/** A long novel (about 1.2 million characters) is as wide as a spine gets. */
private const val CHARS_PER_POINT = 14_300.0
val SPINE_WIDTH = Range(28.0, 84.0)
/** A spine whose title takes two lines is at least this wide. */
const val SPINE_TWO_LINES = 40.0
/** A book whose length isn't known yet. */
private const val SPINE_UNKNOWN = 40.0
/** Titles longer than this take two lines on a spine. */
private const val LONG_TITLE = 18

private fun round(v: Double) = floor(v + 0.5)

/** The same number for the same text on both phones. */
fun stableHash(s: String): Long {
    var h = 0
    for (ch in s) h = h * 31 + ch.code
    return abs(h.toLong())
}

/** Whether a title is written on two lines. */
fun spineTwoLines(title: String): Boolean = title.length > LONG_TITLE && ' ' in title

/** How wide a book of `chars` characters stands (null: not known yet). */
fun spineWidth(chars: Int?, title: String): Double {
    val w = chars?.let { round(it / CHARS_PER_POINT).coerceIn(SPINE_WIDTH.min, SPINE_WIDTH.max) } ?: SPINE_UNKNOWN
    return if (spineTwoLines(title)) maxOf(w, SPINE_TWO_LINES) else w
}

/** How tall a book stands, from 134 to 168. */
fun spineHeight(key: String): Double = 134.0 + stableHash(key) % 35

/** The size of a spine's title: larger on a wide one. */
fun spineTextSize(width: Double, title: String): Double = when {
    spineTwoLines(title) -> if (width >= 56) 16.0 else 14.0
    width >= 48 -> 19.0
    width >= 36 -> 17.0
    else -> 15.0
}

private fun light(rgb: Int): Double {
    fun c(v: Int): Double {
        val x = v / 255.0
        return if (x <= 0.04045) x / 12.92 else ((x + 0.055) / 1.055).pow(2.4)
    }
    return 0.2126 * c((rgb shr 16) and 255) + 0.7152 * c((rgb shr 8) and 255) + 0.0722 * c(rgb and 255)
}

/** Contrast of two colours, 1 to 21. */
fun contrast(a: Int, b: Int): Double {
    val x = light(a)
    val y = light(b)
    return (maxOf(x, y) + 0.05) / (minOf(x, y) + 0.05)
}

private fun blend(a: Int, b: Int, t: Double): Int {
    fun c(shift: Int): Int {
        val x = (a shr shift) and 255
        val y = (b shr shift) and 255
        return round(x + (y - x) * t).toInt() shl shift
    }
    return c(16) or c(8) or c(0)
}

/** What to write on a colour with: white or ink, whichever reads better. */
fun textOn(rgb: Int): Int = if (contrast(rgb, 0xFFFFFF) >= contrast(rgb, INK)) 0xFFFFFF else INK

/** The bands near a spine's ends: a darker shade, or a lighter one on a nearly black spine. */
fun bandOn(rgb: Int): Int = if (light(rgb) < 0.03) blend(rgb, 0xFFFFFF, 0.2) else blend(rgb, 0, 0.35)

private class ColorGroup(val key: Int) {
    var weight = 0.0
    var n = 0
    var r = 0
    var g = 0
    var b = 0
}

/**
 * The spine's colour from a cover's pixels (0xRRGGBB): the colour most of it
 * has, the livelier the better, made darker when neither white nor ink reads on it.
 */
fun spineColor(pixels: List<Int>): Int? {
    val groups = HashMap<Int, ColorGroup>()
    for (p in pixels) {
        val r = (p shr 16) and 255
        val g = (p shr 8) and 255
        val b = p and 255
        val key = ((r shr 6) shl 4) or ((g shr 6) shl 2) or (b shr 6)
        val x = groups.getOrPut(key) { ColorGroup(key) }
        x.weight += 0.25 + (maxOf(r, g, b) - minOf(r, g, b)) / 255.0
        x.n++
        x.r += r
        x.g += g
        x.b += b
    }
    val best = groups.values.sortedWith(compareBy({ -it.weight }, { it.key })).firstOrNull() ?: return null
    var c = ((best.r / best.n) shl 16) or ((best.g / best.n) shl 8) or (best.b / best.n)
    while (contrast(c, textOn(c)) < 4.5) c = blend(c, 0, 0.08)
    return c
}

/** The library as shelves: what's being read (the last one opened first), then the rest. */
data class ShelfGroups(val reading: List<BookEntry>, val unread: List<BookEntry>, val finished: List<BookEntry>)

fun shelfGroups(books: List<BookEntry>, sort: SortKey): ShelfGroups {
    val sorted = sortBooks(books, sort)
    return ShelfGroups(
        reading = sortBooks(books.filter { matches(it, Filter.Reading) }, SortKey.RECENT),
        unread = sorted.filter { matches(it, Filter.Unread) },
        finished = sorted.filter { matches(it, Filter.Finished) },
    )
}

/** The title of the contents entry a block falls under. */
fun chapterAt(toc: List<TocEntry>?, b: Int): String? {
    var found: String? = null
    for (t in toc ?: return null) {
        if (t.b <= b) found = t.t else break
    }
    return found
}

// Notes and bookmarks on the progress slider: where they are, and the one a
// drag stops at. Pure.
package com.aydinnasibli.phylla.core.reader

import com.aydinnasibli.phylla.core.engine.Position
import com.aydinnasibli.phylla.core.library.HighlightColor
import com.aydinnasibli.phylla.core.library.Kept
import com.aydinnasibli.phylla.core.engine.Manifest
import com.aydinnasibli.phylla.core.library.hasNote
import kotlin.math.abs

/** A note, in its highlight's colour, or (null) a bookmark. */
data class SliderStop(val f: Double, val pos: Position, val color: HighlightColor?)

/** How far into the book each of `kept` is, by id. `load`: exact, reading the chunks it takes (not for the main thread); else as near as can be told at once. */
fun keptFractions(book: BookData, kept: List<Kept>, load: Boolean): Map<String, Double> = kept.associate { k ->
    if (load) runCatching { book.tryLoadChunk(book.chunkOf(k.pos.b)) }
    k.id to book.roughFraction(k.pos)
}

fun sliderStops(kept: List<Kept>, fractions: Map<String, Double>): List<SliderStop> = kept.mapNotNull { k ->
    val f = fractions[k.id] ?: return@mapNotNull null
    when (k) {
        is Kept.Page -> SliderStop(f, k.pos, null)
        is Kept.Passage -> if (hasNote(k.h)) SliderStop(f, k.pos, k.h.color) else null
    }
}

/** The stop nearest `f`, if it's `within` of it. */
fun stopAt(stops: List<SliderStop>, f: Double, within: Double): SliderStop? = stops.minByOrNull { abs(it.f - f) }?.takeIf { abs(it.f - f) <= within }

/** About how far into a book block `b` is, from its manifest alone. */
fun roughFraction(m: Manifest, b: Int): Double {
    val i = m.chunks.indexOfLast { it.block <= b }
    if (i < 0 || m.totalChars <= 0) return 0.0
    val c = m.chunks[i]
    val next = m.chunks.getOrNull(i + 1)
    val inside = (b - c.block).toDouble() / maxOf(1, (next?.block ?: m.totalBlocks) - c.block)
    return ((c.chars + inside * ((next?.chars ?: m.totalChars) - c.chars)) / m.totalChars).coerceIn(0.0, 1.0)
}

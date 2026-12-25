// Page numbers for books far too big to paginate whole. Every chunk has a
// weight: how much page space it takes, worked out by the converter (its
// characters, for books converted before weights existed). One measurement
// per layout, the weight a page holds, taken from the first chunks laid out
// and then kept for good, fixes how many pages every chunk is given: page N
// always means the same place, whatever is laid out at the moment. Inside a
// chunk pages count up one by one; a chunk that turns out to have more pages
// than it was given repeats its last number, one with fewer skips the rest.
// Pure, so it's tested.
package com.aydinnasibli.phylla.core.reader

import com.aydinnasibli.phylla.core.engine.Position
import com.aydinnasibli.phylla.core.engine.jsRound
import kotlin.math.abs
import kotlin.math.ceil
import kotlin.math.floor

/** A chunk laid out: its weight and the pages it took. */
data class Sample(val weight: Double, val pages: Int)

/**
 * The weight a full page holds in a layout, from chunks laid out in it: the
 * median over those with enough in them to tell (not a cover, a title page
 * or a stub of a chapter), or null when none has. `typical` is the weight of
 * a typical chunk of the book.
 *
 * Every chunk starts on a page of its own, so its last page is part empty:
 * half, on average. A chunk of `pages` pages holds about `pages - 0.5` pages
 * of text.
 */
fun measure(samples: List<Sample>, typical: Double): Double? {
    val per = samples
        .filter { it.pages >= 2 && it.weight > 0 && it.weight >= typical / 2 }
        .map { it.weight / (it.pages - 0.5) }
        .sorted()
    if (per.isEmpty()) return null
    val mid = (per.size - 1) / 2.0
    return (per[floor(mid).toInt()] + per[ceil(mid).toInt()]) / 2
}

/** The weight a page holds when no chunk is big enough to measure: whatever the chunks laid out say. */
fun roughMeasure(samples: List<Sample>): Double? {
    var weight = 0.0
    var pages = 0
    for (s in samples) {
        if (s.pages > 0 && s.weight > 0) {
            weight += s.weight
            pages += s.pages
        }
    }
    return if (pages != 0) weight / pages else null
}

/** The median of the chunk weights: what a typical chunk weighs (the last, usually short, left out). */
fun typicalWeight(weights: List<Double>): Double {
    val w = (if (weights.size > 2) weights.subList(0, weights.size - 1) else weights).sorted()
    return if (w.isNotEmpty()) w[w.size / 2] else 0.0
}

/**
 * Chunks to measure a layout on, out of sight: chunks like most of the book
 * (not its first or last, not much smaller than a typical chunk, and with as
 * much weight per character as most, so not mostly a contents list or
 * pictures), spread through it. The weight a page holds is the same for
 * these at every text size; on the chunks around a book's start (a cover, a
 * long contents list) it can be a fifth off at the smallest and largest
 * sizes, and every chunk's last numbers then repeat or are skipped. Empty for
 * a book too small to have any: then the chunks laid out are all there is.
 */
fun typicalChunks(weights: List<Double>, chars: List<Int>, max: Int = 3): List<Int> {
    val n = weights.size
    if (n < 4) return emptyList()
    val typical = typicalWeight(weights)
    fun density(c: Int) = weights[c] / chars[c]
    val middle = ArrayList<Int>()
    for (c in 1 until n - 1) if (chars[c] > 0 && weights[c] >= typical * 0.75) middle.add(c)
    if (middle.isEmpty()) return emptyList()
    val sorted = middle.map { density(it) }.sorted()
    val usual = sorted[sorted.size / 2]
    val like = middle.filter { abs(density(it) / usual - 1) <= 0.15 }
    // The ones nearest a quarter, half and three quarters of the way through.
    val picks = ArrayList<Int>()
    for (k in 1..max) {
        val want = n.toDouble() * k / (max + 1)
        var best = -1
        for (c in like) if (c !in picks && (best < 0 || abs(c - want) < abs(best - want))) best = c
        if (best >= 0) picks.add(best)
    }
    return picks.sorted()
}

/** Where a page is: its chunk, and its index among the chunk's pages; `last`: the book's last page. */
data class PagePlace(val c: Int, val index: Int, val last: Boolean = false)

/** Rounding up, forgiving the last bit of a sum of fractions (3.0000000001 pages are 3). */
private fun up(x: Double): Int = ceil(x - 1e-9).toInt()

/**
 * `weights`: one per chunk converted so far. `perPage`: the weight a page
 * holds (see measure). `estimatedWeight`: the whole book's weight, an
 * estimate while it's still being converted. `joins(c)`: chunk c goes on
 * from the one before on its last page (Chunk.joins) instead of starting a
 * page of its own, as every other chunk does.
 */
class PageNumbers(
    weights: List<Double>,
    val perPage: Double,
    val complete: Boolean,
    estimatedWeight: Double = 0.0,
    joins: (Int) -> Boolean = { false },
) {
    /** Where each chunk starts and ends, in pages from the start of the book (fractions: inside a page). */
    private val starts = DoubleArray(weights.size)
    private val ends = DoubleArray(weights.size)

    /** The last page number there is, or an estimate while the book is still being converted. */
    val total: Int

    /** The last page number that exists now (the end of what's converted). */
    val ready: Int

    init {
        var end = 0.0
        var known = 0.0
        for ((c, w) in weights.withIndex()) {
            val start = if (c > 0 && joins(c)) end else up(end).toDouble()
            end = start + w / perPage
            starts[c] = start
            ends[c] = end
            known += w
        }
        ready = maxOf(1, up(end))
        total = if (complete || known <= 0 || estimatedWeight <= known) ready else maxOf(ready, jsRound(ready * estimatedWeight / known).toInt())
    }

    val chunks: Int get() = starts.size

    /** Number of the first page that starts in chunk `c` (a page belongs to the chunk of its first character). */
    fun first(c: Int): Int = if (c < chunks) up(starts[c]) + 1 else ready + 1

    /** How many pages start in chunk `c` (none, for a short chunk that goes on from the one before on its last page). */
    fun share(c: Int): Int = if (c < chunks) maxOf(0, up(ends[c]) - up(starts[c])) else 0

    /** The number of page `index` of chunk `c` (counted among the pages starting in it), laid out to `pages` pages. */
    fun number(c: Int, index: Int, pages: Int): Int {
        // The book's last page has the last number, whatever the pages before it got.
        if (complete && c == chunks - 1 && index >= pages - 1) return total
        return first(c) + maxOf(0, minOf(index, share(c) - 1))
    }

    /** Where page `n` is; null if that part of the book isn't converted yet. */
    fun find(n: Int): PagePlace? {
        if (chunks == 0) return null
        val last = chunks - 1
        if (n > ready) return if (complete) PagePlace(last, maxOf(0, share(last) - 1), true) else null
        if (complete && n == total) return PagePlace(last, maxOf(0, n - first(last)), true)
        // The last chunk starting at or before page n that has pages of its own.
        var lo = 0
        var hi = last
        while (lo < hi) {
            val mid = (lo + hi + 1) shr 1
            if (first(mid) <= n) lo = mid else hi = mid - 1
        }
        while (lo > 0 && share(lo) == 0) lo--
        return PagePlace(lo, maxOf(0, n - first(lo)))
    }

    /**
     * The page a place `f` (0..1) of the way through chunk `c` is on, as near
     * as can be told without laying the chunk out.
     */
    fun at(c: Int, f: Double): Int {
        if (c >= chunks) return total
        val pos = starts[c] + maxOf(0.0, minOf(1.0, f)) * (ends[c] - starts[c])
        val n = floor(pos + 1e-9).toInt() + 1
        return maxOf(1, minOf(n, if (share(c) > 0) first(c) + share(c) - 1 else n, total))
    }
}

/**
 * The page a place is on, told from its estimate `n` (PageNumbers.at) and
 * from the pages shown, `page` to `last`, which hold `pos` up to `end` (null:
 * to the end of the book). What's on them is on them, whatever the estimate.
 */
fun pageBeside(n: Int, at: Position, pos: Position, end: Position?, page: Int, last: Int): Int {
    fun before(p: Position, q: Position) = p.b < q.b || (p.b == q.b && p.o < q.o)
    return when {
        before(at, pos) -> minOf(n, page)
        end == null || before(at, end) -> maxOf(page, minOf(n, last))
        else -> maxOf(n, last)
    }
}

/**
 * The page at `f` (0..1) along the book, for the slider: the page shown at
 * `here`, the first and last at the ends, pages spread evenly in between. So
 * the slider shows the page you're on, and dragging it starts from there.
 */
fun pageAtFraction(f: Double, here: Double, page: Int, total: Int): Int {
    val n = if (f <= here) {
        if (here > 0) 1 + (page - 1) * f / here else 1.0
    } else if (here < 1) {
        page + (total - page) * (f - here) / (1 - here)
    } else {
        total.toDouble()
    }
    return minOf(total, maxOf(1, jsRound(n).toInt()))
}

// Port of test/pageNumbers.test.ts.
package com.aydinnasibli.phylla.core.reader

import com.aydinnasibli.phylla.core.engine.Position
import com.aydinnasibli.phylla.core.engine.jsRound
import kotlin.math.abs
import kotlin.math.ceil
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNull
import kotlin.test.assertTrue

class PageNumbersTest {
    /** Repeatable pseudo-random numbers in [0, 1), the same sequence as the TypeScript test's (in doubles, as JS rounds the product). */
    private fun random(seed: Long): () -> Double {
        var s = seed.toDouble()
        return {
            s = (s * 1103515245.0 + 12345.0) % 2147483648.0
            s / 2147483648.0
        }
    }

    private class Book(val weights: List<Double>, val pages: List<Int>)

    /**
     * A book of chapters of many lengths (a chunk each, long ones split in
     * pieces), and the pages each chunk really takes when laid out: every chunk
     * starts on a new page, and pages hold `spread` more or less from chunk to
     * chunk (dialogue, headings, pictures).
     */
    private fun book(seed: Long, chapters: Int = 120, perPage: Int = 20, spread: Double = 0.05): Book {
        val r = random(seed)
        val weights = ArrayList<Double>()
        for (k in 0 until chapters) {
            var left = jsRound(perPage * (1 + r() * 14))
            while (left > 0) {
                val take = minOf(left, perPage * 12L)
                weights.add(take.toDouble())
                left -= take
            }
        }
        val pages = weights.map { w -> maxOf(1, ceil(w / (perPage * (1 + (r() * 2 - 1) * spread))).toInt()) }
        return Book(weights, pages)
    }

    private fun ds(vararg xs: Int) = xs.map { it.toDouble() }

    @Test
    fun `takes the median over chunks with enough in them, leaving out covers and stubs`() {
        // 380 lines on 20 pages, 400 on 21, and a cover of 12 lines on one page.
        val per = measure(listOf(Sample(380.0, 20), Sample(12.0, 1), Sample(400.0, 21)), 390.0)!!
        assertEquals((380 / 19.5 + 400 / 20.5) / 2, per, 1e-9)
        assertNull(measure(listOf(Sample(12.0, 1)), 390.0))
        // A chunk far smaller than most (a short preface) says little about a full page.
        assertNull(measure(listOf(Sample(60.0, 3)), 390.0))
        assertEquals(20.0, roughMeasure(listOf(Sample(60.0, 3))))
    }

    @Test
    fun `a typical chunk - the median, without the short last one`() {
        assertEquals(350.0, typicalWeight(ds(300, 10, 400, 350, 5)))
        assertEquals(0.0, typicalWeight(emptyList()))
    }

    @Test
    fun `chunks to measure on - like most of the book and spread through it`() {
        // 20 chunks of 30,000 characters weighing 900 lines each, but for a
        // contents list (0: short lines weigh more a character), a chunk of
        // pictures (9) and a small one (13).
        val chars = MutableList(20) { 30000 }
        val weights = MutableList(20) { 900.0 }
        weights[0] = 2000.0
        weights[9] = 1500.0
        chars[13] = 8000
        weights[13] = 240.0
        assertEquals(listOf(5, 10, 15), typicalChunks(weights, chars))
        // A book of a few chunks has none: the chunks laid out are all there is.
        assertEquals(emptyList(), typicalChunks(ds(900, 900, 300), listOf(30000, 30000, 10000)))
    }

    @Test
    fun `chunks get the pages their weight fills - pages count up one by one inside a chunk`() {
        // 20 lines a page: 390 lines take 20 pages, 400 take 20, 10 take 1.
        val n = PageNumbers(ds(390, 400, 10), 20.0, true)
        assertEquals(listOf(1, 21, 41), listOf(n.first(0), n.first(1), n.first(2)))
        assertEquals(41, n.total)
        assertEquals(1, n.number(0, 0, 20))
        assertEquals(20, n.number(0, 19, 20))
        assertEquals(21, n.number(1, 0, 20))
        // More pages than its share: the last number repeats. Fewer: the rest are skipped.
        assertEquals(20, n.number(0, 20, 21))
        assertEquals(39, n.number(1, 18, 19))
    }

    @Test
    fun `the book's last page has the last number, and going to it lands there`() {
        val n = PageNumbers(ds(390, 400, 100), 20.0, true)
        assertEquals(45, n.total)
        // The last chunk came out a page short: its last page is still 45.
        assertEquals(45, n.number(2, 3, 4))
        assertEquals(43, n.number(2, 2, 4))
        assertEquals(PagePlace(2, 4, true), n.find(45))
        val far = n.find(99)!!
        assertEquals(2, far.c)
        assertTrue(far.last)
    }

    @Test
    fun `go to page N lands on page N wherever it exists - reading on, numbers never go back - the total never changes`() {
        val shares = ArrayList<Double>()
        for (seed in listOf(1L, 7, 42, 99, 123, 555)) {
            val b = book(seed)
            val weights = b.weights
            val pages = b.pages
            // Measured where the book was opened, from the chunks around it.
            for (open in listOf(0, weights.size / 3, weights.size / 2)) {
                val strip = listOf(open - 1, open, open + 1).filter { it >= 0 && it < weights.size }
                val per = measure(strip.map { Sample(weights[it], pages[it]) }, typicalWeight(weights))!!
                val n = PageNumbers(weights, per, true)
                var exact = 0
                var worst = 0
                for (want in 1..n.total) {
                    val at = n.find(want)!!
                    val index = if (at.last) pages[at.c] - 1 else minOf(at.index, pages[at.c] - 1)
                    val got = n.number(at.c, index, pages[at.c])
                    if (got == want) exact++
                    worst = maxOf(worst, abs(got - want))
                }
                // A page that doesn't exist (a number skipped at the end of a chunk) is the only miss, by a page or two.
                shares.add(exact.toDouble() / n.total)
                assertTrue(exact.toDouble() / n.total > 0.93)
                assertTrue(worst <= 3)
                var prev = 0
                for (c in weights.indices) {
                    for (i in 0 until pages[c]) {
                        val got = n.number(c, i, pages[c])
                        assertTrue(got >= prev)
                        prev = got
                    }
                }
                assertEquals(n.total, prev)
            }
        }
        assertTrue(shares.sum() / shares.size > 0.97)
    }

    @Test
    fun `a chapter cut in two for size goes on on the same page - pages belong to the chunk they start in`() {
        // 310 lines and 290 more of one chapter: 30 pages in all, the 16th shared.
        val joined = PageNumbers(ds(310, 290, 100), 20.0, true, 0.0) { it == 1 }
        assertEquals(listOf(1, 16, 17, 14, 31), listOf(joined.first(0), joined.share(0), joined.first(1), joined.share(1), joined.first(2)))
        assertEquals(35, joined.total)
        assertEquals(PagePlace(1, 0), joined.find(17))
        // Apart, the first chunk's last page would be part empty: a page more.
        assertEquals(32, PageNumbers(ds(310, 290, 100), 20.0, true).first(2))
        // A place early in the second chunk is on the page they share.
        assertEquals(16, joined.at(1, 0.0))
    }

    @Test
    fun `a short chunk going on from the one before can have no page of its own`() {
        val n = PageNumbers(ds(310, 5, 200), 20.0, true, 0.0) { it == 1 }
        assertEquals(0, n.share(1))
        assertEquals(PagePlace(0, 15), n.find(16))
        assertEquals(PagePlace(2, 0), n.find(17))
        assertEquals(16, n.at(1, 0.5))
    }

    @Test
    fun `while converting - the total is an estimate, and pages not converted yet are not found`() {
        // Two chunks of an estimated ten converted.
        val n = PageNumbers(ds(400, 400), 20.0, false, 4000.0)
        assertEquals(40, n.ready)
        assertEquals(200, n.total)
        assertEquals(PagePlace(1, 19), n.find(40))
        assertNull(n.find(41))
        // Numbers of what's converted don't depend on the estimate.
        assertEquals(PagePlace(1, 19), PageNumbers(ds(400, 400, 400), 20.0, false, 5000.0).find(40))
    }

    @Test
    fun `a place inside a chunk, before it is laid out - its share of the chunk`() {
        val n = PageNumbers(ds(400, 400), 20.0, true)
        assertEquals(21, n.at(1, 0.0))
        assertEquals(31, n.at(1, 0.5))
        assertEquals(40, n.at(1, 1.0))
    }

    @Test
    fun `the slider shows the page you are on, and the first and last at its ends`() {
        // Page 23 of 5698 at 0.3% (the front pages hold less text than most).
        val (a, m, z) = listOf(Position(1, 5), Position(2, 0), Position(2, 40))
        assertEquals(7, pageBeside(8, m, a, z, 7, 7))
        assertEquals(7, pageBeside(7, z, a, z, 7, 7))
        assertEquals(9, pageBeside(9, z, a, z, 7, 7))
        assertEquals(7, pageBeside(9, a, m, z, 7, 7))
        assertEquals(4, pageBeside(4, a, m, z, 7, 7))
        assertEquals(8, pageBeside(8, m, a, z, 7, 8))
        assertEquals(7, pageBeside(5, z, a, null, 7, 7))
        assertEquals(23, pageAtFraction(0.003, 0.003, 23, 5698))
        assertEquals(24, pageAtFraction(0.0031, 0.003, 23, 5698))
        assertEquals(12, pageAtFraction(0.0015, 0.003, 23, 5698))
        assertEquals(1, pageAtFraction(0.0, 0.003, 23, 5698))
        assertEquals(5698, pageAtFraction(1.0, 0.003, 23, 5698))
        assertEquals(51, pageAtFraction(0.5, 0.0, 1, 100))
        assertEquals(51, pageAtFraction(0.5, 1.0, 100, 100))
    }
}

// Ports of the search part of test/features.test.ts, and test/searchDamaged.test.ts.
package com.aydinnasibli.phylla.core.reader

import com.aydinnasibli.phylla.core.engine.BOLD
import com.aydinnasibli.phylla.core.engine.BlockKind
import com.aydinnasibli.phylla.core.engine.fold
import com.aydinnasibli.phylla.core.engine.jsTrim
import java.io.FileNotFoundException
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertTrue

class SearchTest {
    private val block = p("Ёлка и елка. ", listOf("Ёлки", BOLD), " зелёные")

    @Test
    fun `finds the right place after a Turkish dotted capital I`() {
        val text = "İstanbul and İzmir are big cities"
        assertEquals(text.length, fold(text).length)
        val hits = ArrayList<Hit>()
        findInBlock(p(text), 0, fold("izmir"), hits, 10)
        assertEquals(1, hits.size)
        assertEquals(text.indexOf("İzmir"), hits[0].o)
        assertEquals("İzmir", hits[0].match)
    }

    @Test
    fun `finds words split across style runs (a bold first letter)`() {
        val hits = ArrayList<Hit>()
        findInBlock(p(listOf("T", BOLD), "he whale surfaced."), 0, fold("the whale"), hits, 10)
        assertEquals(listOf("The whale"), hits.map { it.match })
    }

    @Test
    fun `folds case and yo without changing offsets`() {
        assertEquals("елка", fold("ЁлКа"))
        assertEquals(4, fold("ЁлКа").length)
    }

    @Test
    fun `finds every match across styled runs, with offsets into the block`() {
        val hits = ArrayList<Hit>()
        findInBlock(block, 7, fold("ёлк"), hits, 100)
        assertEquals(listOf(Triple(7, 0, "Ёлк"), Triple(7, 7, "елк"), Triple(7, 13, "Ёлк")), hits.map { Triple(it.b, it.o, it.match) })
        assertEquals("Ёлка и ", hits[1].before)
    }

    @Test
    fun `Turkish - dotted and dotless i, capitals or not, all match - accents make no difference`() {
        fun hits(text: String, query: String): List<String> {
            val out = ArrayList<Hit>()
            findInBlock(p(text), 0, fold(jsTrim(query)), out, 100)
            return out.map { it.match }
        }
        assertEquals(listOf("Işık", "ışık"), hits("Işık yandı. Odada ışık vardı.", "ışık"))
        assertEquals(listOf("IŞIK"), hits("IŞIK", "ışık"))
        assertEquals(listOf("ışık"), hits("Odada ışık vardı.", "Işık"))
        assertEquals(listOf("İstanbul", "istanbul"), hits("İstanbul ve istanbul", "istanbul"))
        // "ILIK" (typed without Turkish letters) finds "ılık" and the heading "ILIK".
        assertEquals(listOf("ILIK", "ılık"), hits("ILIK bir rüzgâr; ılık su.", "ILIK"))
        assertEquals(listOf("Kırmızı güneş"), hits("Kırmızı güneş", "kirmizi gunes"))
    }

    @Test
    fun `respects the hit limit`() {
        val hits = ArrayList<Hit>()
        findInBlock(block, 0, "л", hits, 2)
        assertEquals(2, hits.size)
    }

    @Test
    fun `pictures have no text to find`() {
        val hits = ArrayList<Hit>()
        findInBlock(com.aydinnasibli.phylla.core.engine.Block(BlockKind.IMG, s = "a.png"), 0, "a.png", hits, 10)
        assertTrue(hits.isEmpty())
    }

    // Search goes on past a damaged chunk file instead of stopping (with the
    // search sheet spinning forever).
    @Test
    fun `finds hits after a damaged chunk and finishes`() {
        val files = mapOf(
            0 to """{"b":[{"k":"p","r":["The whale surfaced."]}]}""",
            1 to """{"b": [{"k": "p", "r": ["trunc""", // cut off mid-write
            2 to "null",
            3 to """{"b":[{"k":"p","r":["Another whale."]}]}""",
        )
        var done: SearchProgress? = null
        searchChunks(5, { it * 10 }, { files[it] ?: throw FileNotFoundException("missing") }, "whale", { if (it.finished) done = it })
        assertEquals(listOf(0, 30), done!!.hits.map { it.b })
    }

    @Test
    fun `hits from chunks searched side by side come in book order, capped`() {
        val chunk = """{"b":[{"k":"p","r":["a whale, a whale"]},{"k":"p","r":["no"]},{"k":"p","r":["whale"]}]}"""
        var done: SearchProgress? = null
        searchChunks(200, { it * 3 }, { chunk }, "whale", { if (it.finished) done = it })
        val hits = done!!.hits
        assertEquals(600, hits.size)
        assertEquals((0 until 200).flatMap { listOf(it * 3, it * 3, it * 3 + 2) }, hits.map { it.b })
        assertEquals(listOf(2, 11), hits.take(2).map { it.o })
        searchChunks(600, { it * 3 }, { chunk }, "whale", { if (it.finished) done = it })
        assertEquals(MAX_HITS, done!!.hits.size)
        assertEquals(333 * 3, done!!.hits.last().b)
    }

    @Test
    fun `a query under two characters finds nothing, at once`() {
        val seen = ArrayList<SearchProgress>()
        searchChunks(3, { it }, { error("not read") }, " a ", { seen.add(it) })
        assertEquals(listOf(SearchProgress(emptyList(), 1.0, true)), seen)
    }
}

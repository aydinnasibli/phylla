// Marks found again on another conversion of their book (Remap.kt): by their
// text and the text around them, near where they were, then anywhere; never
// dropped.
package com.aydinnasibli.phylla.core.library

import com.aydinnasibli.phylla.core.engine.Block
import com.aydinnasibli.phylla.core.engine.BlockKind
import com.aydinnasibli.phylla.core.engine.ChunkStart
import com.aydinnasibli.phylla.core.engine.Run
import com.aydinnasibli.phylla.core.engine.blockLength
import org.junit.jupiter.api.Test
import java.text.Normalizer
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertTrue

private fun nfd(s: String) = Normalizer.normalize(s, Normalizer.Form.NFD)

/** A conversion of these paragraphs, `per` blocks to a chunk. */
private class TestConversion(paras: List<String>, per: Int = 3) : Conversion {
    val blocks = paras.map { if (it == "<img>") Block(BlockKind.IMG, s = "a.png") else Block(BlockKind.P, r = listOf(Run(it))) }
    override val chunks: List<ChunkStart>
    override val totalBlocks = blocks.size
    override val totalChars: Int
    var reads = 0

    init {
        val cs = ArrayList<ChunkStart>()
        var chars = 0
        for (i in blocks.indices) {
            if (i % per == 0) cs.add(ChunkStart(i, chars))
            chars += blockLength(blocks[i])
        }
        chunks = cs
        totalChars = chars
    }

    override fun read(chunk: Int): List<Block> {
        reads++
        return blocks.subList(chunks[chunk].block, if (chunk + 1 < chunks.size) chunks[chunk + 1].block else blocks.size)
    }

    fun text(b: Int, s: Int, e: Int) = blocks[b].r!![0].text.substring(s, e)
}

private fun filler(n: Int) = List(n) { "Filler paragraph $it where the sea was calm and the night was long." }

private fun hl(id: String, b: Int, s: Int, e: Int, text: String, note: String? = null) = Highlight(id, b, s, e, HighlightColor.YELLOW, text, note)

class RemapTest {
    @Test
    fun `a highlight lands on the same words when blocks were added and dropped before it`() {
        val story = "He kissed her on the cheek and the night went on."
        val old = TestConversion(filler(30) + story + filler(30))
        // The new conversion drops 10 paragraphs of hidden text and adds a contents page.
        val neu = TestConversion(listOf("Contents", "Chapter One") + filler(20) + story + filler(30))
        val s = story.indexOf("the cheek")
        val anchors = anchorsOn(old, listOf(Mark("h", 30, s, end = s + 3, text = "the")))
        val at = locate(neu, anchors).getValue("h")
        assertEquals(listOf(true, 22, s, 22, s + 3), listOf(at.found, at.b, at.o, at.endB, at.endO))
        // "the" is everywhere: the words around it decided which one.
        val h = placeHighlight(hl("h", 30, s, s + 3, "the", "mine"), at, neu).single()
        assertEquals(hl("h", 22, s, s + 3, "the", "mine"), h)
    }

    @Test
    fun `a highlight split across two paragraphs by the new conversion becomes two, the note staying with the first`() {
        val old = TestConversion(filler(5) + "Alpha beta. Gamma delta." + filler(5))
        val neu = TestConversion(filler(5) + "Alpha beta." + "Gamma delta." + filler(5))
        val anchors = anchorsOn(old, listOf(Mark("h", 5, 6, end = 17, text = "beta. Gamma")))
        val at = locate(neu, anchors).getValue("h")
        val parts = placeHighlight(hl("h", 5, 6, 17, "beta. Gamma", "n"), at, neu)
        // The second piece's id is the same however often it is placed.
        assertEquals(listOf(hl("h", 5, 6, 11, "beta.", "n"), hl("h~1", 6, 0, 5, "Gamma")), parts)
    }

    @Test
    fun `decomposed letters, soft hyphens and spacing don't stop a mark from being found`() {
        val old = TestConversion(filler(4) + nfd("Kuşlar  ve ağaç­lar.") + filler(4))
        val neu = TestConversion(filler(4) + "Kuşlar ve ağaçlar." + filler(4))
        val t = old.blocks[4].r!![0].text
        val s = t.indexOf(nfd("ağa"))
        val anchors = anchorsOn(old, listOf(Mark("h", 4, s, end = t.length - 1, text = t.substring(s, t.length - 1))))
        val at = locate(neu, anchors).getValue("h")
        assertTrue(at.found)
        assertEquals("ağaçlar", neu.text(at.b, at.o, at.endO))
    }

    @Test
    fun `the reading place and a bookmark are found by the text from where they are`() {
        val line = "The storm came at dawn, and the masts broke one by one."
        val old = TestConversion(filler(40) + line + filler(40))
        val neu = TestConversion(filler(10) + line + filler(40))
        val anchors = anchorsOn(old, listOf(Mark("place", 40, 4)))
        assertTrue(anchors.getValue("place").text.startsWith("storm came at dawn"))
        val at = locate(neu, anchors).getValue("place")
        assertEquals(listOf(10, 4, true), listOf(at.b, at.o, at.found))
    }

    @Test
    fun `text that changed case or punctuation is still found, loosely`() {
        val old = TestConversion(filler(8) + "CHAPTER ONE — The Beginning" + filler(8))
        val neu = TestConversion(filler(8) + "Chapter One: the beginning" + filler(8))
        val anchors = anchorsOn(old, listOf(Mark("h", 8, 0, end = 27, text = "CHAPTER ONE — The Beginning")))
        val at = locate(neu, anchors).getValue("h")
        assertEquals(listOf(true, 8, 0, 26), listOf(at.found, at.b, at.o, at.endO))
    }

    @Test
    fun `a mark whose text is gone stays at the best estimate - never dropped`() {
        val old = TestConversion(filler(20) + "A sentence the new version no longer has." + filler(20))
        val neu = TestConversion(filler(20) + filler(20))
        val anchors = anchorsOn(old, listOf(Mark("h", 20, 2, end = 10, text = "sentence")))
        val at = locate(neu, anchors).getValue("h")
        assertFalse(at.found)
        assertTrue(at.b in 18..21)
        val h = placeHighlight(hl("h", 20, 2, 10, "sentence"), at, neu).first()
        assertTrue(h.e > h.s)
    }

    @Test
    fun `without the old conversion (a backup), its block number is the estimate and the saved text finds it`() {
        val neu = TestConversion(filler(3) + "Call me Ishmael." + filler(30) + "Call me Ishmael." + filler(3))
        val anchors = anchorsOn(
            null,
            listOf(
                Mark("early", 2, 0, end = 4, text = "Call"),
                Mark("late", 35, 0, end = 4, text = "Call"),
                Mark("bm", 34, 0, fallback = "Call me Ishmael."),
            ),
        )
        val at = locate(neu, anchors)
        assertEquals(listOf(true, 3, 0), at.getValue("early").let { listOf(it.found, it.b, it.o) })
        assertEquals(listOf(true, 34, 0), at.getValue("late").let { listOf(it.found, it.b, it.o) })
        assertEquals(listOf(true, 34), at.getValue("bm").let { listOf(it.found, it.b) })
    }

    @Test
    fun `reads a chunk at a time between pauses`() {
        // 64 chunks that all changed a little (quotes): nothing is found exactly, the whole book is gone through twice.
        fun p(i: Int) = "Paragraf $i. Kuşlar uçtu, ağaçlar sallandı; gün ışığı İstanbul’un üzerine düştü ve şehir uyandı, ${i * 7}. ".repeat(3)
        val paras = List(64 * 20) { p(it) }
        val old = TestConversion(paras, 20)
        val neu = TestConversion(paras.map { it.replace("’", "'").replace(";", ",") }, 20)
        val marks = List(40) { k -> Mark("h$k", k * 31, 10, end = 40, text = paras[k * 31].substring(10, 40)) }
        val anchors = anchorsOn(old, marks)
        var most = 0
        locate(neu, anchors) {
            most = maxOf(most, neu.reads)
            neu.reads = 0
        }
        assertTrue(most <= 1, "$most")
    }

    @Test
    fun `a moved bookmark's snippet is the new conversion's text where it is now`() {
        // The old conversion read a windows-1254 book as windows-1252: Turkish letters came out as U+FFFD.
        val garbled = "Onları birbirinden ay�rm�yordu, dedi yaşlı adam, ve kapıyı kapattı."
        val right = "Onları birbirinden ayırmıyordu, dedi yaşlı adam, ve kapıyı kapattı."
        val old = TestConversion(filler(10) + garbled + filler(10))
        val neu = TestConversion(filler(10) + right + filler(10))
        val bookmarks = listOf(Bookmark("bm", 10, 21, snippetAt(garbled, 21), createdAt = 1))
        assertTrue(bookmarks[0].snippet.startsWith("ay�rm"))
        val set = ownMarks(old, Annotations(emptyList(), bookmarks), null)
        val moved = moveMarks(set, neu)
        val bm = moved.bookmarks.getValue("bm")
        assertEquals(10, bm.b)
        assertEquals(snippetAt(right, bm.o), bm.snippet)
        assertTrue(bm.snippet.contains("ayırmıyordu"))
        // And so it is saved: the book's bookmark gets the new snippet with its new place.
        val after = withMoved(Annotations(emptyList(), bookmarks), set, moved)
        assertEquals(bm.snippet, after.bookmarks[0].snippet)
    }

    @Test
    fun `snippets start at a word and are at most 140 characters, spaces collapsed`() {
        val t = "The  sea was calm\nand the night " + "was long ".repeat(30)
        assertEquals(snippetAt(t, 5), snippetAt(t, 6))
        assertTrue(snippetAt(t, 6).startsWith("sea was calm and the night"))
        assertTrue(snippetAt(t, 0).length <= 140)
    }

    @Test
    fun `compares text composed, without soft hyphens, with spaces collapsed`() {
        assertEquals("ab c d", comparable("  a­b   c\n\nd  "))
        assertEquals("kuş", comparable(nfd("kuş")))
        assertEquals("istanbulda", comparable("İSTANBUL’da!", true))
    }
}

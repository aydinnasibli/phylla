// Port of test/selection.test.ts.
package com.aydinnasibli.phylla.core.reader

import com.aydinnasibli.phylla.core.library.Ranged
import com.aydinnasibli.phylla.core.library.cutRange
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNotEquals
import kotlin.test.assertNull

private const val TEXT = "The quick brown fox jumps over the lazy dog"

/** A highlight as cutRange sees one. */
private data class Piece(
    override val id: String,
    override val b: Int,
    override val s: Int,
    override val e: Int,
    override val text: String,
    override val note: String? = null,
) : Ranged<Piece> {
    override fun withRange(id: String, s: Int, e: Int, text: String, note: String?) = copy(id = id, s = s, e = e, text = text, note = note)
}

class HighlightRangesTest {
    private fun h(id: String, s: Int, e: Int, b: Int = 0) = Piece(id, b, s, e, TEXT.substring(s, e))
    private var n = 0
    private val id = { "new${++n}" }

    @Test
    fun `highlighting one word inside a paragraph highlight splits it instead of deleting it`() {
        val whole = h("p", 0, TEXT.length)
        val fs = TEXT.indexOf("fox")
        val out = cutRange(listOf(whole), 0, fs, fs + 3, id)
        // The pieces left don't keep the spaces at their cut ends.
        assertEquals(listOf("The quick brown", "jumps over the lazy dog"), out.map { it.text })
        assertEquals("p", out[0].id)
        assertNotEquals("p", out[1].id)
    }

    @Test
    fun `a note stays with one piece when its highlight is split`() {
        val fs = TEXT.indexOf("fox")
        val out = cutRange(listOf(h("p", 0, TEXT.length).copy(note = "Aesop?")), 0, fs, fs + 3, id)
        assertEquals(listOf("Aesop?", null), out.map { it.note })
    }

    @Test
    fun `trims overlapping edges, drops covered highlights, leaves others alone`() {
        val list = listOf(h("a", 0, 9), h("b", 10, 15), h("c", 16, 25), h("other-block", 0, 5, 1))
        val out = cutRange(list, 0, 4, 20, id)
        assertEquals(
            listOf(listOf("a", 0, 3, "The"), listOf("c", 20, 25, "jumps"), listOf("other-block", 0, 5, "The q")),
            out.map { listOf(it.id, it.s, it.e, it.text) },
        )
    }
}

class SelectionTest {
    private val texts = mapOf(0 to "The quick brown fox", 1 to null, 2 to "jumps over the lazy dog")
    private val textOf: TextOf = { texts[it] }

    private fun at(b: Int, o: Int) = TextPoint(b, o)

    @Test
    fun `drag - widens to whole words, in either direction`() {
        // From inside "quick" to inside "brown".
        assertEquals(listOf(BlockSpan(0, 4, 15)), dragRanges(at(0, 6), at(0, 11), textOf))
        assertEquals(listOf(BlockSpan(0, 4, 15)), dragRanges(at(0, 11), at(0, 6), textOf))
    }

    @Test
    fun `drag - a tap-sized drag on one word highlights that word`() {
        assertEquals(listOf(BlockSpan(0, 16, 19)), dragRanges(at(0, 17), at(0, 17), textOf))
    }

    @Test
    fun `drag - spans paragraphs and skips images`() {
        assertEquals(listOf(BlockSpan(0, 16, 19), BlockSpan(2, 0, 5)), dragRanges(at(0, 17), at(2, 2), textOf))
    }

    @Test
    fun `drag - never starts or ends on a space`() {
        assertEquals(emptyList(), dragRanges(at(0, 3), at(0, 3), textOf))
        assertEquals(listOf(BlockSpan(0, 4, 9)), dragRanges(at(0, 3), at(0, 5), textOf))
    }

    @Test
    fun `a long-press selects the word under the finger`() {
        val sel = selectBetween(at(0, 6), at(0, 6), textOf)!!
        assertEquals("quick", selectionText(sel, textOf))
    }

    @Test
    fun `dragging a handle across paragraphs (and past the other one) keeps whole words in order`() {
        // The end handle dragged into the next paragraph...
        var sel = selectBetween(at(0, 4), at(2, 7), textOf)!!
        assertEquals("quick brown fox\njumps over", selectionText(sel, textOf))
        // ...then the start handle dragged past it: the selection turns around.
        sel = selectBetween(sel.z, at(2, 20), textOf)!!
        assertEquals("over the lazy dog", selectionText(sel, textOf))
        assertEquals(listOf(BlockSpan(2, 6, 23)), selectionRanges(sel, textOf))
    }

    @Test
    fun `only spaces is no selection`() {
        assertNull(selectBetween(at(0, 3), at(0, 3), textOf))
    }

    @Test
    fun `copying takes exactly the characters selected, not the whole words`() {
        // From inside "quick" to inside "brown" (the last character is included).
        assertEquals("ick br", exactText(TextSel(at(0, 6), at(0, 11)), textOf))
        assertEquals("quick brown", selectionText(TextSel(at(0, 6), at(0, 11)), textOf))
    }

    @Test
    fun `copying across paragraphs, past a picture, either way round`() {
        assertEquals("fox\njumps", exactText(TextSel(at(0, 16), at(2, 4)), textOf))
        assertEquals("fox\njumps", exactText(TextSel(at(2, 4), at(0, 16)), textOf))
        // Up to the end of a paragraph (a selection ending at the start of the next).
        assertEquals("fox", exactText(TextSel(at(0, 16), at(0, Int.MAX_VALUE)), textOf))
    }
}

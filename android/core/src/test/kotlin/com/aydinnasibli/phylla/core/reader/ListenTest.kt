package com.aydinnasibli.phylla.core.reader

import com.aydinnasibli.phylla.core.engine.Block
import com.aydinnasibli.phylla.core.engine.BlockKind
import com.aydinnasibli.phylla.core.engine.LINK
import com.aydinnasibli.phylla.core.engine.Position
import com.aydinnasibli.phylla.core.engine.Run
import com.aydinnasibli.phylla.core.engine.SUP
import com.aydinnasibli.phylla.core.engine.blockText
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertTrue

class ListenTest {
    private val blocks = listOf(
        Block(BlockKind.H, listOf(Run("Chapter 1")), l = 1),
        Block(BlockKind.P, listOf(Run("Mr. Bennet sat down."), Run("12", SUP or LINK, "n12"), Run(" He was “very” tired. "))),
        Block(BlockKind.IMG, s = "x"),
        Block(BlockKind.P, listOf(Run("* * *"))),
        Block(BlockKind.P, listOf(Run("The end"))),
    )
    private val script = ListenScript({ blocks.getOrNull(it) }, { blocks.size })

    @Test
    fun `says sentences without note marks`() {
        val said = generateSequence(script.from(Position(0, 0))) { script.after(it) }.toList()
        assertEquals(listOf("Chapter 1", "Mr. Bennet sat down.", "He was “very” tired.", "The end"), said.map { it.text })
        // A piece's place is its place in the book's own text.
        for (p in said) assertEquals(p.text, blockText(blocks[p.b]).substring(p.s, p.e))
    }

    @Test
    fun `starts mid sentence and goes back`() {
        assertEquals(SpokenPiece(1, 11, 20, "sat down."), script.from(Position(1, 11)))
        val last = script.from(Position(2, 0))!!
        assertEquals("The end", last.text)
        assertEquals("He was “very” tired.", script.before(last)?.text)
        assertEquals("Chapter 1", script.before(script.from(Position(0, 0))!!)?.text)
    }

    @Test
    fun `cuts long sentences`() {
        val long = "word, ".repeat(300)
        val ranges = spokenRanges(long)
        assertTrue(ranges.size > 2)
        assertTrue(ranges.all { it.count() <= 600 })
        assertEquals(long.length - 2, ranges.last().last)
    }
}

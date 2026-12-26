// Books on the shelves: their size, colour and which shelf they stand on.
package com.aydinnasibli.phylla.core.library

import org.junit.jupiter.api.Test
import kotlin.test.assertEquals
import kotlin.test.assertNull
import kotlin.test.assertTrue

class SpineTest {
    @Test
    fun `longer books are wider, within bounds`() {
        assertEquals(28.0, spineWidth(1_000, "Alice"))
        assertEquals(50.0, spineWidth(715_000, "Emma"))
        assertEquals(84.0, spineWidth(9_000_000, "Moby-Dick"))
        assertEquals(40.0, spineWidth(null, "Emma"))
        assertEquals(40.0, spineWidth(1_000, "The Hound of the Baskervilles"))
    }

    @Test
    fun `a book is always as tall as last time`() {
        // The same numbers as on the other phone.
        assertEquals(1_176_934_002, stableHash("Frankenstein"))
        assertEquals(161.0, spineHeight("Frankenstein"))
        for (i in 0 until 200) assertTrue(spineHeight("book$i") in 134.0..168.0)
    }

    @Test
    fun `the cover's main lively colour is used, and text reads on it`() {
        assertNull(spineColor(emptyList()))
        assertEquals(0x1B4F8F, spineColor(List(6) { 0x1B4F8F } + List(9) { 0xFFFFFF }))
        for (c in listOf(0x808080, 0xE0703A, 0x5C8FD0, 0xFFFFFF, 0, 0x8A8A20)) {
            val s = spineColor(listOf(c))!!
            assertTrue(contrast(s, textOn(s)) >= 4.5)
        }
        assertEquals(INK, textOn(0xF0AFC0))
        assertEquals(0x333333, bandOn(0))
        assertEquals(0x414141, bandOn(0x646464))
    }

    @Test
    fun `books stand on the shelf they belong to`() {
        val books = listOf(
            testBook("new"), testBook("b", i = 1).copy(percent = 0.2), testBook("done").copy(percent = 0.4, finished = true), testBook("a", i = 2).copy(percent = 0.1),
        )
        val g = shelfGroups(books, SortKey.RECENT)
        assertEquals(listOf("a", "b"), g.reading.map { it.id })
        assertEquals(listOf("new"), g.unread.map { it.id })
        assertEquals(listOf("done"), g.finished.map { it.id })
    }

    @Test
    fun `the reader's bars are cream or olive, and tinted pages keep theirs`() {
        assertEquals("#FBF4E2", THEMES.getValue(ThemeName.LIGHT).bars.chrome)
        assertEquals("#1D1F16", THEMES.getValue(ThemeName.BLACK).bars.chrome)
        assertEquals(THEMES.getValue(ThemeName.SEPIA), THEMES.getValue(ThemeName.SEPIA).bars)
        val mine = customTheme("#E6EEF7", "#000000")
        assertEquals(mine.chrome, mine.bars.chrome)
        assertEquals("#2F6B3F", mine.bars.accent)
    }
}

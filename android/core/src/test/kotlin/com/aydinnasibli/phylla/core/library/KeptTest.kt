package com.aydinnasibli.phylla.core.library

import com.aydinnasibli.phylla.core.engine.Position
import com.aydinnasibli.phylla.core.reader.SliderStop
import com.aydinnasibli.phylla.core.reader.sliderStops
import com.aydinnasibli.phylla.core.reader.stopAt
import org.junit.jupiter.api.Test
import kotlin.test.assertEquals
import kotlin.test.assertNull

class KeptTest {
    private val a = Annotations(
        highlights = listOf(
            Highlight("plain", 1, 0, 4, HighlightColor.YELLOW, "text"),
            Highlight("noted", 3, 5, 9, HighlightColor.BLUE, "text", note = "why?"),
            Highlight("blank", 4, 0, 4, HighlightColor.PINK, "text", note = " "),
        ),
        bookmarks = listOf(Bookmark("page", 3, 2, "snippet", name = "The storm"), Bookmark("last", 9, 0, "snippet", name = "")),
    )

    @Test
    fun `lists what was kept in the book's order`() {
        assertEquals(listOf("plain", "page", "noted", "blank", "last"), keptIn(a).map { it.id })
        assertEquals(listOf("noted"), keptIn(a, KeptFilter.NOTES).map { it.id })
        assertEquals(listOf("page", "last"), keptIn(a, KeptFilter.BOOKMARKS).map { it.id })
        assertEquals(listOf("The storm", null), a.bookmarks.map { it.title })
        assertEquals(2, keptBefore(keptIn(a), Position(3, 5)))
        val n = keptCount(a)
        assertEquals(KeptCount(1, 2, 2), n)
        assertEquals(listOf(5, 1, 2), KeptFilter.entries.map(n::of))
        assertEquals("1 note, 2 highlights, 2 bookmarks", n.line)
        assertEquals("1 bookmark", KeptCount(0, 0, 1).line)
    }

    @Test
    fun `the slider stops at notes and bookmarks`() {
        val stops = sliderStops(keptIn(a), mapOf("plain" to 0.1, "page" to 0.30, "noted" to 0.32, "blank" to 0.4))
        assertEquals(listOf(SliderStop(0.30, Position(3, 2), null), SliderStop(0.32, Position(3, 5), HighlightColor.BLUE)), stops)
        assertEquals(0.32, stopAt(stops, 0.33, 0.015)?.f)
        assertEquals(0.30, stopAt(stops, 0.29, 0.015)?.f)
        assertNull(stopAt(stops, 0.4, 0.015))
    }
}

package com.aydinnasibli.phylla.core.library

import org.junit.jupiter.api.Test
import java.time.LocalDate
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertTrue

class ExportNotesTest {
    @Test
    fun `books, chapters, quotes and notes`() {
        val md = notesMarkdown(
            listOf(
                ExportBook(
                    "Moby-Dick",
                    "Herman Melville",
                    listOf(
                        ExportHighlight("Call me Ishmael.", chapter = "Loomings", color = "yellow"),
                        ExportHighlight("Whenever I find myself\ngrowing grim", note = "Same.", chapter = "Loomings", color = "green"),
                        ExportHighlight("The Carpet-Bag", chapter = "The Carpet-Bag", color = "blue"),
                    ),
                ),
                ExportBook("Empty", "", emptyList()),
            ),
            LocalDate.of(2026, 10, 23),
        )
        assertTrue(md.contains("## Moby-Dick — Herman Melville"))
        assertEquals(1, Regex("### Loomings").findAll(md).count())
        assertTrue(md.contains("> Call me Ishmael."))
        assertTrue(md.contains("> Whenever I find myself\n> growing grim"))
        assertTrue(md.contains("**Note:** Same."))
        assertFalse(md.contains("Empty"))
    }

    @Test
    fun `file names`() {
        assertEquals("War and Peace Vol 1 2.md", exportFileName("War and Peace: Vol 1/2"))
        assertEquals("Highlights.md", exportFileName("   "))
    }
}

package com.aydinnasibli.phylla.core.library

import java.io.File
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertTrue

private const val SMALL = "#Start here\t2,1,99\n1\tEmma\tJane Austen\ten\n2\tLes Misérables\tVictor Hugo\tfr\n" +
    "3\tThe Life of Emma Hamilton\tSomebody Else\ten\n1984\tA Numbered Book\tNo One\ten"

class CatalogTest {
    private val c = Catalog(SMALL)

    private fun ids(q: String) = c.search(q).map { it.id }

    @Test
    fun `shelves keep their order and leave out unknown books`() {
        assertEquals(4, c.size)
        assertEquals(listOf("Start here"), c.shelves.map { it.name })
        assertEquals(listOf(2, 1), c.shelves[0].books.map { it.id })
        assertEquals("Les Misérables", c.shelves[0].books[0].title)
    }

    @Test
    fun `search ignores accents and case and takes words in any order`() {
        assertEquals(listOf(2), ids("MISERABLES"))
        assertEquals(listOf(2), ids("hugo les"))
        assertEquals(listOf(1, 3), ids("emma"))
        assertEquals(listOf(3), ids("life emma"))
        assertTrue(ids("emma hugo").isEmpty())
        assertTrue(ids("  ").isEmpty())
    }

    @Test
    fun `whole words come before parts of words`() {
        val poe = Catalog("1\tPoems\tJohn Keats\ten\n2\tA Book of Poetry\tNo One\ten\n3\tThe Raven\tEdgar Allan Poe\ten\n4\tPoe's Life\tNo One\ten")
        assertEquals(listOf(4, 3, 1, 2), poe.search("poe").map { it.id })
    }

    /** The number and the language of a book aren't text people search. */
    @Test
    fun `search looks only at title and author`() {
        assertTrue(ids("1984").isEmpty())
        assertTrue(ids("fr").isEmpty())
    }

    @Test
    fun `the bundled catalog reads`() {
        val file = generateSequence(File("").absoluteFile) { it.parentFile }.map { File(it, "shared/assets/catalog/gutenberg.bin") }.first { it.exists() }
        val full = Catalog.read(file.inputStream())
        assertTrue(full.size > 50_000)
        assertTrue(full.shelves.size >= 8 && full.shelves.all { it.books.size >= 8 })
        assertEquals(1342, full.search("pride and prejudice").first().id)
        assertEquals("Jane Austen", full.search("austen").first().author)
        assertEquals("Edgar Allan Poe", full.search("poe").first().author)
    }
}

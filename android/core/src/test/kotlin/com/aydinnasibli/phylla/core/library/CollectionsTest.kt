// Sorting the library: by title or author as the phone's language sorts them, ignoring case; books
// without an author last.
package com.aydinnasibli.phylla.core.library

import org.junit.jupiter.api.Test
import org.junit.jupiter.api.io.TempDir
import java.io.File
import kotlin.test.assertEquals

fun testBook(title: String, author: String = "", i: Long = 0) =
    BookEntry(id = title, title = title, author = author, fileName = "", sourceName = "", size = 0, addedAt = i, openedAt = i, status = BookStatus.READY, progress = 1.0)

class CollectionsTest {
    @Test
    fun `sorts by title and by author, ignoring case, with authorless books last`() {
        val books = listOf(testBook("zebra", "Adams"), testBook("Apple", ""), testBook("banana", "adams"), testBook("Cherry", "Brown"))
        assertEquals(listOf("Apple", "banana", "Cherry", "zebra"), sortBooks(books, SortKey.TITLE).map { it.title })
        assertEquals(listOf("banana", "zebra", "Cherry", "Apple"), sortBooks(books, SortKey.AUTHOR).map { it.title })
    }

    @Test
    fun `sorts by recent, added and progress, newest and furthest first`() {
        val books = listOf(testBook("a", i = 1), testBook("b", i = 3).copy(percent = 0.5), testBook("c", i = 2).copy(percent = 0.9))
        assertEquals(listOf("b", "c", "a"), sortBooks(books, SortKey.RECENT).map { it.id })
        assertEquals(listOf("b", "c", "a"), sortBooks(books, SortKey.ADDED).map { it.id })
        assertEquals(listOf("c", "b", "a"), sortBooks(books, SortKey.PROGRESS).map { it.id })
    }

    @TempDir
    lateinit var root: File

    @Test
    fun `collections and view choices are kept, and a damaged shelves file falls back field by field`() {
        val storage = Storage(root)
        val lib = LibraryStore(storage, Notices())
        lib.markLoaded()
        lib.edit { it.add(testBook("one")) }
        val shelves = CollectionsStore(storage.file("shelves.json"), lib)
        val c = shelves.createCollection("Sea stories")
        shelves.toggleInCollection("one", c.id)
        shelves.setSort(SortKey.TITLE)
        assertEquals(listOf(c.id), lib.getBook("one")!!.collections)
        assertEquals(c, shelves.collectionNamed("Sea stories"))
        val again = CollectionsStore(storage.file("shelves.json"), lib).get()
        assertEquals(listOf("Sea stories"), again.collections.map { it.name })
        assertEquals(SortKey.TITLE, again.sort)
        shelves.deleteCollection(c.id)
        assertEquals(emptyList(), lib.getBook("one")!!.collections)

        storage.file("shelves.json").writeText("""{"collections":[{"id":"x","name":"Ok"},{"id":5}],"sort":"constructor","view":"list"}""")
        val read = CollectionsStore(storage.file("shelves.json"), lib).get()
        assertEquals(Shelves(listOf(BookCollection("x", "Ok")), SortKey.RECENT, ViewMode.LIST), read)
    }
}

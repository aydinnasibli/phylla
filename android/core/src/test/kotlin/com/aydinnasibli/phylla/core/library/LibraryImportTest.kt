// Books coming in and being converted, with the real converter. Skipped while
// the engine is only a stub (its functions throw NotImplementedError).
package com.aydinnasibli.phylla.core.library

import com.aydinnasibli.phylla.core.engine.isSupportedName
import org.junit.jupiter.api.AfterEach
import org.junit.jupiter.api.Assumptions.assumeTrue
import org.junit.jupiter.api.BeforeEach
import org.junit.jupiter.api.Test
import org.junit.jupiter.api.io.TempDir
import java.io.ByteArrayInputStream
import java.io.File
import java.util.concurrent.TimeUnit
import kotlin.test.assertEquals
import kotlin.test.assertNotNull
import kotlin.test.assertTrue

private val engineReady: Boolean by lazy {
    try {
        isSupportedName("a.epub")
    } catch (_: NotImplementedError) {
        false
    }
}

class LibraryImportTest {
    @TempDir
    lateinit var root: File

    private lateinit var lib: PhyllaLibrary

    @BeforeEach
    fun open() {
        assumeTrue(engineReady, "the engine is a stub")
        lib = PhyllaLibrary(File(root, "files"), File(root, "cache"), freeSpace = { Long.MAX_VALUE })
        lib.load()
    }

    @AfterEach
    fun close() {
        if (::lib.isInitialized) lib.close()
    }

    private val story = "Call me Ishmael. Some years ago, never mind how long precisely, having little or no money in my purse.\n\n".repeat(50)

    private fun file(name: String, text: String = story) = File(root, name).apply { writeText(text) }

    private fun idle() = lib.queue.whenQueueIdle().get(60, TimeUnit.SECONDS)

    @Test
    fun `a picked book is added, converted, and the same file again is the same book`() {
        val r = lib.importBooks(listOf(IncomingFile.of(file("moby.txt"))))
        assertEquals(1, r.added)
        val id = r.books.single().id
        idle()
        val b = assertNotNull(lib.getBook(id))
        assertEquals(BookStatus.READY, b.status)
        assertEquals(1.0, b.progress)
        assertNotNull(lib.library.loadManifest(id))
        assertNotNull(b.fp)

        val again = lib.importBooks(listOf(IncomingFile.of(file("copy.txt"))))
        assertEquals(0, again.added)
        assertEquals(listOf("copy.txt" to b.title), again.duplicates)
        assertEquals(1, lib.books().size)

        // Kept across restarts.
        lib.close()
        lib = PhyllaLibrary(File(root, "files"), File(root, "cache"), freeSpace = { Long.MAX_VALUE })
        lib.load()
        assertEquals(BookStatus.READY, lib.getBook(id)?.status)
    }

    @Test
    fun `files that aren't books, empty files and files there's no room for are told apart`() {
        val r = lib.importBooks(
            listOf(
                IncomingFile.of(file("empty.txt", "")),
                IncomingFile("photo.png", PNG.size.toLong(), null) { ByteArrayInputStream(PNG) },
                IncomingFile("gone.epub", null, null) { throw java.io.FileNotFoundException("revoked") },
            ),
        )
        assertEquals(0, r.added)
        assertEquals(listOf("empty.txt", "photo.png"), r.skipped)
        assertEquals(listOf("gone.epub"), r.unreadable)

        val full = PhyllaLibrary(File(root, "full"), File(root, "cache2"), freeSpace = { 0 })
        try {
            full.load()
            assertEquals(listOf("moby.txt"), full.importBooks(listOf(IncomingFile.of(file("moby.txt")))).failed)
        } finally {
            full.close()
        }
    }

    @Test
    fun `a deleted book is gone with its files, its conversion stopped`() {
        val id = lib.importBooks(listOf(IncomingFile.of(file("moby.txt")))).books.single().id
        lib.deleteBook(id)
        idle()
        assertEquals(emptyList(), lib.books())
        assertTrue(!lib.storage.bookDir(id).exists())
    }

    @Test
    fun `a removed folder leaves at once and its files go in the background`() {
        val cache = File(lib.root, "cache-remove-test")
        val dir = File(lib.root, "big-book").apply { File(this, "c").mkdirs() }
        repeat(500) { File(dir, "c/$it.json").writeText("[]") }
        removeFolderSoon(dir, cache)
        assertTrue(!dir.exists())
        var waited = 0
        while ((cache.listFiles()?.isNotEmpty() == true) && waited < 100) {
            Thread.sleep(50)
            waited++
        }
        assertEquals(0, cache.listFiles()?.size ?: 0)
    }

    @Test
    fun `a shared file's name from its address - no folders, and none when it is only an id`() {
        assertEquals("My Book.epub", sharedFileName("My%20Book.epub"))
        assertEquals("x.epub", sharedFileName("..%2F..%2Fx.epub"))
        assertEquals("", sharedFileName("48213"))
        assertEquals("", sharedFileName("msf:1000001234"))
    }
}

// A PNG's signature and the start of its header (eight bytes alone read as text).
private val PNG = intArrayOf(
    0x89, 0x50, 0x4e, 0x47, 0x0d, 0x0a, 0x1a, 0x0a, 0, 0, 0, 13, 0x49, 0x48, 0x44, 0x52, 0, 0, 1, 0, 0, 0, 1, 0, 8, 6, 0, 0, 0,
).map { it.toByte() }.toByteArray()

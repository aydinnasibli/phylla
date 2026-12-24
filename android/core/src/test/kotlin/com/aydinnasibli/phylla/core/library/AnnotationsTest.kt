package com.aydinnasibli.phylla.core.library

import org.junit.jupiter.api.Test
import org.junit.jupiter.api.io.TempDir
import java.io.File
import java.io.IOException
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertTrue

class AnnotationsTest {
    @TempDir
    lateinit var root: File

    private val alerts = ArrayList<Notice>()
    private var full = false

    private fun load(): AnnotationsStore {
        val notices = Notices().apply { setHandler { alerts.add(it) } }
        val storage = Storage(root)
        return AnnotationsStore(storage, notices, write = { f, a ->
            if (full) throw IOException("ENOSPC: no space left on device")
            writeJson(f, Annotations.serializer(), a)
        })
    }

    private fun book(id: String) = ensureDir(Storage(root).bookDir(id))

    // Highlighting over a highlight that has a note takes it over, note and all (addHighlight): the
    // reader asks first, so it is told which noted highlights a new one would take over whole.
    @Test
    fun `lists the noted highlights a new highlight would take over whole, and only those`() {
        book("moby")
        val a = load()
        val text = "Call me Ishmael. Some years ago, never mind how long precisely."
        fun add(word: String, color: HighlightColor, note: String? = null) {
            val s = text.indexOf(word)
            a.addHighlight("moby", 1, s, s + word.length, color, word, note)
        }
        add("Ishmael", HighlightColor.YELLOW, "the narrator")
        add("years ago", HighlightColor.GREEN, "when?")
        add("never", HighlightColor.BLUE) // no note: nothing to lose
        a.addHighlight("moby", 2, 0, 4, HighlightColor.PINK, "Call", "another paragraph")
        val s = text.indexOf("me")
        val e = text.indexOf("ago") + 3
        assertEquals(listOf("the narrator", "when?"), a.notedHighlightsTakenOver("moby", 1, s, e).map { it.note })
        // Covering only part of "years ago": it keeps the rest, with its note.
        assertEquals(listOf("the narrator"), a.notedHighlightsTakenOver("moby", 1, s, text.indexOf("ago")).map { it.note })
        assertEquals(emptyList(), a.notedHighlightsTakenOver("moby", 1, text.indexOf("never"), text.length))

        // What it says is what addHighlight then does: those notes go, the others stay.
        a.addHighlight("moby", 1, s, e, HighlightColor.YELLOW, text.substring(s, e))
        assertEquals(listOf("another paragraph"), a.get("moby").highlights.mapNotNull { it.note })
    }

    // A highlight made while the phone is out of space must not vanish: it stays
    // in memory, the person is told once, and it is written as soon as a save works.
    @Test
    fun `a highlight saved while storage is full is kept, the person is told once, and it is written later`() {
        book("moby")
        val a = load()
        full = true
        a.addHighlight("moby", 1, 0, 4, HighlightColor.YELLOW, "Call")
        a.addBookmark("moby", 2, 0, "x")
        assertEquals(1, a.get("moby").highlights.size)
        assertEquals(1, alerts.size)
        assertFalse(a.file("moby").exists())
        assertFalse(a.flush())

        // Space is free again; going to the background saves it.
        full = false
        assertTrue(a.flush())

        // "App killed": a fresh store reads it back from disk.
        val saved = load().get("moby")
        assertEquals(listOf("Call"), saved.highlights.map { it.text })
        assertEquals(1, saved.bookmarks.size)
    }

    @Test
    fun `the next change retries earlier failed saves of other books too`() {
        book("one")
        book("two")
        val a = load()
        full = true
        a.addHighlight("one", 1, 0, 4, HighlightColor.YELLOW, "Call")
        full = false
        a.addHighlight("two", 1, 0, 4, HighlightColor.YELLOW, "Call")
        val again = load()
        assertEquals(1, again.get("one").highlights.size)
        assertEquals(1, again.get("two").highlights.size)
    }

    @Test
    fun `a deleted book is not retried or warned about`() {
        val a = load()
        full = true
        a.addHighlight("gone", 1, 0, 4, HighlightColor.YELLOW, "Call")
        assertTrue(alerts.isEmpty())
        assertTrue(a.flush())
        assertFalse(Storage(root).bookDir("gone").exists())
    }

    @Test
    fun `after a save works again, a new failure warns again`() {
        book("moby")
        val a = load()
        full = true
        a.addHighlight("moby", 1, 0, 4, HighlightColor.YELLOW, "Call")
        full = false
        a.addHighlight("moby", 3, 0, 4, HighlightColor.YELLOW, "Call")
        full = true
        a.addHighlight("moby", 4, 0, 4, HighlightColor.YELLOW, "Call")
        assertEquals(2, alerts.size)
    }

    @Test
    fun `a file with a highlight of another version's colour keeps the rest`() {
        book("b")
        val f = Storage(root).bookDir("b").resolve("annotations.json")
        f.writeText("""{"bookmarks":[{"id":"m","b":1,"o":0,"snippet":"s","createdAt":1}],"highlights":[{"id":"x","b":1,"s":0,"e":3,"color":"purple","text":"abc"},{"id":"y","b":2,"s":0,"e":3,"color":"green","text":"abc","note":"n","createdAt":5}]}""")
        val a = load().get("b")
        assertEquals(listOf("y"), a.highlights.map { it.id })
        assertEquals("n", a.highlights[0].note)
        assertEquals(listOf("m"), a.bookmarks.map { it.id })
    }
}

// Backups are the TypeScript app's format key for key: a backup made there
// restores here and the other way round.
package com.aydinnasibli.phylla.core.library

import com.aydinnasibli.phylla.core.engine.Block
import com.aydinnasibli.phylla.core.engine.BlockKind
import com.aydinnasibli.phylla.core.engine.BookFormat
import com.aydinnasibli.phylla.core.engine.ChunkFile
import com.aydinnasibli.phylla.core.engine.ChunkStart
import com.aydinnasibli.phylla.core.engine.ENGINE_VERSION
import com.aydinnasibli.phylla.core.engine.EngineJson
import com.aydinnasibli.phylla.core.engine.Manifest
import com.aydinnasibli.phylla.core.engine.Position
import com.aydinnasibli.phylla.core.engine.Run
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.jsonObject
import org.junit.jupiter.api.AfterEach
import org.junit.jupiter.api.Test
import org.junit.jupiter.api.assertThrows
import org.junit.jupiter.api.io.TempDir
import java.io.File
import kotlin.test.assertEquals
import kotlin.test.assertNotNull
import kotlin.test.assertNull
import kotlin.test.assertTrue

/** A backup as the TypeScript app writes it (JSON.stringify), with nothing in it to drop. */
private const val TS_BACKUP =
    """{"kind":"phylla-backup","version":1,"createdAt":1765000000000,"build":57,""" +
        """"settings":{"mode":"page","theme":"sepia","customBg":"#FAF7F0","fontSize":21,"lineSpacing":1.6,"hyphenate":false,"translateTargets":{"en":"tr"}},""" +
        """"sort":"title","view":"list","collections":["Sea stories","Later"],"days":{"2026-12-01":300000,"2026-12-02":45000.5},""" +
        """"books":[{"fp":"abc123","title":"Moby-Dick","author":"Herman Melville","titleEdited":true,"engine":3,"position":{"b":12,"o":40},"percent":0.25,""" +
        """"finished":true,"openedAt":1765000000001,"collections":["Sea stories"],""" +
        """"annotations":{"highlights":[{"id":"h1","b":12,"s":0,"e":4,"color":"green","text":"Call","note":"n","chapter":"Loomings","createdAt":1765000000002}],""" +
        """"bookmarks":[{"id":"m1","b":3,"o":0,"snippet":"Call me","createdAt":5}]},""" +
        """"anchors":{"hh1":{"at":0.1,"before":"x","after":"y"},"mm1":{"b":3,"o":0,"text":"Call me Ishmael"},"place":{"at":0.25,"text":"Call me"}},""" +
        """"lang":"en","stats":{"ms":300000,"sMs":240000,"sChars":4800}},""" +
        """{"fp":"def456","title":"","author":"","openedAt":0,"collections":[],"annotations":{"highlights":[],"bookmarks":[]}}]}"""

class BackupParseTest {
    @Test
    fun `a backup made by the TypeScript app is read, and written back byte for byte`() {
        val b = assertNotNull(parseBackup(TS_BACKUP))
        assertEquals(SortKey.TITLE, b.sort)
        assertEquals(ViewMode.LIST, b.view)
        assertEquals(mapOf("2026-12-01" to 300000.0, "2026-12-02" to 45000.5), b.days)
        val moby = b.books[0]
        assertEquals(Position(12, 40), moby.position)
        assertEquals(0.25, moby.percent)
        assertEquals(HighlightColor.GREEN, moby.annotations.highlights[0].color)
        assertEquals(1765000000002, moby.annotations.highlights[0].createdAt)
        assertEquals(SavedAnchor(at = 0.1, before = "x", after = "y"), moby.anchors?.get("hh1"))
        assertEquals(BookStats(300000.0, sMs = 240000.0, sChars = 4800.0), moby.stats)
        assertEquals(TS_BACKUP, backupJson(b))
    }

    @Test
    fun `every field of a picked file is checked`() {
        val raw = Json.parseToJsonElement(TS_BACKUP).jsonObject.toMutableMap()
        val dirty = """{"kind":"phylla-backup","version":1,"createdAt":"yesterday","sort":"constructor","view":"tiles","collections":["  ","Ok",5],""" +
            """"days":{"2026-12-01":-5,"bad":100,"2026-12-03":7},"settings":[],"extra":{"a":1},""" +
            """"books":[{"title":"no fp"},5,{"fp":"x","title":7,"position":{"b":-1,"o":0},"percent":3,"lang":"tur","titleEdited":"yes",""" +
            """"annotations":{"highlights":[{"id":"a","b":1,"s":5,"e":5,"color":"yellow","text":"t"},{"id":"b","b":1,"s":0,"e":5,"color":"purple","text":"t"},""" +
            """{"id":"c","b":1,"s":0,"e":5,"color":"constructor","text":"t"},{"id":"d","b":1,"s":0,"e":5,"color":"blue","text":"t"}],"bookmarks":[{"id":"m","b":1,"o":0},{"id":"n","b":1}]},""" +
            """"anchors":{"hd":{"at":2},"hzz":{"at":0.5},"mm":{"b":1,"o":2,"text":"${"x".repeat(5000)}"},"place":"no"},"stats":{"ms":-1}}]}"""
        val b = assertNotNull(parseBackup(dirty))
        assertEquals(0, b.createdAt)
        assertNull(b.sort)
        assertNull(b.view)
        assertEquals(listOf("Ok"), b.collections)
        assertEquals(mapOf("2026-12-03" to 7.0), b.days)
        assertEquals(emptyMap(), b.settings)
        val x = b.books.single()
        assertEquals(listOf("", null, null, "tr", null), listOf(x.title, x.position, x.percent, x.lang, x.titleEdited))
        assertEquals(listOf("d"), x.annotations.highlights.map { it.id })
        assertEquals(listOf(""), x.annotations.bookmarks.map { it.snippet })
        assertEquals(setOf("mm"), x.anchors?.keys)
        assertEquals(4000, x.anchors?.get("mm")?.text?.length)
        assertNull(x.stats)
        // Not a backup at all.
        assertNull(parseBackup("""{"kind":"phylla-backup","version":2}"""))
        assertNull(parseBackup("""{"kind":"something","version":1,"books":[]}"""))
        assertNotNull(parseBackup("""{"kind":"older-backup","version":1,"createdAt":1,"books":[]}"""))
        assertNull(parseBackup("not json"))
        assertNull(parseBackup("[]"))
        assertTrue(raw.isNotEmpty())
    }

    @TempDir
    lateinit var root: File

    @Test
    fun `a file too big to be a backup isn't read`() {
        val f = File(root, "movie.mp4").apply { writeText("""{"kind":"phylla-backup"}""") }
        assertThrows<BackupTooBig> { readBackupFile(f, MAX_BACKUP_BYTES + 1) }
        assertNull(readBackupFile(f))
    }
}

class BackupRoundTripTest {
    @TempDir
    lateinit var root: File

    private val opened = ArrayList<PhyllaLibrary>()

    @AfterEach
    fun close() = opened.forEach { it.close() }

    private val text = listOf("Call me Ishmael.", "Some years ago, never mind how long precisely.", "It is a way I have of driving off the spleen.")

    /** A library in `dir` with one ready book made from `bytes` (converted by this converter version), not loaded from disk. */
    private fun library(dir: String, bytes: ByteArray): Pair<PhyllaLibrary, String> {
        val lib = PhyllaLibrary(File(root, dir), freeSpace = { Long.MAX_VALUE }).also(opened::add)
        lib.library.markLoaded()
        val id = "book-$dir"
        val bookDir = lib.storage.bookDir(id).apply { mkdirs() }
        File(bookDir, "source.txt").writeBytes(bytes)
        val blocks = text.map { Block(BlockKind.P, r = listOf(Run(it))) }
        val chars = text.sumOf { it.length }
        writeManifest(
            lib.storage.manifestFile(id),
            Manifest(ENGINE_VERSION, BookFormat.TXT, "Moby-Dick", "", totalBlocks = blocks.size, totalChars = chars, chunks = listOf(ChunkStart(0, 0)), toc = emptyList(), images = emptyMap()),
        )
        writeJsonText(lib.storage.chunkFile(id, 0).also { it.parentFile.mkdirs() }, EngineJson.encodeToString(ChunkFile.serializer(), ChunkFile(blocks)))
        val entry = BookEntry(
            id = id, title = "Moby-Dick", author = "", format = BookFormat.TXT, fileName = "moby.txt", sourceName = "source.txt", size = bytes.size.toLong(),
            addedAt = 1, openedAt = 1, status = BookStatus.READY, progress = 1.0, engine = ENGINE_VERSION,
        )
        lib.library.edit { it.add(entry) }
        return lib to id
    }

    @Test
    fun `a backup restores highlights, places, collections, stats and settings on another phone`() {
        val bytes = "Call me Ishmael. Some years ago...".toByteArray()
        val (a, id) = library("a", bytes)
        a.annotations.addHighlight(id, 1, 5, 10, HighlightColor.BLUE, "years", "when?")
        a.annotations.nameBookmark(id, a.annotations.addBookmark(id, 2, 0, "It is a way").id, " The spleen ")
        a.library.updateBook(id) { it.copy(position = Position(2, 3), percent = 0.8, openedAt = 1000, finished = true) }
        val c = a.collections.createCollection("Sea stories")
        a.collections.toggleInCollection(id, c.id)
        a.collections.setSort(SortKey.AUTHOR)
        a.settings.set { it.copy(fontSize = 25.0, theme = ThemeName.SEPIA) }
        a.stats.recordReading(id, 60_000.0, 60_000.0, 1200.0)

        val report = a.backups.createBackupReport(now = 42)
        assertEquals(emptyList(), report.skipped)
        val saved = report.backup.books.single()
        assertEquals(ENGINE_VERSION, saved.engine)
        assertEquals(listOf("Sea stories"), saved.collections)
        // Anchors were read from the conversion; the highlight's own text isn't repeated in its anchor.
        assertEquals(setOf("h${saved.annotations.highlights[0].id}", "m${saved.annotations.bookmarks[0].id}", "place"), saved.anchors?.keys)
        assertNull(saved.anchors?.get("h${saved.annotations.highlights[0].id}")?.text)
        val json = backupJson(report.backup)
        // Numbers are written as JavaScript writes them.
        assertTrue(""""createdAt":42,""" in json, json)
        assertTrue(""""fontSize":25,""" in json, json)
        assertEquals(report.backup.books, parseBackup(json)!!.books)
        assertEquals(json, backupJson(parseBackup(json)!!))

        // Another phone, with the same book file and nothing else.
        val (b, other) = library("b", bytes)
        val result = b.backups.restoreBackup(parseBackup(json)!!)
        assertEquals(RestoreResult(1, emptyList(), emptyList()), result)
        val ann = b.annotations.get(other)
        assertEquals(listOf("when?"), ann.highlights.map { it.note })
        assertEquals(listOf("It is a way"), ann.bookmarks.map { it.snippet })
        assertEquals(listOf("The spleen"), ann.bookmarks.map { it.name })
        val book = b.library.getBook(other)!!
        assertEquals(Position(2, 3), book.position)
        assertEquals(true, book.finished)
        assertEquals(listOf("Sea stories"), book.collections?.map { cid -> b.collections.get().collections.first { it.id == cid }.name })
        assertEquals(SortKey.AUTHOR, b.collections.get().sort)
        assertEquals(25.0, b.settings.get().fontSize)
        assertEquals(ThemeName.SEPIA, b.settings.get().theme)
        assertEquals(60_000.0, b.stats.bookTimeMs(other))

        // Restoring the same backup again adds nothing twice.
        b.backups.restoreBackup(parseBackup(json)!!)
        assertEquals(1, b.annotations.get(other).highlights.size)
        assertEquals(1, b.collections.get().collections.size)
    }

    @Test
    fun `a book that isn't on this phone waits for its file`() {
        val (a, _) = library("a", "one book".toByteArray())
        val backup = a.backups.createBackup(now = 1)
        val (b, _) = library("b", "another book".toByteArray())
        val result = b.backups.restoreBackup(backup)
        assertEquals(RestoreResult(0, listOf("Moby-Dick"), emptyList()), result)
        assertEquals(listOf("Moby-Dick"), b.restore.pendingRestores().map { it.title })
        // Kept across restarts.
        assertEquals(listOf("Moby-Dick"), RestoreStore(b.storage.file("restore.json"), b.annotations, b.stats).pendingRestores().map { it.title })
    }

    @Test
    fun `a book whose file is gone is left out of the backup, by title`() {
        val (a, id) = library("a", "x".toByteArray())
        File(a.storage.bookDir(id), "source.txt").delete()
        val report = a.backups.createBackupReport()
        assertEquals(listOf("Moby-Dick"), report.skipped)
        assertEquals(emptyList(), report.backup.books)
        assertEquals(JsonPrimitive("page"), report.backup.settings["mode"])
    }
}

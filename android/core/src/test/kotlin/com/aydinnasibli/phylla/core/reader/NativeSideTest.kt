// The parts the TypeScript reader had in its React hooks and screens (no
// tests of their own there): the book read from disk, the page's messages,
// page sizes kept, the place read, auto reading, the Display draft and the
// highlight tool.
package com.aydinnasibli.phylla.core.reader

import com.aydinnasibli.phylla.core.engine.BookFormat
import com.aydinnasibli.phylla.core.engine.ChunkStart
import com.aydinnasibli.phylla.core.engine.ImageRef
import com.aydinnasibli.phylla.core.engine.Manifest
import com.aydinnasibli.phylla.core.engine.Position
import com.aydinnasibli.phylla.core.engine.TocEntry
import com.aydinnasibli.phylla.core.library.Highlight
import com.aydinnasibli.phylla.core.library.hasNote
import com.aydinnasibli.phylla.core.library.HighlightColor
import com.aydinnasibli.phylla.core.library.PageTurn
import com.aydinnasibli.phylla.core.library.ReadMode
import com.aydinnasibli.phylla.core.library.ReaderSettings
import com.aydinnasibli.phylla.core.library.Storage
import com.aydinnasibli.phylla.core.library.cutRange
import com.aydinnasibli.phylla.core.reader.web.ChunkCount
import com.aydinnasibli.phylla.core.reader.web.ChunkPages
import com.aydinnasibli.phylla.core.reader.web.DrawnMap
import com.aydinnasibli.phylla.core.reader.web.DrawnPoint
import com.aydinnasibli.phylla.core.reader.web.FromPage
import com.aydinnasibli.phylla.core.reader.web.PageBadge
import com.aydinnasibli.phylla.core.reader.web.PageCaret
import com.aydinnasibli.phylla.core.reader.web.PageCounts
import com.aydinnasibli.phylla.core.reader.web.PageJson
import com.aydinnasibli.phylla.core.reader.web.PageNumbering
import com.aydinnasibli.phylla.core.reader.web.PageMark
import com.aydinnasibli.phylla.core.reader.web.PageSetup
import com.aydinnasibli.phylla.core.reader.web.Target
import com.aydinnasibli.phylla.core.reader.web.ToPage
import com.aydinnasibli.phylla.core.reader.web.layoutOf
import com.aydinnasibli.phylla.core.reader.web.prepareChunk
import com.aydinnasibli.phylla.core.reader.web.webFrame
import com.aydinnasibli.phylla.core.reader.web.WindowSize
import com.aydinnasibli.phylla.core.reader.web.Insets
import java.io.File
import java.nio.file.Files
import kotlin.test.AfterTest
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertNotNull
import kotlin.test.assertNull
import kotlin.test.assertTrue

/** Timers run by hand: `run(ms)` moves the clock on. */
private class FakeScheduler : Scheduler {
    var now = 0L
    private val timers = ArrayList<Triple<Long, () -> Unit, BooleanArray>>()

    override fun after(ms: Long, task: () -> Unit): Cancellable {
        val cancelled = BooleanArray(1)
        timers.add(Triple(now + ms, task, cancelled))
        return Cancellable { cancelled[0] = true }
    }

    fun run(ms: Long) {
        val until = now + ms
        while (true) {
            val next = timers.filter { !it.third[0] && it.first <= until }.minByOrNull { it.first } ?: break
            timers.remove(next)
            now = next.first
            next.second()
        }
        now = until
    }

    val pending: Int get() = timers.count { !it.third[0] }
}

/** A converted book on disk: three chunks of two paragraphs, a picture in the second. */
private class DiskBook {
    val root: File = Files.createTempDirectory("phylla-reader").toFile()
    val storage = Storage(root)
    val manifest = Manifest(
        v = 1, format = BookFormat.EPUB, title = "T", author = "A", lang = "en",
        totalBlocks = 6, totalChars = 60,
        chunks = listOf(ChunkStart(0, 0), ChunkStart(2, 20), ChunkStart(4, 40)),
        weights = listOf(10, 10, 10), opens = listOf(0, 2),
        toc = listOf(TocEntry("One", 0, 0), TocEntry("Two", 0, 4)),
        images = mapOf("pic.png" to ImageRef.File("pic.png")),
    )

    init {
        val chunks = listOf(
            """{"b":[{"k":"p","r":["aaaaaaaaa one"]},{"k":"p","r":["bbbbbbb"]}]}""",
            """{"b":[{"k":"img","s":"pic.png"},{"k":"p","r":["ccccccccccccccccccc"]}]}""",
            """{"b":[{"k":"p","r":["ddddd ddddd"]},{"k":"p","r":["eeeeeeeee"]}]}""",
        )
        for ((i, json) in chunks.withIndex()) storage.chunkFile("b", i).apply { parentFile.mkdirs() }.writeText(json)
        // A 1x1 PNG header is enough to tell its size.
        val png = byteArrayOf(-119, 80, 78, 71, 13, 10, 26, 10, 0, 0, 0, 13, 73, 72, 68, 82, 0, 0, 0, 3, 0, 0, 0, 2, 8, 6, 0, 0, 0)
        storage.imageFile("b", "pic.png").apply { parentFile.mkdirs() }.writeBytes(png)
    }

    fun book() = BookData("b", storage, null).also { it.setManifest(manifest) }

    fun close() {
        root.deleteRecursively()
    }
}

class BookDataTest {
    private val disk = DiskBook()

    @AfterTest
    fun cleanUp() = disk.close()

    @Test
    fun `chunks load from disk and positions map to the book's characters`() {
        val book = disk.book()
        assertEquals(1, book.chunkOf(3))
        assertEquals(2, book.loadChunk(1)!!.size)
        assertEquals("ccccccccccccccccccc", textOfLoaded(book, 3))
        // Chunk 1 starts at character 20; its picture counts as one.
        assertEquals(26, book.charOffset(Position(3, 5)))
        assertEquals(26.0 / 60, book.fraction(Position(3, 5)), 1e-9)
        assertEquals(Position(3, 5), book.positionAt(26.0 / 60))
        assertEquals("Two", book.chapterAt(5)?.t)
        assertEquals("One", book.chapterAt(3)?.t)
        // Chunk 1 starts no chapter: it goes on from chunk 0 (cut for size it isn't, so by the converter's word).
        assertFalse(book.joins(2))
        assertEquals(WeightUnit.WEIGHT, book.weightUnit)
    }

    @Test
    fun `a missing chunk goes to onError and gives null`() {
        val book = disk.book()
        disk.storage.chunkFile("b", 2).delete()
        var errors = 0
        book.onError = { errors++ }
        assertNull(book.loadChunk(2))
        assertEquals(1, errors)
    }

    @Test
    fun `pictures - their URL and size, and a chunk made for the page with them`() {
        val book = disk.book()
        val info = book.imageInfo("pic.png")!!
        assertEquals(3 to 2, info.width to info.height)
        assertTrue(info.uri.startsWith("file://") && info.uri.endsWith("img/pic.png"))
        assertNull(book.imageInfo("nope.png"))
        val made = prepareChunk(book, 1, ReaderSettings(), "en")
        assertFalse(made.missingPictures)
        assertEquals(20, made.chunk.chars)
        assertTrue(made.chunk.html.contains("<img src=\"${info.uri}\" width=\"3\" height=\"2\""), made.chunk.html)
    }

    @Test
    fun `search reads the chunk files`() {
        var done: SearchProgress? = null
        searchBook(disk.book(), "DDDDD", { if (it.finished) done = it })
        assertEquals(listOf(4 to 0, 4 to 6), done!!.hits.map { it.b to it.o })
    }

    private fun textOfLoaded(book: BookData, b: Int) = bookTextOf(book)(b)
}

class PageJsonTest {
    @Test
    fun `messages to the page are written key for key, whole numbers without a decimal point`() {
        val frame = webFrame(WindowSize(393.0, 852.0), Insets(47.0, 34.0, 0.0, 0.0), 20.0, ReadMode.PAGE)
        val setup = ToPage.Setup(PageSetup(ReadMode.PAGE, frame, "css", PageTurn.entries.first(), true, "Preparing", "The End", "en"), Target.At(DrawnPoint(3, 7), null), "k#1")
        val json = PageJson.encode(setup)
        assertTrue(json.startsWith("""{"t":"setup","key":"k#1","target":{"at":{"b":3,"i":7}},"setup":{"mode":"page","frame":{"width":393,"height":711,"left":20,"""), json)
        assertEquals(setup, PageJson.decodeToPage(json))
        assertEquals("""{"t":"auto","speed":19.5}""", PageJson.encode(ToPage.Auto(19.5)))
        val marks = ToPage.Marks(listOf(PageMark(1, 0, 4, "#FFE58A"), PageMark(1, 0, 4, "#FFE58A", "m:h", "#B98A00", PageBadge("2", "#B98A00", "#FFFFFF"))))
        assertEquals("""{"t":"marks","marks":[{"b":1,"s":0,"e":4,"color":"#FFE58A"},{"b":1,"s":0,"e":4,"color":"#FFE58A","id":"m:h","line":"#B98A00","badge":{"text":"2","color":"#B98A00","ink":"#FFFFFF"}}]}""", PageJson.encode(marks))
        assertEquals(marks, PageJson.decodeToPage(PageJson.encode(marks)))
        assertEquals(FromPage.OpenMark(listOf("m:h", "f:r")), PageJson.decodeFromPage("""{"t":"openMark","ids":["m:h","f:r"]}"""))
        assertEquals("""window.__phylla&&window.__phylla({"t":"turn","dir":-1});true;""", PageJson.script(ToPage.Turn(-1)))
    }

    @Test
    fun `messages from the page`() {
        val shown = PageJson.decodeFromPage(
            """{"t":"shown","first":{"b":4,"i":2},"next":null,"chunk":2,"turned":true,"key":"L#3","lastPage":false,"pages":{"counts":[{"c":2,"pages":5,"chars":900}],"chunk":2,"page":1}}""",
        )
        assertEquals(
            FromPage.Shown(DrawnPoint(4, 2), null, 2, true, "L#3", false, PageCounts(listOf(ChunkPages(2, 5, 900)), 2, 1)),
            shown,
        )
        assertEquals(FromPage.MarkDrag(DrawnPoint(1, 0), null, false), PageJson.decodeFromPage("""{"t":"markDrag","from":{"b":1,"i":0},"to":null,"done":false}"""))
        assertNull(PageJson.decodeFromPage("""{"t":"what"}"""))
        assertNull(PageJson.decodeFromPage("not json"))
        assertEquals("L", layoutOf("L#3"))
    }
}

class PageSizesTest {
    @Test
    fun `kept per layout, the last few, and started over when the book changed`() {
        val dir = Files.createTempDirectory("phylla-pages").toFile()
        try {
            val file = pageSizesFile(dir)
            assertTrue(loadPageSizes(file).isEmpty())
            val sizes = LinkedHashMap<String, Double>()
            for (k in 0 until 45) sizes["L$k"] = 20.0 + k
            savePageSizes(file, sizes, 1000.0)
            val back = loadPageSizes(file, 1000.0)
            assertEquals(40, back.size)
            assertEquals("L5", back.keys.first())
            assertEquals(64.0, back["L44"])
            assertTrue(loadPageSizes(file, 2000.0).isEmpty())
        } finally {
            dir.deleteRecursively()
        }
    }

    @Test
    fun `page numbers measured on typical chunks, then kept`() {
        val disk = DiskBook()
        try {
            val book = disk.book()
            val numbering = PageNumbering(book, pageSizesFile(disk.storage.bookDir("b")), "h1")
            val counts = PageCounts(listOf(ChunkPages(0, 2, 20), ChunkPages(1, 2, 20)), 1, 0)
            val first = numbering.update(counts, "L", steady = true, missingPictures = emptySet(), pageKey = "L#1")
            // A book of three chunks: measured on the ones laid out (10 on 1.5 pages), and kept.
            assertNull(first.measure)
            assertEquals(3, first.info.page)
            assertEquals(5, first.info.total)
            assertFalse(first.info.approx)
            assertEquals(mapOf("w|h1|L" to 10 / 1.5), loadPageSizes(pageSizesFile(disk.storage.bookDir("b")), 30.0))
            numbering.measured(FromPage.Measured("L#1", listOf(ChunkCount(0, 2))))
        } finally {
            disk.close()
        }
    }
}

class ReadingPlaceTest {
    private val disk = DiskBook()

    @AfterTest
    fun cleanUp() = disk.close()

    @Test
    fun `saves the place a moment after it stops changing, jumps offer the way back`() {
        val book = disk.book()
        book.loadChunk(0)
        book.loadChunk(1)
        val timers = FakeScheduler()
        val saved = ArrayList<Pair<Position?, Double?>>()
        val place = ReadingPlace(book, Position(0, 0), Position(0, 0), 0.0, false, null, timers, { p, f -> saved.add(p to f) }, {}, now = { timers.now })
        place.onPosition(Position(1, 0), Position(2, 0), turned = true, turnedToLast = false)
        assertTrue(saved.isEmpty())
        timers.run(800)
        assertEquals(listOf<Pair<Position?, Double?>>(Position(1, 0) to 13.0 / 60), saved)
        // A jump: the way back to where reading was, and the place read stays until reading on.
        place.goTo(Position(3, 0))
        assertEquals(1, place.jump.key)
        assertEquals(Position(1, 0), place.back?.pos)
        place.onPosition(Position(3, 0), null, turned = false, turnedToLast = false)
        timers.run(800)
        assertEquals(Position(1, 0), saved.last().first)
        // Reading on from there: it's the place read now.
        place.onPosition(Position(3, 10), null, turned = true, turnedToLast = false)
        timers.run(800)
        assertEquals(Position(3, 10), saved.last().first)
        assertEquals(1, place.back?.turns)
    }

    @Test
    fun `reading on to the book's last page finishes it, once`() {
        val book = disk.book()
        for (c in 0..2) book.loadChunk(c)
        var finished = 0
        val timers = FakeScheduler()
        val place = ReadingPlace(book, Position(0, 0), Position(0, 0), 0.0, false, null, timers, { _, _ -> }, { finished++ }, now = { timers.now })
        place.onPosition(Position(0, 0), null, turned = false, turnedToLast = false)
        place.onPosition(Position(5, 0), null, turned = true, turnedToLast = true)
        place.onPosition(Position(5, 0), null, turned = true, turnedToLast = true)
        assertEquals(1, finished)
        assertTrue(place.endChip)
    }
}

class AutoReaderTest {
    @Test
    fun `turns pages after the time they take, waits while something covers the page, stops after the last`() {
        val disk = DiskBook()
        try {
            val book = disk.book()
            for (c in 0..2) book.loadChunk(c)
            val timers = FakeScheduler()
            var turns = 0
            val auto = AutoReader(timers, { turns++ })
            val settings = ReaderSettings(autoWpm = 250.0)
            fun at(pos: Position, end: Position?, covered: Boolean = false) =
                auto.update(AutoReader.Inputs(book, settings, 1500.0, pos, end, covered, 393.0))
            at(Position(0, 0), Position(2, 0))
            auto.start()
            assertEquals(2000.0, auto.pageTimer?.ms)
            timers.run(2000)
            assertEquals(1, turns)
            // Something over the page: no timer.
            at(Position(2, 0), Position(4, 0), covered = true)
            assertNull(auto.pageTimer)
            timers.run(5000)
            assertEquals(1, turns)
            // The last page: stops once it's read.
            at(Position(4, 0), Position(5, 9))
            assertEquals(true, auto.running)
            assertEquals(2000.0, auto.pageTimer?.ms)
            timers.run(2000)
            assertNull(auto.running)
            assertEquals(1, turns)
            assertEquals(250, autoWpm(settings, 9999.0))
            assertEquals(60, autoWpm(ReaderSettings(autoWpm = 0.0), 100.0))
            // Scroll mode: a speed for the page, no timer.
            auto.start()
            auto.update(AutoReader.Inputs(book, settings.copy(mode = ReadMode.SCROLL), 1500.0, Position(0, 0), null, false, 393.0))
            assertTrue(auto.scrollSpeed > 0)
            assertNull(auto.pageTimer)
            assertEquals(0, timers.pending)
        } finally {
            disk.close()
        }
    }
}

class DisplayDraftTest {
    @Test
    fun `a preview while dragging, kept on release until the new pages are laid out`() {
        val timers = FakeScheduler()
        var settings = ReaderSettings()
        val draft = DisplayDraft(timers, { patch -> settings = patch(settings) })
        draft.onSlide(settings, { it.copy(fontSize = 22.0) }, done = false)
        assertEquals(22.0, draft.draft?.fontSize)
        draft.onSlide(settings, { it.copy(fontSize = 23.0) }, done = true)
        assertEquals(23.0, settings.fontSize)
        assertNotNull(draft.draft)
        draft.onLayoutReady()
        assertNull(draft.draft)
        // A layout that never comes: taken off after a few seconds.
        draft.onSlide(settings, { it.copy(fontSize = 24.0) }, done = false)
        draft.onSlide(settings, { it.copy(fontSize = 24.0) }, done = true)
        timers.run(4000)
        assertNull(draft.draft)
    }
}

class HighlightToolTest {
    private val texts = mapOf(0 to "The quick brown fox", 1 to "jumps over the lazy dog")

    private class Edits : HighlightEdits {
        val list = ArrayList<Highlight>()
        private var n = 0
        override fun highlights() = list.toList()
        override fun add(b: Int, s: Int, e: Int, color: HighlightColor, text: String, chapter: String?) =
            Highlight("h${++n}", b, s, e, color, text, chapter = chapter).also { list.add(it) }
        override fun clearRange(b: Int, s: Int, e: Int) {
            val kept = cutRange(list, b, s, e) { "h${++n}" }
            list.clear()
            list.addAll(kept)
        }
        override fun notedTakenOver(b: Int, s: Int, e: Int) = list.filter { it.b == b && s <= it.s && it.e <= e && hasNote(it) }
    }

    @Test
    fun `a tap highlights the word, a tap on a highlight takes it away, asking first if it has a note`() {
        val edits = Edits()
        val asked = ArrayList<Confirm>()
        var agree = false
        val tool = HighlightTool(edits, { texts[it] }, { "Ch" }, { q, yes -> asked.add(q); if (agree) yes() })
        tool.markTap(TextPoint(0, 6))
        assertEquals(listOf("quick"), edits.list.map { it.text })
        assertEquals("quick", tool.madeText())
        edits.list[0] = edits.list[0].copy(note = "fast")
        tool.markTap(TextPoint(0, 5))
        assertEquals(listOf(Confirm.DELETE_NOTED_HIGHLIGHT), asked)
        assertEquals(1, edits.list.size)
        agree = true
        tool.markTap(TextPoint(0, 5))
        assertTrue(edits.list.isEmpty())
    }

    @Test
    fun `a drag highlights across paragraphs, or erases when it starts on a highlight`() {
        val edits = Edits()
        val tool = HighlightTool(edits, { texts[it] }, { null }, { _, yes -> yes() })
        tool.markDrag(TextPoint(0, 17), TextPoint(1, 2), done = false)
        assertEquals(MarkStroke(listOf(BlockSpan(0, 16, 19), BlockSpan(1, 0, 5)), erase = false), tool.stroke)
        tool.markDrag(TextPoint(0, 17), TextPoint(1, 2), done = true)
        assertNull(tool.stroke)
        assertEquals(listOf("fox", "jumps"), edits.list.map { it.text })
        tool.markDrag(TextPoint(1, 1), TextPoint(1, 1), done = true)
        assertEquals(listOf("fox"), edits.list.map { it.text })
    }

    @Test
    fun `a selection from the page in book positions - the end is exclusive`() {
        val disk = DiskBook()
        try {
            val book = disk.book()
            book.loadChunk(0)
            val map = DrawnMap(book, ReaderSettings(indent = false, hyphenate = false), "en")
            val sel = map.selection(FromPage.Selection(DrawnPoint(0, 2), DrawnPoint(1, 0), PageCaret(1.4, 2.6, 20.2), PageCaret(5.0, 6.0, 20.0)), 47.0)
            assertEquals(TextPoint(0, 2), sel.a)
            assertEquals(TextPoint(0, Int.MAX_VALUE), sel.z)
            assertEquals(PageCaret(1.0, 50.0, 20.0), sel.start)
            assertEquals("aaaaaaa one", exactText(TextSel(sel.a, sel.z), bookTextOf(book)))
        } finally {
            disk.close()
        }
    }
}

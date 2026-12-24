// Damaged files: every byte-level corruption of a book must end in a manifest
// or an error, quickly. Never a hang, a crash of the test runner, or a buffer
// sized by a lie in the file (a ZIP entry claiming to be 4 GB).
//
// "Quickly" is counted, not timed (a busy machine made a timing fail): the
// reads of the file, the pauses between slices of work and the output stay
// within a small multiple of what the book itself takes. A loop over a size
// the file lies about shows as thousands of them; a real hang as the test's
// own time limit.
package com.aydinnasibli.phylla.core.engine

import java.time.Duration
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFails
import kotlin.test.assertFailsWith
import kotlin.test.assertNull
import kotlin.test.assertTrue
import org.junit.jupiter.api.Assertions.assertTimeoutPreemptively

/** Small deterministic PRNG (mulberry32, as the TS test has it), so failures reproduce. */
private fun rng(start: Int): () -> Double {
    var seed = start
    return {
        seed += 0x6d2b79f5
        var t = (seed xor (seed ushr 15)) * (1 or seed)
        t = (t + (t xor (t ushr 7)) * (61 or t)) xor t
        ((t xor (t ushr 14)).toLong() and 0xffffffffL).toDouble() / 4294967296.0
    }
}

private fun epub(): ByteArray = zipOf(
    linkedMapOf(
        "mimetype" to enc("application/epub+zip"),
        "META-INF/container.xml" to enc("<container><rootfiles><rootfile full-path=\"OEBPS/content.opf\"/></rootfiles></container>"),
        "OEBPS/content.opf" to enc(
            "<package><metadata><dc:title>T</dc:title></metadata><manifest>" +
                "<item id=\"a\" href=\"a.xhtml\" media-type=\"application/xhtml+xml\"/><item id=\"n\" href=\"nav.xhtml\" properties=\"nav\" media-type=\"application/xhtml+xml\"/>" +
                "</manifest><spine><itemref idref=\"a\"/></spine></package>",
        ),
        "OEBPS/nav.xhtml" to enc("<nav epub:type=\"toc\"><ol><li><a href=\"a.xhtml#x\">One</a></li></ol></nav>"),
        "OEBPS/a.xhtml" to enc("<html><body><h1 id=\"x\">One</h1>${"<p>Some text of the chapter, and more.</p>".repeat(200)}</body></html>"),
    ),
)

private fun fb2(): ByteArray = enc(
    "<?xml version=\"1.0\" encoding=\"utf-8\"?><FictionBook><description><title-info><book-title>T</book-title></title-info></description>" +
        "<body><section><title><p>One</p></title>${"<p>Text <emphasis>here</emphasis>.</p>".repeat(200)}</section></body></FictionBook>",
)

private fun mobi(): ByteArray = buildMobi(title = "T", html = "<html><body>${"<p>Paragraph of text.</p>".repeat(300)}</body></html>")

private fun mutate(bytes: ByteArray, r: () -> Double): ByteArray {
    val out = bytes.copyOf()
    val kind = r()
    if (kind < 0.6) {
        // flip a few bytes
        var n = 1 + Math.floor(r() * 8).toInt()
        while (n > 0) {
            val at = Math.floor(r() * out.size).toInt()
            out[at] = Math.floor(r() * 256).toInt().toByte()
            n--
        }
        return out
    }
    if (kind < 0.8) return out.copyOf(Math.floor(r() * out.size).toInt()) // truncated download
    // a run of 0xFF: maxes out sizes and offsets
    val at = Math.floor(r() * out.size).toInt()
    out.fill(0xff.toByte(), at, minOf(out.size, at + 4 + Math.floor(r() * 8).toInt()))
    return out
}

private const val CASES = 150

private class Work(var reads: Long = 0, var read: Long = 0, var pauses: Long = 0, var written: Long = 0)

/** Convert `bytes`, counting the work: reads of the file (and bytes read), pauses, and bytes written. */
private fun counted(bytes: ByteArray, name: String): Work {
    val work = Work()
    val file = BytesSource(bytes)
    val src = object : ByteSource {
        override val size: Long get() = file.size
        override fun read(offset: Long, length: Int): ByteArray {
            val b = file.read(offset, length)
            work.reads++
            work.read += b.size
            return b
        }
    }
    val sink = MemorySink()
    // pause() asks this on every call: the JVM's count of what the TS awaited as pause().
    val cancelled = {
        work.pauses++
        false
    }
    try {
        ingestBook(IngestContext(src, sink, name, cancelled = cancelled), name)
    } catch (_: Exception) {
        // An error is a fine end; a JVM Error (stack overflow, out of memory) is not, and fails the test.
    }
    work.written = sink.bytesWritten
    for (image in sink.images.values) {
        work.written += when (image) {
            is ByteArray -> image.size
            is String -> image.length
            else -> 0
        }
    }
    return work
}

private fun corruptions(make: () -> ByteArray, name: String) {
    // The TS case had a 120 s limit; a hang must fail, not stall the run.
    assertTimeoutPreemptively(Duration.ofSeconds(120)) {
        val good = make()
        val whole = counted(good, name)
        // Fifty times the book's own: a corruption takes a few times that at most, a loop over a lying size thousands.
        val most = Work(
            reads = 50 * whole.reads,
            read = 50L * good.size,
            pauses = 50 * maxOf(1, whole.pauses),
            written = 50 * maxOf(whole.written, good.size.toLong()),
        )
        val r = rng(name.length * 7919)
        for (i in 0 until CASES) {
            val work = counted(mutate(good, r), name)
            assertTrue(work.reads <= most.reads, "case $i: reads ${work.reads} > ${most.reads}")
            assertTrue(work.read <= most.read, "case $i: read ${work.read} > ${most.read}")
            assertTrue(work.pauses <= most.pauses, "case $i: pauses ${work.pauses} > ${most.pauses}")
            assertTrue(work.written <= most.written, "case $i: written ${work.written} > ${most.written}")
        }
    }
}

class CorruptedBooksTest {
    @Test
    fun `corrupted epub - 150 random corruptions all end in a book or an error, with little more work than the book takes`() =
        corruptions(::epub, "x.epub")

    @Test
    fun `corrupted fb2 - 150 random corruptions all end in a book or an error, with little more work than the book takes`() =
        corruptions(::fb2, "x.fb2")

    @Test
    fun `corrupted mobi - 150 random corruptions all end in a book or an error, with little more work than the book takes`() =
        corruptions(::mobi, "x.mobi")
}

private fun cuts(bytes: ByteArray, at: List<Double> = listOf(0.2, 0.5, 0.9, 0.99)) = at.map { f -> bytes.copyOf(Math.floor(bytes.size * f).toInt()) }

private fun sniff(bytes: ByteArray) = sniffFormat(BytesSource(bytes))

/** Converting `bytes` fails with a message that contains `text` (vitest's toThrow(string)). */
private fun assertFailsWithText(text: String, bytes: ByteArray, name: String) {
    val e = assertFails { ingestBytes(bytes, name) }
    assertTrue(e.message.orEmpty().contains(text), "\"${e.message}\" should contain \"$text\" ($name, ${bytes.size} bytes)")
}

class BooksCutShortTest {
    @Test
    fun `an EPUB or a zipped FB2 is still known for what it is, and said to be damaged`() {
        for ((bytes, format) in listOf(epub() to SniffedFormat.EPUB, zipOf(mapOf("book.fb2" to fb2())) to SniffedFormat.FB2_ZIP)) {
            for (cut in cuts(bytes)) {
                assertEquals(format, sniff(cut))
                // Shared without a name, or picked by its name.
                assertFailsWithText(CUT_SHORT, cut, "document")
                assertFailsWithText(CUT_SHORT, cut, "x.${format.code}")
            }
        }
        // Any other ZIP cut short still isn't a book.
        val docx = zipOf(mapOf("[Content_Types].xml" to enc("<Types/>".repeat(50)), "word/document.xml" to enc("<w:document/>".repeat(200))))
        for (cut in cuts(docx)) assertNull(sniff(cut))
    }

    @Test
    fun `an FB2 cut in its text is damaged - cut in the pictures after it, all its text is still there`() {
        val xml = String(fb2(), Charsets.UTF_8).replace("</FictionBook>", "<binary id=\"p.jpg\" content-type=\"image/jpeg\">${"QUJD".repeat(4000)}</binary></FictionBook>")
        val whole = ingestBytes(enc(xml), "x.fb2")
        for (at in listOf(xml.indexOf("<body>") - 20, xml.indexOf("<body>") + 500, xml.indexOf("</body>") - 3)) {
            val cut = enc(xml.substring(0, at))
            assertEquals(SniffedFormat.FB2, sniff(cut))
            assertFailsWithText(CUT_SHORT, cut, "document")
        }
        val inPicture = ingestBytes(enc(xml.substring(0, xml.indexOf("<binary") + 3000)), "x.fb2")
        assertEquals(whole.blocks, inPicture.blocks)
    }

    @Test
    fun `a MOBI or AZW3 whose text is cut short is still known as a Kindle book, and said to be damaged`() {
        val html = "<html><body>${"<p>Paragraph of text.</p>".repeat(600)}</body></html>"
        for ((bytes, format) in listOf(buildMobi(title = "T", html = html) to SniffedFormat.MOBI, buildMobi(title = "T", html = html, kf8 = true) to SniffedFormat.AZW3)) {
            assertEquals(format.code, ingestBytes(bytes, "x").manifest.format.code)
            for (cut in cuts(bytes)) {
                assertEquals(format, sniff(cut))
                assertFailsWithText(CUT_SHORT, cut, "document")
            }
            // Cut before its list of records ends.
            val head = bytes.copyOf(70)
            val sniffed = sniff(head)
            assertTrue(sniffed == SniffedFormat.MOBI || sniffed == SniffedFormat.AZW3, "$sniffed")
            assertFailsWithText(CUT_SHORT, head, "x.${format.code}")
        }
    }
}

/** Patch the central-directory size fields of one entry. */
private fun lieAboutSize(zip: ByteArray, entry: String, size: Long): ByteArray {
    val out = zip.copyOf()
    val name = enc(entry)
    var p = 0
    while (p + 46 < out.size) {
        if (out[p] == 0x50.toByte() && out[p + 1] == 0x4b.toByte() && out[p + 2] == 1.toByte() && out[p + 3] == 2.toByte()) {
            val len = (out[p + 28].toInt() and 0xff) or ((out[p + 29].toInt() and 0xff) shl 8)
            if (len == name.size && name.indices.all { out[p + 46 + it] == name[it] }) {
                for (i in 0 until 4) out[p + 24 + i] = (size shr (8 * i)).toByte()
                return out
            }
        }
        p++
    }
    error("entry not found")
}

class ZipEntriesThatLieAboutTheirSizeTest {
    @Test
    fun `a package file claiming to be 4 GB is refused, not allocated`() {
        val bad = lieAboutSize(epub(), "OEBPS/content.opf", 0xfffffff0L)
        val zip = ZipArchive.open(BytesSource(bad))
        assertFailsWith<BookError> { zip.read(zip.find("OEBPS/content.opf")!!) }
        assertFailsWith<BookError> { ingestBytes(bad, "x.epub") }
    }

    @Test
    fun `a chapter that inflates far past its declared size (a zip bomb) is stopped`() {
        // The TS packed this at level 9; zipOf's level 6 packs 8 MB of spaces just as small for what is tested.
        val bomb = zipOf(
            linkedMapOf(
                "mimetype" to enc("application/epub+zip"),
                "META-INF/container.xml" to enc("<container><rootfiles><rootfile full-path=\"c.opf\"/></rootfiles></container>"),
                "c.opf" to enc("<package><manifest><item id=\"a\" href=\"a.xhtml\" media-type=\"application/xhtml+xml\"/></manifest><spine><itemref idref=\"a\"/></spine></package>"),
                "a.xhtml" to ByteArray(8 * 1024 * 1024) { 0x20 },
            ),
        )
        // Declared as 1 KB, really 8 MB.
        val bad = lieAboutSize(bomb, "a.xhtml", 1024)
        assertFailsWith<BookError> { ingestBytes(bad, "x.epub") }
    }

    @Test
    fun `real entries up to the limit still read`() {
        assertTrue(MAX_ENTRY_BYTES >= 512 * 1024 * 1024)
        val zip = ZipArchive.open(BytesSource(epub()))
        assertEquals("application/epub+zip", String(zip.read(zip.find("mimetype")!!), Charsets.UTF_8))
    }
}

private val SAFE_NAME = Regex("^[A-Za-z0-9._-]+$")

class HostileNamesTest {
    @Test
    fun `hostile names never become file paths (zip-slip) - images and covers are written under safe names only`() {
        val evil = "../../../library.json"
        val book = zipOf(
            linkedMapOf(
                "mimetype" to enc("application/epub+zip"),
                "META-INF/container.xml" to enc("<container><rootfiles><rootfile full-path=\"c.opf\"/></rootfiles></container>"),
                "c.opf" to enc(
                    "<package><metadata><meta name=\"cover\" content=\"cv\"/></metadata><manifest><item id=\"cv\" href=\"$evil\" media-type=\"image/png\"/>" +
                        "<item id=\"a\" href=\"a.xhtml\" media-type=\"application/xhtml+xml\"/></manifest><spine><itemref idref=\"a\"/></spine></package>",
                ),
                "a.xhtml" to enc("<p>x<img src=\"$evil\"/><img src=\"/etc/passwd\"/></p>"),
                evil.replace(Regex("^(\\.\\./)+"), "") to bytesOf(137, 80, 78, 71),
            ),
        )
        val r = ingestBytes(book, "x.epub")
        for (n in r.sink.images.keys) assertTrue(SAFE_NAME.matches(n), n)
        for (ref in r.manifest.images.values) if (ref is ImageRef.File) assertTrue(SAFE_NAME.matches(ref.file), ref.file)

        val fb = enc(
            "<FictionBook><body><section><p>x<image l:href=\"#../../evil\"/></p></section></body>" +
                "<binary id=\"../../evil\" content-type=\"image/png\">iVBORw0KGgo=</binary></FictionBook>",
        )
        val f = ingestBytes(fb, "x.fb2")
        assertTrue(f.sink.images.isNotEmpty())
        for (n in f.sink.images.keys) assertTrue(SAFE_NAME.matches(n), n)
    }
}

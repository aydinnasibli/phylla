// Edge cases found in the pre-release audit; each failed before its fix.
package com.aydinnasibli.phylla.core.engine

import java.net.URI
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertNotNull
import kotlin.test.assertTrue

class EngineEdgeTest {
    /** A minimal EPUB with the given chapters (file name -> XHTML) and nav entries. */
    private fun epub(chapters: Map<String, String>, navLis: String = ""): LinkedHashMap<String, ByteArray> {
        val names = chapters.keys.toList()
        val items = names.mapIndexed { i, n -> "<item id=\"c$i\" href=\"${encodeUri(n)}\" media-type=\"application/xhtml+xml\"/>" }.joinToString("")
        val spine = names.indices.joinToString("") { "<itemref idref=\"c$it\"/>" }
        val f = LinkedHashMap<String, ByteArray>()
        f["mimetype"] = enc("application/epub+zip")
        f["META-INF/container.xml"] = enc("<container><rootfiles><rootfile full-path=\"OEBPS/content.opf\"/></rootfiles></container>")
        f["OEBPS/content.opf"] = enc(
            "<package><metadata><dc:title>T</dc:title></metadata><manifest>$items<item id=\"nav\" href=\"nav.xhtml\" media-type=\"application/xhtml+xml\" properties=\"nav\"/></manifest><spine>$spine</spine></package>",
        )
        f["OEBPS/nav.xhtml"] = enc("<html><body><nav epub:type=\"toc\"><ol>$navLis</ol></nav></body></html>")
        for ((n, html) in chapters) f["OEBPS/$n"] = enc(html)
        return f
    }

    /** JavaScript's encodeURI for a file name (no reserved characters in the names used here). */
    private fun encodeUri(s: String): String = URI(null, null, s, null).toASCIIString()

    private fun texts(r: Ingested): List<String> = r.blocks.map(::blockText)

    // EPUB edge cases

    @Test
    fun `a Turkish İ before a style does not swallow the chapter`() {
        val r = ingestBytes(
            zipOf(epub(mapOf("a.xhtml" to "<html><head><title>İlk</title><style>p{}</style></head><body><p>Salam dünya</p></body></html>"))),
            "x.epub",
        )
        assertEquals(listOf("Salam dünya"), texts(r))
    }

    @Test
    fun `a namespaced svg-style ends where it should`() {
        val r = ingestBytes(
            zipOf(epub(mapOf("a.xhtml" to "<html><body><p>Before</p><svg:svg><svg:style>.a{}</svg:style></svg:svg><p>After</p></body></html>"))),
            "x.epub",
        )
        assertEquals(listOf("Before", "After"), texts(r))
    }

    @Test
    fun `a huge data URI image is skipped, not turned into text`() {
        val big = "A".repeat(200_000)
        val files = epub(mapOf("a.xhtml" to "<html><body><p>Before</p><p><img alt=\"x\" src=\"data:image/png;base64,$big\"/></p><p>After</p></body></html>"))
        val r = ingestBytes(zipOf(files, stored = files.keys), "x.epub")
        assertEquals(listOf("Before", "After"), texts(r))
    }

    @Test
    fun `reads UTF-8 file names written without the UTF-8 flag`() {
        val z = zipOf(epub(mapOf("Глава.xhtml" to "<p>Привет</p>")))
        fun at(i: Int) = z[i].toInt() and 0xff
        var i = 0
        while (i + 10 < z.size) {
            if (at(i) == 0x50 && at(i + 1) == 0x4b && at(i + 2) == 3 && at(i + 3) == 4) z[i + 7] = (at(i + 7) and 0x08.inv()).toByte()
            if (at(i) == 0x50 && at(i + 1) == 0x4b && at(i + 2) == 1 && at(i + 3) == 2) z[i + 9] = (at(i + 9) and 0x08.inv()).toByte()
            i++
        }
        assertEquals(listOf("Привет"), texts(ingestBytes(z, "x.epub")))
    }

    @Test
    fun `a TOC anchor on a heading after loose text points at the heading`() {
        val r = ingestBytes(
            zipOf(
                epub(
                    mapOf("a.xhtml" to "<html><body><div>Loose intro text<h2 id=\"c2\">Chapter Two</h2><p>Body</p></div></body></html>"),
                    "<li><a href=\"a.xhtml#c2\">Chapter Two</a></li>",
                ),
            ),
            "x.epub",
        )
        val b = r.manifest.toc.first { it.t == "Chapter Two" }.b
        assertEquals("Chapter Two", blockText(r.blocks[b]))
    }

    @Test
    fun `percent-encoded fragments find their ids`() {
        val r = ingestBytes(
            zipOf(
                epub(
                    mapOf("a.xhtml" to "<html><body><p>One</p><p>Two</p><h2 id=\"гл1\">Глава</h2><p>Text</p></body></html>"),
                    "<li><a href=\"a.xhtml#%D0%B3%D0%BB1\">Глава</a></li>",
                ),
            ),
            "x.epub",
        )
        val b = r.manifest.toc.first { it.t == "Глава" }.b
        assertEquals("Глава", blockText(r.blocks[b]))
    }

    // FB2 notes

    @Test
    fun `footnotes are neither TOC entries nor separate chapters`() {
        val notes = (1..5).joinToString("") { n -> "<section id=\"n$n\"><title><p>$n</p></title><p>Note $n</p></section>" }
        val xml = "<?xml version=\"1.0\" encoding=\"utf-8\"?><FictionBook><body><section><title><p>Chapter</p></title><p>Text<a l:href=\"#n1\" type=\"note\">1</a></p></section></body><body name=\"notes\"><title><p>Notes</p></title>$notes</body></FictionBook>"
        val r = ingestBytes(enc(xml), "b.fb2")
        assertEquals(listOf("Chapter", "Notes"), r.manifest.toc.map { it.t })
        assertTrue(r.manifest.chunks.size <= 2)
        assertNotNull(r.manifest.notes?.get("#n1"))
    }

    // FB2 pictures

    // Its base64 is cleaned a slice at a time as it arrives, not all at once at
    // its end; how long the longest slice takes is measured by the stress
    // benchmark (bench/), not here: a timing in a unit test fails on a busy machine.
    @Test
    fun `a big picture comes through whole, cleaned of line breaks`() {
        val line = "QUJDREVGR0hJSktMTU5PUFFSU1RVVldYWVphYmNkZWZnaGlqa2xtbm9wcXJzdHV2\n"
        val b64 = line.repeat(300_000) // ~20 MB
        val xml = enc("<?xml version=\"1.0\" encoding=\"utf-8\"?><FictionBook><body><section><p>Text.</p></section></body><binary id=\"big\" content-type=\"image/jpeg\">$b64</binary></FictionBook>")
        val sink = MemorySink()
        ingestBook(IngestContext(BytesSource(xml), sink, "b"), "b.fb2")
        assertEquals(b64.replace("\n", ""), sink.images["b_big.jpg"])
    }

    // TXT headings

    @Test
    fun `sentences starting with Part or Book stay paragraphs, real headings are found`() {
        val txt = "He was tired.\nPart of me wanted to stay.\nBook me a flight, she said.\nChapter 12\nThe end came.\nPart II: The Return\nГлава первая\n"
        val r = ingestBytes(enc(txt), "a.txt")
        assertEquals(listOf("Chapter 12", "Part II: The Return", "Глава первая"), r.manifest.toc.map { it.t })
    }

    @Test
    fun `a text with no name (shared under an id) is titled by its first line`() {
        val r = ingestBytes(enc("\n  The Old Man and the Sea  \n\nHe was an old man who fished alone.\n"), "Untitled")
        assertEquals("The Old Man and the Sea", r.manifest.title)
        val long = ingestBytes(enc("It was the best of times, it was the worst of times, it was the age of wisdom, it was the age of foolishness.\n"), "Untitled")
        assertEquals("It was the best of times, it was the worst of times, it was…", long.manifest.title)
        // A real name is kept.
        assertEquals("Notes from Underground", ingestBytes(enc("First line.\n"), "Notes from Underground").manifest.title)
    }

    @Test
    fun `a long run without spaces never splits an emoji in half`() {
        val r = ingestBytes(enc("a" + "😀".repeat(5000)), "e.txt")
        for (t in texts(r)) {
            assertFalse(t.isNotEmpty() && t.first().isLowSurrogate())
            assertFalse(t.isNotEmpty() && t.last().isHighSurrogate())
        }
    }

    // PalmDOC text

    @Test
    fun `keeps paragraph breaks and treats less-than and & as text`() {
        val book = uncompressedMobi("Line one & more\nLine two <b>\n\nSecond para here.", "Plain")
        // Make it a plain PalmDOC file: type TEXtREAd, no MOBI header.
        enc("TEXtREAd").copyInto(book, 60)
        val rec0 = be32(book, 78).toInt()
        enc("XXXX").copyInto(book, rec0 + 16)
        val r = ingestBytes(book, "plain.pdb")
        assertEquals(listOf("Line one & more", "Line two <b>", "Second para here."), texts(r))
    }

    /**
     * test/mobiFixture.ts's buildMobi with only what the PalmDOC case uses:
     * KF7, PalmDOC compression 1 (none), no images, no trailing entries, no author.
     */
    private fun uncompressedMobi(html: String, title: String): ByteArray {
        fun u16(n: Int) = listOf((n shr 8) and 255, n and 255)
        fun u32(n: Long) = listOf(((n ushr 24) and 255).toInt(), ((n ushr 16) and 255).toInt(), ((n ushr 8) and 255).toInt(), (n and 255).toInt())
        fun ints(b: ByteArray) = b.map { it.toInt() and 0xff }

        val textBytes = enc(html)
        val textRecs = ArrayList<ByteArray>()
        var p = 0
        while (p < textBytes.size) {
            var end = minOf(textBytes.size, p + 4096)
            while (end < textBytes.size && (textBytes[end].toInt() and 0xc0) == 0x80) end--
            textRecs.add(textBytes.copyOfRange(p, end))
            p = end
        }
        val firstImage = 0xffffffffL

        val titleBytes = enc(title)
        val exthBody = u32(503) + u32((titleBytes.size + 8).toLong()) + ints(titleBytes)
        val exthLen = 12 + exthBody.size
        val exthPad = (4 - (exthLen % 4)) % 4
        val exthBlock = ints(enc("EXTH")) + u32((exthLen + exthPad).toLong()) + u32(1) + exthBody + List(exthPad) { 0 }

        val headerLength = 232
        val nameOffset = 16 + headerLength + exthBlock.size
        val mobi = IntArray(headerLength)
        fun put(off: Int, bytes: List<Int>) = bytes.forEachIndexed { k, b -> mobi[off - 16 + k] = b }
        put(16, ints(enc("MOBI")))
        put(20, u32(headerLength.toLong()))
        put(24, u32(2))
        put(28, u32(65001))
        put(32, u32(0x12345678))
        put(36, u32(6))
        for (off in 40 until 80 step 4) put(off, u32(0xffffffffL))
        put(80, u32((textRecs.size + 1).toLong()))
        put(84, u32(nameOffset.toLong()))
        put(88, u32(titleBytes.size.toLong()))
        put(92, u32(9))
        put(104, u32(6))
        put(108, u32(firstImage))
        put(128, u32(0x50))
        put(164, u32(0xffffffffL))
        put(192, u16(1) + u16(textRecs.size))
        put(196, u32(1))
        put(240, u32(0))
        put(244, u32(0xffffffffL))

        val palmdoc = u16(1) + listOf(0, 0) + u32(textBytes.size.toLong()) + u16(textRecs.size) + u16(4096) + u16(0) + listOf(0, 0)
        val rec0 = (palmdoc + mobi.toList() + exthBlock + ints(titleBytes) + listOf(0, 0, 0, 0)).map { it.toByte() }.toByteArray()

        val records = ArrayList<ByteArray>()
        records.add(rec0)
        records.addAll(textRecs)
        records.add(bytesOf(0xe9, 0x8e, 0x0d, 0x0a)) // EOF record

        // Palm database header + record list.
        val pdbHeader = ByteArray(78)
        enc(title.replace(Regex("[^A-Za-z0-9]"), "_").take(31)).copyInto(pdbHeader, 0)
        enc("BOOKMOBI").copyInto(pdbHeader, 60)
        u16(records.size).forEachIndexed { k, b -> pdbHeader[76 + k] = b.toByte() }
        val listLen = records.size * 8 + 2
        var offset = 78 + listLen
        val list = ArrayList<Int>()
        records.forEachIndexed { k, r ->
            list.addAll(u32(offset.toLong()))
            list.addAll(listOf(0, (2 * k) shr 16, ((2 * k) shr 8) and 255, (2 * k) and 255))
            offset += r.size
        }
        list.addAll(listOf(0, 0))
        val out = ByteArray(offset)
        pdbHeader.copyInto(out, 0)
        list.forEachIndexed { k, b -> out[78 + k] = b.toByte() }
        var q = 78 + listLen
        for (r in records) {
            r.copyInto(out, q)
            q += r.size
        }
        return out
    }
}

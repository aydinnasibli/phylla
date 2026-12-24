package com.aydinnasibli.phylla.core.engine

import java.nio.charset.Charset
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNull
import kotlin.test.assertTrue

class EngineTest {
    private fun encodingOf(label: String): Encoding = Encoding.entries.first { it.label == label }

    private fun encodeLegacy(s: String, encoding: String): ByteArray {
        // Build the reverse table from our own decoder; a later byte wins, as in the TS test.
        val d = createDecoder(encodingOf(encoding))
        val rev = HashMap<String, Int>()
        for (b in 0 until 256) rev[d.decode(byteArrayOf(b.toByte()))] = b
        val out = ArrayList<Byte>()
        var i = 0
        while (i < s.length) {
            val cp = s.codePointAt(i)
            val ch = String(Character.toChars(cp))
            out.add((rev[ch] ?: 63).toByte())
            i += ch.length
        }
        return out.toByteArray()
    }

    private fun kindAndText(b: Block): Pair<String, String?> = b.k.code to (if (b.k == BlockKind.IMG) b.s else blockText(b))

    /** The chapters under OEBPS/text/, with a nav, a cover and `extra` files. */
    private fun sampleEpub(chapters: Map<String, String>, extra: Map<String, ByteArray> = emptyMap()): ByteArray {
        val items = chapters.keys.mapIndexed { i, n -> "<item id=\"c$i\" href=\"text/$n\" media-type=\"application/xhtml+xml\"/>" }.joinToString("")
        val spine = chapters.keys.indices.joinToString("") { "<itemref idref=\"c$it\"/>" }
        val files = LinkedHashMap<String, ByteArray>()
        files["mimetype"] = enc("application/epub+zip")
        files["META-INF/container.xml"] =
            enc("<?xml version=\"1.0\"?><container><rootfiles><rootfile full-path=\"OEBPS/content.opf\"/></rootfiles></container>")
        files["OEBPS/content.opf"] = enc(
            "<?xml version=\"1.0\"?><package><metadata><dc:title>Test &amp; Book</dc:title><dc:creator>A. Author</dc:creator>" +
                "<meta name=\"cover\" content=\"cov\"/></metadata><manifest>$items" +
                "<item id=\"nav\" href=\"nav.xhtml\" media-type=\"application/xhtml+xml\" properties=\"nav\"/>" +
                "<item id=\"cov\" href=\"img/cover.jpg\" media-type=\"image/jpeg\"/></manifest><spine>$spine</spine></package>",
        )
        files["OEBPS/nav.xhtml"] = enc(
            "<html><body><nav epub:type=\"toc\"><ol><li><a href=\"text/one.xhtml\">One</a><ol>" +
                "<li><a href=\"text/one.xhtml#deep\">Deep part</a></li></ol></li>" +
                "<li><a href=\"text/two%20b.xhtml\">Two</a></li></ol></nav></body></html>",
        )
        files["OEBPS/img/cover.jpg"] = bytesOf(0xff, 0xd8, 0xff, 1, 2, 3)
        files.putAll(extra)
        for ((n, html) in chapters) files["OEBPS/text/$n"] = enc(html)
        return zipOf(files)
    }

    // decoders

    @Test
    fun `decodes UTF-8 split at every byte boundary`() {
        val text = "Hello — Привет — 你好 — 😀 end"
        val bytes = enc(text)
        for (cut in 0..bytes.size) {
            val d = Utf8Decoder()
            assertEquals(text, d.decode(bytes.copyOfRange(0, cut)) + d.decode(bytes.copyOfRange(cut, bytes.size)) + d.end())
        }
    }

    // The TS compared with Node's TextDecoder; here the JDK's decoder for the same label is the reference.
    private fun matchesPlatform(e: String) {
        val all = (128 until 256).filter { !(e == "windows-1251" && it == 0x98) }.map { it.toByte() }.toByteArray()
        assertEquals(String(all, Charset.forName(e)), createDecoder(encodingOf(e)).decode(all))
    }

    @Test
    fun `matches Node for windows-1251`() = matchesPlatform("windows-1251")

    @Test
    fun `matches Node for koi8-r`() = matchesPlatform("koi8-r")

    @Test
    fun `sniffs encodings`() {
        val ru = "Война и мир. Глава первая. Ну что, князь, Генуя и Лукка стали не больше как поместья фамилии Бонапарте."
        assertEquals("utf-8", sniffEncoding(enc(ru)).label)
        assertEquals("windows-1251", sniffEncoding(encodeLegacy(ru, "windows-1251")).label)
        assertEquals("koi8-r", sniffEncoding(encodeLegacy(ru, "koi8-r")).label)
        assertEquals("windows-1252", sniffEncoding(bytesOf(0x63, 0x61, 0x66, 0xe9, 0x20, 0x6f, 0x6b)).label)
    }

    // markup tokenizer

    private class Event(val tag: Boolean, var v: String)

    private fun events(input: String, cuts: List<Int> = emptyList()): List<String> {
        val out = ArrayList<Event>()
        val h = object : MarkupHandler {
            override fun open(name: String, attrs: Map<String, String>, selfClosing: Boolean) {
                out.add(Event(true, "<$name${attrs.entries.joinToString("") { " ${it.key}=${it.value}" }}>"))
            }

            override fun close(name: String) {
                out.add(Event(true, "</$name>"))
            }

            override fun text(text: String) {
                // Merge adjacent text so different slicing gives comparable output.
                val last = out.lastOrNull()
                if (last != null && !last.tag) last.v += text else out.add(Event(false, text))
            }
        }
        val t = MarkupTokenizer(h)
        var prev = 0
        for (c in cuts + input.length) {
            t.feed(input.substring(prev, c))
            prev = c
        }
        t.end()
        return out.map { it.v }
    }

    private val doc =
        "<?xml version=\"1.0\"?><!DOCTYPE html><html><head><style>p { x: \"<b>\" }</style></head>" +
            "<body><p class=\"a\" title='x > y'>Tom &amp; Jerry &mdash; &#x41;&#66; <i>it</i>" +
            "<br/>a < b</p><!-- c <p> --><![CDATA[<raw>]]><svg:image xlink:href=\"i.png\"/></body></html>"

    @Test
    fun `parses tags, attributes, entities, comments and CDATA`() {
        assertEquals(
            listOf(
                "<html>", "<head>", "<style>", "</style>", "</head>", "<body>",
                "<p class=a title=x > y>", "Tom & Jerry — AB ", "<i>", "it", "</i>", "<br>", "</br>",
                "a < b", "</p>", "<raw>", "<image xlink:href=i.png>", "</image>", "</body>", "</html>",
            ),
            events(doc),
        )
    }

    @Test
    fun `gives identical results however the input is sliced`() {
        val whole = events(doc)
        for (c in 1 until doc.length) assertEquals(whole, events(doc, listOf(c)))
    }

    // runs

    @Test
    fun `slices styled runs`() {
        assertEquals(listOf(Run("b"), Run("cd", BOLD), Run("e")), sliceRuns(listOf(Run("ab"), Run("cd", BOLD), Run("ef")), 1, 5))
    }

    // TXT

    @Test
    fun `joins hard-wrapped lines into paragraphs separated by blank lines`() {
        val txt = "Chapter 1\r\n\r\nIt was a dark\r\nand stormy night.\r\n\r\nThe end\r\ncame.\r\n\r\nChapter 2\r\n\r\nMore."
        val r = ingestBytes(enc(txt), "book.txt")
        assertEquals(
            listOf(
                "h" to "Chapter 1",
                "p" to "It was a dark and stormy night.",
                "p" to "The end came.",
                "h" to "Chapter 2",
                "p" to "More.",
            ),
            r.blocks.map { it.k.code to blockText(it) },
        )
        assertEquals(listOf("Chapter 1", "Chapter 2"), r.manifest.toc.map { it.t })
    }

    @Test
    fun `treats every line as a paragraph when there are no blank lines`() {
        val r = ingestBytes(enc("One line.\nTwo line.\nThree line.\nFour.\n"), "b.txt")
        assertEquals(listOf("One line.", "Two line.", "Three line.", "Four."), r.blocks.map(::blockText))
    }

    @Test
    fun `handles cp1251 text and huge lines without line breaks`() {
        val word = "слово "
        val line = word.repeat(60_000) // 360k chars, no newline
        val bytes = encodeLegacy(line + "\n" + "Конец.", "windows-1251")
        val r = ingestBytes(bytes, "big.txt")
        val text = r.blocks.map(::blockText)
        assertEquals("Конец.", text.last())
        assertTrue(text.maxOf { it.length } <= MAX_BLOCK + MAX_BLOCK / 2)
        assertEquals(line.trim(), text.dropLast(1).joinToString(""))
        assertTrue(r.blocks.subList(1, r.blocks.size - 1).all { it.c == 1 })
        assertTrue(r.manifest.chunks.size > 5)
    }

    // EPUB

    @Test
    fun `extracts metadata, text, styles, images and resolves the TOC`() {
        val epub = sampleEpub(
            linkedMapOf(
                "one.xhtml" to
                    "<html><head><title>x</title></head><body><h1>Chapter <em>One</em></h1><p>First <b>bold</b> para.</p>" +
                    "<div><p>Nested</p> tail text</div><p><img src=\"../img/pic.png\"/></p><p id=\"deep\">Deep para<sup>1</sup></p></body></html>",
                "two b.xhtml" to "<html><body><blockquote><p>Quote</p></blockquote><ul><li>a</li><li>b</li></ul></body></html>",
            ),
            linkedMapOf("OEBPS/img/pic.png" to bytesOf(137, 80, 78, 71)),
        )
        val r = ingestBytes(epub, "x.epub")
        assertEquals("Test & Book", r.manifest.title)
        assertEquals("A. Author", r.manifest.author)
        assertEquals(
            listOf(
                "h" to "Chapter One",
                "p" to "First bold para.",
                "p" to "Nested",
                "p" to "tail text",
                "img" to "OEBPS/img/pic.png",
                "p" to "Deep para1",
                "q" to "Quote",
                "p" to "• a",
                "p" to "• b",
            ),
            r.blocks.map(::kindAndText),
        )
        assertEquals(listOf(Run("Chapter "), Run("One", ITALIC)), r.blocks[0].r)
        assertEquals(listOf(Run("First "), Run("bold ", BOLD), Run("para.")), r.blocks[1].r)
        assertEquals(listOf(Run("Deep para"), Run("1", SUP)), r.blocks[5].r)
        assertEquals(
            listOf(TocEntry("One", 0, 0), TocEntry("Deep part", 1, 5), TocEntry("Two", 0, 6)),
            r.manifest.toc,
        )
        assertEquals("png", (r.manifest.images["OEBPS/img/pic.png"] as ImageRef.Zip).ext)
        assertEquals("__cover", r.manifest.cover)
        assertTrue(r.sink.images.containsKey("cover.jpg"))
    }

    @Test
    fun `starts each chapter in a new chunk`() {
        val epub = sampleEpub(linkedMapOf("one.xhtml" to "<p>a</p>", "two b.xhtml" to "<p>b</p>"))
        assertEquals(listOf(ChunkStart(0, 0), ChunkStart(1, 1)), ingestBytes(epub, "x.epub").manifest.chunks)
    }

    @Test
    fun `says which chunks start a chapter, also after one ending exactly at the size limit`() {
        // Chapter one fills its chunk to the character limit with its last paragraph; chapter two is long enough to be cut for size.
        fun para(c: String) = "<p>${c.repeat(1999)}.</p>"
        val epub = sampleEpub(
            linkedMapOf(
                "one.xhtml" to "<html><body>${para("a").repeat(CHUNK_CHARS / 2000)}</body></html>",
                "two b.xhtml" to "<html><body>${para("b").repeat(20)}</body></html>",
            ),
        )
        val r = ingestBytes(epub, "x.epub")
        assertEquals(listOf(0, 15, 30), r.manifest.chunks.map { it.block })
        // Chunk 1 starts chapter two (though chunk 0 was cut for size right before it); chunk 2 is cut for size.
        assertEquals(listOf(1), r.manifest.opens)
        assertEquals(listOf(false, true, false), r.sink.infos.map { it!!.opens })
        // The same with a chunk full of blocks.
        val many = sampleEpub(linkedMapOf("one.xhtml" to "<html><body>${"<p>x</p>".repeat(600)}</body></html>", "two b.xhtml" to "<p>b</p>"))
        assertEquals(listOf(1), ingestBytes(many, "x.epub").manifest.opens)
    }

    // FB2

    @Test
    fun `parses a windows-1251 FB2 with sections, poems, notes and images`() {
        val xml =
            "<?xml version=\"1.0\" encoding=\"windows-1251\"?><FictionBook xmlns:l=\"http://www.w3.org/1999/xlink\"><description><title-info>" +
                "<author><first-name>Лев</first-name><last-name>Толстой</last-name></author><book-title>Война и мир</book-title>" +
                "<lang>ru</lang><coverpage><image l:href=\"#cover.jpg\"/></coverpage></title-info></description>" +
                "<body><title><p>Война и мир</p></title><section><title><p>Часть первая</p></title>" +
                "<section><title><p>I</p></title><p>Ну, <emphasis>князь</emphasis>.<a l:href=\"#n1\" type=\"note\">1</a></p>" +
                "<empty-line/><poem><stanza><v>Строка один</v><v>Строка два</v></stanza></poem><image l:href=\"#pic\"/></section></section></body>" +
                "<binary id=\"cover.jpg\" content-type=\"image/jpeg\">/9j/AAEC</binary><binary id=\"pic\" content-type=\"image/png\">iVBORw==</binary></FictionBook>"
        val r = ingestBytes(encodeLegacy(xml, "windows-1251"), "w.fb2")
        assertEquals("Война и мир", r.manifest.title)
        assertEquals("Лев Толстой", r.manifest.author)
        assertEquals(
            listOf(
                "h" to "Война и мир",
                "h" to "Часть первая",
                "h" to "I",
                "p" to "Ну, князь.1",
                "sp" to "",
                "v" to "Строка один",
                "v" to "Строка два",
                "sp" to "",
                "img" to "pic",
            ),
            r.blocks.map(::kindAndText),
        )
        assertEquals(listOf(Run("Ну, "), Run("князь", ITALIC), Run("."), Run("1", SUP or LINK, "#n1")), r.blocks[3].r)
        assertEquals(listOf(TocEntry("Часть первая", 0, 1), TocEntry("I", 1, 2)), r.manifest.toc)
        assertEquals("cover.jpg", r.manifest.cover)
        assertEquals("iVBORw==", r.sink.images["b_pic.png"])
    }

    @Test
    fun `reads an FB2 inside a zip`() {
        val xml = "<?xml version=\"1.0\" encoding=\"utf-8\"?><FictionBook><body><section><p>Hi</p></section></body></FictionBook>"
        val r = ingestBytes(zipOf(mapOf("book.fb2" to enc(xml))), "book.fb2.zip")
        assertEquals(BookFormat.FB2, r.manifest.format)
        assertEquals(listOf("Hi"), r.blocks.map(::blockText))
    }

    // TXT headings

    @Test
    fun `detects non-Latin chapter headings`() {
        val r = ingestBytes(enc("Глава 1\nТекст.\nГлава вторая\nЕщё текст.\nFəsil 3\nSon.\n"), "r.txt")
        assertEquals(listOf("Глава 1", "Глава вторая", "Fəsil 3"), r.manifest.toc.map { it.t })
    }

    // footnotes

    @Test
    fun `links EPUB note references to the note blocks`() {
        val epub = sampleEpub(
            linkedMapOf(
                "one.xhtml" to "<p>Text<a href=\"two%20b.xhtml#n1\"><sup>1</sup></a> more <a href=\"http://x.org\">web</a>.</p>",
                "two b.xhtml" to "<h2>Notes</h2><aside id=\"n1\"><p>First note.</p><p>Second para.</p></aside><p id=\"n2\">Other</p>",
            ),
        )
        val r = ingestBytes(epub, "x.epub")
        assertEquals(listOf(Run("Text"), Run("1", SUP or LINK, "OEBPS/text/two b.xhtml#n1"), Run(" more web.")), r.blocks[0].r)
        assertEquals(BlockRange(2, 4), r.manifest.notes?.get("OEBPS/text/two b.xhtml#n1"))
        assertNull(r.manifest.notes?.get("OEBPS/text/two b.xhtml#n2"))
    }

    @Test
    fun `links FB2 note references to note sections`() {
        val xml =
            "<?xml version=\"1.0\" encoding=\"utf-8\"?><FictionBook xmlns:l=\"http://www.w3.org/1999/xlink\"><body><section><p>Word<a l:href=\"#n1\" type=\"note\">[1]</a>.</p></section></body>" +
                "<body name=\"notes\"><section id=\"n1\"><title><p>1</p></title><p>The note.</p></section></body></FictionBook>"
        val r = ingestBytes(enc(xml), "n.fb2")
        assertEquals(listOf(Run("Word"), Run("[1]", SUP or LINK, "#n1"), Run(".")), r.blocks[0].r)
        assertEquals(BlockRange(1, 3), r.manifest.notes?.get("#n1"))
        assertEquals(listOf("1", "The note."), r.blocks.subList(1, 3).map(::blockText))
    }
}

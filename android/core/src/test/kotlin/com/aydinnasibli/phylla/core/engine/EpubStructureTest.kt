// EPUB structure the converter used to get wrong: what's in the spine, how
// contents and covers are found, links back from notes, file names written
// by macOS, and books with nothing in them.
package com.aydinnasibli.phylla.core.engine

import java.text.Normalizer
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFailsWith
import kotlin.test.assertNotNull
import kotlin.test.assertNull
import kotlin.test.assertTrue

class EpubStructureTest {
    private fun jpeg(n: Int = 3000): ByteArray {
        val b = ByteArray(n)
        bytesOf(0xff, 0xd8, 0xff, 0xe0).copyInto(b)
        for (i in 4 until n) b[i] = ((i * 7919) and 0xff).toByte()
        return b
    }

    private fun shown(r: Ingested): List<String> = r.blocks.map { if (it.k == BlockKind.IMG) "[img ${it.s}]" else blockText(it) }

    // the spine

    @Test
    fun `a picture in the spine is a picture page, not pages of binary text`() {
        val r = ingestBytes(
            makeEpub(
                EpubParts(
                    chapters = mapOf("c1.xhtml" to xhtml("<p>Text page</p>")),
                    items = "<item id=\"pg\" href=\"images/p1.jpg\" media-type=\"image/jpeg\"/>",
                    spine = listOf("c0", "pg"),
                    files = mapOf("OEBPS/images/p1.jpg" to jpeg()),
                ),
            ),
            "x.epub",
        )
        assertEquals(listOf("Text page", "[img OEBPS/images/p1.jpg]"), shown(r))
    }

    @Test
    fun `an SVG page shows its picture, not its title or description, a stylesheet in the spine shows nothing`() {
        val svg = "<?xml version=\"1.0\"?><svg xmlns=\"http://www.w3.org/2000/svg\" xmlns:xlink=\"http://www.w3.org/1999/xlink\"><title>Cover</title><desc>A drawing of a ship</desc><image width=\"600\" height=\"800\" xlink:href=\"images/cover.jpg\"/></svg>"
        val r = ingestBytes(
            makeEpub(
                EpubParts(
                    chapters = mapOf("c1.xhtml" to xhtml("<p>Text</p>")),
                    items = "<item id=\"sv\" href=\"cover.svg\" media-type=\"image/svg+xml\"/><item id=\"st\" href=\"style.css\" media-type=\"text/css\"/>",
                    spine = listOf("sv", "st", "c0"),
                    files = linkedMapOf("OEBPS/cover.svg" to svg, "OEBPS/images/cover.jpg" to jpeg(), "OEBPS/style.css" to "p { color: red }"),
                ),
            ),
            "x.epub",
        )
        assertEquals(listOf("[img OEBPS/images/cover.jpg]", "Text"), shown(r))
    }

    @Test
    fun `a book with nothing to show is refused with a clear message`() {
        val empty = zipOf(
            linkedMapOf(
                "mimetype" to enc("application/epub+zip"),
                "META-INF/container.xml" to enc("<container><rootfiles><rootfile full-path=\"c.opf\"/></rootfiles></container>"),
                "c.opf" to enc("<package><metadata><dc:title>Empty</dc:title></metadata><manifest/><spine/></package>"),
            ),
        )
        val e = assertFailsWith<Exception> { ingestBytes(empty, "x.epub") }
        assertTrue(Regex("empty").containsMatchIn(e.message ?: ""), e.message)
    }

    // contents

    @Test
    fun `entries whose link differs from the file only in case, or uses dot-slash and dot-dot`() {
        val r = ingestBytes(
            makeEpub(
                EpubParts(
                    chapters = linkedMapOf(
                        "Text/Chapter1.xhtml" to xhtml("<h1>One</h1><p>a</p>"),
                        "Text/ch2.xhtml" to xhtml("<h1>Two</h1><p>b</p>"),
                        "Text/ch3.xhtml" to xhtml("<h1>Three</h1>"),
                    ),
                    nav = "<nav epub:type=\"toc\"><ol><li><a href=\"text/chapter1.xhtml\">One</a></li><li><a href=\"Text/CH2.xhtml\">Two</a></li><li><a href=\"./Text/../Text/ch3.xhtml\">Three</a></li></ol></nav>",
                ),
            ),
            "x.epub",
        )
        assertEquals(listOf(TocEntry("One", 0, 0), TocEntry("Two", 0, 2), TocEntry("Three", 0, 4)), r.manifest.toc)
    }

    @Test
    fun `a nav whose type has another namespace prefix (ops-type) or a doc-toc role`() {
        for (nav in listOf("<nav xmlns:ops=\"http://www.idpf.org/2007/ops\" ops:type=\"toc\">", "<nav role=\"doc-toc\">")) {
            val r = ingestBytes(
                makeEpub(
                    EpubParts(
                        chapters = linkedMapOf("a.xhtml" to xhtml("<h2>Part A</h2><p>x</p>"), "b.xhtml" to xhtml("<h2>Part B</h2>")),
                        nav = "$nav<ol><li><a href=\"a.xhtml\">Real title A</a></li><li><a href=\"b.xhtml\">Real title B</a></li></ol></nav>",
                    ),
                ),
                "x.epub",
            )
            assertEquals(listOf("Real title A", "Real title B"), r.manifest.toc.map { it.t })
        }
    }

    // covers

    private fun coverFound(metadata: String, items: String, guide: String? = null) {
        val r = ingestBytes(
            makeEpub(
                EpubParts(
                    chapters = mapOf("a.xhtml" to xhtml("<p>x</p>")),
                    metadata = metadata,
                    items = items,
                    guide = guide,
                    files = linkedMapOf("OEBPS/images/cover.jpg" to jpeg(), "OEBPS/cover.xhtml" to xhtml("<div><img src=\"images/cover.jpg\" alt=\"Cover\"/></div>")),
                ),
            ),
            "x.epub",
        )
        assertEquals("__cover", r.manifest.cover)
        assertTrue(r.sink.images.containsKey("cover.jpg"))
    }

    @Test
    fun `found from the metadata naming the picture by its path`() = coverFound(
        "<dc:title>T</dc:title><meta name=\"cover\" content=\"images/cover.jpg\"/>",
        "<item id=\"img1\" href=\"images/cover.jpg\" media-type=\"image/jpeg\" properties=\"cover-image\"/>",
    )

    @Test
    fun `found from the metadata naming an id that isn’t there`() = coverFound(
        "<dc:title>T</dc:title><meta name=\"cover\" content=\"missing\"/>",
        "<item id=\"ci\" href=\"images/cover.jpg\" media-type=\"image/jpeg\" properties=\"cover-image\"/>",
    )

    @Test
    fun `found from the metadata naming the cover page`() = coverFound(
        "<dc:title>T</dc:title><meta name=\"cover\" content=\"cp\"/>",
        "<item id=\"cp\" href=\"cover.xhtml\" media-type=\"application/xhtml+xml\"/>",
    )

    @Test
    fun `found from only the guide`() = coverFound(
        "<dc:title>T</dc:title>",
        "<item id=\"cp\" href=\"cover.xhtml\" media-type=\"application/xhtml+xml\"/>",
        "<reference type=\"cover\" href=\"cover.xhtml\" title=\"Cover\"/>",
    )

    @Test
    fun `found from only a picture called cover`() = coverFound(
        "<dc:title>T</dc:title>",
        "<item id=\"pic\" href=\"images/cover.jpg\" media-type=\"image/jpeg\"/>",
    )

    @Test
    fun `else the picture on a first page that is little more than that picture`() {
        val r = ingestBytes(
            makeEpub(
                EpubParts(
                    chapters = linkedMapOf("cover.xhtml" to xhtml("<p><img src=\"art.png\"/></p>"), "a.xhtml" to xhtml("<p>Text</p>")),
                    files = mapOf("OEBPS/art.png" to bytesOf(0x89, 0x50, 0x4e, 0x47, 0x0d, 0x0a, 0x1a, 0x0a)),
                ),
            ),
            "x.epub",
        )
        assertEquals("__cover", r.manifest.cover)
        val chapterFirst = ingestBytes(
            makeEpub(
                EpubParts(
                    chapters = mapOf("a.xhtml" to xhtml("<p>${"Chapter text. ".repeat(40)}<img src=\"art.png\"/></p>")),
                    files = mapOf("OEBPS/art.png" to bytesOf(0x89, 0x50, 0x4e, 0x47)),
                ),
            ),
            "x.epub",
        )
        assertNull(chapterFirst.manifest.cover)
    }

    // authors

    private fun author(metadata: String): String =
        ingestBytes(makeEpub(EpubParts(chapters = mapOf("a.xhtml" to xhtml("<p>x</p>")), metadata = "<dc:title>T</dc:title>$metadata")), "x.epub").manifest.author

    @Test
    fun `a translator or illustrator listed as a creator isn’t an author (EPUB 2 opf-role)`() {
        assertEquals(
            "Fyodor Dostoyevski",
            author("<dc:creator opf:role=\"aut\">Fyodor Dostoyevski</dc:creator><dc:creator opf:role=\"trl\">Mehmet Özgül</dc:creator><dc:creator opf:role=\"ill\">Ayşe Kaya</dc:creator>"),
        )
    }

    @Test
    fun `nor when the roles are given apart, by id (EPUB 3 meta refines), a creator given no role stays`() {
        val metadata =
            "<dc:creator id=\"c1\">Orhan Pamuk</dc:creator><dc:creator id=\"c2\">Maureen Freely</dc:creator><dc:creator>Second Author</dc:creator>" +
                "<meta refines=\"#c1\" property=\"role\" scheme=\"marc:relators\">aut</meta><meta refines=\"#c2\" property=\"role\" scheme=\"marc:relators\">trl</meta>"
        assertEquals("Orhan Pamuk, Second Author", author(metadata))
    }

    @Test
    fun `when no creator is named an author, all of them are listed, as before`() {
        assertEquals("A. Writer, B. Editor", author("<dc:creator>A. Writer</dc:creator><dc:creator opf:role=\"edt\">B. Editor</dc:creator>"))
    }

    // links

    @Test
    fun `a note’s link back to its reference goes to the reference (an anchor, not a note)`() {
        val r = ingestBytes(
            makeEpub(
                EpubParts(
                    chapters = linkedMapOf(
                        "a.xhtml" to xhtml("<p>Before.</p><p id=\"ref1\">Text<a href=\"notes.xhtml#fn1\">1</a> goes on.</p>"),
                        "notes.xhtml" to xhtml("<p id=\"fn1\"><a href=\"a.xhtml#ref1\">1.</a> The note.</p>"),
                    ),
                ),
            ),
            "x.epub",
        )
        assertNotNull(r.manifest.notes?.get("OEBPS/notes.xhtml#fn1"))
        assertEquals(1, r.manifest.anchors?.get("OEBPS/a.xhtml#ref1"))
        // (At the start of its block: not listed among the offsets.)
        assertEquals(emptyMap(), r.manifest.anchorOffsets)
        assertNull(r.manifest.notes["OEBPS/a.xhtml#ref1"])
    }

    @Test
    fun `a link back to a note’s mark inside a paragraph lands on the mark - its block, and where in it the mark is`() {
        val r = ingestBytes(
            makeEpub(
                EpubParts(
                    chapters = linkedMapOf(
                        "a.xhtml" to xhtml(
                            "<p>Text<a id=\"r1\" href=\"notes.xhtml#n1\">1</a> goes on.</p>" +
                                "<p>Many words, <a id=\"r2\" href=\"notes.xhtml#n2\"><sup>2</sup></a> and on.</p>" +
                                // Past where this long paragraph is split for speed (the mark comes before the split is made).
                                "<p>${"word ".repeat(560)}there<a id=\"r3\" href=\"notes.xhtml#n3\">3</a> ${"more ".repeat(200)}at last.</p>" +
                                "<p>Old style<a name=\"r4\"></a> <a href=\"notes.xhtml#n4\">[4]</a> here.</p>" +
                                "<pre>\n   code<a id=\"r5\" href=\"notes.xhtml#n5\">5</a></pre>" +
                                "<p id=\"r6\">Whole paragraph<a href=\"notes.xhtml#n6\">6</a>.</p>",
                        ),
                        "notes.xhtml" to xhtml((1..6).joinToString("") { n -> "<p id=\"n$n\"><a href=\"a.xhtml#r$n\">$n.</a> Note $n.</p>" }),
                    ),
                ),
            ),
            "x.epub",
        )
        val anchors = r.manifest.anchors ?: emptyMap()
        val anchorOffsets = r.manifest.anchorOffsets ?: emptyMap()
        fun from(id: String) = blockText(r.blocks[anchors.getValue("OEBPS/a.xhtml#$id")]).substring(anchorOffsets["OEBPS/a.xhtml#$id"] ?: 0)
        assertEquals("1 goes on.", from("r1"))
        assertEquals("2 and on.", from("r2"))
        assertTrue(from("r3").startsWith("3 more more "), from("r3"))
        assertEquals(1, r.blocks[anchors.getValue("OEBPS/a.xhtml#r3")].c)
        assertEquals("[4] here.", from("r4"))
        assertEquals("5", from("r5"))
        // At the start of its block: not listed (0).
        assertEquals("Whole paragraph6.", from("r6"))
        assertEquals(listOf("r1", "r2", "r3", "r4", "r5").map { "OEBPS/a.xhtml#$it" }, anchorOffsets.keys.sorted())
    }

    @Test
    fun `a contents page’s links go to their chapters, a note’s mark, or a link to a note, opens the note`() {
        val r = ingestBytes(
            makeEpub(
                EpubParts(
                    chapters = linkedMapOf(
                        "toc.xhtml" to xhtml("<p><a href=\"c1.xhtml#ch1\">CHAPTER I</a></p><p><a href=\"c1.xhtml#ch2\">CHAPTER II</a></p>"),
                        "c1.xhtml" to xhtml(
                            "<h2 id=\"ch1\">CHAPTER I</h2><p>Text<a href=\"#fn1\">[1]</a>, more<a href=\"#fn2\"><sup>2</sup></a>, and<a href=\"#gl\">a word</a>.</p><h2 id=\"ch2\">CHAPTER II</h2>" +
                                "<p id=\"fn1\">[1] First.</p><p id=\"fn2\">2. Second.</p><aside epub:type=\"footnote\" id=\"gl\"><p>A word explained.</p></aside>",
                        ),
                    ),
                ),
            ),
            "x.epub",
        )
        val anchors = r.manifest.anchors ?: emptyMap()
        assertEquals(2, anchors["OEBPS/c1.xhtml#ch1"])
        assertEquals(4, anchors["OEBPS/c1.xhtml#ch2"])
        assertEquals(listOf("OEBPS/c1.xhtml#fn1", "OEBPS/c1.xhtml#fn2", "OEBPS/c1.xhtml#gl"), (r.manifest.notes ?: emptyMap()).keys.sorted())
    }

    @Test
    fun `a link to a whole chapter is a place to go to, to a short file of its own, a note`() {
        val chapter = (0 until 20).joinToString("") { "<p>Paragraph $it.</p>" }
        val r = ingestBytes(
            makeEpub(
                EpubParts(
                    chapters = linkedMapOf(
                        "a.xhtml" to xhtml("<p>See <a href=\"b.xhtml\">chapter two</a> and <a href=\"n1.xhtml\">this</a>.</p>"),
                        "b.xhtml" to xhtml(chapter),
                        "n1.xhtml" to xhtml("<p>A note file.</p>"),
                    ),
                ),
            ),
            "x.epub",
        )
        assertEquals(1, r.manifest.anchors?.get("OEBPS/b.xhtml"))
        assertNull(r.manifest.anchorOffsets?.get("OEBPS/b.xhtml"))
        assertEquals(BlockRange(21, 22), r.manifest.notes?.get("OEBPS/n1.xhtml"))
    }

    @Test
    fun `FB2 - a link back from the notes goes to its place`() {
        val xml =
            "<?xml version=\"1.0\" encoding=\"utf-8\"?><FictionBook xmlns:l=\"http://www.w3.org/1999/xlink\"><body><section><p>One.</p><p id=\"r1\">Word<a l:href=\"#n1\" type=\"note\">1</a>.</p></section></body>" +
                "<body name=\"notes\"><section id=\"n1\"><title><p>1</p></title><p>The note. <a l:href=\"#r1\">Back</a></p></section></body></FictionBook>"
        val r = ingestBytes(enc(xml), "b.fb2")
        assertNotNull(r.manifest.notes?.get("#n1"))
        assertEquals(1, r.manifest.anchors?.get("#r1"))
        assertEquals(emptyMap(), r.manifest.anchorOffsets)
    }

    @Test
    fun `FB2 - a link back to a mark inside a paragraph lands on the mark`() {
        val xml =
            "<?xml version=\"1.0\" encoding=\"utf-8\"?><FictionBook xmlns:l=\"http://www.w3.org/1999/xlink\"><body><section><p>One.</p><p>A long sentence <a l:href=\"#n1\" type=\"note\" id=\"r1\">[1]</a> goes on.</p></section></body>" +
                "<body name=\"notes\"><section id=\"n1\"><title><p>1</p></title><p>The note. <a l:href=\"#r1\">Back</a></p></section></body></FictionBook>"
        val r = ingestBytes(enc(xml), "b.fb2")
        assertEquals(1, r.manifest.anchors?.get("#r1"))
        assertEquals("[1] goes on.", blockText(r.blocks[1]).substring(r.manifest.anchorOffsets?.get("#r1") ?: 0))
    }

    // file names

    @Test
    fun `names written decomposed (macOS) find the chapters and pictures the package names composed`() {
        val opf =
            "<package><metadata><dc:title>Kitap</dc:title><dc:language>tr</dc:language></metadata><manifest><item id=\"a\" href=\"B%C3%B6l%C3%BCm%201.xhtml\" media-type=\"application/xhtml+xml\"/></manifest><spine><itemref idref=\"a\"/></spine></package>"
        val z = zipOf(
            linkedMapOf(
                "mimetype" to enc("application/epub+zip"),
                "META-INF/container.xml" to enc("<container><rootfiles><rootfile full-path=\"OEBPS/content.opf\"/></rootfiles></container>"),
                "OEBPS/content.opf" to enc(opf),
                Normalizer.normalize("OEBPS/Bölüm 1.xhtml", Normalizer.Form.NFD) to
                    enc("<html><body><p>Birinci bölümün metni.</p><img src=\"Resimler/Çizim 1.png\"/></body></html>"),
                Normalizer.normalize("OEBPS/Resimler/Çizim 1.png", Normalizer.Form.NFD) to bytesOf(0x89, 0x50, 0x4e, 0x47),
            ),
        )
        val r = ingestBytes(z, "x.epub")
        assertEquals(listOf("Birinci bölümün metni.", "[img OEBPS/Resimler/Çizim 1.png]"), shown(r))
        assertEquals("tr", r.manifest.lang)
    }

    // short links to headings

    @Test
    fun `a contents entry of a few letters (“Tears”) goes to its chapter, not to a pop-up note`() {
        val r = ingestBytes(
            makeEpub(
                EpubParts(
                    chapters = linkedMapOf(
                        "toc.xhtml" to xhtml("<p><a href=\"c1.xhtml#h1\">Tears</a></p><p><a href=\"c1.xhtml#ch2\">II.,</a></p>"),
                        "c1.xhtml" to xhtml("<h4 id=\"h1\">Tears</h4><p>Tears! tears! tears!</p><h2><a id=\"ch2\"/>Chapter II</h2>${"<p>Text.</p>".repeat(3)}"),
                    ),
                ),
            ),
            "x.epub",
        )
        assertEquals(emptyMap(), r.manifest.notes)
        assertEquals(mapOf("OEBPS/c1.xhtml#h1" to 2, "OEBPS/c1.xhtml#ch2" to 4), r.manifest.anchors)
    }

    @Test
    fun `a link to a whole section is a place to go to, however short its text`() {
        val r = ingestBytes(
            makeEpub(EpubParts(chapters = mapOf("a.xhtml" to xhtml("<p>See <a href=\"#s2\">2</a>.</p><div id=\"s2\">${"<p>Long section text.</p>".repeat(30)}</div>")))),
            "x.epub",
        )
        assertEquals(1, r.manifest.anchors?.get("OEBPS/a.xhtml#s2"))
        assertNull(r.manifest.notes?.get("OEBPS/a.xhtml#s2"))
    }
}

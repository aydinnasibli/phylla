// Sloppy and unusual (X)HTML in books: implied end tags, stray end tags,
// list numbering, entities, MathML, printed page numbers, line breaks, and
// markup that never ends. Each was wrong (or froze) before its fix.
package com.aydinnasibli.phylla.core.engine

import org.junit.jupiter.api.Nested
import org.junit.jupiter.api.Test
import java.text.Normalizer
import kotlin.test.assertEquals
import kotlin.test.assertNull
import kotlin.test.assertTrue

class HtmlRepairTest {
    /** Blocks of an HTML snippet run through the converter directly. */
    private fun convert(html: String): List<Block> {
        val sink = MemorySink()
        val w = BookWriter(sink)
        val h = HtmlToBlocks(w, HtmlOptions(image = { null }))
        val t = MarkupTokenizer(h)
        t.feed(html)
        t.end()
        h.finish()
        w.finish()
        return sink.blocks()
    }

    private fun kindsAndText(html: String) = convert(html).map { "${it.k.code}${it.l ?: ""}:${blockText(it)}" }

    private fun now() = System.nanoTime() / 1e6

    @Nested
    inner class `implied end tags` {
        @Test
        fun `a heading closed with the wrong level ends the heading`() {
            assertEquals(
                listOf("h2:Chapter One", "p:It was a quiet morning.", "p:Nobody came."),
                kindsAndText("<h2>Chapter One</h1><p>It was a quiet morning.</p><p>Nobody came.</p>"),
            )
        }

        @Test
        fun `a new paragraph, list item or heading ends an open one`() {
            assertEquals(
                listOf("p:One", "p:Two", "p:Three", "p:• a", "p:• b", "p:• b1", "p:• c", "p:t", "p:d", "p:u", "h3:H", "h4:I"),
                kindsAndText("<p>One<p>Two<div>Three</div><ul><li>a<li>b<ul><li>b1</ul><li>c</ul><dl><dt>t<dd>d<dt>u</dl><h3>H<h4>I</h4>"),
            )
        }

        @Test
        fun `a paragraph outside a table stays open inside its cells`() {
            assertEquals(listOf("p:a b · c"), kindsAndText("<table><tr><td><p>a<p>b</td><td>c</td></tr></table>"))
        }

        @Test
        fun `the body ends a head left open, as browsers end it - the chapter isn’t skipped with the head`() {
            assertEquals(listOf("h1:Bir", "p:Metin burada."), kindsAndText("<html><head><title>T</title><body><h1>Bir</h1><p>Metin burada.</p></body></html>"))
        }

        @Test
        fun `stray end tags are dropped at once - thousands of them take no longer than the text`() {
            fun time(n: Int): Double {
                val s = StringBuilder("<body>")
                for (i in 0 until n) s.append("<p>Para $i text</font>")
                val t0 = now()
                val blocks = convert("$s</body>")
                assertEquals(n, blocks.size)
                return now() - t0
            }
            time(2000)
            // (Taken in turns, best of three: a busy machine slows both alike.)
            var small = Double.POSITIVE_INFINITY
            var big = Double.POSITIVE_INFINITY
            repeat(3) {
                small = minOf(small, time(10_000))
                big = minOf(big, time(40_000))
            }
            // Linear (×4), not quadratic (×16).
            assertTrue(big / maxOf(small, 1.0) < 9, "small $small ms, big $big ms")
        }
    }

    @Nested
    inner class lists {
        @Test
        fun `start, type, reversed and value`() {
            assertEquals(
                listOf("4. Fourth", "5. Fifth", "a. alpha", "e. echo", "I. one", "II. two", "3. c", "2. b"),
                convert(
                    "<ol start=\"4\"><li>Fourth</li><li>Fifth</li></ol><ol type=\"a\"><li>alpha</li><li value=\"5\">echo</li></ol><ol type=\"I\"><li>one</li><li>two</li></ol><ol reversed=\"\" start=\"3\"><li>c</li><li>b</li></ol>",
                ).map(::blockText),
            )
        }

        @Test
        fun `no second number or bullet when the text has its own, or the list says none`() {
            assertEquals(
                listOf("1. Wash", "2) Dry", "(c) Fold", "• Already", "- Dash", "Plain"),
                convert(
                    "<ol><li>1. Wash</li><li>2) Dry</li><li>(c) Fold</li></ol><ul><li>• Already</li><li>- Dash</li></ul><ol style=\"list-style-type:none\"><li>Plain</li></ol>",
                ).map(::blockText),
            )
        }
    }

    @Nested
    inner class entities {
        @Test
        fun `the HTML 4 names, case-sensitive`() {
            assertEquals(
                "Ωω ΣΔ ‹fr› þÐ ♥ ⇒ ≤≥≠∞ ‾ ℑ &OMEGA;",
                decodeEntities("&Omega;&omega; &Sigma;&Delta; &lsaquo;fr&rsaquo; &thorn;&ETH; &hearts; &rArr; &le;&ge;&ne;&infin; &oline; &image; &OMEGA;"),
            )
        }

        @Test
        fun `numbers 128 to 159 are the windows-1252 characters there, as old HTML meant them`() {
            assertEquals("–x— it’s “q” €5 ™", decodeEntities("&#150;x&#151; it&#146;s &#147;q&#148; &#128;5 &#x99;"))
            assertEquals("���", decodeEntities("&#0;&#xD800;&#x110000;"))
        }

        @Test
        fun `a name every object has (“constructor”, “toString”) is no entity - it stays as written`() {
            assertEquals("a &constructor; b &toString; c", decodeEntities("a &constructor; b &toString; c"))
        }
    }

    @Nested
    inner class `things that aren’t text` {
        @Test
        fun `MathML annotations (TeX) and SVG titles and descriptions are dropped`() {
            assertEquals(
                listOf("Area πr2 here."),
                convert(
                    "<p>Area <math><semantics><mrow><mi>π</mi><msup><mi>r</mi><mn>2</mn></msup></mrow><annotation encoding=\"application/x-tex\">\\pi r^2</annotation></semantics></math> here.</p><svg><title>Cover</title><desc>A ship</desc></svg>",
                ).map(::blockText),
            )
        }

        @Test
        fun `printed page numbers (EPUB 3 page breaks) don’t show in the middle of a sentence`() {
            assertEquals(
                listOf("end of a sentence"),
                convert("<p>end of a sen<span epub:type=\"pagebreak\" role=\"doc-pagebreak\" id=\"p12\" title=\"12\">12</span>tence</p>").map(::blockText),
            )
        }

        @Test
        fun `after a br, the source file’s indentation is not a space`() {
            assertEquals(
                listOf(Run("Line one,\nline two,\n"), Run("line three", 2)),
                convert("<p>Line one,<br/>\n    line two,<br />\n\t<i>line three</i></p>")[0].r,
            )
        }
    }

    @Nested
    inner class `markup that never ends` {
        @Test
        fun `an unterminated comment is read past once, not again for every slice`() {
            val p = "<p>Some ordinary words in a paragraph of a book, nothing special here at all.</p>\n"
            fun time(n: Int): Double {
                val t = MarkupTokenizer(object : MarkupHandler {
                    override fun open(name: String, attrs: Map<String, String>, selfClosing: Boolean) {}
                    override fun close(name: String) {}
                    override fun text(text: String) {}
                })
                val html = "<p>Intro</p><!-- a comment that never ends " + p.repeat(n)
                val t0 = now()
                var i = 0
                while (i < html.length) {
                    t.feed(html.substring(i, minOf(html.length, i + 16_384)))
                    i += 16_384
                }
                t.end()
                return now() - t0
            }
            time(1000)
            // (Taken in turns, best of three: a busy machine slows both alike.)
            var small = Double.POSITIVE_INFINITY
            var big = Double.POSITIVE_INFINITY
            repeat(3) {
                small = minOf(small, time(5000))
                big = minOf(big, time(40_000))
            }
            assertTrue(big / maxOf(small, 1.0) < 20, "small $small ms, big $big ms")
        }

        @Test
        fun `a heading holding a whole chapter is split like a paragraph`() {
            val line = "Words of a whole chapter written inside a heading by mistake.<br/>\n"
            val r = ingestBytes(makeEpub(EpubParts(chapters = mapOf("a.xhtml" to xhtml("<h3>${line.repeat(2000)}</h3><p>After</p>")))), "x.epub")
            assertTrue(r.blocks.maxOf { blockText(it).length } < 4000)
            assertEquals("After", blockText(r.blocks.last()))
        }
    }

    @Nested
    inner class `text as stored` {
        @Test
        fun `composed (NFC), so decomposed text from macOS tools finds the same words`() {
            val nfd = Normalizer.normalize("Bölüm Şeker İstanbul café", Normalizer.Form.NFD)
            val r = ingestBytes(
                makeEpub(EpubParts(chapters = mapOf("a.xhtml" to xhtml("<h1>$nfd</h1><p>$nfd</p>")), metadata = "<dc:title>$nfd</dc:title>")),
                "x.epub",
            )
            assertEquals(listOf("Bölüm Şeker İstanbul café", "Bölüm Şeker İstanbul café"), r.blocks.map(::blockText))
            assertEquals("Bölüm Şeker İstanbul café", r.manifest.title)
        }

        @Test
        fun `without NUL characters`() {
            val r = ingestBytes(enc("Before\u0000after the nul.\n"), "n.txt")
            assertEquals(listOf("Before�after the nul."), r.blocks.map(::blockText))
        }
    }

    @Nested
    inner class `printed page numbers` {
        @Test
        fun `a self-closed page break doesn’t end the italic span, centred div or note it sits in`() {
            val italic = ingestBytes(
                makeEpub(EpubParts(chapters = mapOf("c.xhtml" to xhtml("<p><span style=\"font-style:italic\">one <span epub:type=\"pagebreak\" id=\"p5\" title=\"5\"/> two</span> three</p>")))),
                "b.epub",
            )
            assertEquals(listOf(Run("one two ", 2), Run("three")), italic.blocks[0].r)
            val centred = ingestBytes(
                makeEpub(
                    EpubParts(
                        chapters = mapOf(
                            "c.xhtml" to xhtml("<div style=\"text-align:center\"><p>one</p><div epub:type=\"pagebreak\" id=\"p5\" title=\"5\"/><p>two</p></div><p>three</p>"),
                        ),
                    ),
                ),
                "b.epub",
            )
            assertEquals(listOf("c", "c", null), centred.blocks.map { it.a })
            val note = ingestBytes(
                makeEpub(
                    EpubParts(
                        chapters = mapOf(
                            "c.xhtml" to xhtml("<p>Text<a href=\"n.xhtml#n1\"><sup>1</sup></a> more.</p>"),
                            "n.xhtml" to xhtml(
                                "<div class=\"footnote\" id=\"n1\"><p>Part one of the note.</p><div epub:type=\"pagebreak\" id=\"page9\" title=\"9\"/><p>Part two of the note.</p></div><p>After the note.</p>",
                            ),
                        ),
                    ),
                ),
                "b.epub",
            )
            val range = note.manifest.notes!!.getValue("OEBPS/n.xhtml#n1")
            assertEquals(listOf("Part one of the note.", "Part two of the note."), note.blocks.subList(range.first, range.end).map(::blockText))
        }

        @Test
        fun `ebookmaker’s page numbers are dropped from the text and are places to link to, not notes`() {
            val r = ingestBytes(
                makeEpub(
                    EpubParts(
                        chapters = mapOf(
                            "c.xhtml" to xhtml(
                                "<p>See page <a href=\"#page_2\">2</a>.</p><p>One<span class=\"x-ebookmaker-pageno\" title=\"{2}\" id=\"pg2\"><a id=\"page_2\" title=\"{2}\"></a>[Pg 2]</span> two.</p>",
                            ),
                        ),
                    ),
                ),
                "b.epub",
            )
            assertEquals(listOf("See page 2.", "One two."), r.blocks.map(::blockText))
            assertEquals(1, r.manifest.anchors?.get("OEBPS/c.xhtml#page_2"))
            assertNull(r.manifest.notes?.get("OEBPS/c.xhtml#page_2"))
        }
    }

    @Nested
    inner class `a stray end of paragraph` {
        @Test
        fun `after an implied end it still ends a paragraph - div p a div b div c p d div`() {
            val blocks = ingestBytes(makeEpub(EpubParts(chapters = mapOf("c.xhtml" to xhtml("<div><p>a<div>b</div>c</p>d</div>")))), "b.epub").blocks
            assertEquals(listOf("a", "b", "c", "d"), blocks.map(::blockText))
        }
    }

    @Nested
    inner class `text cut by a slice of the file` {
        @Test
        fun `a decomposed é split between two 64 KB slices of a stored chapter is composed`() {
            val head = "<?xml version=\"1.0\" encoding=\"utf-8\"?><html xmlns=\"http://www.w3.org/1999/xhtml\"><head><title>x</title></head><body><p>"
            val pad = 65535 - enc(head).size
            // "e" is the last byte of the first slice, U+0301 the first of the next.
            val page = enc(head + "a".repeat(pad - 1) + " éte</p></body></html>")
            val files = linkedMapOf(
                "mimetype" to enc("application/epub+zip"),
                "META-INF/container.xml" to enc("<container><rootfiles><rootfile full-path=\"c.opf\"/></rootfiles></container>"),
                "c.opf" to enc(
                    "<package><metadata><dc:title>T</dc:title></metadata><manifest><item id=\"c\" href=\"c.xhtml\" media-type=\"application/xhtml+xml\"/></manifest><spine><itemref idref=\"c\"/></spine></package>",
                ),
                "c.xhtml" to page,
            )
            val book = zipOf(files, stored = files.keys)
            val r = ingestBytes(book, "b.epub")
            assertTrue(r.blocks.joinToString("") { blockText(it) }.endsWith(" éte"))
        }
    }
}

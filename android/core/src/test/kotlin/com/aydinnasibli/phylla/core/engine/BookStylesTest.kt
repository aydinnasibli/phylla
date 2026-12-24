// The basics of a book's own CSS: italic, bold, small capitals, raised and
// lowered text, centred and right-aligned text, hidden text. From linked
// style sheets, <style> and style="". Fonts, sizes, colours and margins stay
// the reader's.
package com.aydinnasibli.phylla.core.engine

import org.junit.jupiter.api.Nested
import org.junit.jupiter.api.Test
import kotlin.test.assertEquals
import kotlin.test.assertTrue

class BookStylesTest {
    private fun blocksOf(body: String, sheet: String = "", head: String? = null): List<Block> {
        val cssHead = "<title>x</title><link rel=\"stylesheet\" type=\"text/css\" href=\"style.css\"/>"
        val files = mapOf<String, Any>("OEBPS/style.css" to sheet)
        val items = "<item id=\"css\" href=\"style.css\" media-type=\"text/css\"/>"
        return ingestBytes(makeEpub(EpubParts(chapters = mapOf("a.xhtml" to xhtml(body, head ?: cssHead)), files = files, items = items)), "x.epub").blocks
    }

    @Nested
    inner class `style sheets` {
        @Test
        fun `Calibre-style classes make italic and bold text`() {
            val b = blocksOf(
                "<p class=\"calibre1\">He said <span class=\"italic\">never</span> and left.</p><p class=\"calibre1\">The <span class=\"calibre5\">Times</span> wrote it.</p>",
                ".italic { font-style: italic } .calibre5 { font-style: italic; font-weight: bold } .calibre1 { display: block; text-indent: 1.2em }",
            )
            assertEquals(listOf(Run("He said "), Run("never ", ITALIC), Run("and left.")), b[0].r)
            assertEquals(listOf(Run("The "), Run("Times ", ITALIC or BOLD), Run("wrote it.")), b[1].r)
        }

        @Test
        fun `element, element·class, several classes, ids, descendants and children`() {
            val b = blocksOf(
                "<p class=\"a b\">both</p><p class=\"a\">one</p><div class=\"poem\"><p>in poem</p></div><blockquote><p>quoted</p></blockquote><p id=\"x\">by id</p><p><em class=\"plain\">not italic</em></p>",
                ".a.b { font-weight: bold } p.a { font-style: italic } .poem p { font-style: italic } blockquote > p { font-variant: small-caps } #x { font-weight: 700 } em.plain { font-style: normal }",
            )
            assertEquals(
                listOf(
                    listOf(Run("both", BOLD or ITALIC)),
                    listOf(Run("one", ITALIC)),
                    listOf(Run("in poem", ITALIC)),
                    listOf(Run("quoted", SMALLCAPS)),
                    listOf(Run("by id", BOLD)),
                    listOf(Run("not italic")),
                ),
                b.map { it.r },
            )
        }

        @Test
        fun `font-style normal and font-weight normal undo inherited styling inside an element`() {
            val b = blocksOf(
                "<p class=\"it\">Italic <span class=\"up\">upright</span> again</p><h2>Head <span class=\"light\">light</span></h2><p><b>bold <span style=\"font-weight:normal\">not</span></b></p>",
                ".it { font-style: italic } .up { font-style: normal }",
            )
            assertEquals(listOf(Run("Italic ", ITALIC), Run("upright "), Run("again", ITALIC)), b[0].r)
            assertEquals(listOf(Run("bold ", BOLD), Run("not")), b[2].r)
        }

        @Test
        fun `centred and right-aligned blocks, inherited, and undone by text-align left`() {
            val b = blocksOf(
                "<p class=\"c\">Centred</p><div class=\"r\"><p>Right</p><p class=\"l\">Left</p></div><center>Old centre</center><p align=\"right\">Old right</p><p>Plain</p>",
                ".c { text-align: center } .r { text-align: right } .l { text-align: justify }",
            )
            assertEquals(
                listOf(
                    "Centred" to "c",
                    "Right" to "r",
                    "Left" to null,
                    "Old centre" to "c",
                    "Old right" to "r",
                    "Plain" to null,
                ),
                b.map { blockText(it) to it.a },
            )
        }

        @Test
        fun `display none and the hidden attribute drop text, a hidden note someone links to stays`() {
            val b = blocksOf(
                "<p>Seen<a href=\"#n1\">1</a></p><p class=\"gone\">Hidden <span>away</span></p><div hidden=\"hidden\"><p>Also hidden</p><div>nested</div></div><p>After</p><aside class=\"gone\" id=\"n1\"><p>The note.</p></aside>",
                ".gone { display: none }",
            )
            assertEquals(listOf("Seen1", "After", "The note."), b.map(::blockText))
        }

        @Test
        fun `style in the head, style attribute on the element (which wins), small caps`() {
            val b = blocksOf(
                "<p class=\"sc\">Small caps</p><p class=\"sc\" style=\"font-variant: normal\">Not</p><p style=\"font: italic bold 1em serif\">Short</p>",
                "",
                "<title>x</title><style>.sc { font-variant: small-caps }</style>",
            )
            assertEquals(listOf(listOf(Run("Small caps", SMALLCAPS)), listOf(Run("Not")), listOf(Run("Short", ITALIC or BOLD))), b.map { it.r })
        }

        @Test
        fun `class and id names in any alphabet, and escaped ones`() {
            val b = blocksOf(
                "<p class=\"başlık\">Kalın</p><p><span class=\"İtalik\">eğik</span> düz</p><p id=\"bölüm1\">Orta</p><p class=\"a.b\">küçük</p><p class=\"10\">on</p>",
                ".başlık { font-weight: bold } .İtalik { font-style: italic } #bölüm1 { text-align: center } .a\\.b { font-variant: small-caps } .\\31 0 { font-style: italic }",
            )
            assertEquals(
                listOf(
                    listOf(Run("Kalın", BOLD)) to null,
                    listOf(Run("eğik ", ITALIC), Run("düz")) to null,
                    listOf(Run("Orta")) to "c",
                    listOf(Run("küçük", SMALLCAPS)) to null,
                    listOf(Run("on", ITALIC)) to null,
                ),
                b.map { it.r to it.a },
            )
        }

        @Test
        fun `vertical-align raises and lowers text a class styles (a note’s mark, a formula), baseline undoes sup`() {
            val b = blocksOf(
                "<p>x<span class=\"up\">2</span> H<span class=\"low\">2</span>O <sup><span class=\"flat\">not raised</span></sup></p><p>Word<a href=\"#n\" class=\"fn\">1</a></p><p id=\"n\">Note.</p>",
                ".up { vertical-align: super } .low { vertical-align: sub } .flat { vertical-align: baseline } .fn { vertical-align: top }",
            )
            assertEquals(listOf(Run("x"), Run("2", SUP), Run(" H"), Run("2", SUB), Run("O not raised")), b[0].r)
            assertEquals(listOf(Run("Word"), Run("1", SUP or LINK, "OEBPS/a.xhtml#n")), b[1].r)
        }

        @Test
        fun `media queries, font faces and selectors it can’t match are left out`() {
            val b = blocksOf(
                "<p class=\"k\">Kindle only hides this</p><p class=\"first\">First</p><p>x</p>",
                "@font-face { font-family: X; src: url(x.ttf) } @media amzn-kf8 { .k { display: none } } p:first-child { font-style: italic } p[class] { font-weight: bold } .first::first-letter { font-weight: bold }",
            )
            assertEquals(listOf(listOf(Run("Kindle only hides this")), listOf(Run("First")), listOf(Run("x"))), b.map { it.r })
        }
    }

    @Nested
    inner class `the cascade` {
        @Test
        fun `more specific rules win, later ones win among equals, style attribute over all`() {
            val s = StyleSheet()
            s.add("p { font-style: italic } .x { font-style: normal } p { font-weight: bold } p { font-weight: normal }")
            val e = StyledElement("p", classes = listOf("x"))
            val d1 = styleOf(listOf(s), e, emptyList(), null)
            assertEquals(0, d1.set)
            assertEquals(ITALIC or BOLD, d1.clear)
            assertEquals(ITALIC, styleOf(listOf(s), e, emptyList(), "font-style: oblique").set)
            val d3 = parseDeclarations("font-weight: 600; text-align: right; display: none")
            assertEquals(BOLD, d3.set)
            assertEquals("r", d3.align)
            assertEquals(true, d3.hidden)
        }
    }

    @Nested
    inner class `undoing inherited styles` {
        @Test
        fun `display none is undone by a more specific rule or style attribute showing the element`() {
            val head = "<title>x</title><style>.a { display: none } .a.b { display: block } h1 span { display: none } h1 span.title { display: inline }</style>"
            val page = xhtml(
                "<h1><span class=\"num\">1</span> <span class=\"title\">The Start</span></h1><p class=\"a\">one</p><p class=\"a b\">two</p><p class=\"a\" style=\"display:block\">three</p><p>four</p>",
                head,
            )
            val blocks = ingestBytes(makeEpub(EpubParts(chapters = mapOf("c.xhtml" to page))), "x.epub").blocks
            assertEquals(listOf("The Start", "two", "three", "four"), blocks.map(::blockText))
        }

        @Test
        fun `text-align inherit keeps the centre, the font shorthand resets what it leaves out`() {
            val b = blocksOf(
                "<div class=\"c\"><p class=\"i\">Centred</p></div><p class=\"it\">Italic <span class=\"f\">upright</span></p>",
                ".c { text-align: center } .i { text-align: inherit } .it { font-style: italic } .f { font: 1em serif }",
            )
            assertEquals("c", b[0].a)
            assertEquals(listOf(Run("Italic ", ITALIC), Run("upright")), b[1].r)
        }
    }

    @Nested
    inner class `style sheets and sloppy markup` {
        // (Counted, not timed: a busy machine made a timing fail.)
        private val rules = buildString {
            for (i in 0 until 200) append(".c$i span { font-style: italic } div.x$i p span.y { font-weight: bold }\n")
        }

        /** The open elements, counting every look at one of them (the TS test's Proxy). */
        private inner class CountingPath(private val inner: List<StyledElement>) : AbstractList<StyledElement>() {
            var looked = 0
            override val size: Int get() = inner.size
            override fun get(index: Int): StyledElement {
                looked++
                return inner[index]
            }
        }

        @Test
        fun `hundreds of unclosed elements and descendant rules - ancestors are looked at only for a rule that could match`() {
            val sheet = StyleSheet()
            sheet.add(rules)
            val index = PathIndex()
            val path = ArrayList<StyledElement>()
            val counted = CountingPath(path)
            // 1000 <span class="s"> left open, one inside the other, as the converter sees them.
            for (i in 0 until 1000) {
                val e = StyledElement("span", classes = listOf("s"))
                styleOf(listOf(sheet), e, counted, null, index)
                path.add(e)
                index.add(e, 1)
            }
            // Matching every rule against the open elements looked at 64 of them for each of
            // the 200 ".cN span" rules, for each element: twelve million in all (50 times slower).
            assertTrue(counted.looked < 1000, "looked at ${counted.looked}")
        }

        // The TS version also spies on StyleSheet.collect (vi.spyOn) to check every call gets a
        // PathIndex; there's no spying without a mocking library here, so only the text is checked.
        @Test
        fun `the converter tells the matching what the open elements have`() {
            val b = blocksOf("<p>${(0 until 1000).joinToString("") { "<span class=\"s\">word$it " }}</p>", rules)
            assertTrue(blockText(b[0]).startsWith("word0 word1 "))
        }
    }
}

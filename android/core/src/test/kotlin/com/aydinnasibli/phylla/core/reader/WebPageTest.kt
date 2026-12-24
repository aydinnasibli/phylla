// Port of the screen-side parts of test/webPage.test.ts: what the screen sends
// the reader page in the WebView. Each block as HTML whose text is exactly
// its drawn text (so offsets on the page are drawn offsets), the look as CSS
// with the same values as the native text, and a frame whose columns land
// one page apart.
package com.aydinnasibli.phylla.core.reader

import com.aydinnasibli.phylla.core.engine.Block
import com.aydinnasibli.phylla.core.engine.BlockKind
import com.aydinnasibli.phylla.core.engine.CHUNK_CHARS
import com.aydinnasibli.phylla.core.engine.SMALLCAPS
import com.aydinnasibli.phylla.core.library.ReadMode
import com.aydinnasibli.phylla.core.library.ThemeName
import com.aydinnasibli.phylla.core.library.THEMES
import com.aydinnasibli.phylla.core.library.Weight
import com.aydinnasibli.phylla.core.library.sanitizeSettings
import com.aydinnasibli.phylla.core.reader.web.FontFace
import com.aydinnasibli.phylla.core.reader.web.HEADER
import com.aydinnasibli.phylla.core.reader.web.Insets
import com.aydinnasibli.phylla.core.reader.web.MEASURE
import com.aydinnasibli.phylla.core.reader.web.PageInset
import com.aydinnasibli.phylla.core.reader.web.ToolBar
import com.aydinnasibli.phylla.core.reader.web.Type
import com.aydinnasibli.phylla.core.reader.web.WebFont
import com.aydinnasibli.phylla.core.reader.web.WindowSize
import com.aydinnasibli.phylla.core.reader.web.blockHtml
import com.aydinnasibli.phylla.core.reader.web.bookCss
import com.aydinnasibli.phylla.core.reader.web.charWidth
import com.aydinnasibli.phylla.core.reader.web.chunkHtml
import com.aydinnasibli.phylla.core.reader.web.chunkHtmlSliced
import com.aydinnasibli.phylla.core.reader.web.copyName
import com.aydinnasibli.phylla.core.reader.web.escapeHtml
import com.aydinnasibli.phylla.core.reader.web.joinsBefore
import com.aydinnasibli.phylla.core.reader.web.toolBar
import com.aydinnasibli.phylla.core.reader.web.webFont
import com.aydinnasibli.phylla.core.reader.web.webFrame
import com.aydinnasibli.phylla.core.engine.jsNum
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.buildJsonObject
import kotlin.test.BeforeTest
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertTrue

private val settings = sanitizeSettings(
    buildJsonObject {
        put("hyphenate", JsonPrimitive(true))
        put("indent", JsonPrimitive(true))
        put("fontSize", JsonPrimitive(20))
        put("lineSpacing", JsonPrimitive(1.5))
    },
)
private val phone = WindowSize(393.0, 852.0)
private val upright = Insets(top = 47.0, bottom = 34.0, left = 0.0, right = 0.0)

/** A block of the page as the page reads it: its number and its text. */
private data class PageBlock(val b: Int, val text: String)

private val BLOCK_TAG = Regex("<(p|h[1-6]|div) data-b=\"(\\d+)\"[^>]*>([\\s\\S]*?)</\\1>")
private val TAG = Regex("<[^>]*>")

/** The blocks of a chunk's HTML, as the page's text sees them (test/ui/fakePage.ts parseChunk). */
private fun parseChunk(html: String): List<PageBlock> = BLOCK_TAG.findAll(html).map { m ->
    val text = TAG.replace(m.groupValues[3], "").replace("&lt;", "<").replace("&gt;", ">").replace("&quot;", "\"").replace("&amp;", "&")
    PageBlock(m.groupValues[2].toInt(), text)
}.toList()

private const val SHY = "­"

private fun cssPx(d: Double) = "${jsNum(d)}px"

class BlocksAsHtmlTest {
    @BeforeTest
    fun assets() = useSharedAssets()

    private val blocks = listOf(
        block(BlockKind.H, "Chapter <One> & \"Two\"", l = 2),
        p("Call me ", listOf("Ishmael", 2), listOf("¹", 8 or 32, "n1"), " unquestionably."),
        p("a continued paragraph", c = 1),
        Block(BlockKind.SP),
        Block(BlockKind.HR),
        Block(BlockKind.IMG, s = "cover.png"),
    )
    private val images = mapOf("cover.png" to ImageInfo("file:///img/c.png", 300, 400))
    private val html by lazy { chunkHtml(blocks, 100, settings, "en", images) }

    @Test
    fun `each block's text is exactly its drawn text - the indent and soft hyphens included`() {
        val parsed = parseChunk(html)
        assertEquals(listOf(100, 101, 102, 103, 104, 105), parsed.map { it.b })
        for ((k, blk) in blocks.withIndex()) {
            if (blk.r == null) continue
            assertEquals(drawn(blk, lookOf(blk, settings, "en")).text, parsed[k].text)
        }
        // The indent: an em space and an en space (Look.kt).
        assertTrue(parsed[1].text.startsWith("  "))
        assertTrue(parsed[1].text.contains(SHY))
    }

    @Test
    fun `marks up headings, styles and footnote links - escapes the text`() {
        val plain = html.replace(SHY, "")
        assertTrue(plain.contains("<h2 data-b=\"100\" class=\"h2\">Chapter &lt;One&gt; &amp; &quot;Two&quot;</h2>"))
        // (The note mark straight after the word stays on the line with its last letter.)
        assertTrue(plain.contains("<span class=\"i\">Ishmae</span><span class=\"nw\"><span class=\"i\">l</span><span class=\"sup a\" data-link=\"n1\">¹</span></span>"))
    }

    @Test
    fun `a paragraph stored in several blocks is one paragraph - each block an inline part of it`() {
        assertTrue(
            Regex("^<h2[^>]*>.*</h2><div data-w class=\"p\"><p data-b=\"101\">.*</p><p data-b=\"102\">a continued paragraph</p></div><div data-b=\"103\"")
                .containsMatchIn(html.replace(SHY, "")),
        )
    }

    @Test
    fun `the rest of a paragraph starting a chunk is marked as going on from the chunk before`() {
        val rest = chunkHtml(listOf(p("rest of it", c = 1), p("Next.")), 7, settings, "en", emptyMap())
        assertTrue(Regex("^<div data-w class=\"p c\"><p data-b=\"7\">rest of it</p></div><p data-b=\"8\" class=\"p\">").containsMatchIn(rest), rest)
    }

    @Test
    fun `the book's own alignment and small capitals`() {
        val styled = chunkHtml(listOf(p("* * *", a = "c"), p(listOf("Signed", SMALLCAPS), a = "r")), 0, settings, "en", emptyMap())
        assertTrue(styled.contains("<p data-b=\"0\" class=\"p ac\">* * *</p>"), styled)
        assertTrue(styled.contains("<p data-b=\"1\" class=\"p ar\"><span class=\"sc\">Signed</span></p>"), styled)
        // No indent on a centred or right-aligned paragraph, on the page as in the native previews.
        val centred = lookOf(p("x", a = "c"), settings)
        assertEquals("center", centred.textAlign)
        assertEquals("", centred.prefix)
        assertEquals("right", lookOf(Block(BlockKind.V, listOf(run("x")), a = "r"), settings).textAlign)
        assertTrue(runTextStyle(SMALLCAPS, lookOf(p("x"), settings))!!.smallCaps)
    }

    @Test
    fun `a NUL or a carriage return stays one character, so later offsets hold`() {
        assertEquals("a�b \nc&lt;d", escapeHtml("a\u0000b\r\nc<d"))
        val blk = p("x\u0000y")
        val pb = parseChunk(blockHtml(blk, 3, settings, "en"))[0]
        assertEquals(drawn(blk, lookOf(blk, settings, "en")).text.length, pb.text.length)
    }

    @Test
    fun `pictures keep their size, their shape, never over twice it, as wide as the column and as high as a page at most`() {
        assertTrue(html.contains("<img src=\"file:///img/c.png\" width=\"300\" height=\"400\" style=\"width:min(100%,600px,calc(var(--page-h) * 0.75));height:auto\""), html)
        assertEquals("<div data-b=\"7\" class=\"img\"></div>", blockHtml(Block(BlockKind.IMG, s = "x"), 7, settings, "en", null))
    }

    @Test
    fun `a footnote mark never starts a line`() {
        val plain = settings.copy(hyphenate = false, indent = false)
        fun note(vararg r: Any) = blockHtml(p(*r), 0, plain, "en")
        // EPUB: a link; FB2: a superscript link. A space before it: drawn as one that doesn't break, one character for one.
        val spaced = arrayOf<Any>("as the sea ", listOf("[12]", 32, "n12"), " went on")
        assertEquals("<p data-b=\"0\" class=\"p\">as the sea\u00A0<span class=\"a\" data-link=\"n12\">[12]</span> went on</p>", note(*spaced))
        assertEquals("as the sea [12] went on".length, parseChunk(note(*spaced))[0].text.length)
        assertTrue(note("the end ", listOf("3", 8)).contains("end\u00A0<span class=\"sup\">3</span>"))
        // Straight after a word (and its full stop): the stop and the mark on one line.
        assertEquals(
            "<p data-b=\"0\" class=\"p\">the end<span class=\"nw\">.<span class=\"sup a\" data-link=\"n1\">¹</span></span> Then</p>",
            note("the end.", listOf("¹", 8 or 32, "n1"), " Then"),
        )
        assertEquals(
            "<p data-b=\"0\" class=\"p\"><span class=\"i\">Ishmae</span><span class=\"nw\"><span class=\"i\">l</span><span class=\"sup a\" data-link=\"n2\">²</span></span></p>",
            note(listOf("Ishmael", 2), listOf("²", 8 or 32, "n2")),
        )
        // Not a mark: a long link, or an ordinary run, are left as they are.
        assertEquals("<p data-b=\"0\" class=\"p\">see <span class=\"a\" data-link=\"ch2\">the next chapter</span></p>", note("see ", listOf("the next chapter", 32, "ch2")))
        assertEquals("<p data-b=\"0\" class=\"p\">plain text</p>", note("plain text"))
    }

    @Test
    fun `a chunk can be made a paragraph at a time, with a pause between them - the same HTML`() {
        var pauses = 0
        val sliced = chunkHtmlSliced(blocks, 100, settings, "en", images) { pauses++ }
        assertEquals(html, sliced)
        // The heading, the paragraph in two parts, the empty line, the rule, the picture.
        assertEquals(5, pauses)
    }
}

class JoinsTest {
    // Chunk 0 a chapter; chunks 1-5 a chapter cut into five for size; 6-7 a chapter cut in two (6 at 600 blocks).
    private val chars = listOf(9_000, CHUNK_CHARS, CHUNK_CHARS + 120, CHUNK_CHARS, CHUNK_CHARS + 900, 12_000, 4_000, 3_000)
    private val blocks = { x: Int -> if (x == 6) 600 else 300 }

    @Test
    fun `in pairs from a chapter's first chunk, so a page never depends on more than the chunk before it`() {
        assertEquals(listOf(false, false, true, false, true, false, false, true), (0..7).map { c -> joinsBefore(c, { chars[it] }, blocks) })
    }

    @Test
    fun `a chunk ending at a chapter never joins the next`() {
        assertFalse(joinsBefore(1, { 29_000 }, { 100 }))
        // ...unless it was cut for its blocks (600) rather than characters.
        assertTrue(joinsBefore(1, { 9_000 }, { 600 }))
    }

    @Test
    fun `the converter says where chapters start - a chapter opening a chunk never joins`() {
        // Chunk 1 starts chapter two although chunk 0 ended right at the size limit.
        val size = { _: Int -> CHUNK_CHARS }
        assertTrue(joinsBefore(1, size, { 300 }))
        assertFalse(joinsBefore(1, size, { 300 }, listOf(1)))
        assertTrue(joinsBefore(2, size, { 300 }, listOf(1)))
    }
}

class LookAsCssTest {
    private val frame = webFrame(phone, upright, 20.0, ReadMode.PAGE)
    private val font = WebFont(css = "@font-face{x}", family = "'phylla-lora', serif", medium = true)
    private val sepia = THEMES.getValue(ThemeName.SEPIA)
    private val light = THEMES.getValue(ThemeName.LIGHT)
    private val css = bookCss(settings, sepia, frame, font, ReadMode.PAGE)

    @Test
    fun `uses the same values as the native text`() {
        val p = lookOf(p(""), settings)
        assertTrue(css.contains(".p{font-size:${jsNum(p.fontSize)}px;line-height:${p.lineHeight}px;"), css)
        assertTrue(css.contains("text-align:${p.textAlign};margin-top:${p.marginTop}px;"))
        val h1 = lookOf(block(BlockKind.H, "", l = 1), settings)
        assertTrue(css.contains(".h1{font-size:${jsNum(h1.fontSize)}px;"))
        assertTrue(css.contains("font-weight:700"))
        // The book's own alignment wins over the kind's (it comes after).
        assertTrue(css.indexOf(".ac{text-align:center;}") > css.indexOf(".p{"))
        assertTrue(css.contains(".sc{font-variant-caps:small-caps;}"))
    }

    @Test
    fun `the theme, the font and the page columns`() {
        assertTrue(css.contains("html,body{background:${sepia.bg};color:${sepia.text};}"))
        assertTrue(css.startsWith("@font-face{x}"))
        assertTrue(
            css.contains(
                "#strip>.chunk{width:${cssPx(frame.width)};height:${cssPx(frame.height)};padding:0 ${cssPx(frame.right)} 0 ${cssPx(frame.left)};" +
                    "column-width:${cssPx(frame.column)};column-gap:${cssPx(frame.gap)};}",
            ),
            css,
        )
        val p = lookOf(p(""), settings)
        assertTrue(css.contains(":root{--page-h:${cssPx(frame.height)};--line:${p.lineHeight}px;--gap:${p.marginTop}px;}"))
    }

    @Test
    fun `only the font faces the text uses - its weight and bold`() {
        fun face(weight: Int, style: String) = FontFace(weight, "@font-face{w:$weight;s:$style}")
        val faces = listOf(face(400, "normal"), face(400, "italic"), face(700, "normal"), face(700, "italic"), face(500, "normal"), face(500, "italic"))
        val withFaces = font.copy(css = faces.joinToString("") { it.css }, faces = faces)
        val rule = Regex("@font-face\\{[^}]*\\}")
        val regular = bookCss(settings, light, frame, withFaces, ReadMode.PAGE)
        assertEquals(
            listOf("@font-face{w:400;s:normal}", "@font-face{w:400;s:italic}", "@font-face{w:700;s:normal}", "@font-face{w:700;s:italic}"),
            rule.findAll(regular).map { it.value }.toList(),
        )
        val medium = bookCss(settings.copy(weight = Weight.MEDIUM), light, frame, withFaces, ReadMode.PAGE)
        assertEquals(listOf("w:700", "w:700", "w:500", "w:500"), Regex("w:(\\d+)").findAll(medium).map { it.value }.toList())
    }

    @Test
    fun `a heading keeps room under it`() {
        val h3 = lookOf(block(BlockKind.H, "", l = 3), settings)
        val p = lookOf(p(""), settings)
        val keep = "var(--keep,${maxOf(h3.marginBottom, p.marginTop) + 3 * p.lineHeight + 1}px)"
        assertTrue(css.contains(".h3::after{height:$keep;margin-bottom:calc($keep * -1);}"), css)
    }

    @Test
    fun `landscape - pages drawn between the notch and the camera`() {
        val f = webFrame(WindowSize(852.0, 393.0), Insets(top = 0.0, bottom = 21.0, left = 59.0, right = 59.0), 20.0, ReadMode.PAGE)
        val land = bookCss(settings, light, f, font, ReadMode.PAGE)
        assertTrue(land.contains("html[data-mode='page'] #viewport{left:59px;width:734px;right:auto;}"), land)
        assertTrue(land.contains("#strip>.chunk{width:734px;height:${cssPx(f.height)};padding:0 20px 0 20px;"))
    }
}

class FrameTest {
    @Test
    fun `a phone - one column a screen, between the header and the footer`() {
        val f = webFrame(phone, upright, 20.0, ReadMode.PAGE)
        assertEquals(listOf(393.0, 852.0 - 47 - 34 - 60, 20.0, 20.0), listOf(f.width, f.height, f.left, f.right))
        assertFalse(f.spread)
        // One column and its gap make exactly a screen: page n is n screens along.
        assertEquals(393.0, f.column + f.gap)
    }

    @Test
    fun `a phone held upright is the same with the text given`() {
        for (fontSize in listOf(12.0, 19.0, 40.0)) {
            assertEquals(webFrame(phone, upright, 20.0, ReadMode.PAGE), webFrame(phone, upright, 20.0, ReadMode.PAGE, Type(fontSize, "literata")))
            val big = WindowSize(430.0, 932.0)
            assertEquals(webFrame(big, upright, 20.0, ReadMode.SCROLL), webFrame(big, upright, 20.0, ReadMode.SCROLL, Type(fontSize, "garamond")))
        }
    }

    @Test
    fun `landscape on a wide screen - two pages a screen, clear of the camera cutout, the middle just the margins`() {
        val f = webFrame(WindowSize(852.0, 393.0), Insets(top = 0.0, bottom = 21.0, left = 47.0, right = 47.0), 20.0, ReadMode.PAGE)
        assertTrue(f.spread)
        // Two pages make the screen between the insets: (852 - 94) / 2 each.
        assertEquals((852.0 - 94) / 2, f.column + f.gap)
        assertEquals(67.0, f.left)
        assertEquals(67.0, f.right)
        // The middle of the spread: the right margin of one page and the left of the next.
        assertEquals(40.0, f.gap)
        assertEquals(PageInset(47.0, 47.0), f.inset)
    }

    @Test
    fun `the camera on one side only (Android) - the pages keep clear of it`() {
        val f = webFrame(WindowSize(914.0, 411.0), Insets(top = 0.0, bottom = 16.0, left = 0.0, right = 48.0), 20.0, ReadMode.PAGE)
        assertEquals(listOf(20.0, 68.0, 40.0), listOf(f.left, f.right, f.gap))
        assertTrue(f.spread)
        assertEquals(PageInset(0.0, 48.0), f.inset)
        assertEquals(914.0 - 48, 2 * (f.column + f.gap))
    }

    @Test
    fun `wide screens - a line holds about 70 characters, two pages side by side where both lines stay long`() {
        val type = Type(19.0, "serif")
        val cap = MEASURE * charWidth(type)
        val tabletInsets = Insets(top = 24.0, bottom = 20.0, left = 0.0, right = 0.0)
        // A tablet upright: one page, centred, margins wider.
        val tablet = webFrame(WindowSize(820.0, 1180.0), tabletInsets, 20.0, ReadMode.PAGE, type)
        assertFalse(tablet.spread)
        assertEquals(cap, tablet.column, 1e-5)
        assertEquals((820 - cap) / 2, tablet.left, 1e-5)
        assertEquals(820.0, tablet.column + tablet.gap)
        // A big tablet upright: two pages, each line still long.
        val big = webFrame(WindowSize(1024.0, 1366.0), tabletInsets, 20.0, ReadMode.PAGE, type)
        assertTrue(big.spread)
        assertEquals(1024.0 / 2 - 40, big.column)
        // Landscape on a big tablet: two pages, capped.
        val land = webFrame(WindowSize(1376.0, 1032.0), tabletInsets, 20.0, ReadMode.PAGE, type)
        assertTrue(land.spread)
        assertEquals(cap, land.column, 1e-5)
        assertEquals(1376.0, 2 * (land.column + land.gap))
        // Scroll mode: a centred column.
        val scroll = webFrame(WindowSize(852.0, 393.0), Insets(top = 0.0, bottom = 21.0, left = 59.0, right = 59.0), 20.0, ReadMode.SCROLL, type)
        assertEquals(cap, scroll.column, 1e-5)
        assertEquals(scroll.right, scroll.left, 1e-5)
        // A bigger text size: the column grows with it.
        assertEquals(MEASURE * charWidth(Type(24.0)), webFrame(WindowSize(820.0, 1180.0), upright, 20.0, ReadMode.PAGE, Type(24.0)).column, 1e-5)
    }

    @Test
    fun `scroll mode - the whole screen, clear of the status bar and the badge`() {
        val f = webFrame(phone, upright, 20.0, ReadMode.SCROLL)
        assertEquals(listOf(393.0, 852.0, 59.0, 74.0, 353.0), listOf(f.width, f.height, f.top, f.bottom, f.column))
    }

    @Test
    fun `the highlight tool's bar`() {
        // Upright: the header's row, touched from 44 up.
        assertEquals(ToolBar(59 + HEADER, HEADER, 44.0), toolBar(59.0, ReadMode.PAGE))
        // Landscape, no room above: up to the screen's edge.
        assertEquals(ToolBar(HEADER, HEADER, HEADER), toolBar(0.0, ReadMode.PAGE))
        assertEquals(ToolBar(59.0 + 44, 44.0, 44.0), toolBar(59.0, ReadMode.SCROLL))
    }
}

class WebFontsTest {
    @Test
    fun `a copy is named after what is in it`() {
        assertEquals("atkinson-regular-ar.ttf", copyName("atkinson", "regular", "ar"))
        assertEquals("atkinson-regular.ttf", copyName("atkinson", "regular", null))
    }

    @Test
    fun `the bundled faces at the URLs the app gives, the phone's own fonts as they are`() {
        val seen = ArrayList<String>()
        val font = webFont("atkinson") { path, variant ->
            seen.add(path)
            if (variant == "boldItalic") null else "file:///doc/webfonts/${copyName("atkinson", variant, "h")}"
        }
        // A face the app can't give is left out.
        assertEquals(listOf(400, 400, 700, 500, 500), font.faces?.map { it.weight })
        assertTrue(font.css.contains("src:url('file:///doc/webfonts/atkinson-regular-h.ttf')"), font.css)
        assertEquals("'phylla-atkinson', sans-serif", font.family)
        assertTrue(font.medium)
        assertEquals(6, seen.size)
        assertTrue(seen.all { sharedAssets().resolve(it).isFile }, "bundled font files: $seen")
        // Only fonts with a medium file have the medium weight.
        assertFalse(webFont("ptserif") { _, _ -> "file:///x.ttf" }.medium)
        assertEquals(WebFont(css = "", family = "'Noto Serif', serif", medium = true), webFont("serif") { _, _ -> error("no files") })
    }
}

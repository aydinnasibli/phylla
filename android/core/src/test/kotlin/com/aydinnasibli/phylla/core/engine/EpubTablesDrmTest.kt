// EPUB tables (one paragraph per row) and copy-protected EPUBs (refused with a clear message).
package com.aydinnasibli.phylla.core.engine

import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFailsWith
import kotlin.test.assertIs
import kotlin.test.assertTrue

class EpubTablesDrmTest {
    /** A minimal EPUB: chapters (file name -> XHTML) under OEBPS/, plus extra files at the given paths. */
    private fun epub(chapters: Map<String, String>, extra: Map<String, String> = emptyMap()): ByteArray {
        val names = chapters.keys.toList()
        val items = names.mapIndexed { i, n -> "<item id=\"c$i\" href=\"$n\" media-type=\"application/xhtml+xml\"/>" }.joinToString("")
        val spine = names.indices.joinToString("") { "<itemref idref=\"c$it\"/>" }
        val f = LinkedHashMap<String, ByteArray>()
        f["mimetype"] = enc("application/epub+zip")
        f["META-INF/container.xml"] = enc("<container><rootfiles><rootfile full-path=\"OEBPS/content.opf\"/></rootfiles></container>")
        f["OEBPS/content.opf"] = enc("<package><metadata><dc:title>T</dc:title></metadata><manifest>$items</manifest><spine>$spine</spine></package>")
        for ((n, html) in chapters) f["OEBPS/$n"] = enc(html)
        for ((n, text) in extra) f[n] = enc(text)
        return zipOf(f)
    }

    private fun chapter(body: String) = epub(mapOf("a.xhtml" to "<html><body>$body</body></html>"))
    private fun texts(blocks: List<Block>) = blocks.map(::blockText)
    private fun boldText(b: Block) = (b.r ?: emptyList()).filter { runStyle(it) and BOLD != 0 }.joinToString("") { runText(it) }

    // tables

    @Test
    fun `a row is one paragraph, cells joined, header cells bold`() {
        val blocks = ingestBytes(
            chapter(
                "<p>Before</p><table><caption>Kings</caption><thead><tr><th>Name</th><th>Reign</th></tr></thead>" +
                    "<tbody><tr><td>Alfred</td><td>871–899</td></tr><tr><td><p>Edward</p><p>the Elder</p></td><td>899–924</td></tr></tbody></table><p>After</p>",
            ),
            "k.epub",
        ).blocks
        assertEquals(listOf("Before", "Kings", "Name · Reign", "Alfred · 871–899", "Edward the Elder · 899–924", "After"), texts(blocks))
        assertEquals("NameReign", boldText(blocks[2]).replace(Regex("\\s"), ""))
        assertEquals("", boldText(blocks[3]))
    }

    @Test
    fun `unclosed cells and rows (old HTML) and empty cells`() {
        val blocks = ingestBytes(chapter("<table><tr><td>a<td><td>c<tr><td>d<td>e</table><p>x</p>"), "t.epub").blocks
        assertEquals(listOf("a · c", "d · e", "x"), texts(blocks))
    }

    @Test
    fun `a nested table gets rows of its own, the outer row goes on around it`() {
        val blocks = ingestBytes(
            chapter("<table><tr><td>outer 1</td><td><table><tr><td>in a</td><td>in b</td></tr></table></td><td>outer 3</td></tr><tr><td>last</td></tr></table>"),
            "n.epub",
        ).blocks
        assertEquals(listOf("outer 1", "in a · in b", "outer 3", "last"), texts(blocks))
    }

    @Test
    fun `line breaks, headings and lists inside a cell stay in the row`() {
        val blocks = ingestBytes(chapter("<table><tr><td>one<br/>two</td><td><h3>Head</h3><ul><li>x</li><li>y</li></ul></td></tr></table>"), "c.epub").blocks
        assertEquals(listOf("one two · Head x y"), texts(blocks))
        assertEquals("Head", boldText(blocks[0]).trim())
    }

    @Test
    fun `a huge table converts in time linear in its rows, one block per row`() {
        fun table(n: Int) = chapter("<table>${(0 until n).joinToString("\n") { "<tr><td>r$it</td><td>v$it</td><td>w$it</td></tr>" }}</table>")
        val small = table(1500)
        val big = table(6000)
        fun time(bytes: ByteArray): Double {
            val t0 = System.nanoTime()
            ingestBytes(bytes, "h.epub")
            return (System.nanoTime() - t0) / 1e6
        }
        val blocks = ingestBytes(big, "h.epub").blocks
        assertEquals(6000, blocks.size)
        assertEquals("r5999 · v5999 · w5999", blockText(blocks[5999]))
        // (Compared, not timed against a clock: taken in turns, best of three, so a busy machine slows both alike.)
        var s = Double.POSITIVE_INFINITY
        var b = Double.POSITIVE_INFINITY
        repeat(3) {
            s = minOf(s, time(small))
            b = minOf(b, time(big))
        }
        // Linear (x4), not quadratic (x16).
        assertTrue(b / maxOf(s, 1.0) < 10, "small $s ms, big $b ms")
    }

    // copy-protected EPUBs

    private fun encryption(algorithm: String, uri: String) =
        "<encryption xmlns=\"urn:oasis:names:tc:opendocument:xmlns:container\"><EncryptedData xmlns=\"http://www.w3.org/2001/04/xmlenc#\">" +
            "<EncryptionMethod Algorithm=\"$algorithm\"/><KeyInfo xmlns=\"http://www.w3.org/2000/09/xmldsig#\"><resource xmlns=\"http://ns.adobe.com/adept\"/></KeyInfo>" +
            "<CipherData><CipherReference URI=\"$uri\"/></CipherData></EncryptedData></encryption>"

    private val aes = "http://www.w3.org/2001/04/xmlenc#aes128-cbc"
    private val book = mapOf("a.xhtml" to "<html><body><p>Readable</p></body></html>")

    private fun refusal(file: ByteArray): String = assertFailsWith<Exception> { ingestBytes(file, "x.epub") }.message ?: ""

    @Test
    fun `refuses encrypted chapters (Adobe ADEPT) with a clear message`() {
        val file = epub(book, linkedMapOf("META-INF/encryption.xml" to encryption(aes, "OEBPS/a.xhtml"), "META-INF/rights.xml" to "<rights/>"))
        val err = assertFailsWith<Exception> { ingestBytes(file, "x.epub") }
        assertIs<BookError>(err)
        assertTrue(Regex("^This book is copy-protected \\(DRM\\).* It uses Adobe DRM\\.$").containsMatchIn(err.message ?: ""), err.message)
    }

    @Test
    fun `refuses encrypted content even without rights-xml, and a chapter without a file extension`() {
        assertTrue(refusal(epub(book, mapOf("META-INF/encryption.xml" to encryption(aes, "OEBPS/a.xhtml")))).contains("DRM"))
        val noExt = epub(mapOf("chapter1" to "<html><body><p>x</p></body></html>"), mapOf("META-INF/encryption.xml" to encryption(aes, "OEBPS/chapter1")))
        assertTrue(refusal(noExt).contains("DRM"))
    }

    @Test
    fun `refuses Apple FairPlay and Readium LCP books, naming the kind of DRM`() {
        val encrypted = mapOf("META-INF/encryption.xml" to encryption(aes, "OEBPS/a.xhtml"))
        val fairPlay = refusal(epub(book, encrypted + ("META-INF/sinf.xml" to "<fairplay:sinf/>")))
        assertTrue(
            fairPlay.contains("This book is copy-protected (DRM), so it can only be read in the app of the store it came from. It uses Apple FairPlay."),
            fairPlay,
        )
        val lcp = refusal(epub(book, encrypted + ("META-INF/license.lcpl" to "{}")))
        assertTrue(Regex("It uses Readium LCP\\.$").containsMatchIn(lcp), lcp)
    }

    @Test
    fun `accepts books that only carry a DRM file over unencrypted text`() {
        for (marker in listOf("META-INF/rights.xml", "META-INF/sinf.xml", "META-INF/license.lcpl")) {
            val blocks = ingestBytes(epub(book, mapOf(marker to "<rights/>")), "x.epub").blocks
            assertEquals(listOf("Readable"), texts(blocks))
        }
    }

    @Test
    fun `accepts books whose fonts are only obfuscated`() {
        val obfuscated = "<encryption>" +
            listOf("http://www.idpf.org/2008/embedding", "http://ns.adobe.com/pdf/enc#RC").mapIndexed { i, a ->
                "<EncryptedData><EncryptionMethod Algorithm=\"$a\"/><CipherData><CipherReference URI=\"OEBPS/fonts/f$i.otf\"/></CipherData></EncryptedData>"
            }.joinToString("") +
            "</encryption>"
        val blocks = ingestBytes(epub(book, mapOf("META-INF/encryption.xml" to obfuscated)), "x.epub").blocks
        assertEquals(listOf("Readable"), texts(blocks))
    }

    @Test
    fun `a really encrypted font alone does not block the text`() {
        val blocks = ingestBytes(epub(book, mapOf("META-INF/encryption.xml" to encryption(aes, "OEBPS/fonts/f.otf"))), "x.epub").blocks
        assertEquals(listOf("Readable"), texts(blocks))
    }
}

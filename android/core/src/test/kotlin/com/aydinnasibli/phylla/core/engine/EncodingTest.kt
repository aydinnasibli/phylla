// Text encodings: Turkish one-byte files (windows-1254 / ISO-8859-9), files
// whose label is unknown or wrong, UTF-8 with a stray byte, and a guess made
// from more than the start of the file.
package com.aydinnasibli.phylla.core.engine

import org.junit.jupiter.api.Nested
import org.junit.jupiter.api.Test
import java.nio.charset.Charset
import kotlin.math.floor
import kotlin.test.assertEquals
import kotlin.test.assertNull
import kotlin.test.assertTrue

class EncodingTest {
    private val tr = "Ağaçların gölgesinde oturan yaşlı adam, İstanbul’un eski sokaklarını düşünüyordu. Işık azalınca kapıyı kapattı."
    private val trBook = List(60) { tr }.joinToString("\n\n")

    private fun texts(r: Ingested) = r.blocks.map(::blockText)

    private fun cat(vararg parts: ByteArray): ByteArray = concatBytes(parts.toList())

    /** The UTF-8 decoder of the WHATWG Encoding Standard (section 9.1.1), with replacement: what TextDecoder does. */
    private fun whatwgUtf8(bytes: ByteArray): String {
        val out = StringBuilder()
        var cp = 0
        var seen = 0
        var needed = 0
        var lower = 0x80
        var upper = 0xbf
        var i = 0
        while (i < bytes.size) {
            val b = bytes[i].toInt() and 0xff
            if (needed == 0) {
                when (b) {
                    in 0x00..0x7f -> out.append(b.toChar())
                    in 0xc2..0xdf -> {
                        needed = 1
                        cp = b and 0x1f
                    }
                    in 0xe0..0xef -> {
                        if (b == 0xe0) lower = 0xa0
                        if (b == 0xed) upper = 0x9f
                        needed = 2
                        cp = b and 0xf
                    }
                    in 0xf0..0xf4 -> {
                        if (b == 0xf0) lower = 0x90
                        if (b == 0xf4) upper = 0x8f
                        needed = 3
                        cp = b and 0x7
                    }
                    else -> out.append('�')
                }
                i++
                continue
            }
            if (b !in lower..upper) {
                cp = 0
                needed = 0
                seen = 0
                lower = 0x80
                upper = 0xbf
                out.append('�')
                // The byte is read again as the start of what follows.
                continue
            }
            lower = 0x80
            upper = 0xbf
            cp = (cp shl 6) or (b and 0x3f)
            seen++
            i++
            if (seen == needed) {
                out.appendCodePoint(cp)
                cp = 0
                needed = 0
                seen = 0
            }
        }
        if (needed != 0) out.append('�')
        return out.toString()
    }

    @Nested
    inner class `windows-1254 (Turkish)` {
        // Node's TextDecoder is the reference in the TS test; here it is the JDK's windows-1254
        // charset, which gives U+FFFD where Node gives C1 controls (both are U+FFFD for us).
        @Test
        fun `decodes every byte as Node does (ISO-8859-9 too, outside 0x80··0x9F)`() {
            val all = ByteArray(128) { (128 + it).toByte() }
            val ours = createDecoder(Encoding.WINDOWS_1254).decode(all)
            val node = String(all, Charset.forName("windows-1254"))
            for (i in 0 until 128) {
                val c = node[i].code
                // Bytes windows-1254 leaves undefined (C1 controls in Node) are U+FFFD for us.
                assertEquals(if (c in 0x80..0x9f) 0xfffd else c, ours[i].code, "byte ${128 + i}")
            }
            assertEquals("ĞİŞğış", createDecoder(Encoding.WINDOWS_1254).decode(bytesOf(0xd0, 0xdd, 0xde, 0xf0, 0xfd, 0xfe)))
        }

        @Test
        fun `knows its labels`() {
            for (l in listOf("windows-1254", "cp1254", "ISO-8859-9", "iso_8859-9", "ISO8859-9", "latin5", "l5", "x-cp1254", "csISOLatin5")) {
                assertEquals(Encoding.WINDOWS_1254, normalizeEncoding(l), l)
            }
            assertEquals(Encoding.WINDOWS_1252, normalizeEncoding("ISO-8859-1"))
            assertEquals(Encoding.UTF_8, normalizeEncoding("UTF8"))
            assertNull(normalizeEncoding("klingon-1"))
        }

        @Test
        fun `a cp1254 TXT reads as Turkish, not as Western European`() {
            val r = ingestBytes(legacy(trBook, "windows-1254"), "k.txt")
            assertEquals(tr, texts(r)[0])
            assertEquals("tr", r.manifest.lang)
        }

        @Test
        fun `sniffs Turkish, Western European and Russian one-byte text apart`() {
            val fr = "L'été dernier, nous sommes allés à la mer; c'était très agréable, même s'il pleuvait. ".repeat(20)
            val ru = "Функция parseInt() в JavaScript: вызов parseInt(\"42\", 10) возвращает number 42; см. MDN Web Docs и ECMAScript. ".repeat(20)
            assertEquals(Encoding.WINDOWS_1254, sniffEncoding(legacy(trBook, "windows-1254")))
            assertEquals(Encoding.WINDOWS_1252, sniffEncoding(legacy(fr, "windows-1252")))
            // Russian with plenty of Latin in it is still Russian.
            assertEquals(Encoding.WINDOWS_1251, sniffEncoding(legacy(ru, "windows-1251")))
            assertEquals(Encoding.KOI8_R, sniffEncoding(legacy(ru, "koi8-r")))
        }

        @Test
        fun `an FB2 saying encoding=“windows-1254” (or a label it doesn’t know, even one every object has) reads as Turkish`() {
            fun fb2(label: String) =
                "<?xml version=\"1.0\" encoding=\"$label\"?><FictionBook><description><title-info><book-title>Yaşlı adam</book-title><lang>tr</lang></title-info></description>" +
                    "<body><section><p>$tr</p></section></body></FictionBook>"
            for (label in listOf("windows-1254", "ISO-8859-9", "x-mac-turkish", "constructor")) {
                val r = ingestBytes(legacy(fb2(label), "windows-1254"), "k.fb2")
                assertEquals(tr, texts(r)[0], label)
                assertEquals("Yaşlı adam", r.manifest.title, label)
            }
        }

        @Test
        fun `an EPUB chapter declaring windows-1254 in its XML declaration or a meta reads as Turkish`() {
            val pages = listOf(
                "<?xml version=\"1.0\" encoding=\"windows-1254\"?><html><head><title>x</title></head><body><p>$tr</p></body></html>",
                "<html><head><meta http-equiv=\"Content-Type\" content=\"text/html; charset=windows-1254\"/></head><body><p>$tr</p></body></html>",
                "<html><head><meta charset=\"iso-8859-9\"></head><body><p>$tr</p></body></html>",
            )
            for (page in pages) {
                val r = ingestBytes(makeEpub(EpubParts(chapters = mapOf("a.html" to legacy(page, "windows-1254")))), "x.epub")
                assertEquals(listOf(tr), texts(r), page)
            }
        }

        @Test
        fun `a chapter labelled Latin-1 that is plainly Turkish, or plainly UTF-8, is read as what it is`() {
            val latin = "<?xml version=\"1.0\" encoding=\"iso-8859-1\"?><html><body><p>$tr</p></body></html>"
            assertEquals(listOf(tr), texts(ingestBytes(makeEpub(EpubParts(chapters = mapOf("a.xhtml" to legacy(latin, "windows-1254")))), "x.epub")))
            assertEquals(listOf(tr), texts(ingestBytes(makeEpub(EpubParts(chapters = mapOf("a.xhtml" to enc(latin)))), "x.epub")))
        }

        @Test
        fun `a chapter saying UTF-8 (or nothing) that is really cp1254 is guessed`() {
            val page = "<?xml version=\"1.0\" encoding=\"utf-8\"?><html><body><p>$tr</p><p>$tr</p></body></html>"
            assertEquals(listOf(tr, tr), texts(ingestBytes(makeEpub(EpubParts(chapters = mapOf("a.xhtml" to legacy(page, "windows-1254")))), "x.epub")))
        }
    }

    @Nested
    inner class `UTF-8 or not` {
        @Test
        fun `one stray byte doesn’t turn a UTF-8 Turkish TXT into another encoding`() {
            val one = cat(enc("Önsöz\n\n"), bytesOf(0xfd), enc("\n\n" + trBook))
            val r = ingestBytes(one, "k.txt")
            assertTrue(texts(r).contains(tr))
            assertEquals("Önsöz", texts(r)[0])
        }

        @Test
        fun `looks past an ASCII preface - cp1254 text after 70 KB of plain English`() {
            val preface = "This electronic edition was prepared by volunteers. ".repeat(1400) + "\n\n"
            val r = ingestBytes(cat(enc(preface), legacy(trBook, "windows-1254")), "k.txt")
            assertTrue(texts(r).contains(tr))
        }

        // TextDecoder is the reference in the TS test. The JDK's decoder can't stand in for it:
        // it gives one U+FFFD for a whole encoded surrogate (ED A0 80) where TextDecoder gives
        // three, so the reference here is the WHATWG Encoding Standard's decoder TextDecoder implements.
        @Test
        fun `the JavaScript decoder decodes like TextDecoder, damage included (a bad byte never swallows the next)`() {
            var seed = 7L
            fun rnd(): Double {
                seed = (seed * 48271) % 2147483647
                return seed / 2147483647.0
            }
            val samples = mutableListOf(
                bytesOf(0xdd, 0x53, 0x54, 0x41, 0x4e), // cp1254 "İSTAN" read as UTF-8
                bytesOf(0xe2, 0x82, 0x41, 0xf0, 0x9f, 0x98, 0x80, 0xed, 0xa0, 0x80, 0xc0, 0xaf, 0xf4, 0x90, 0x80, 0x80),
                enc("Hello — Привет — 你好 — 😀 end"),
            )
            for (n in 0 until 200) samples.add(ByteArray(64) { (if (rnd() < 0.5) 0x41 + floor(rnd() * 26).toInt() else floor(rnd() * 256).toInt()).toByte() })
            for (s in samples) {
                val want = whatwgUtf8(s)
                assertEquals(want, decodeUtf8(s))
                // Split anywhere, streamed: the same.
                for (cut in listOf(1, 7, 33)) {
                    val at = minOf(cut, s.size)
                    val d = Utf8Decoder()
                    assertEquals(want, d.decode(s.copyOfRange(0, at)) + d.decode(s.copyOfRange(at, s.size)) + d.end())
                }
            }
        }
    }

    @Nested
    inner class `zip of a Turkish FB2` {
        @Test
        fun `reads windows-1254 inside an fb2·zip`() {
            val xml = "<?xml version=\"1.0\" encoding=\"windows-1254\"?><FictionBook><body><section><p>$tr</p></section></body></FictionBook>"
            val r = ingestBytes(zipOf(linkedMapOf("kitap.fb2" to legacy(xml, "windows-1254"), "readme.txt" to enc("x"))), "kitap.fb2.zip")
            assertEquals(listOf(tr), texts(r))
        }
    }

    @Nested
    inner class `UTF-8 that says so (or says nothing) stays UTF-8` {
        private val later = "Later: café, naïve, “quoted”, İstanbul’da şöyle."

        @Test
        fun `XHTML with no XML declaration but a meta saying iso-8859-1 (XML goes by the bytes - UTF-8)`() {
            val filler = (0 until 6000).joinToString("\n") { "<p>Paragraph $it of plain English text that has no accented letters at all in it.</p>" }
            val page =
                "<html xmlns=\"http://www.w3.org/1999/xhtml\"><head><meta http-equiv=\"Content-Type\" content=\"text/html; charset=iso-8859-1\"/><title>x</title></head><body>$filler<p>$later</p></body></html>"
            val blocks = ingestBytes(makeEpub(EpubParts(chapters = mapOf("c.xhtml" to enc(page)))), "b.epub").blocks
            assertEquals(later, blockText(blocks[blocks.size - 1]))
        }

        @Test
        fun `a UTF-8 FB2 with one stray Latin-1 byte near its start - one U+FFFD, the rest read right`() {
            val paras = (0 until 4000).joinToString("\n") { "<p>Paragraph $it: \"It was a cold day,\" he said, and they walked on along the river.</p>" }
            val head =
                "<?xml version=\"1.0\" encoding=\"UTF-8\"?><FictionBook><description><title-info><book-title>Test</book-title><lang>en</lang></title-info></description><body><section><p>Copyright "
            val tail = " 2004 by the author.</p>$paras<p>The end — café, naïve, Zürich.</p></section></body></FictionBook>"
            val blocks = ingestBytes(cat(enc(head), bytesOf(0xa9), enc(tail)), "b.fb2").blocks
            assertEquals("Copyright � 2004 by the author.", blockText(blocks[0]))
            assertEquals("The end — café, naïve, Zürich.", blockText(blocks[blocks.size - 1]))
        }
    }
}

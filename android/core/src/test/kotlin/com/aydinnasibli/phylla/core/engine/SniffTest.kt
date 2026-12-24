// Recognising a book from its bytes (files opened from WhatsApp, Telegram...
// often have no extension), and the wording of conversion errors.
package com.aydinnasibli.phylla.core.engine

import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFails
import kotlin.test.assertFailsWith
import kotlin.test.assertFalse
import kotlin.test.assertNull
import kotlin.test.assertTrue

private fun sniff(bytes: ByteArray) = sniffFormat(BytesSource(bytes))

private fun assertMatches(re: String, s: String?) = assertTrue(s != null && Regex(re).containsMatchIn(s), "\"$s\" should match /$re/")

/** What a conversion of these bytes fails with. */
private fun failure(bytes: ByteArray, name: String): Throwable = assertFails { ingestBytes(bytes, name) }

class SniffFormatTest {
    @Test
    fun `EPUB - by its mimetype, or by its container when the mimetype is missing`() {
        assertEquals(SniffedFormat.EPUB, sniff(zipOf(mapOf("mimetype" to enc("application/epub+zip"), "OEBPS/a.xhtml" to enc("<p/>")))))
        assertEquals(SniffedFormat.EPUB, sniff(zipOf(mapOf("META-INF/container.xml" to enc("<container/>")))))
    }

    @Test
    fun `a ZIP with an FB2 inside is fb2 zip - any other ZIP is not a book`() {
        assertEquals(SniffedFormat.FB2_ZIP, sniff(zipOf(mapOf("Book.FB2" to enc("<FictionBook/>")))))
        assertNull(sniff(zipOf(mapOf("word/document.xml" to enc("<w/>"), "[Content_Types].xml" to enc("<x/>")))))
    }

    @Test
    fun `Kindle books - MOBI and KF8 (AZW3)`() {
        assertEquals(SniffedFormat.MOBI, sniff(buildMobi(html = "<p>x</p>", title = "M")))
        assertEquals(SniffedFormat.AZW3, sniff(buildMobi(html = "<html><body><p>x</p></body></html>", title = "K", kf8 = true)))
    }

    @Test
    fun `FB2, also in UTF-16`() {
        val xml = "<?xml version=\"1.0\" encoding=\"utf-8\"?>\n<FictionBook xmlns=\"http://www.gribuser.ru/xml/fictionbook/2.0\"><body/></FictionBook>"
        assertEquals(SniffedFormat.FB2, sniff(enc(xml)))
        val utf16 = ByteArray(2 + xml.length * 2)
        utf16[0] = 0xff.toByte()
        utf16[1] = 0xfe.toByte()
        for (i in xml.indices) utf16[2 + i * 2] = xml[i].code.toByte()
        assertEquals(SniffedFormat.FB2, sniff(utf16))
    }

    @Test
    fun `plain text in common encodings is txt`() {
        assertEquals(SniffedFormat.TXT, sniff(enc("Chapter 1\n\nIt was a bright cold day in April, and the clocks were striking thirteen.\r\n")))
        assertEquals(SniffedFormat.TXT, sniff(enc("Глава первая. Всё смешалось в доме Облонских.")))
        // Windows-1251 Russian: not valid UTF-8, still text.
        assertEquals(SniffedFormat.TXT, sniff(bytesOf(0xc3, 0xeb, 0xe0, 0xe2, 0xe0, 0x20, 0xef, 0xe5, 0xf0, 0xe2, 0xe0, 0xff, 0x0d, 0x0a)))
    }

    @Test
    fun `markup and data files are not books - CSV and other plain text is`() {
        for (
            s in listOf(
                "<!DOCTYPE html>\n<html><body><p>Hi</p></body></html>",
                "\n  <html lang=\"en\"><head><title>x</title>",
                "<?xml version=\"1.0\"?>\n<svg xmlns=\"http://www.w3.org/2000/svg\"/>",
                "<svg width=\"10\" height=\"10\"></svg>",
                "<?xml version=\"1.0\" encoding=\"utf-8\"?><rss version=\"2.0\"><channel/></rss>",
                "<!-- saved page -->",
                "{\"title\": \"Dune\", \"year\": 1965}",
                "[\n  {\"a\": 1}\n]",
                "{\\rtf1\\ansi\\deff0 {\\fonttbl {\\f0 Times;}} Hello}",
            )
        ) {
            assertNull(sniff(enc(s)), s)
        }
        assertEquals(SniffedFormat.TXT, sniff(enc("title,author,year\nDune,Frank Herbert,1965\nEmma,Jane Austen,1815\n")))
        assertEquals(SniffedFormat.TXT, sniff(enc("[Chapter One]\n\n<<Prologue>> It began with a letter.")))
    }

    @Test
    fun `a ZIP is called a book exactly when ingestBook reads it as one`() {
        val mimeOnly = zipOf(mapOf("mimetype" to enc("application/epub+zip"), "OEBPS/a.xhtml" to enc("<p/>")))
        assertEquals(SniffedFormat.EPUB, sniff(mimeOnly))
        // Read as an EPUB, which says what is wrong with it.
        assertMatches("This EPUB is damaged", failure(mimeOnly, "x").message)
        val docx = zipOf(mapOf("word/document.xml" to enc("<w/>")))
        assertNull(sniff(docx))
        assertTrue(failure(docx, "x").message.orEmpty().contains("This archive has no EPUB or FB2 book inside."))
    }

    @Test
    fun `binary files are not books`() {
        val png = bytesOf(0x89, 0x50, 0x4e, 0x47, 0x0d, 0x0a, 0x1a, 0x0a, 0, 0, 0, 13, 0x49, 0x48, 0x44, 0x52, 0, 0, 1, 0, 0, 0, 1, 0, 8, 6, 0, 0, 0)
        assertNull(sniff(png))
        assertNull(sniff(enc("%PDF-1.7\n%âãÏÓ\n1 0 obj << /Type /Catalog >> endobj")))
        val noise = ByteArray(4096) { i -> ((i * 7919 + 13) and 255).toByte() }
        assertNull(sniff(noise))
        assertNull(sniff(ByteArray(0)))
        // A damaged ZIP (header only) isn't one either.
        assertNull(sniff(bytesOf(0x50, 0x4b, 3, 4, 1, 2, 3)))
    }
}

/** n bytes of the test's linear congruential noise, with JavaScript's double arithmetic. */
private fun rand(n: Int): ByteArray {
    var x = 9.0
    return ByteArray(n) {
        // x * 1103515245 passes 2^53, where a double rounds: done as doubles, it gives what the TS test got.
        x = (x * 1103515245.0 + 12345.0) % 4294967296.0
        (x.toLong() ushr 24).toByte()
    }
}

class FilesThatArentBooksTest {
    @Test
    fun `are refused with a clear message instead of becoming pages of garbage`() {
        val kfx = ByteArray(20000)
        enc("CONT").copyInto(kfx)
        rand(19000).copyInto(kfx, 1000)
        val drmion = ByteArray(20000)
        bytesOf(0xea, 0x44, 0x52, 0x4d, 0x49, 0x4f, 0x4e, 0xee).copyInto(drmion)
        rand(19000).copyInto(drmion, 100)
        assertMatches("Kindle KFX", failure(kfx, "book.azw").message)
        assertMatches("Kindle KFX", failure(drmion, "book.azw3").message)
        assertMatches("PDF", failure(enc("%PDF-1.7\n%âãÏÓ\n1 0 obj << /Type /Catalog >> endobj"), "book.epub").message)
        for (
            (bytes, name) in listOf(
                rand(50000) to "book.mobi",
                enc("<!DOCTYPE html><html><head><title>403 Forbidden</title></head><body><h1>Access denied</h1></body></html>") to "book.epub",
            )
        ) {
            val err = assertFailsWith<BookError> { ingestBytes(bytes, name) }
            assertEquals("This file isn’t a book the app can open (EPUB, FB2, MOBI, AZW3 or TXT).", err.message)
        }
    }

    @Test
    fun `a file named txt is read as text whatever it holds`() {
        val r = ingestBytes(enc("Plain words.\n"), "notes.txt")
        assertEquals(BookFormat.TXT, r.manifest.format)
    }
}

class BookFileNameTest {
    @Test
    fun `keeps a name that already says what the file is, otherwise adds the format`() {
        assertEquals("Moby Dick.epub", bookFileName("Moby Dick.epub", SniffedFormat.EPUB))
        assertEquals("document.epub", bookFileName("document", SniffedFormat.EPUB))
        assertEquals("1712345678.txt", bookFileName("1712345678", SniffedFormat.TXT))
        assertEquals("War and Peace.fb2.zip", bookFileName("War and Peace.zip", SniffedFormat.FB2_ZIP))
        assertEquals("Dune.azw", bookFileName("Dune.azw", SniffedFormat.MOBI))
        assertEquals("Dune.mobi", bookFileName("Dune.mobi", SniffedFormat.AZW3))
        assertEquals("notes.epub", bookFileName("notes.txt", SniffedFormat.EPUB))
        assertEquals("Untitled.txt", bookFileName("  ", SniffedFormat.TXT))
    }

    @Test
    fun `book names are recognised the same way everywhere`() {
        assertTrue(listOf("a.epub", "B.FB2.ZIP", "c.fb2", "d.txt", "e.mobi", "f.azw3", "g.azw", "h.prc", "i.zip").all(::isSupportedName))
        assertFalse(listOf("a.pdf", "b.html", "document", "c.epub.part").any(::isSupportedName))
        assertEquals("War and Peace", titleFromFileName("War_and_Peace.FB2.zip"))
        assertEquals("Dune", titleFromFileName("Dune.azw3"))
    }
}

class ErrorMessagesTest {
    @Test
    fun `book problems are shown as written - internal errors become a plain sentence`() {
        assertEquals(DRM_MESSAGE, describeError(MobiError(DRM_MESSAGE)))
        assertEquals("This archive has no EPUB or FB2 book inside.", describeError(BookError("This archive has no EPUB or FB2 book inside.")))
        // JavaScript's TypeError has no JVM twin; any internal exception with its message stands in.
        val internal = describeError(IllegalStateException("Cannot read property 'length' of undefined"))
        assertMatches("couldn’t be prepared", internal)
        assertFalse(Regex("TypeError|undefined").containsMatchIn(internal))
        // The TS threw a bare string here; on the JVM only Throwables are thrown.
        assertMatches("couldn’t be prepared", describeError(Exception("Bad local header for OEBPS/a.xhtml")))
        assertMatches("free space", describeError(Exception("write failed: ENOSPC (No space left on device)")))
    }

    @Test
    fun `internal messages saved by older versions are reworded, friendly ones kept`() {
        assertMatches("couldn’t be prepared", friendlyStoredError("TypeError: undefined is not an object"))
        assertMatches("couldn’t be prepared", friendlyStoredError("Not a ZIP file (no end of central directory)"))
        val kept = "Preparing this book stopped the app. The file may be damaged or unusual."
        assertEquals(kept, friendlyStoredError(kept))
        assertNull(friendlyStoredError(null))
    }
}

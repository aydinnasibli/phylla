package com.aydinnasibli.phylla.core.engine

import kotlin.test.Test
import kotlin.test.assertContentEquals
import kotlin.test.assertEquals
import kotlin.test.assertFails
import kotlin.test.assertTrue

private val longText = (0 until 400).joinToString("") { i -> "<p>Paragraph $i: the quick brown fox — Съешь же ещё этих мягких булок ${i % 7}.</p>" }

class MobiInternalsTest {
    @Test
    fun `round-trips PalmDOC compression`() {
        val bytes = enc("Hello hello hello world! Привет, мир. " + "abcabcabcabc".repeat(30))
        val packed = palmdocCompress(bytes)
        assertTrue(packed.size < bytes.size)
        assertContentEquals(bytes, palmdocDecompress(packed))
    }

    @Test
    fun `measures trailing entries`() {
        assertEquals(2, trailingSize(bytesOf(1, 2, 3, 0x00, 0x81), 3))
        assertEquals(3, trailingSize(bytesOf(1, 2, 3, 0x02), 1))
        assertEquals(0, trailingSize(bytesOf(1, 2, 3), 0))
    }
}

class MobiBooksTest {
    @Test
    fun `reads a compressed KF7 book with metadata, page breaks, images and cover`() {
        val html = "<html><head><guide></guide></head><body><h1>Chapter One</h1><p>Hello <b>bold</b> world.</p>" +
            "<p><img recindex=\"00002\" /></p><mbp:pagebreak/><h2>Chapter Two</h2>" +
            longText +
            "</body></html>"
        val file = buildMobi(html = html, title = "Test Book", author = "Jane Doe", lang = "en", images = listOf(fakeJpeg(1), fakeJpeg(2)), cover = 0, trailing = true)
        val r = ingestBytes(file, "test.mobi")
        val manifest = r.manifest
        val blocks = r.blocks
        assertEquals(BookFormat.MOBI, manifest.format)
        assertEquals("Test Book", manifest.title)
        assertEquals("Jane Doe", manifest.author)
        assertEquals("en", manifest.lang)
        val texts = blocks.map { b -> if (b.k == BlockKind.IMG) "img:${b.s}" else blockText(b) }
        assertEquals(listOf("Chapter One", "Hello bold world."), texts.subList(0, 2))
        assertTrue(Regex("^img:rec:").containsMatchIn(texts[2]), texts[2])
        assertEquals("Chapter Two", texts[3])
        assertTrue("Paragraph 399: the quick brown fox — Съешь же ещё этих мягких булок 0." in texts)
        assertEquals(400, texts.count { it.startsWith("Paragraph ") })
        assertEquals(listOf("Chapter One", "Chapter Two"), manifest.toc.map { it.t })
        val img = manifest.images[blocks[2].s!!]
        val ext = when (img) {
            is ImageRef.Pdb -> img.ext
            is ImageRef.Zip -> img.ext
            else -> null
        }
        assertEquals("jpg", ext)
        assertEquals("__cover", manifest.cover)
        assertTrue(r.sink.images.containsKey("cover.jpg"))
        // The page break started a new chunk for chapter two.
        assertTrue(manifest.chunks.any { it.block == 3 })
    }

    @Test
    fun `reads an uncompressed book without trailing data`() {
        val file = buildMobi(html = "<p>Plain text.</p>", title = "Plain", compression = 1)
        val blocks = ingestBytes(file, "plain.prc").blocks
        assertEquals(listOf("Plain text."), blocks.map(::blockText))
    }

    @Test
    fun `reads a KF8 (AZW3) book and stops before the stylesheet flow`() {
        val skeleton = "<?xml version=\"1.0\"?><html><head><title>T</title><link href=\"kindle:flow:0001?mime=text/css\"/></head><body aid=\"0\"></body></html>"
        val fragments = "<div aid=\"1\"><h1>Start</h1><p>KF8 text <img src=\"kindle:embed:0001?mime=image/jpeg\"/></p></div><div aid=\"2\"><p>More.</p></div>"
        val file = buildMobi(html = skeleton + fragments, extraFlow = "p { margin: 0 } .x { color: red }", title = "KF8 Book", kf8 = true, images = listOf(fakeJpeg(3)))
        val r = ingestBytes(file, "book.azw3")
        assertEquals(BookFormat.AZW3, r.manifest.format)
        assertEquals(listOf("Start", "KF8 text", "img", "More."), r.blocks.map { b -> if (b.k == BlockKind.IMG) "img" else blockText(b) })
    }

    @Test
    fun `refuses DRM-protected books with a clear message`() {
        val file = buildMobi(html = "<p>x</p>", title = "Locked", encryption = 2)
        // The same words as for a copy-protected EPUB.
        val e = assertFails { ingestBytes(file, "locked.azw") }
        assertTrue(e.message.orEmpty().contains(DRM_MESSAGE), e.message)
    }
}

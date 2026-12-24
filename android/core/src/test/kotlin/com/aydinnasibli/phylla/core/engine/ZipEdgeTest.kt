// ZIP files as tools really write them: an archive comment holding what looks
// like the end record, entries packed in ways the app can't unpack, Windows
// folder separators, an entry claiming to run past the end of the file; and
// compressed chapters read in slices small enough to keep the app responsive.
package com.aydinnasibli.phylla.core.engine

import java.io.ByteArrayOutputStream
import java.util.zip.Deflater
import kotlin.test.Test
import kotlin.test.assertContentEquals
import kotlin.test.assertEquals
import kotlin.test.assertFailsWith
import kotlin.test.assertTrue

private class HandEntry(
    val name: String,
    val data: ByteArray,
    val method: Int = 8,
    val flags: Int = 0,
    /** The size of its packed data the central directory gives (a damaged file's lie), if not the real one. */
    val claims: Long? = null,
)

private fun rawDeflate(data: ByteArray): ByteArray {
    val d = Deflater(6, true)
    d.setInput(data)
    d.finish()
    val out = ByteArrayOutputStream()
    val tmp = ByteArray(8192)
    while (!d.finished()) out.write(tmp, 0, d.deflate(tmp))
    d.end()
    return out.toByteArray()
}

private fun putLe16(b: ByteArray, at: Int, v: Int) {
    b[at] = v.toByte()
    b[at + 1] = (v shr 8).toByte()
}

private fun putLe32(b: ByteArray, at: Int, v: Long) {
    for (i in 0 until 4) b[at + i] = (v shr (8 * i)).toByte()
}

/** A ZIP written by hand, so method and flags can be anything. */
private fun buildZip(files: List<HandEntry>, comment: ByteArray = ByteArray(0)): ByteArray {
    val parts = ByteArrayOutputStream()
    val central = ByteArrayOutputStream()
    var offset = 0L
    for (f in files) {
        val raw = f.data
        val data = if (f.method == 8) rawDeflate(raw) else raw
        val name = enc(f.name)
        val local = ByteArray(30 + name.size)
        putLe32(local, 0, 0x04034b50)
        putLe16(local, 4, 20)
        putLe16(local, 6, f.flags)
        putLe16(local, 8, f.method)
        putLe32(local, 18, data.size.toLong())
        putLe32(local, 22, raw.size.toLong())
        putLe16(local, 26, name.size)
        name.copyInto(local, 30)
        val cd = ByteArray(46 + name.size)
        putLe32(cd, 0, 0x02014b50)
        putLe16(cd, 8, f.flags)
        putLe16(cd, 10, f.method)
        putLe32(cd, 20, f.claims ?: data.size.toLong())
        putLe32(cd, 24, raw.size.toLong())
        putLe16(cd, 28, name.size)
        putLe32(cd, 42, offset)
        name.copyInto(cd, 46)
        parts.write(local)
        parts.write(data)
        central.write(cd)
        offset += local.size + data.size
    }
    val end = ByteArray(22 + comment.size)
    putLe32(end, 0, 0x06054b50)
    putLe16(end, 8, files.size)
    putLe16(end, 10, files.size)
    putLe32(end, 12, central.size().toLong())
    putLe32(end, 16, offset)
    putLe16(end, 20, comment.size)
    comment.copyInto(end, 22)
    return parts.toByteArray() + central.toByteArray() + end
}

private fun epubEntries(sep: String = "/", method: Int = 8, flags: Int = 0, claims: Long? = null): List<HandEntry> = listOf(
    HandEntry("mimetype", enc("application/epub+zip"), method = 0),
    HandEntry("META-INF${sep}container.xml", enc("<container><rootfiles><rootfile full-path=\"OEBPS/content.opf\"/></rootfiles></container>")),
    HandEntry(
        "OEBPS${sep}content.opf",
        enc("<package><metadata><dc:title>Z</dc:title></metadata><manifest><item id=\"c\" href=\"c.xhtml\" media-type=\"application/xhtml+xml\"/></manifest><spine><itemref idref=\"c\"/></spine></package>"),
    ),
    HandEntry("OEBPS${sep}c.xhtml", enc("<html><body><p>Hello zip world.</p></body></html>"), method, flags, claims),
)

private fun textOf(zip: ByteArray) = ingestBytes(zip, "z.epub").blocks.map { b -> b.r?.joinToString("") { it.text } }

class ZipEdgeTest {
    @Test
    fun `an archive comment that contains the end record’s signature`() {
        val comment = bytesOf(0x50, 0x4b, 0x05, 0x06) + ByteArray(30) { 0x41 }
        assertEquals(listOf("Hello zip world."), textOf(buildZip(epubEntries(), comment)))
    }

    @Test
    fun `folders separated by backslashes`() {
        assertEquals(listOf("Hello zip world."), textOf(buildZip(epubEntries(sep = "\\"))))
    }

    @Test
    fun `entries the app can’t unpack say why`() {
        fun why(entries: List<HandEntry>): String {
            val e = assertFailsWith<BookError> { ingestBytes(buildZip(entries), "z.epub") }
            return e.message.orEmpty()
        }
        assertTrue(why(epubEntries(flags = 1)).contains("locked with a password"))
        assertTrue(why(epubEntries(method = 99)).contains("locked with a password"))
        assertTrue(why(epubEntries(method = 9)).contains("Deflate64"))
        assertTrue(why(epubEntries(method = 14)).contains("LZMA"))
    }

    @Test
    fun `compressed chapters are inflated a quarter slice at a time`() {
        var seed = 3L
        fun rnd(): Double {
            seed = (seed * 48271) % 2147483647
            return seed.toDouble() / 2147483647
        }
        val words = (0 until 400_000).joinToString(" ") {
            val c = (97 + Math.floor(rnd() * 26).toInt()).toChar()
            c.toString().repeat(1 + Math.floor(rnd() * 8).toInt())
        }
        val zip = ZipArchive.open(BytesSource(zipOf(mapOf("a.txt" to enc(words)))))
        val e = zip.find("a.txt")!!
        var slices = 0
        var biggest = 0
        zip.stream(e, { b -> biggest = maxOf(biggest, b.size) }, { slices++ })
        assertEquals(Math.ceil(e.compressedSize / (16.0 * 1024)).toInt(), slices)
        assertTrue(biggest < 160 * 1024)
    }

    @Test
    fun `an entry claiming to run 2 GB past the end of the file is read to where the file ends, as if cut there`() {
        for (method in listOf(0, 8)) {
            val file = BytesSource(buildZip(epubEntries(method = method, claims = 0x7ffffff0)))
            var reads = 0
            val src = object : ByteSource {
                override val size: Long get() = file.size
                override fun read(offset: Long, length: Int): ByteArray {
                    reads++
                    return file.read(offset, length)
                }
            }
            val sink = MemorySink()
            val manifest = ingestBook(IngestContext(src, sink, "z"), "z.epub")
            // The book still converts, from what is there.
            assertTrue(manifest.totalBlocks > 0)
            assertEquals("Hello zip world.", sink.blocks()[0].r?.joinToString("") { it.text })
            // Read on to the 2 GB it claims, it took 33,000 reads of nothing (130,000 compressed), with a pause after each.
            assertTrue(reads < 50, "method $method: $reads reads")
        }
    }

    @Test
    fun `reads just the start of an entry`() {
        val zip = ZipArchive.open(
            BytesSource(zipOf(mapOf("big.bin" to ByteArray(1_000_000) { 7 }, "stored.bin" to ByteArray(50_000) { 9 }), stored = setOf("stored.bin"))),
        )
        assertContentEquals(ByteArray(1000) { 7 }, zip.head(zip.find("big.bin")!!, 1000))
        assertContentEquals(ByteArray(10) { 9 }, zip.head(zip.find("stored.bin")!!, 10))
    }
}

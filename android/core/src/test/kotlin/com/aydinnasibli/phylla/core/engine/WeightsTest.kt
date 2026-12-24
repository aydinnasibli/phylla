// Chunk weights: how much page space each chunk takes, in lines, so that page
// numbers estimated from them barely drift between chunks of different kinds
// (prose, a contents list of short lines, pictures). Reported per chunk while
// converting and kept in the manifest.
package com.aydinnasibli.phylla.core.engine

import org.junit.jupiter.api.Nested
import org.junit.jupiter.api.Test
import kotlin.test.assertEquals
import kotlin.test.assertNull
import kotlin.test.assertTrue

class WeightsTest {
    /** A JPEG header saying the picture is w × h. */
    private fun jpegOf(w: Int, h: Int): ByteArray {
        val b = ByteArray(400)
        val head = intArrayOf(0xff, 0xd8, 0xff, 0xe0, 0x00, 0x10, 0x4a, 0x46, 0x49, 0x46, 0, 1, 1, 0, 0, 1, 0, 1, 0, 0)
        for (i in head.indices) b[i] = head[i].toByte()
        val sof = intArrayOf(0xff, 0xc0, 0x00, 0x11, 0x08, h shr 8, h and 255, w shr 8, w and 255, 3)
        for (i in sof.indices) b[20 + i] = sof[i].toByte()
        return b
    }

    // test/mobiFixture.ts, only as far as these tests use it (KF7, PalmDOC compression, no images).

    /** A tiny but real JPEG header so image sniffing recognises it. */
    private fun fakeJpeg(seed: Int) = bytesOf(0xff, 0xd8, 0xff, 0xe0, 0, 16, 0x4a, 0x46, 0x49, 0x46, 0, 1, seed and 255, 0, 0, 0xff, 0xd9)

    private fun u16(n: Int) = listOf((n shr 8) and 255, n and 255)
    private fun u32(n: Long) = listOf(((n ushr 24) and 255).toInt(), ((n ushr 16) and 255).toInt(), ((n ushr 8) and 255).toInt(), (n and 255).toInt())
    private fun u32(n: Int) = u32(n.toLong() and 0xffffffffL)
    private fun bytesFrom(xs: List<Int>) = ByteArray(xs.size) { xs[it].toByte() }

    /** PalmDOC compression: literals, escaped byte runs, space+char pairs and back-references. */
    private fun palmdocCompress(bytes: ByteArray): ByteArray {
        val input = IntArray(bytes.size) { bytes[it].toInt() and 0xff }
        val out = ArrayList<Int>()
        var i = 0
        fun literal(c: Int) = c == 0 || (c in 9..0x7f)
        while (i < input.size) {
            // Longest earlier match (3..10 bytes, up to 2047 back).
            var bestLen = 0
            var bestDist = 0
            if (i + 3 <= input.size) {
                for (d in 1..minOf(2047, i)) {
                    var l = 0
                    while (l < 10 && i + l < input.size && input[i + l] == input[i - d + l]) l++
                    if (l > bestLen) {
                        bestLen = l
                        bestDist = d
                        if (l == 10) break
                    }
                }
            }
            if (bestLen >= 3) {
                val pair = 0x8000 or (bestDist shl 3) or (bestLen - 3)
                out.add(pair shr 8)
                out.add(pair and 255)
                i += bestLen
                continue
            }
            val c = input[i]
            val next = if (i + 1 < input.size) input[i + 1] else -1
            if (c == 0x20 && next >= 0x40 && next <= 0x7f) {
                out.add(next xor 0x80)
                i += 2
            } else if (literal(c)) {
                out.add(c)
                i++
            } else {
                // Escape up to 8 bytes that can't be literals.
                var n = 1
                while (n < 8 && i + n < input.size && !literal(input[i + n])) n++
                out.add(n)
                for (k in i until i + n) out.add(input[k])
                i += n
            }
        }
        return bytesFrom(out)
    }

    /** Split UTF-8 bytes into ~4096-byte records without cutting a character. */
    private fun splitRecords(bytes: ByteArray): List<ByteArray> {
        val out = ArrayList<ByteArray>()
        var p = 0
        while (p < bytes.size) {
            var end = minOf(bytes.size, p + 4096)
            while (end < bytes.size && (bytes[end].toInt() and 0xc0) == 0x80) end--
            out.add(bytes.copyOfRange(p, end))
            p = end
        }
        return out
    }

    private fun buildMobi(html: String, title: String): ByteArray {
        val compression = 2
        val textBytes = enc(html)
        // Identical records (big generated books repeat text) are compressed once.
        val packed = HashMap<String, ByteArray>()
        val textRecs = splitRecords(textBytes).map { r -> packed.getOrPut(String(r, Charsets.ISO_8859_1)) { palmdocCompress(r) } }
        val firstImage = 0xffffffffL

        val titleBytes = enc(title)
        val exth = ArrayList<List<Int>>()
        fun addExth(type: Int, data: List<Int>) = exth.add(u32(type) + u32(data.size + 8) + data)
        addExth(503, titleBytes.map { it.toInt() and 0xff })
        val exthBody = exth.flatten()
        val exthLen = 12 + exthBody.size
        val exthPad = (4 - (exthLen % 4)) % 4
        val exthBlock = enc("EXTH").map { it.toInt() } + u32(exthLen + exthPad) + u32(exth.size) + exthBody + List(exthPad) { 0 }

        val headerLength = 232
        val nameOffset = 16 + headerLength + exthBlock.size
        val mobi = IntArray(headerLength)
        fun put(off: Int, bytes: List<Int>) = bytes.forEachIndexed { k, b -> mobi[off - 16 + k] = b }
        put(16, enc("MOBI").map { it.toInt() })
        put(20, u32(headerLength))
        put(24, u32(2))
        put(28, u32(65001))
        put(32, u32(0x12345678))
        put(36, u32(6))
        for (off in 40 until 80 step 4) put(off, u32(0xffffffffL))
        put(80, u32(textRecs.size + 1))
        put(84, u32(nameOffset))
        put(88, u32(titleBytes.size))
        put(92, u32(9))
        put(104, u32(6))
        put(108, u32(firstImage))
        put(128, u32(0x50))
        put(164, u32(0xffffffffL))
        put(192, u16(1) + u16(textRecs.size))
        put(196, u32(1))
        put(240, u32(0))
        put(244, u32(0xffffffffL))

        val palmdoc = u16(compression) + listOf(0, 0) + u32(textBytes.size) + u16(textRecs.size) + u16(4096) + u16(0) + listOf(0, 0)
        val rec0 = bytesFrom(palmdoc + mobi.toList() + exthBlock + titleBytes.map { it.toInt() and 0xff } + listOf(0, 0, 0, 0))

        val records = ArrayList<ByteArray>()
        records.add(rec0)
        records.addAll(textRecs)
        records.add(bytesOf(0xe9, 0x8e, 0x0d, 0x0a)) // EOF record

        // Palm database header + record list.
        val pdbHeader = IntArray(78)
        val name = enc(title.replace(Regex("[^A-Za-z0-9]"), "_").take(31))
        name.forEachIndexed { k, b -> pdbHeader[k] = b.toInt() and 0xff }
        enc("BOOKMOBI").forEachIndexed { k, b -> pdbHeader[60 + k] = b.toInt() }
        u16(records.size).forEachIndexed { k, b -> pdbHeader[76 + k] = b }
        val listLen = records.size * 8 + 2
        var offset = 78 + listLen
        val list = ArrayList<Int>()
        records.forEachIndexed { k, r ->
            list.addAll(u32(offset))
            list.add(0)
            list.addAll(listOf((2 * k) shr 16, ((2 * k) shr 8) and 255, (2 * k) and 255))
            offset += r.size
        }
        list.add(0)
        list.add(0)
        val out = ByteArray(offset)
        for (k in pdbHeader.indices) out[k] = pdbHeader[k].toByte()
        for (k in list.indices) out[78 + k] = list[k].toByte()
        var p = 78 + listLen
        for (r in records) {
            System.arraycopy(r, 0, out, p, r.size)
            p += r.size
        }
        return out
    }

    @Nested
    inner class `chunk weights` {
        @Test
        fun `one per chunk, the same while converting as in the manifest, for every format`() {
            val prose = (0 until 400).joinToString("") { "<p>Paragraph $it of a book, with enough words in it to fill a line or two of a phone screen.</p>" }
            val books = listOf(
                ingestBytes(makeEpub(EpubParts(chapters = linkedMapOf("a.xhtml" to xhtml(prose), "b.xhtml" to xhtml(prose)))), "x.epub"),
                ingestBytes(enc((0 until 2000).joinToString("\n") { "Line $it of a plain text book, one paragraph a line." }), "x.txt"),
                ingestBytes(
                    enc("<?xml version=\"1.0\" encoding=\"utf-8\"?><FictionBook><body><section>${"<p>Text of a paragraph here.</p>".repeat(3000)}</section></body></FictionBook>"),
                    "x.fb2",
                ),
                ingestBytes(buildMobi("<html><body>$prose</body></html>", "M"), "x.mobi"),
            )
            for (r in books) {
                val weights = r.manifest.weights!!
                assertEquals(r.manifest.chunks.size, weights.size)
                assertEquals<List<Int?>>(weights, r.sink.infos.map { it!!.weight })
                assertTrue(weights.all { it >= 1 })
            }
        }

        @Test
        fun `a contents list of short lines weighs far more per character than prose`() {
            val list = (0 until 300).joinToString("") { "<p><a href=\"b.xhtml\">Chapter ${it + 1}</a></p>" }
            val prose = "<p>${"All happy families are alike; each unhappy family is unhappy in its own way. ".repeat(50)}</p>"
            val r = ingestBytes(makeEpub(EpubParts(chapters = linkedMapOf("toc.xhtml" to xhtml(list), "b.xhtml" to xhtml(prose)))), "x.epub")
            val (tocW, proseW) = r.manifest.weights!!
            fun chars(c: Int) = (if (c + 1 < r.manifest.chunks.size) r.manifest.chunks[c + 1].chars else r.manifest.totalChars) - r.manifest.chunks[c].chars
            // Every entry takes a line of its own; the prose fills its lines.
            assertTrue(tocW >= 300)
            assertTrue(tocW.toDouble() / chars(0) > (2.5 * proseW) / chars(1))
        }

        @Test
        fun `headings, empty lines and separators take their room`() {
            assertTrue(blockWeight(Block(BlockKind.H, listOf(Run("Chapter One")), l = 1)) > 3)
            assertEquals(1.0, blockWeight(Block(BlockKind.SP)))
            assertEquals(1.0, blockWeight(Block(BlockKind.HR)))
            assertEquals(10.0, blockWeight(Block(BlockKind.P, listOf(Run("x".repeat(360))))))
            // Verse: every line counts, however short.
            assertEquals(3.0, blockWeight(Block(BlockKind.V, listOf(Run("One\nTwo\nThree")))))
        }

        @Test
        fun `a picture weighs what it covers - a plate most of a page, an ornament a line or two`() {
            assertEquals(1200 to 1800, pictureSize(jpegOf(1200, 1800)))
            assertNull(pictureSize(fakeJpeg(1)))
            // Shown a column (340 px) wide, at most a page (680 px) high, in lines of 29 px.
            // (vitest's toBeCloseTo: within 0.005.)
            assertEquals(510.0 / 29, pictureLines(1200.0, 1800.0), 0.005)
            assertEquals(680.0 / 29, pictureLines(1000.0, 3000.0), 0.005)
            assertTrue(pictureLines(100.0, 40.0) < 2)
            val r = ingestBytes(
                makeEpub(
                    EpubParts(
                        chapters = linkedMapOf(
                            "a.xhtml" to xhtml("<p><img src=\"plate.jpg\"/></p>"),
                            "b.xhtml" to xhtml("<p><img src=\"dot.jpg\"/></p>"),
                            "c.xhtml" to xhtml("<p><img src=\"unknown.jpg\"/></p>"),
                        ),
                        files = linkedMapOf("OEBPS/plate.jpg" to jpegOf(1200, 1800), "OEBPS/dot.jpg" to jpegOf(100, 40), "OEBPS/unknown.jpg" to fakeJpeg(2)),
                    ),
                ),
                "x.epub",
            )
            assertEquals(listOf(18, 1, 12), r.manifest.weights)
        }
    }

    @Nested
    inner class `reading picture sizes` {
        @Test
        fun `only so much is read between two pauses - a chapter of 100 photos`() {
            // A JPEG whose size (SOF0, 800×600) comes after 30 KB of metadata, as with EXIF thumbnails or XMP.
            var s = 1L
            // JS does s * 1103515245 in doubles (rounded past 2^53) and & in 32 bits: the same here.
            fun next(): Int {
                s = (s.toDouble() * 1103515245.0 + 12345.0).toLong().toInt().toLong() and 0x7fffffffL
                return ((s shr 16) and 0xff).toInt()
            }
            fun noise(n: Int) = List(n) { next() }
            fun jpeg(): ByteArray {
                val app = 30_000
                val sof = listOf(0xff, 0xc0, 0, 17, 8, 2, 0x58, 3, 0x20, 3, 1, 0x22, 0, 2, 0x11, 1, 3, 0x11, 1)
                return bytesFrom(listOf(0xff, 0xd8, 0xff, 0xe1, ((app + 2) shr 8) and 0xff, (app + 2) and 0xff) + noise(app) + sof + noise(20_000) + listOf(0xff, 0xd9))
            }
            val files = LinkedHashMap<String, Any>()
            for (i in 0 until 100) files["OEBPS/i$i.jpg"] = jpeg()
            val body = (0 until 100).joinToString("") { "<p><img src=\"i$it.jpg\" alt=\"\"/></p>" }
            val src = BytesSource(makeEpub(EpubParts(chapters = mapOf("c.xhtml" to xhtml(body)), files = files)))
            var since = 0
            var most = 0
            val counting = object : ByteSource {
                override val size: Long get() = src.size
                override fun read(offset: Long, length: Int): ByteArray {
                    val b = src.read(offset, length)
                    since += b.size
                    most = maxOf(most, since)
                    return b
                }
            }
            // pause() asks `cancelled` each time: that is where the TS test's pause resets the count.
            val ctx = IngestContext(counting, MemorySink(), "b", cancelled = {
                since = 0
                false
            })
            val m = ingestBook(ctx, "b.epub")
            // (It was 2.2 MB, 6.6 MB inflated, with no pause: under Hermes 300 such photos froze the app for 2.4 s.)
            assertTrue(most < 256 * 1024, "most $most")
            assertEquals(100, m.totalBlocks)
        }
    }
}

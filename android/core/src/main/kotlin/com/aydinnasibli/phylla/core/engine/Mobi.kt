// Kindle formats: MOBI (Mobipocket / KF7) and AZW3 (KF8), both stored in a
// Palm database. Text records are decompressed one at a time (PalmDOC LZ77)
// and streamed through the same HTML converter as EPUB chapters; images stay
// in the file and are read when shown.
//
// Combined .mobi files (KF7 + KF8 sections) are read from their KF7 part,
// which holds the full text in plain HTML. Standalone AZW3 files store KF8
// "skeleton + fragments" text whose raw order is reading order, so it can be
// streamed the same way. DRM-protected and HUFF/CDIC-compressed books are
// reported as unsupported.
package com.aydinnasibli.phylla.core.engine

private const val NO_INDEX = 0xffffffffL

class MobiError(message: String) : BookError(message)

private class Pdb(
    /** Start offset of each record, plus the file size as a final entry. */
    val offsets: LongArray,
    val type: String,
    val creator: String,
)

private fun readPdb(src: ByteSource): Pdb {
    val head = src.read(0, 78)
    if (head.size < 78) throw MobiError(CUT_SHORT)
    val count = be16(head, 76)
    val list = src.read(78, count * 8)
    if (list.size < count * 8) throw MobiError(CUT_SHORT)
    val offsets = LongArray(count + 1)
    for (i in 0 until count) offsets[i] = be32(list, i * 8)
    offsets[count] = src.size
    return Pdb(offsets, latin1(head, 60, 64), latin1(head, 64, 68))
}

fun isMobi(src: ByteSource): Boolean {
    // (Even cut short before its list of records: then it's told it's damaged.)
    if (src.size < 68) return false
    val tc = latin1(src.read(60, 8))
    return tc == "BOOKMOBI" || tc == "TEXtREAd"
}

private class Header(
    /** Record index of this header (0, or the KF8 boundary). */
    val base: Int,
    val compression: Int,
    val textLength: Long,
    val textRecords: Int,
    val encryption: Int,
) {
    var encoding = 1252L
    /** Mobipocket header version; 0 for plain PalmDOC text (no MOBI header). */
    var version = 0L
    var firstImage = NO_INDEX
    var extraFlags = 0
    /** KF8: bytes of the main (HTML) flow; CSS and other flows follow it. */
    var fdst = NO_INDEX
    var title = ""
    val exth = HashMap<Long, MutableList<ByteArray>>()
}

private fun recordBytes(src: ByteSource, pdb: Pdb, index: Int): ByteArray {
    if (index + 1 >= pdb.offsets.size) return EMPTY_BYTES
    val start = pdb.offsets[index]
    val len = pdb.offsets[index + 1] - start
    return if (len <= 0) EMPTY_BYTES else src.read(start, minOf(len, Int.MAX_VALUE.toLong()).toInt())
}

private fun decoderFor(h: Header) = createDecoder(if (h.encoding == 65001L) Encoding.UTF_8 else Encoding.WINDOWS_1252)

private fun readHeader(src: ByteSource, pdb: Pdb, index: Int): Header {
    val rec = recordBytes(src, pdb, index)
    val h = Header(index, be16(rec, 0), be32(rec, 4), be16(rec, 8), be16(rec, 12))
    if (rec.size < 20 || latin1(rec, 16, 20) != "MOBI") return h // plain PalmDOC
    val headerLength = be32(rec, 20)
    h.encoding = be32(rec, 28)
    h.version = be32(rec, 36)
    h.firstImage = be32(rec, 108)
    if (headerLength >= 0xe4) h.extraFlags = be16(rec, 242)
    if (h.version >= 8 && headerLength >= 0xb8) h.fdst = be32(rec, 192)
    val nameOffset = be32(rec, 84)
    val nameLength = be32(rec, 88)
    if (nameOffset != 0L && nameOffset + nameLength <= rec.size) {
        h.title = jsTrim(decoderFor(h).decode(rec.copyOfRange(nameOffset.toInt(), (nameOffset + nameLength).toInt())))
    }
    // EXTH block: metadata like author, language, cover.
    val exthAt = 16 + headerLength
    if (be32(rec, 128) and 0x40L != 0L && exthAt + 4 <= rec.size && latin1(rec, exthAt.toInt(), exthAt.toInt() + 4) == "EXTH") {
        var p = exthAt.toInt()
        val count = be32(rec, p + 8)
        p += 12
        var i = 0L
        while (i < count && p + 8 <= rec.size) {
            val type = be32(rec, p)
            val len = be32(rec, p + 4)
            if (len < 8) break
            val next = p + len
            h.exth.getOrPut(type) { ArrayList() }.add(rec.copyOfRange(p + 8, minOf(rec.size.toLong(), next).toInt()))
            // (Past the end of the record, the loop's test ends it.)
            if (next > rec.size) break
            p = next.toInt()
            i++
        }
    }
    return h
}

/** Undo PalmDOC (LZ77-style) compression of one text record. */
fun palmdocDecompress(data: ByteArray): ByteArray {
    val out = ByteArray(data.size * 8 + 16)
    var o = 0
    var i = 0
    while (i < data.size) {
        val c = data[i++].toInt() and 0xff
        if (c == 0 || c in 9..0x7f) {
            out[o++] = c.toByte()
        } else if (c <= 8) {
            var k = 0
            while (k < c && i < data.size) {
                out[o++] = data[i++]
                k++
            }
        } else if (c >= 0xc0) {
            out[o++] = 0x20
            out[o++] = (c xor 0x80).toByte()
        } else {
            val next = if (i < data.size) data[i].toInt() and 0xff else 0
            i++
            val pair = ((c shl 8) or next) and 0x3fff
            val dist = pair shr 3
            val len = (pair and 7) + 3
            for (k in 0 until len) {
                // A distance reaching before the start reads what JavaScript did there: nothing (0).
                out[o] = if (o - dist >= 0 && dist > 0) out[o - dist] else 0
                o++
            }
        }
    }
    return out.copyOf(o)
}

/** Bytes at the end of a text record that aren't text (indexing data). */
fun trailingSize(rec: ByteArray, flags: Int): Int {
    var size = 0
    var f = flags shr 1
    while (f != 0) {
        if (f and 1 != 0) {
            // A backwards varint: 7 bits per byte, the highest byte has bit 7 set.
            var value = 0
            var shift = 0
            var end = rec.size - size
            while (end > 0) {
                val v = if (end - 1 < rec.size) rec[end - 1].toInt() and 0xff else 0
                value = value or ((v and 0x7f) shl shift)
                shift += 7
                end--
                if (v and 0x80 != 0 || shift >= 28) break
            }
            size += value
        }
        f = f shr 1
    }
    if (flags and 1 != 0) {
        val at = rec.size - size - 1
        size += ((if (at in rec.indices) rec[at].toInt() and 0xff else 0) and 3) + 1
    }
    return size
}

private fun sniffImageExt(head: ByteArray): String? {
    fun u(i: Int) = if (i < head.size) head[i].toInt() and 0xff else -1
    if (u(0) == 0xff && u(1) == 0xd8) return "jpg"
    if (u(0) == 0x89 && u(1) == 0x50 && u(2) == 0x4e && u(3) == 0x47) return "png"
    if (u(0) == 0x47 && u(1) == 0x49 && u(2) == 0x46) return "gif"
    if (u(0) == 0x42 && u(1) == 0x4d) return "bmp"
    return null
}

private fun exthString(h: Header, type: Long): String {
    val v = h.exth[type] ?: return ""
    val dec = decoderFor(h)
    return v.map { jsTrim(dec.decode(it)) }.filter { it.isNotEmpty() }.joinToString(", ")
}

private fun exthNumber(h: Header, type: Long): Long? {
    val v = h.exth[type]?.firstOrNull() ?: return null
    return if (v.size >= 4) be32(v, 0) else null
}

private val RECINDEX = Regex("^recindex:(\\d+)$")
// Kindle base-32 numbers ("kindle:embed:000A") use 0-9A-V.
private val EMBED = Regex("^kindle:embed:([0-9A-Va-v]+)")

fun ingestMobi(ctx: IngestContext): Manifest {
    val src = ctx.src
    val pdb = readPdb(src)
    // The list of records at the start still names those a file cut short (a
    // download that didn't finish) has lost: its header, or text, runs past the
    // end. (Pictures after the text can go missing alone.)
    fun runsPast(index: Int) = index + 1 < pdb.offsets.size && pdb.offsets[index + 1] > src.size
    if (runsPast(0)) throw MobiError(CUT_SHORT)
    val h = readHeader(src, pdb, 0)
    if (h.encryption != 0) throw MobiError(DRM_MESSAGE)
    if (h.compression == 17480) throw MobiError("This Kindle book uses HUFF/CDIC compression, which isn’t supported yet.")
    if (h.compression != 1 && h.compression != 2) throw MobiError("Unknown Kindle compression (${h.compression}).")
    val count = minOf(h.textRecords, pdb.offsets.size - 2 - h.base)
    if (count > 0 && runsPast(h.base + count)) throw MobiError(CUT_SHORT)

    val kf8 = h.version >= 8
    val title = cleanText(exthString(h, 503).ifEmpty { h.title }.ifEmpty { ctx.fallbackTitle })
    val author = cleanText(exthString(h, 100))
    val lang = exthString(h, 524)

    val w = BookWriter(ctx.sink)
    val images = LinkedHashMap<String, ImageRef>()
    val firstImage = if (h.firstImage != NO_INDEX) h.base + h.firstImage else -1L

    // Each picture's page space, from the size the start of its record gives.
    val imageSpace = HashMap<String, Double>()
    val probe = PictureProbe()
    fun imageRef(recIndex: Long): String? {
        if (firstImage < 0 || recIndex < firstImage || recIndex >= pdb.offsets.size - 1) return null
        val key = "rec:$recIndex"
        if (images[key] == null) {
            val ri = recIndex.toInt()
            val off = pdb.offsets[ri]
            val len = pdb.offsets[ri + 1] - off
            val head = src.read(off, minOf(len, 4L * 1024).toInt())
            val ext = sniffImageExt(head) ?: return null
            images[key] = ImageRef.Pdb(off, len, ext)
            val lines = probe.lines(head, len) { n -> src.read(off, minOf(len, n.toLong()).toInt()) }
            if (lines != null) imageSpace[key] = lines
        }
        return key
    }

    // Cover for the library.
    var cover: String? = null
    var coverFile: String? = null
    val coverOffset = exthNumber(h, 201)
    if (coverOffset != null && firstImage >= 0) {
        val key = imageRef(firstImage + coverOffset)
        val ref = key?.let { images[it] }
        if (ref is ImageRef.Pdb) {
            try {
                coverFile = "cover.${ref.ext}"
                ctx.sink.writeImage(coverFile, src.read(ref.offset, ref.length.toInt()))
                images["__cover"] = ImageRef.File(coverFile)
                cover = "__cover"
            } catch (_: Exception) {
                coverFile = null
            }
        }
    }
    ctx.meta(BookMeta(title, author.ifEmpty { null }, coverFile))

    val html = HtmlToBlocks(w, HtmlOptions(
        image = { s ->
            // KF7: <img recindex="00012">, KF8: src="kindle:embed:000C?mime=image/jpeg" (1-based).
            val rec = RECINDEX.find(s)
            val embed = EMBED.find(s)
            when {
                rec != null -> rec.groupValues[1].toLongOrNull()?.let { imageRef(firstImage + it - 1) }
                embed != null -> embed.groupValues[1].toLongOrNull(32)?.let { imageRef(firstImage + it - 1) }
                else -> null
            }
        },
        imageLines = { key -> imageSpace[key] },
    ))
    val tok = MarkupTokenizer(html)
    val decoder = createDecoder(if (h.encoding == 65001L || kf8) Encoding.UTF_8 else Encoding.WINDOWS_1252)

    // KF8 keeps stylesheets after the HTML in the same text; stop where the HTML flow ends.
    var textEnd = Long.MAX_VALUE
    if (kf8 && h.fdst != NO_INDEX) {
        val fi = h.base + h.fdst
        if (fi < pdb.offsets.size - 1) {
            val fiI = fi.toInt()
            val fdst = src.read(pdb.offsets[fiI], minOf(64L, pdb.offsets[fiI + 1] - pdb.offsets[fiI]).toInt())
            if (latin1(fdst, 0, 4) == "FDST" && be32(fdst, 8) > 0) textEnd = be32(fdst, 16)
        }
    }
    var done = 0L
    // Plain PalmDOC (.pdb/.prc without a MOBI header) is text, not HTML: escape
    // it and make each line a paragraph, as for a .txt file.
    val plain = h.version == 0L
    fun feed(t: String) {
        if (!plain) {
            tok.feed(t)
            return
        }
        val sb = StringBuilder(t.length + 16)
        var i = 0
        while (i < t.length) {
            when (val c = t[i]) {
                '&' -> sb.append("&amp;")
                '<' -> sb.append("&lt;")
                '\r' -> if (i + 1 < t.length && t[i + 1] == '\n') {
                    sb.append("</p><p>")
                    i++
                } else {
                    sb.append(c)
                }
                '\n' -> sb.append("</p><p>")
                else -> sb.append(c)
            }
            i++
        }
        tok.feed(sb.toString())
    }
    if (plain) tok.feed("<p>")

    for (i in 1..count) {
        val idx = h.base + i
        var rec = recordBytes(src, pdb, idx)
        val trail = trailingSize(rec, h.extraFlags)
        if (trail > 0 && trail < rec.size) rec = rec.copyOf(rec.size - trail)
        var text = if (h.compression == 2) palmdocDecompress(rec) else rec
        if (done + text.size > textEnd) text = text.copyOf(maxOf(0L, textEnd - done).toInt())
        done += text.size
        feed(decoder.decode(text))
        if (done >= textEnd) break
        ctx.progress(i.toDouble() / count)
        ctx.pause()
        probe.reset()
    }
    feed(decoder.end())
    if (plain) tok.feed("</p>")
    tok.end()
    html.finish()
    w.finish()
    ctx.pause()

    return Manifest(
        v = ENGINE_VERSION,
        format = if (kf8) BookFormat.AZW3 else BookFormat.MOBI,
        title = title,
        author = author,
        lang = bookLanguage(lang, w.textSample()),
        totalBlocks = w.totalBlocks,
        totalChars = w.totalChars,
        chunks = w.chunks.toList(),
        weights = w.weights.toList(),
        opens = w.opens.toList(),
        toc = w.headings.toList(),
        images = images,
        cover = cover,
    )
}

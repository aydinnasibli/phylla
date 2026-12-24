// Builds MOBI (KF7) and AZW3 (KF8) files for tests, following the Palm
// database / Mobipocket layout byte for byte (the port of test/mobiFixture.ts).
package com.aydinnasibli.phylla.core.engine

private fun u16(n: Int): List<Int> = listOf((n shr 8) and 255, n and 255)

private fun u32(n: Long): List<Int> =
    listOf(((n ushr 24) and 255).toInt(), ((n ushr 16) and 255).toInt(), ((n ushr 8) and 255).toInt(), (n and 255).toInt())

private fun isLiteral(b: Int) = b == 0 || (b in 9..0x7f)

/** PalmDOC compression: literals, escaped byte runs, space+char pairs and back-references. */
fun palmdocCompress(bytes: ByteArray): ByteArray {
    val input = IntArray(bytes.size) { bytes[it].toInt() and 0xff }
    val out = ArrayList<Int>()
    var i = 0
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
        if (c == 0x20 && next in 0x40..0x7f) {
            out.add(next xor 0x80)
            i += 2
        } else if (isLiteral(c)) {
            out.add(c)
            i++
        } else {
            // Escape up to 8 bytes that can't be literals.
            var n = 1
            while (n < 8 && i + n < input.size && !isLiteral(input[i + n])) n++
            out.add(n)
            for (k in i until i + n) out.add(input[k])
            i += n
        }
    }
    return ByteArray(out.size) { out[it].toByte() }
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

private fun List<Int>.toBytes() = ByteArray(size) { this[it].toByte() }

private fun ByteArray.toInts(): List<Int> = map { it.toInt() and 0xff }

/**
 * A MOBI file. `cover`: EXTH cover offset (index into images). `extraFlow`:
 * for KF8, text after the HTML that belongs to another flow (CSS).
 * `trailing`: add multibyte + TBS trailing entries to each text record.
 */
fun buildMobi(
    html: String,
    title: String,
    author: String? = null,
    lang: String? = null,
    images: List<ByteArray> = emptyList(),
    cover: Int? = null,
    kf8: Boolean = false,
    extraFlow: String? = null,
    compression: Int = 2,
    trailing: Boolean = false,
    encryption: Int = 0,
): ByteArray {
    val htmlBytes = enc(html)
    val textBytes = if (!extraFlow.isNullOrEmpty()) htmlBytes + enc(extraFlow) else htmlBytes
    // Identical records (big generated books repeat text) are compressed once.
    val packed = HashMap<String, ByteArray>()
    val textRecs = splitRecords(textBytes).map { r ->
        val body = if (compression == 2) packed.getOrPut(latin1(r)) { palmdocCompress(r) } else r
        // Trailing data: a multibyte-overlap byte (flag 1) then a 1-byte TBS entry (flag 2).
        if (trailing) body + bytesOf(0x00, 0x81) else body
    }
    val firstImage = if (images.isNotEmpty()) (textRecs.size + 1).toLong() else 0xffffffffL
    val fdstIndex = (textRecs.size + 1 + images.size).toLong()

    val titleBytes = enc(title)
    val exth = ArrayList<List<Int>>()
    fun addExth(type: Long, data: List<Int>) {
        exth.add(u32(type) + u32((data.size + 8).toLong()) + data)
    }
    if (author != null) addExth(100, enc(author).toInts())
    if (lang != null) addExth(524, enc(lang).toInts())
    if (cover != null) addExth(201, u32(cover.toLong()))
    addExth(503, titleBytes.toInts())
    val exthBody = exth.flatten()
    val exthLen = 12 + exthBody.size
    val exthPad = (4 - (exthLen % 4)) % 4
    val exthBlock = enc("EXTH").toInts() + u32((exthLen + exthPad).toLong()) + u32(exth.size.toLong()) + exthBody + List(exthPad) { 0 }

    val headerLength = 232
    val nameOffset = 16 + headerLength + exthBlock.size
    val mobi = IntArray(headerLength)
    fun put(off: Int, bytes: List<Int>) = bytes.forEachIndexed { k, b -> mobi[off - 16 + k] = b }
    put(16, enc("MOBI").toInts())
    put(20, u32(headerLength.toLong()))
    put(24, u32(2))
    put(28, u32(65001))
    put(32, u32(0x12345678))
    put(36, u32(if (kf8) 8 else 6))
    for (off in 40 until 80 step 4) put(off, u32(0xffffffffL))
    put(80, u32((textRecs.size + 1).toLong()))
    put(84, u32(nameOffset.toLong()))
    put(88, u32(titleBytes.size.toLong()))
    put(92, u32(9))
    put(104, u32(if (kf8) 8 else 6))
    put(108, u32(firstImage))
    put(128, u32(0x50))
    put(164, u32(0xffffffffL))
    put(192, if (kf8) u32(fdstIndex) else u16(1) + u16(textRecs.size))
    put(196, u32(1))
    put(240, u32(if (trailing) 3 else 0))
    put(244, u32(0xffffffffL))

    val palmdoc = u16(compression) + listOf(0, 0) + u32(textBytes.size.toLong()) + u16(textRecs.size) + u16(4096) + u16(encryption) + listOf(0, 0)
    val rec0 = (palmdoc + mobi.toList() + exthBlock + titleBytes.toInts() + listOf(0, 0, 0, 0)).toBytes()

    val records = ArrayList<ByteArray>()
    records.add(rec0)
    records.addAll(textRecs)
    records.addAll(images)
    if (kf8) {
        val htmlLen = htmlBytes.size.toLong()
        val total = textBytes.size.toLong()
        val sections = if (!extraFlow.isNullOrEmpty()) listOf(0L, htmlLen, htmlLen, total) else listOf(0L, total)
        records.add((enc("FDST").toInts() + u32(12) + u32((sections.size / 2).toLong()) + sections.flatMap { u32(it) }).toBytes())
    }
    records.add(bytesOf(0xe9, 0x8e, 0x0d, 0x0a)) // EOF record

    // Palm database header + record list.
    val pdbHeader = IntArray(78)
    val safeName = title.map { if (it in 'A'..'Z' || it in 'a'..'z' || it in '0'..'9') it else '_' }.joinToString("").take(31)
    enc(safeName).forEachIndexed { k, b -> pdbHeader[k] = b.toInt() and 0xff }
    enc("BOOKMOBI").forEachIndexed { k, b -> pdbHeader[60 + k] = b.toInt() and 0xff }
    u16(records.size).forEachIndexed { k, b -> pdbHeader[76 + k] = b }
    val listLen = records.size * 8 + 2
    var offset = 78 + listLen
    val list = ArrayList<Int>()
    records.forEachIndexed { k, r ->
        list.addAll(u32(offset.toLong()))
        list.add(0)
        list.addAll(listOf((2 * k) shr 16, ((2 * k) shr 8) and 255, (2 * k) and 255))
        offset += r.size
    }
    list.add(0)
    list.add(0)
    val out = ByteArray(offset)
    pdbHeader.forEachIndexed { k, b -> out[k] = b.toByte() }
    list.forEachIndexed { k, b -> out[78 + k] = b.toByte() }
    var p = 78 + listLen
    for (r in records) {
        System.arraycopy(r, 0, out, p, r.size)
        p += r.size
    }
    return out
}

/** A tiny but real JPEG header so image sniffing recognises it. */
fun fakeJpeg(seed: Int): ByteArray =
    bytesOf(0xff, 0xd8, 0xff, 0xe0, 0, 16, 0x4a, 0x46, 0x49, 0x46, 0, 1, seed and 255, 0, 0, 0xff, 0xd9)

// A picture's size in pixels from the first bytes of its file (JPEG, PNG,
// GIF, WebP, BMP), without decoding it: how much of a page it takes decides
// its share of the page numbers (see blockWeight in Writer.kt).
package com.aydinnasibli.phylla.core.engine

/** Width and height, or null if the bytes don't say (another format, or the size comes later in the file). */
fun pictureSize(b: ByteArray): Pair<Int, Int>? {
    if (b.size < 26) return null
    fun u(i: Int) = if (i < b.size) b[i].toInt() and 0xff else 0
    // PNG: the IHDR chunk comes first.
    if (u(0) == 0x89 && u(1) == 0x50 && u(2) == 0x4e && u(3) == 0x47) return valid(be32(b, 16), be32(b, 20))
    // GIF87a / GIF89a: the logical screen.
    if (u(0) == 0x47 && u(1) == 0x49 && u(2) == 0x46) return valid(le16(b, 6).toLong(), le16(b, 8).toLong())
    // BMP: BITMAPINFOHEADER (height negative for top-down).
    if (u(0) == 0x42 && u(1) == 0x4d) return valid(kotlin.math.abs(le32(b, 18).toInt()).toLong(), kotlin.math.abs(le32(b, 22).toInt()).toLong())
    // WebP: RIFF....WEBP then a VP8 / VP8L / VP8X chunk.
    if (u(0) == 0x52 && u(1) == 0x49 && u(8) == 0x57 && u(9) == 0x45 && b.size >= 30) {
        return when (latin1(b, 12, 16)) {
            "VP8 " -> valid((le16(b, 26) and 0x3fff).toLong(), (le16(b, 28) and 0x3fff).toLong())
            "VP8L" -> valid(
                (1 + (((u(22) and 0x3f) shl 8) or u(21))).toLong(),
                (1 + (((u(24) and 0xf) shl 10) or (u(23) shl 2) or ((u(22) and 0xc0) shr 6))).toLong(),
            )
            "VP8X" -> valid((1 + (u(24) or (u(25) shl 8) or (u(26) shl 16))).toLong(), (1 + (u(27) or (u(28) shl 8) or (u(29) shl 16))).toLong())
            else -> null
        }
    }
    // JPEG: walk the segments to the first start-of-frame.
    if (u(0) == 0xff && u(1) == 0xd8) {
        var i = 2
        while (i + 9 < b.size) {
            if (u(i) != 0xff) {
                i++
                continue
            }
            val m = u(i + 1)
            if (m == 0xff) {
                i++
                continue
            }
            if (m == 0xd8 || m == 0x01 || m in 0xd0..0xd7) {
                i += 2
                continue
            }
            if (m in 0xc0..0xcf && m != 0xc4 && m != 0xc8 && m != 0xcc) return valid(be16(b, i + 7).toLong(), be16(b, i + 5).toLong())
            i += 2 + be16(b, i + 2)
        }
    }
    return null
}

private fun valid(w: Long, h: Long): Pair<Int, Int>? =
    if (w > 0 && h > 0 && w < 100_000 && h < 100_000) Pair(w.toInt(), h.toInt()) else null

/** Bytes of pictures read for their sizes between two pauses. */
private const val PROBE_BUDGET = 64 * 1024
/** How much of a JPEG is read when its size comes after its metadata. */
private const val JPEG_MORE = 16 * 1024

/**
 * The page space pictures take, from the sizes their first bytes give.
 * Reading (and inflating) them happens in the middle of a slice of text, so
 * only so much is read between two pauses; past that a picture counts as an
 * average one. (A chapter of 300 photos would otherwise take long.)
 */
class PictureProbe {
    private var budget = PROBE_BUDGET

    /** There's some of the budget left: a picture's first bytes may be read. */
    val open: Boolean get() = budget > 0

    /** A pause came: the budget starts over. */
    fun reset() {
        budget = PROBE_BUDGET
    }

    /**
     * The lines (pictureLines) a picture of `total` bytes takes, from its first
     * bytes `head`; null if they don't say. A JPEG's size can come after its
     * metadata: `more(n)` gives its first n bytes, read if there's room.
     */
    fun lines(head: ByteArray, total: Long, more: (Int) -> ByteArray): Double? {
        budget -= head.size
        var size = pictureSize(head)
        if (size == null && head.isNotEmpty() && (head[0].toInt() and 0xff) == 0xff && total > head.size && budget >= JPEG_MORE) {
            val longer = more(JPEG_MORE)
            budget -= longer.size
            size = pictureSize(longer)
        }
        return size?.let { pictureLines(it.first.toDouble(), it.second.toDouble()) }
    }
}

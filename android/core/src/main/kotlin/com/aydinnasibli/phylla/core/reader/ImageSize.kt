// A picture's size in pixels from the start of its file (PNG, JPEG, GIF,
// WebP, BMP), without decoding it: the reader lays out a picture at its size
// before the WebView has loaded it, and the core has no image decoder of its
// own (the app may pass one instead).
package com.aydinnasibli.phylla.core.reader

import java.io.File
import java.io.RandomAccessFile

/** The size a picture file says it is, or null when it isn't a format told here (or is damaged). */
fun imageFileSize(file: File): PixelSize? = try {
    RandomAccessFile(file, "r").use { f -> sizeOf(f) }
} catch (_: Exception) {
    null
}

private fun RandomAccessFile.bytes(at: Long, n: Int): ByteArray? {
    if (at < 0 || at + n > length()) return null
    val out = ByteArray(n)
    seek(at)
    readFully(out)
    return out
}

private fun u8(b: ByteArray, i: Int) = b[i].toInt() and 0xFF
private fun be16(b: ByteArray, i: Int) = (u8(b, i) shl 8) or u8(b, i + 1)
private fun le16(b: ByteArray, i: Int) = u8(b, i) or (u8(b, i + 1) shl 8)
private fun be32(b: ByteArray, i: Int) = (be16(b, i) shl 16) or be16(b, i + 2)
private fun le32(b: ByteArray, i: Int) = le16(b, i) or (le16(b, i + 2) shl 16)
private fun le24(b: ByteArray, i: Int) = u8(b, i) or (u8(b, i + 1) shl 8) or (u8(b, i + 2) shl 16)

private fun sized(w: Int, h: Int): PixelSize? = if (w > 0 && h > 0) PixelSize(w, h) else null

private fun sizeOf(f: RandomAccessFile): PixelSize? {
    val head = f.bytes(0, minOf(32L, f.length()).toInt()) ?: return null
    if (head.size >= 24 && u8(head, 0) == 0x89 && head[1] == 'P'.code.toByte() && head[2] == 'N'.code.toByte() && head[3] == 'G'.code.toByte()) {
        return sized(be32(head, 16), be32(head, 20))
    }
    if (head.size >= 10 && head[0] == 'G'.code.toByte() && head[1] == 'I'.code.toByte() && head[2] == 'F'.code.toByte()) {
        return sized(le16(head, 6), le16(head, 8))
    }
    if (head.size >= 26 && head[0] == 'B'.code.toByte() && head[1] == 'M'.code.toByte()) {
        return sized(le32(head, 18), kotlin.math.abs(le32(head, 22)))
    }
    if (head.size >= 30 && String(head, 0, 4, Charsets.ISO_8859_1) == "RIFF" && String(head, 8, 4, Charsets.ISO_8859_1) == "WEBP") {
        return when (String(head, 12, 4, Charsets.ISO_8859_1)) {
            "VP8 " -> sized(le16(head, 26) and 0x3FFF, le16(head, 28) and 0x3FFF)
            "VP8L" -> {
                val b0 = u8(head, 21)
                val b1 = u8(head, 22)
                val b2 = u8(head, 23)
                val b3 = u8(head, 24)
                sized(1 + (((b1 and 0x3F) shl 8) or b0), 1 + (((b3 and 0xF) shl 10) or (b2 shl 2) or ((b1 and 0xC0) shr 6)))
            }
            "VP8X" -> sized(1 + le24(head, 24), 1 + le24(head, 27))
            else -> null
        }
    }
    if (head.size >= 4 && u8(head, 0) == 0xFF && u8(head, 1) == 0xD8) return jpegSize(f)
    return null
}

/** The size in a JPEG's frame header, past the segments before it (EXIF, thumbnails, colour profiles). */
private fun jpegSize(f: RandomAccessFile): PixelSize? {
    var at = 2L
    val len = f.length()
    while (at + 4 <= len) {
        val m = f.bytes(at, 4) ?: return null
        if (u8(m, 0) != 0xFF) return null
        val marker = u8(m, 1)
        // Fill bytes before a marker.
        if (marker == 0xFF) {
            at++
            continue
        }
        if (marker == 0xD8 || marker == 0x01 || marker in 0xD0..0xD7) {
            at += 2
            continue
        }
        if (marker == 0xD9 || marker == 0xDA) return null
        val size = be16(m, 2)
        val isFrame = marker in 0xC0..0xCF && marker != 0xC4 && marker != 0xC8 && marker != 0xCC
        if (isFrame) {
            val sof = f.bytes(at + 4, 5) ?: return null
            return sized(be16(sof, 3), be16(sof, 1))
        }
        at += 2 + size
    }
    return null
}

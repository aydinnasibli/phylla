// Numbers read out of file headers: ZIP stores them little-endian, Palm
// databases (MOBI) and most picture formats big-endian. A read past the end
// of the bytes gives what JavaScript made of the missing ones: 0 in the
// 16-bit and big-endian reads, and NAN32 (an impossible value) in the
// little-endian 32-bit ones, which the formats' checks then reject.
package com.aydinnasibli.phylla.core.engine

/** What a little-endian 32-bit read past the end gives: equal to no signature, size or offset. */
const val NAN32 = -1L

private fun at(b: ByteArray, o: Int): Int = if (o >= 0 && o < b.size) b[o].toInt() and 0xff else 0

fun le16(b: ByteArray, o: Int): Int = at(b, o) or (at(b, o + 1) shl 8)

fun le32(b: ByteArray, o: Int): Long {
    if (o < 0 || o + 3 >= b.size) return NAN32
    return (at(b, o) or (at(b, o + 1) shl 8) or (at(b, o + 2) shl 16)).toLong() + at(b, o + 3).toLong() * 0x1000000L
}

fun le64(b: ByteArray, o: Int): Long {
    val lo = le32(b, o)
    val hi = le32(b, o + 4)
    if (lo == NAN32 || hi == NAN32) return NAN32
    return lo + hi * 0x100000000L
}

fun be16(b: ByteArray, o: Int): Int = (at(b, o) shl 8) or at(b, o + 1)

fun be32(b: ByteArray, o: Int): Long = (at(b, o).toLong() shl 24) + ((at(b, o + 1) shl 16) or (at(b, o + 2) shl 8) or at(b, o + 3)).toLong()

/** Bytes as Latin-1 text (String.fromCharCode over them). */
fun latin1(b: ByteArray, from: Int = 0, to: Int = b.size): String {
    val end = minOf(to, b.size)
    if (from >= end) return ""
    val chars = CharArray(end - from)
    for (i in from until end) chars[i - from] = (b[i].toInt() and 0xff).toChar()
    return String(chars)
}

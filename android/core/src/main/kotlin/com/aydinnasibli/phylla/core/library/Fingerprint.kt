// A cheap identity for a book file, to notice the same book being added
// twice: its size plus a hash of its first and last 64 KB. Reading the whole
// file would take seconds for a big book; the ends are enough to tell books
// apart, and a different copy of the same book (another edition, another
// download) is a different book.
package com.aydinnasibli.phylla.core.library

import com.aydinnasibli.phylla.core.engine.ByteSource

private const val SAMPLE = 64 * 1024

/** 53-bit string hash (cyrb53) of the bytes, in base 36: the same string the TypeScript app made. */
fun hashBytes(bytes: ByteArray, seed: Int = 0): String {
    var h1 = 0xdeadbeef.toInt() xor seed
    var h2 = 0x41c6ce57 xor seed
    for (b in bytes) {
        val c = b.toInt() and 0xff
        h1 = (h1 xor c) * 2654435761L.toInt()
        h2 = (h2 xor c) * 1597334677
    }
    h1 = ((h1 xor (h1 ushr 16)) * 2246822507L.toInt()) xor ((h2 xor (h2 ushr 13)) * 3266489909L.toInt())
    h2 = ((h2 xor (h2 ushr 16)) * 2246822507L.toInt()) xor ((h1 xor (h1 ushr 13)) * 3266489909L.toInt())
    val v = 4294967296L * (2097151L and h2.toLong()) + (h1.toLong() and 0xffffffffL)
    return v.toString(36)
}

fun fingerprintOf(src: ByteSource): String {
    val head = src.read(0, SAMPLE)
    val tail = if (src.size > SAMPLE) src.read(maxOf(SAMPLE.toLong(), src.size - SAMPLE), SAMPLE) else ByteArray(0)
    return "${src.size}:${hashBytes(head)}:${hashBytes(tail, 1)}"
}

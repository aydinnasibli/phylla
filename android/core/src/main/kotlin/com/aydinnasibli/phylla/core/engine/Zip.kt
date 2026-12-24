// Random-access ZIP reader. EPUB and .fb2.zip files are ZIPs; we read only
// the central directory up front and then individual entries on demand, so a
// 500 MB EPUB full of images costs the same to open as a 1 MB one.
package com.aydinnasibli.phylla.core.engine

import java.io.ByteArrayOutputStream
import java.text.Normalizer
import java.util.zip.Inflater

data class ZipEntry(
    val name: String,
    val method: Int,
    val compressedSize: Long,
    val size: Long,
    /** Offset of the local file header. */
    val offset: Long,
    /** Encrypted with a password (general purpose flag bit 0). */
    val encrypted: Boolean = false,
)

/**
 * Largest entry read whole into memory (package files, tables of contents,
 * images). The size comes from the file itself, so a damaged or hostile one
 * claiming 4 GB must be refused before anything is allocated.
 */
const val MAX_READ_BYTES = 64 * 1024 * 1024
/** Largest entry streamed (a chapter); the biggest real ones are tens of MB. */
const val MAX_ENTRY_BYTES = 512 * 1024 * 1024
/** How far a streamed entry may inflate past the size it declares before it counts as a zip bomb. */
private const val SIZE_SLACK = 1024 * 1024

private const val TOO_BIG = "This book is damaged: part of it is far bigger than a book can be."
private const val LOCKED = "This file is locked with a password, so the app can’t open it."
/** Bytes of compressed data inflated per slice: about 64 KB of text out, so a slice of markup stays short. */
private const val DEFLATED_SLICE = READ_SLICE / 4

/** Why an entry can't be read, worded for people; null if it can. */
private fun unreadable(e: ZipEntry): String? {
    if (e.encrypted || e.method == 99) return LOCKED
    if (e.method == 0 || e.method == 8) return null
    val how = when (e.method) {
        9 -> "Deflate64"
        12 -> "BZIP2"
        14 -> "LZMA"
        else -> "method ${e.method}"
    }
    return "This file is packed in a way the app can’t unpack ($how). Saving it again with another program, such as Calibre, fixes that."
}

/** Entry names are matched composed (NFC): macOS tools write them decomposed, package files don't. */
private fun composed(name: String): String {
    for (c in name) if (c.code >= 0x300) return Normalizer.normalize(name, Normalizer.Form.NFC)
    return name
}

/** An entry's name as a path: some Windows tools separate folders with backslashes. */
private fun pathOf(name: String): String = composed(if (name.indexOf('\\') >= 0) name.replace('\\', '/') else name)

private const val EOCD_SIG = 0x06054b50L
private const val ZIP64_LOCATOR_SIG = 0x07064b50L
private const val CD_SIG = 0x02014b50L
private const val LOCAL_SIG = 0x04034b50L

private fun entryName(flags: Int, nameBytes: ByteArray): String =
    pathOf(if (flags and 0x800 != 0 || looksLikeUtf8(nameBytes)) decodeUtf8(nameBytes) else latin1(nameBytes))

/** Reads below a size from the file as an Int, refusing what can't be a real size. */
private fun readSize(n: Long): Int = if (n < 0 || n > Int.MAX_VALUE) throw BookError(TOO_BIG) else n.toInt()

class ZipArchive private constructor(private val src: ByteSource) {
    private val entryMap = LinkedHashMap<String, ZipEntry>()
    val entries: Map<String, ZipEntry> get() = entryMap

    private fun readDirectory() {
        val size = src.size
        val tailLen = minOf(size, 65557L).toInt()
        val tail = src.read(size - tailLen, tailLen)
        // The end record is the last thing in the file, followed only by its
        // comment, which may itself contain the record's signature. Prefer a
        // record whose comment runs exactly to the end, then one that points at a
        // central directory, then the last one found.
        var eocd = -1
        var fallback = -1
        for (i in tail.size - 22 downTo 0) {
            if (le32(tail, i) != EOCD_SIG) continue
            if (fallback < 0) fallback = i
            if (i + 22 + le16(tail, i + 20) == tail.size) {
                eocd = i
                break
            }
        }
        if (eocd < 0) {
            for (i in fallback downTo 0) {
                if (le32(tail, i) != EOCD_SIG) continue
                val at = le32(tail, i + 16)
                val sig = if (at >= 0 && at + 4 <= size) src.read(at, 4) else null
                if ((sig != null && sig.size == 4 && le32(sig, 0) == CD_SIG) || le16(tail, i + 10) == 0) {
                    eocd = i
                    break
                }
            }
            if (eocd < 0) eocd = fallback
        }
        if (eocd < 0) {
            // The directory is the end of the file: a ZIP without it was cut short.
            val start = src.read(0, 4)
            if (start.size == 4 && le32(start, 0) == LOCAL_SIG) throw BookError(CUT_SHORT)
            throw IllegalStateException("Not a ZIP file (no end of central directory)")
        }
        var count = le16(tail, eocd + 10).toLong()
        var cdSize = le32(tail, eocd + 12)
        var cdOffset = le32(tail, eocd + 16)
        if (cdOffset == 0xffffffffL || count == 0xffffL) {
            // ZIP64: the locator sits right before the EOCD record.
            val loc = eocd - 20
            if (loc >= 0 && le32(tail, loc) == ZIP64_LOCATOR_SIG) {
                val rec = src.read(le64(tail, loc + 8), 56)
                count = le64(rec, 32)
                cdSize = le64(rec, 40)
                cdOffset = le64(rec, 48)
            }
        }
        val cd = if (cdOffset < 0 || cdSize <= 0) ByteArray(0) else src.read(cdOffset, readSize(minOf(cdSize, size)))
        var p = 0
        var i = 0L
        while (i < count && p + 46 <= cd.size) {
            if (le32(cd, p) != CD_SIG) break
            val flags = le16(cd, p + 8)
            val method = le16(cd, p + 10)
            var compressedSize = le32(cd, p + 20)
            var entrySize = le32(cd, p + 24)
            val nameLen = le16(cd, p + 28)
            val extraLen = le16(cd, p + 30)
            val commentLen = le16(cd, p + 32)
            var offset = le32(cd, p + 42)
            val nameBytes = cd.copyOfRange(p + 46, minOf(cd.size, p + 46 + nameLen))
            // Bit 11 says UTF-8, but many tools write UTF-8 names without it; legacy
            // code-page names almost never form valid UTF-8.
            val name = entryName(flags, nameBytes)
            // ZIP64 extra field carries the real sizes/offset when the 32-bit ones are maxed out.
            var e = p + 46 + nameLen
            val eEnd = e + extraLen
            while (e + 4 <= eEnd) {
                val id = le16(cd, e)
                val len = le16(cd, e + 2)
                if (id == 1) {
                    var q = e + 4
                    if (entrySize == 0xffffffffL) {
                        entrySize = le64(cd, q)
                        q += 8
                    }
                    if (compressedSize == 0xffffffffL) {
                        compressedSize = le64(cd, q)
                        q += 8
                    }
                    if (offset == 0xffffffffL) offset = le64(cd, q)
                }
                e += 4 + len
            }
            if (!name.endsWith("/")) entryMap[name] = ZipEntry(name, method, compressedSize, entrySize, offset, flags and 1 != 0)
            p += 46 + nameLen + extraLen + commentLen
            i++
        }
    }

    /** Entries by lowercased path (the first of any that differ only in case), built on the first miss. */
    private var byLower: Map<String, ZipEntry>? = null

    /** Look up an entry by path, tolerating case differences (common in sloppy EPUBs). */
    fun find(path: String): ZipEntry? {
        val p = composed(path)
        entryMap[p]?.let { return it }
        val lower = byLower ?: HashMap<String, ZipEntry>().also { m ->
            for ((k, v) in entryMap) m.putIfAbsent(k.lowercase(), v)
            byLower = m
        }
        return lower[p.lowercase()]
    }

    /**
     * How much of an entry's data is really in the file: one that claims to
     * run past its end (a damaged file, a download cut short) ends where the
     * file does, as if it had been cut there, instead of being read on as
     * gigabytes of nothing.
     */
    private fun dataInFile(e: ZipEntry, start: Long): Long = maxOf(0L, minOf(e.compressedSize, src.size - start))

    fun dataOffset(e: ZipEntry): Long {
        val h = src.read(e.offset, 30)
        if (le32(h, 0) != LOCAL_SIG) throw IllegalStateException("Bad local header for ${e.name}")
        return e.offset + 30 + le16(h, 26) + le16(h, 28)
    }

    /** Read and decompress a whole entry. Use for small files (OPF, NCX, images). */
    fun read(e: ZipEntry): ByteArray {
        unreadable(e)?.let { throw BookError(it) }
        if (e.size > MAX_READ_BYTES || e.compressedSize > MAX_READ_BYTES || e.size < 0 || e.compressedSize < 0) throw BookError(TOO_BIG)
        val data = src.read(dataOffset(e), e.compressedSize.toInt())
        if (e.method == 0) return data
        return inflateAll(data, e.size.toInt())
    }

    /** About the first `n` bytes of an entry, decompressed, reading no more of the file than that takes. */
    fun head(e: ZipEntry, n: Int): ByteArray {
        if (unreadable(e) != null) return EMPTY_BYTES
        val start = dataOffset(e)
        val total = dataInFile(e, start)
        if (e.method == 0) return src.read(start, minOf(n.toLong(), total).toInt())
        val out = ByteArrayOutputStream(minOf(n, 64 * 1024))
        val inf = Inflater(true)
        try {
            val buf = ByteArray(minOf(64 * 1024, maxOf(1024, n)))
            // (Read in pieces about the size wanted: a picture's first 4 KB shouldn't cost 16.)
            val piece = minOf(DEFLATED_SLICE, maxOf(1024, n))
            var pos = 0L
            while (pos < total && out.size() < n && !inf.finished()) {
                val len = minOf(piece.toLong(), total - pos).toInt()
                inf.setInput(src.read(start + pos, len))
                pos += len
                while (out.size() < n) {
                    val k = inf.inflate(buf)
                    if (k == 0) break
                    out.write(buf, 0, k)
                }
            }
        } catch (_: java.util.zip.DataFormatException) {
            // What inflated before the damage is what there is.
        } finally {
            inf.end()
        }
        val all = out.toByteArray()
        return if (all.size > n) all.copyOf(n) else all
    }

    /**
     * Stream an entry's decompressed bytes in slices. `onData` gets each slice;
     * `between` is called after every compressed slice read (progress and the
     * cancellation check).
     */
    fun stream(e: ZipEntry, onData: (ByteArray) -> Unit, between: ((Double) -> Unit)? = null) {
        unreadable(e)?.let { throw BookError(it) }
        val start = dataOffset(e)
        val total = dataInFile(e, start)
        // Real entries inflate to the size they declare; one that keeps going is a
        // zip bomb that would fill the phone with converted text.
        val limit = minOf(MAX_ENTRY_BYTES.toLong(), e.size + SIZE_SLACK)
        if (e.size > MAX_ENTRY_BYTES) throw BookError(TOO_BIG)
        if (e.method != 8) {
            var pos = 0L
            while (pos < total) {
                val n = minOf(READ_SLICE.toLong(), total - pos).toInt()
                val bytes = src.read(start + pos, n)
                pos += n
                onData(bytes)
                between?.invoke(pos.toDouble() / total)
            }
            return
        }
        val inf = Inflater(true)
        try {
            var out = 0L
            val buf = ByteArray(READ_SLICE)
            fun drain() {
                while (true) {
                    val k = inf.inflate(buf)
                    if (k == 0) {
                        if (inf.needsDictionary()) throw java.util.zip.DataFormatException("needs a dictionary")
                        break
                    }
                    out += k
                    if (out > limit) throw BookError(TOO_BIG)
                    onData(buf.copyOf(k))
                }
            }
            var pos = 0L
            // Compressed text comes out about four times bigger: read less of it per slice.
            while (pos < total && !inf.finished()) {
                val n = minOf(DEFLATED_SLICE.toLong(), total - pos).toInt()
                inf.setInput(src.read(start + pos, n))
                pos += n
                drain()
                between?.invoke(pos.toDouble() / total)
            }
            if (!inf.finished() && inf.needsInput()) {
                // Raw deflate may want one byte past the data to flush its last block.
                inf.setInput(ByteArray(1))
                drain()
            }
        } finally {
            inf.end()
        }
    }

    companion object {
        fun open(src: ByteSource): ZipArchive {
            val zip = ZipArchive(src)
            zip.readDirectory()
            return zip
        }
    }
}

/** Inflate raw deflate data whole, into at most `size` bytes. */
private fun inflateAll(data: ByteArray, size: Int): ByteArray {
    val inf = Inflater(true)
    try {
        inf.setInput(data)
        val out = ByteArray(size)
        var n = 0
        var padded = false
        while (n < size) {
            val k = inf.inflate(out, n, size - n)
            if (k == 0) {
                // Raw deflate may want one byte past the data to flush its last block.
                if (!inf.finished() && inf.needsInput() && !padded) {
                    padded = true
                    inf.setInput(ByteArray(1))
                    continue
                }
                break
            }
            n += k
        }
        return if (n == size) out else out.copyOf(n)
    } finally {
        inf.end()
    }
}

/** An entry found from its own header, at the start of a ZIP. */
data class LeadingEntry(
    val name: String,
    val method: Int,
    val compressedSize: Long,
    /** Where its data starts. */
    val dataOffset: Long,
)

/**
 * The first entries of a ZIP, read from their own headers one after the
 * other: what a file cut short (whose directory, at the end, is gone) holds.
 * Stops at the first entry whose size is only given after its data.
 */
fun leadingEntries(src: ByteSource, max: Int = 16): List<LeadingEntry> {
    val out = ArrayList<LeadingEntry>()
    var p = 0L
    while (out.size < max && p + 30 <= src.size) {
        val h = src.read(p, 30)
        if (h.size < 30 || le32(h, 0) != LOCAL_SIG) break
        val flags = le16(h, 6)
        val compressedSize = le32(h, 18)
        val nameLen = le16(h, 26)
        val nameBytes = src.read(p + 30, nameLen)
        if (nameBytes.size < nameLen) break
        val dataOffset = p + 30 + nameLen + le16(h, 28)
        out.add(LeadingEntry(entryName(flags, nameBytes), le16(h, 8), compressedSize, dataOffset))
        if ((flags and 8 != 0 && compressedSize == 0L) || compressedSize == 0xffffffffL) break
        p = dataOffset + compressedSize
    }
    return out
}

/** Raw read of a stored/deflated entry located by manifest data (ImageRef.Zip). */
fun readZipData(src: ByteSource, offset: Long, compressedSize: Long, size: Long, method: Int): ByteArray {
    if (size > MAX_READ_BYTES || compressedSize > MAX_READ_BYTES || size < 0 || compressedSize < 0) throw BookError(TOO_BIG)
    val h = src.read(offset, 30)
    val start = offset + 30 + le16(h, 26) + le16(h, 28)
    val data = src.read(start, compressedSize.toInt())
    if (method == 0) return data
    return inflateAll(data, size.toInt())
}

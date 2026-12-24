// Platform-neutral I/O contracts, so the engine runs the same in the app and
// in JVM tests.
package com.aydinnasibli.phylla.core.engine

import java.io.File
import java.io.RandomAccessFile

interface ByteSource {
    val size: Long

    /** Read up to `length` bytes at `offset` (fewer at the end of the source). */
    fun read(offset: Long, length: Int): ByteArray
}

/** Random-access reads from a file; nothing is loaded up front. */
class FileSource(file: File) : ByteSource, AutoCloseable {
    private val raf = RandomAccessFile(file, "r")
    override val size: Long = raf.length()

    override fun read(offset: Long, length: Int): ByteArray {
        if (offset < 0 || offset >= size || length <= 0) return EMPTY_BYTES
        val n = minOf(length.toLong(), size - offset).toInt()
        val out = ByteArray(n)
        synchronized(raf) {
            raf.seek(offset)
            raf.readFully(out)
        }
        return out
    }

    override fun close() {
        runCatching { raf.close() }
    }
}

/** A source over bytes already in memory (tests, small files). */
class BytesSource(private val bytes: ByteArray) : ByteSource {
    override val size: Long get() = bytes.size.toLong()

    override fun read(offset: Long, length: Int): ByteArray {
        if (offset < 0 || offset >= bytes.size || length <= 0) return EMPTY_BYTES
        val end = minOf(bytes.size.toLong(), offset + length).toInt()
        return bytes.copyOfRange(offset.toInt(), end)
    }
}

/** Where a chunk sits in the book, reported as soon as it's written. */
data class ChunkInfo(
    val firstBlock: Int,
    val firstChar: Int,
    val blocks: Int,
    val chars: Int,
    /** Page space the chunk takes (see Manifest.weights). */
    val weight: Int? = null,
    /** The chunk starts a chapter (see Manifest.opens). */
    val opens: Boolean = false,
)

interface BookSink {
    fun writeChunk(index: Int, json: String, info: ChunkInfo)
    fun writeImage(name: String, data: ByteArray)
    fun writeImageBase64(name: String, base64: String)
}

data class BookMeta(
    val title: String? = null,
    val author: String? = null,
    /** File name of the extracted cover image. */
    val coverFile: String? = null,
)

/**
 * What a conversion needs. Conversion runs on a background thread: pause() is
 * where it notices it was cancelled (the TypeScript version yielded to the UI
 * there instead), so it is cheap and called between slices of work.
 */
class IngestContext(
    val src: ByteSource,
    val sink: BookSink,
    /** Fallback title when the file carries none (usually the file name). */
    val fallbackTitle: String,
    /** Fraction 0..1 of the work done. */
    private val onProgress: (Double) -> Unit = {},
    /** True once the conversion should stop. */
    private val cancelled: () -> Boolean = { false },
    /** Called as soon as title/author/cover are known, before the text is done. */
    private val onMeta: ((BookMeta) -> Unit)? = null,
) {
    fun progress(fraction: Double) = onProgress(fraction)

    /** Throws CancelledError when the work should stop (also on thread interruption). */
    fun pause() {
        if (cancelled() || Thread.currentThread().isInterrupted) throw CancelledError()
    }

    fun meta(info: BookMeta) {
        onMeta?.invoke(info)
    }
}

/** A problem with the book itself, already worded for the reader: shown as is. */
open class BookError(message: String) : Exception(message)

class CancelledError : Exception("cancelled")

/** The title of a book whose file gives no name (e.g. shared from a chat app). */
const val UNTITLED = "Untitled"

/** A book whose file stops partway (a download that didn't finish), in the same words for every format. */
const val CUT_SHORT = "This book is damaged: the file is cut short (its download may not have finished)."

/** Why a copy-protected book can't be opened, in the same words for every format. */
const val DRM_MESSAGE = "This book is copy-protected (DRM), so it can only be read in the app of the store it came from."

/** Bytes read per slice. Big enough to be efficient, small enough to stay responsive. */
const val READ_SLICE = 64 * 1024

val EMPTY_BYTES = ByteArray(0)

fun concatBytes(parts: List<ByteArray>, total: Int = parts.sumOf { it.size }): ByteArray {
    val out = ByteArray(total)
    var o = 0
    for (p in parts) {
        val n = minOf(p.size, total - o)
        if (n <= 0) break
        System.arraycopy(p, 0, out, o, n)
        o += n
    }
    return out
}

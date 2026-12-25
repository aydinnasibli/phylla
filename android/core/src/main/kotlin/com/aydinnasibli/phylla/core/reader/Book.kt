// Reader-side access to a converted book: loads chunks on demand (keeping a
// small cache), maps positions to percentages, and extracts images lazily.
//
// Loading is synchronous file I/O: call the loading methods (loadChunk,
// positionAt, guessLanguage, imageInfo) off the main thread. The cache is
// safe to share between threads.
package com.aydinnasibli.phylla.core.reader

import com.aydinnasibli.phylla.core.engine.Block
import com.aydinnasibli.phylla.core.engine.ChunkFile
import com.aydinnasibli.phylla.core.engine.ChunkStart
import com.aydinnasibli.phylla.core.engine.EngineJson
import com.aydinnasibli.phylla.core.engine.FileSource
import com.aydinnasibli.phylla.core.engine.ImageRef
import com.aydinnasibli.phylla.core.engine.MAX_READ_BYTES
import com.aydinnasibli.phylla.core.engine.Manifest
import com.aydinnasibli.phylla.core.engine.Position
import com.aydinnasibli.phylla.core.engine.TocEntry
import com.aydinnasibli.phylla.core.engine.ZipArchive
import com.aydinnasibli.phylla.core.engine.blockLength
import com.aydinnasibli.phylla.core.engine.blockText
import com.aydinnasibli.phylla.core.engine.guessLanguage
import com.aydinnasibli.phylla.core.engine.readZipData
import com.aydinnasibli.phylla.core.library.LiveBook
import com.aydinnasibli.phylla.core.library.Storage
import com.aydinnasibli.phylla.core.library.safeImageName
import com.aydinnasibli.phylla.core.reader.web.joinsBefore
import java.io.File
import java.io.IOException
import java.util.concurrent.atomic.AtomicLong
import kotlin.math.floor

private const val CACHE_CHUNKS = 12

/** A picture ready for the page: the URL it loads from, its size in pixels, and its file. */
data class ImageInfo(val uri: String, val width: Int, val height: Int, val file: File? = null)

/** What page numbers are counted in: the converter's weights, or characters for books without them. */
enum class WeightUnit(val code: String) { WEIGHT("w"), CHARS("c") }

/** A chunk file's blocks. Throws for a missing or damaged file. */
fun readChunkFile(file: File): List<Block> = parseChunk(file.readText(Charsets.UTF_8))

/** A chunk's JSON (Storage.chunkFile) as blocks. Throws for damaged JSON. */
fun parseChunk(json: String): List<Block> = EngineJson.decodeFromString(ChunkFile.serializer(), json).b

private val tmpCounter = AtomicLong()

/** Written whole or not at all, so a picture cut off by the app stopping is never taken for one that's there. */
private fun writeWhole(file: File, bytes: ByteArray) {
    file.parentFile?.mkdirs()
    val tmp = File(file.parentFile, "${file.name}.${tmpCounter.incrementAndGet()}.tmp")
    tmp.writeBytes(bytes)
    if (!tmp.renameTo(file)) {
        tmp.delete()
        if (!file.exists()) throw IOException("Couldn't write ${file.name}")
    }
}

private val UNSAFE_KEY = Regex("[^A-Za-z0-9._-]")
private val EXTENSION = Regex("\\.([a-z0-9]{2,5})$", RegexOption.IGNORE_CASE)

/**
 * A converted book, read from `storage` (its chunks and pictures under the
 * book's folder) and, for pictures left in it, its original file `sourceFile`.
 * `imageUrl`: the URL the page loads a picture file from (the app decides
 * the scheme). `imageSize`: a picture's size in pixels (the default reads
 * it from the file's header; the app may decode it instead).
 */
class BookData(
    val id: String,
    private val storage: Storage,
    private val sourceFile: File?,
    private val imageUrl: (File) -> String = { "file://${it.absolutePath}" },
    private val imageSize: (File) -> PixelSize? = ::imageFileSize,
) {
    @Volatile var chunks: List<ChunkStart> = emptyList()
        private set
    /** Page space of each chunk (see Manifest.weights); null for books converted before weights existed. */
    @Volatile var weights: List<Int>? = null
        private set
    /** The chunks that start a chapter (Manifest.opens); null for books converted before the converter told them. */
    @Volatile var opens: List<Int>? = null
        private set(value) {
            field = value
            opensSet = value?.toHashSet()
        }
    @Volatile private var opensSet: Set<Int>? = null
    @Volatile var totalBlocks = 0
        private set
    @Volatile var totalChars = 0
        private set
    /** True once conversion has finished. */
    @Volatile var complete = false
        private set
    /** Conversion progress while processing (0..1). */
    @Volatile var progress = 1.0
        private set
    @Volatile var toc: List<TocEntry> = emptyList()
        private set
    @Volatile var manifest: Manifest? = null
        private set

    /** Chunks by index, least recently used first. */
    private val cache = LinkedHashMap<Int, List<Block>>()
    /** Chunks the reader shows: never dropped from the cache (their text is read from it at any time). */
    private var kept: Set<Int> = emptySet()
    private val imageSizes = HashMap<String, ImageInfo?>()
    private val lock = Any()
    private var src: FileSource? = null
    private var zipOpened = false
    private var zip: ZipArchive? = null

    /** Called when book data can't be read (damaged files) by loadChunk. */
    @Volatile var onError: ((Exception) -> Unit)? = null

    fun setManifest(m: Manifest) {
        manifest = m
        chunks = m.chunks
        weights = m.weights?.takeIf { it.size == m.chunks.size }
        opens = m.opens
        totalBlocks = m.totalBlocks
        totalChars = m.totalChars
        toc = m.toc
        complete = true
        progress = 1.0
    }

    fun setLive(live: LiveBook) {
        if (complete) return
        chunks = live.chunks
        weights = live.weights?.takeIf { it.size == live.chunks.size }
        opens = live.opens
        totalBlocks = live.totalBlocks
        totalChars = live.totalChars
        progress = live.progress
    }

    val chunkCount: Int get() = chunks.size

    /** Total characters, estimated from progress while the book is still converting. */
    val estimatedChars: Double
        get() {
            if (complete) return totalChars.toDouble()
            return if (progress > 0.01) totalChars / progress else totalChars * 10.0
        }

    val weightUnit: WeightUnit get() = if (weights != null) WeightUnit.WEIGHT else WeightUnit.CHARS

    /** How much page space chunk `i` takes (see weightUnit). */
    fun chunkWeight(i: Int): Double {
        val w = weights
        return if (w != null) (w.getOrNull(i) ?: 0).toDouble() else chunkChars(i).toDouble()
    }

    /** The weight of every chunk converted so far. */
    fun chunkWeights(): List<Double> {
        val w = weights
        return w?.map { it.toDouble() } ?: List(chunks.size) { chunkChars(it).toDouble() }
    }

    /** The whole book's weight, estimated from progress while it's still converting. */
    val estimatedWeight: Double
        get() {
            var known = 0.0
            for (i in chunks.indices) known += chunkWeight(i)
            if (complete) return known
            return if (progress > 0.01) known / progress else known * 10
        }

    fun chunkStart(i: Int): Int = chunks.getOrNull(i)?.block ?: totalBlocks

    fun chunkEnd(i: Int): Int = if (i + 1 < chunks.size) chunks[i + 1].block else totalBlocks

    /** Characters in chunk `i`. */
    fun chunkChars(i: Int): Int {
        val cs = chunks
        val start = cs.getOrNull(i)?.chars ?: 0
        val end = if (i + 1 < cs.size) cs[i + 1].chars else totalChars
        return maxOf(0, end - start)
    }

    fun chunkOf(block: Int): Int {
        val cs = chunks
        var lo = 0
        var hi = cs.size - 1
        while (lo < hi) {
            val mid = (lo + hi + 1) shr 1
            if (cs[mid].block <= block) lo = mid else hi = mid - 1
        }
        return maxOf(0, lo)
    }

    /**
     * Whether chunk `i` goes on from the one before on its last page (page
     * mode): the two were cut apart only for size, in the middle of a chapter.
     */
    fun joins(i: Int): Boolean = joinsBefore(i, { chunkChars(it) }, { chunkEnd(it) - chunkStart(it) }, opensSet)

    /** The chunk holding character `n` of the book. */
    fun chunkOfChar(n: Double): Int {
        val cs = chunks
        var lo = 0
        var hi = cs.size - 1
        while (lo < hi) {
            val mid = (lo + hi + 1) shr 1
            if (cs[mid].chars <= n) lo = mid else hi = mid - 1
        }
        return maxOf(0, lo)
    }

    /** How far into its chunk a position is (0..1), in characters. */
    fun fractionInChunk(pos: Position): Double {
        val c = chunkOf(pos.b)
        val chars = chunkChars(c)
        return if (chars > 0) minOf(1.0, maxOf(0.0, (charOffset(pos) - (chunks.getOrNull(c)?.chars ?: 0)).toDouble() / chars)) else 0.0
    }

    /**
     * The block at a fraction of the book, at once, without reading anything:
     * exact to the chunk, estimated inside it (for labels while the slider is dragged).
     */
    fun blockAtFraction(fraction: Double): Int {
        val cs = chunks
        if (cs.isEmpty()) return 0
        val target = maxOf(0.0, minOf(totalChars - 1.0, fraction * estimatedChars))
        val c = chunkOfChar(target)
        val chars = chunkChars(c)
        val blocks = chunkEnd(c) - chunkStart(c)
        val f = if (chars > 0) (target - cs[c].chars) / chars else 0.0
        return chunkStart(c) + minOf(maxOf(0, blocks - 1), floor(f * blocks).toInt())
    }

    /** Chunk `i`'s file. */
    fun chunkFile(i: Int): File = storage.chunkFile(id, i)

    fun cached(i: Int): List<Block>? = synchronized(lock) { cache[i] }

    fun block(b: Int): Block? {
        val i = chunkOf(b)
        return cached(i)?.getOrNull(b - chunkStart(i))
    }

    /** The chunks the reader shows now: kept in memory until it shows others. */
    fun keep(chunks: Iterable<Int>) {
        synchronized(lock) { kept = chunks.toHashSet() }
    }

    /** Load a chunk; a damaged or missing one goes to onError and gives null, so callers don't each need failure handling. */
    fun loadChunk(i: Int): List<Block>? = try {
        tryLoadChunk(i)
    } catch (e: Exception) {
        onError?.invoke(e)
        null
    }

    /**
     * Load a chunk the reader doesn't need to go on (measuring a layout, the
     * place a chip goes back to): a damaged one throws here, quietly, rather
     * than stop the book (onError).
     */
    fun tryLoadChunk(i: Int): List<Block> {
        synchronized(lock) {
            cache.remove(i)?.let {
                cache[i] = it
                return it
            }
        }
        val blocks = readChunkFile(chunkFile(i))
        synchronized(lock) {
            cache[i] = blocks
            trim()
        }
        return blocks
    }

    /** Drop the chunks used longest ago, beyond the cache's size; never the ones the reader shows. */
    private fun trim() {
        val it = cache.keys.iterator()
        while (cache.size > CACHE_CHUNKS && it.hasNext()) {
            if (it.next() !in kept) it.remove()
        }
    }

    /** Characters before a position. Needs the position's chunk loaded. */
    fun charOffset(pos: Position): Int {
        val i = chunkOf(pos.b)
        var n = chunks.getOrNull(i)?.chars ?: 0
        val blocks = cached(i) ?: return n
        val start = chunkStart(i)
        var b = start
        while (b < pos.b && b - start < blocks.size) {
            n += blockLength(blocks[b - start])
            b++
        }
        blocks.getOrNull(pos.b - start)?.let { n += minOf(pos.o, blockLength(it)) }
        return n
    }

    fun fraction(pos: Position): Double {
        val total = estimatedChars
        return if (total > 0) minOf(1.0, charOffset(pos) / total) else 0.0
    }

    /** `fraction` at once also where the position's chunk isn't loaded: estimated inside it then. */
    fun roughFraction(pos: Position): Double {
        val c = chunkOf(pos.b)
        if (cached(c) != null) return fraction(pos)
        val start = chunkStart(c)
        val inside = (pos.b - start).toDouble() / maxOf(1, chunkEnd(c) - start)
        val total = estimatedChars
        return if (total > 0) minOf(1.0, ((chunks.getOrNull(c)?.chars ?: 0) + inside * chunkChars(c)) / total) else 0.0
    }

    /** Position at a fraction of the book (progress slider, go to page), down to the character; null if its chunk can't be read. */
    fun positionAt(fraction: Double): Position? {
        val cs = chunks
        if (cs.isEmpty()) return Position(0, 0)
        val target = maxOf(0.0, minOf(totalChars - 1.0, fraction * estimatedChars))
        val lo = chunkOfChar(target)
        val blocks = loadChunk(lo) ?: return null
        var n = cs[lo].chars
        for (k in blocks.indices) {
            val len = blockLength(blocks[k])
            // Inside a long paragraph, the page with that character, not the one where the paragraph starts.
            if (n + len > target) return Position(cs[lo].block + k, floor(target - n).toInt())
            n += len
        }
        return Position(cs[lo].block + blocks.size - 1, 0)
    }

    /**
     * The language of the book's text, guessed from the chunk at `at` (books
     * converted before languages were worked out, until converted again);
     * null when the text doesn't tell.
     */
    fun guessLanguage(at: Position): String? {
        if (chunks.isEmpty()) return null
        val blocks = loadChunk(minOf(chunkOf(at.b), chunks.size - 1)) ?: return null
        val sample = StringBuilder()
        for (b in blocks) {
            if (sample.length > 6000) break
            if (b.r != null) sample.append(blockText(b)).append('\n')
        }
        return guessLanguage(sample.toString())
    }

    /** The table of contents entry a block falls under. */
    fun chapterAt(block: Int): TocEntry? {
        var found: TocEntry? = null
        for (t in toc) {
            if (t.b <= block) found = t else break
        }
        return found
    }

    /** Known size of an image (after imageInfo), for synchronous layout; null when not known yet or not there. */
    fun knownImage(key: String): ImageInfo? = synchronized(lock) { imageSizes[key] }

    /**
     * Resolve an image key to its URL and pixel size, extracting it on first
     * use. While the book is still being converted a picture may not be there
     * yet (FB2 keeps them at the end of the file): that isn't remembered, so
     * it's looked for again next time.
     */
    fun imageInfo(key: String): ImageInfo? {
        synchronized(lock) { if (imageSizes.containsKey(key)) return imageSizes[key] }
        val final = complete
        val info = try {
            resolveImage(key)?.let { sizeOf(it) }
        } catch (_: Exception) {
            null
        }
        if (info != null || final) synchronized(lock) { imageSizes[key] = info }
        return info
    }

    private fun resolveImage(key: String): File? {
        val ref = manifest?.images?.get(key)
        if (ref is ImageRef.File) return storage.imageFile(id, ref.file)
        val safe = safeImageName(key)
        if (ref is ImageRef.Pdb) {
            val out = storage.imageFile(id, "p_$safe.${ref.ext}")
            if (!out.exists()) writeWhole(out, source().read(ref.offset, ref.length.toInt()))
            return out
        }
        if (ref is ImageRef.Zip) {
            val out = storage.imageFile(id, "z_$safe.${ref.ext}")
            if (!out.exists()) writeWhole(out, readZipData(source(), ref.offset, ref.compressedSize, ref.size, ref.method))
            return out
        }
        // Still converting: look the image up directly. FB2 pictures are already
        // written, named after their id (see the FB2 converter).
        val plain = UNSAFE_KEY.replace(key, "_")
        for (ext in listOf("jpg", "png", "gif", "svg")) {
            val f = storage.imageFile(id, "b_$plain.$ext")
            if (f.exists()) return f
        }
        val zip = archive() ?: return null
        val e = zip.find(key) ?: return null
        val ext = EXTENSION.find(key)?.groupValues?.get(1)?.lowercase() ?: "jpg"
        val out = storage.imageFile(id, "z_$safe.$ext")
        if (!out.exists()) {
            if (e.size > MAX_READ_BYTES || e.compressedSize > MAX_READ_BYTES) throw IOException("Picture too big: ${e.name}")
            writeWhole(out, zip.read(e))
        }
        return out
    }

    private fun source(): FileSource = synchronized(lock) {
        src ?: FileSource(sourceFile ?: throw IOException("The book's file is missing")).also { src = it }
    }

    private fun archive(): ZipArchive? = synchronized(lock) {
        if (!zipOpened) {
            zipOpened = true
            zip = try {
                val head = source().read(0, 2)
                if (head.size == 2 && head[0] == 0x50.toByte() && head[1] == 0x4b.toByte()) ZipArchive.open(source()) else null
            } catch (_: Exception) {
                null
            }
        }
        zip
    }

    /** A picture's size: SVGs from their own markup (image decoders can't open them), others from `imageSize`. */
    private fun sizeOf(file: File): ImageInfo? {
        val size = if (file.name.endsWith(".svg", ignoreCase = true)) svgSize(fileHead(file)) else imageSize(file)
        return size?.let { ImageInfo(imageUrl(file), it.width, it.height, file) }
    }

    /** The start of a file, as text (enough for an SVG's opening tag). */
    private fun fileHead(file: File): String = file.inputStream().use { input ->
        val buf = ByteArray(8192)
        var n = 0
        while (n < buf.size) {
            val r = input.read(buf, n, buf.size - n)
            if (r < 0) break
            n += r
        }
        String(buf, 0, n, Charsets.ISO_8859_1)
    }

    fun close() {
        synchronized(lock) {
            src?.close()
            src = null
            zip = null
            zipOpened = false
        }
    }
}

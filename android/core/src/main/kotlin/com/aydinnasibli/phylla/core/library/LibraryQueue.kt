// The background job: converts newly imported books, puts marks waiting in
// marks.json onto their book's conversion, and converts every book again
// when the converter changes (ENGINE_VERSION), the new conversion swapped in
// with its marks (LibrarySwap). One book at a time, on its own thread.
package com.aydinnasibli.phylla.core.library

import com.aydinnasibli.phylla.core.engine.BookMeta
import com.aydinnasibli.phylla.core.engine.BookSink
import com.aydinnasibli.phylla.core.engine.CancelledError
import com.aydinnasibli.phylla.core.engine.ChunkInfo
import com.aydinnasibli.phylla.core.engine.ChunkStart
import com.aydinnasibli.phylla.core.engine.ENGINE_VERSION
import com.aydinnasibli.phylla.core.engine.FileSource
import com.aydinnasibli.phylla.core.engine.IngestContext
import com.aydinnasibli.phylla.core.engine.Manifest
import com.aydinnasibli.phylla.core.engine.describeError
import com.aydinnasibli.phylla.core.engine.ingestBook
import com.aydinnasibli.phylla.core.engine.titleFromFileName
import kotlinx.serialization.builtins.ListSerializer
import java.io.File
import java.util.concurrent.CompletableFuture
import java.util.concurrent.ConcurrentHashMap
import java.util.concurrent.ExecutorService
import java.util.concurrent.Executors

/** Conversions started and not finished before a book stops being tried (see PhyllaLibrary.load). */
const val MAX_ATTEMPTS = 2
/** Room left free when a book is copied in or converted again: converting it needs some too. */
const val SPARE_BYTES = 20L * 1024 * 1024

class LibraryQueue(
    private val storage: Storage,
    private val library: LibraryStore,
    private val swap: LibrarySwap,
    private val annotations: AnnotationsStore,
    private val crashLog: CrashLog,
    private val notices: Notices,
    private val freeSpace: () -> Long,
    private val ids: () -> String = ::newId,
    private val clock: () -> Long = System::currentTimeMillis,
) : AutoCloseable {
    private val worker: ExecutorService = Executors.newSingleThreadExecutor { r -> Thread(r, "phylla-library").apply { isDaemon = true } }

    // ---------- marks waiting for a conversion ----------

    private fun marksFile(id: String) = File(storage.bookDir(id), "marks.json")

    private fun waitingMarks(id: String): List<MarkSet> =
        readJson(marksFile(id), isList).list().mapIndexedNotNull { i, v ->
            val set = v.obj()?.let { runCatching { AppJson.decodeFromJsonElement(MarkSet.serializer(), it) }.getOrNull() } ?: return@mapIndexedNotNull null
            if (set.key != null) set else set.copy(key = "set$i")
        }

    private val marksLock = Any()

    /**
     * Keep marks to be put on the book's conversion once it is ready, found by
     * their text: a backup's made on another conversion (Restore.kt), or the
     * book's own before it is converted again. Throws if they can't be saved.
     */
    fun queueMarks(id: String, set: MarkSet) {
        synchronized(marksLock) {
            writeJson(marksFile(id), ListSerializer(MarkSet.serializer()), waitingMarks(id) + set.copy(key = set.key ?: ids()))
        }
        library.updateBook(id) { it.copy(marksWaiting = true) }
        library.flush()
        if (library.getBook(id)?.status == BookStatus.READY) runQueue()
    }

    /** Marks waiting for this book (claimed from a backup when it was added, say). */
    fun hasWaitingMarks(id: String) = marksFile(id).exists()

    /**
     * Put the waiting marks on the book's conversion. Each set leaves marks.json
     * once placed, and sets queued meanwhile are placed too. A backup's marks
     * wait while the book is open: the reader saves where it is when it's
     * closed, which would take the place of the backup's. Returns whether none
     * are left (false: the book is open, or its conversion can't be read).
     */
    private fun placeWaitingMarks(id: String, pause: () -> Unit): Boolean {
        val m = library.loadManifest(id)
        val placed = HashSet<String>()
        while (true) {
            val sets = waitingMarks(id).filter { it.key !in placed && !(it.merge && library.isBookOpen(id)) }
            if (sets.isEmpty() || m == null) break
            val conv = conversionAt(storage.bookDir(id), m)
            for (set in sets) {
                val moved = moveMarks(set, conv, m.toc, pause)
                val book = library.getBook(id) ?: return true
                annotations.replace(id, withMoved(annotations.get(id), set, moved))
                movedPlace(book, set, moved)?.let { p ->
                    library.updateBook(id) { it.copy(position = p.position, percent = p.percent, openedAt = p.openedAt ?: it.openedAt) }
                }
                placed.add(set.key!!)
                // Off the list; whatever was queued meanwhile stays.
                synchronized(marksLock) {
                    val rest = waitingMarks(id).filter { it.key != set.key }
                    if (rest.isNotEmpty()) writeJson(marksFile(id), ListSerializer(MarkSet.serializer()), rest) else removeJson(marksFile(id))
                }
            }
        }
        val left = waitingMarks(id).isNotEmpty()
        library.updateBook(id) { it.copy(marksWaiting = if (left) true else null) }
        return !left
    }

    // ---------- background conversion ----------

    private val stateLock = Any()
    private var running = false
    /** Asked to run while it was running: it looks again before stopping. */
    private var again = false
    /** Completes when the queue has nothing left to do for now (see whenQueueIdle). */
    private var idle: CompletableFuture<Unit>? = null

    // A conversion that kills the app must not be retried forever, so each one
    // is counted on disk while it runs (attempts; see PhyllaLibrary.load).
    // Android also kills apps in the background whenever it needs memory, which
    // says nothing about the book: the attempt is taken back while the app is
    // in the background and counted again when it comes back.
    @Volatile
    private var converting: String? = null
    private var counted = false

    @Volatile
    private var foreground = true

    /** The app came to the front (true) or went to the background (false). */
    fun setAppForeground(on: Boolean) {
        foreground = on
        countAttempt(on)
    }

    /** The running conversion's attempt counts (the app is in front), or doesn't. */
    @Synchronized
    private fun countAttempt(on: Boolean) {
        val b = converting?.let { library.getBook(it) } ?: return
        if (counted == on) return
        counted = on
        library.updateBook(b.id) { it.copy(attempts = maxOf(0, (it.attempts ?: 0) + if (on) 1 else -1)) }
        library.flush()
    }

    /** Run a book's conversion job, counted as an attempt while it runs. */
    private fun attempt(id: String, job: () -> Unit) {
        synchronized(this) {
            converting = id
            counted = false
        }
        if (foreground) countAttempt(true)
        try {
            job()
        } finally {
            synchronized(this) { converting = null }
            // Finished, failed or given up: not a crash.
            if (library.getBook(id)?.attempts != null) library.updateBook(id) { it.copy(attempts = null) }
        }
    }

    /** Books whose conversion in next/ waits for them to be closed, or gave up this time round. */
    private val skipped: MutableSet<String> = ConcurrentHashMap.newKeySet()
    /** Titles of books found without their original file, to say so once. */
    private val missing = ArrayList<String>()

    /** Work through what there is to do (new books, waiting marks, books to convert again), on the background thread. */
    fun runQueue() {
        synchronized(stateLock) {
            if (running) {
                again = true
                return
            }
            running = true
            again = false
            if (idle == null) idle = CompletableFuture()
        }
        skipped.clear()
        worker.execute { work() }
    }

    private fun work() {
        try {
            while (true) {
                if (step()) continue
                synchronized(stateLock) {
                    if (!again) return
                    again = false
                }
            }
        } catch (e: Throwable) {
            crashLog.recordCrash(CrashKind.ERROR, e)
        } finally {
            val done = synchronized(stateLock) {
                running = false
                idle.also { idle = null }
            }
            // Said before anyone waiting for the queue hears it's done (it never throws).
            noteMissingSources()
            done?.complete(Unit)
        }
    }

    /** One piece of work; false when there was nothing to do. New books first, then marks waiting for a ready book, then books converted again. */
    private fun step(): Boolean {
        val next = library.books().firstOrNull { it.status == BookStatus.PROCESSING }
        if (next != null) {
            try {
                attempt(next.id) { convert(next) }
            } catch (e: Exception) {
                // Not the book's fault as far as anyone can tell, but it mustn't be tried forever.
                crashLog.recordCrash(CrashKind.ERROR, e)
                library.updateBook(next.id) { it.copy(status = BookStatus.ERROR, error = describeError(e)) }
            }
            return true
        }
        val marked = library.books().firstOrNull { it.status == BookStatus.READY && it.marksWaiting == true && it.id !in skipped }
        if (marked != null) {
            try {
                // Open (a backup's marks wait until it's closed), or its conversion can't be read (until "Try again").
                if (!placeWaitingMarks(marked.id, makePause(marked.id))) skipped.add(marked.id)
            } catch (_: CancelledError) {
                // Given way to a new book: back to it after that.
            } catch (e: Exception) {
                crashLog.recordCrash(CrashKind.ERROR, e)
                skipped.add(marked.id)
            }
            return true
        }
        val old = toUpgrade() ?: return false
        try {
            attempt(old.id) { upgrade(old) }
        } catch (e: Exception) {
            crashLog.recordCrash(CrashKind.ERROR, e)
            skipped.add(old.id)
        }
        return true
    }

    /** Completes once the background job has nothing left to do for now (at once if it isn't running). */
    fun whenQueueIdle(): CompletableFuture<Unit> = synchronized(stateLock) { idle ?: CompletableFuture.completedFuture(Unit) }

    /**
     * Where background work on book `id` notices it should give way
     * (CancelledError): a new book waits to be converted, or the book was removed.
     */
    private fun makePause(id: String): () -> Unit = {
        if (library.getBook(id) == null || library.books().any { it.status == BookStatus.PROCESSING } || Thread.currentThread().isInterrupted) throw CancelledError()
    }

    /** Remove a book's conversion (and what belongs to it) before converting it again in place. */
    private fun clearConversion(id: String) {
        val dir = storage.bookDir(id)
        for (d in listOf(File(dir, "c"), File(dir, "img"), storage.nextDir(id))) {
            try {
                if (d.exists()) d.deleteRecursively()
            } catch (_: Exception) {
                // ignore
            }
        }
        removeJson(storage.manifestFile(id))
        removeJson(swap.pagesFile(id))
    }

    /**
     * Convert a book's original file into `root`. Returns the manifest, saved
     * there last (so a manifest means the conversion is complete). `whole`: a
     * picture that can't be written (the converter goes on without it, which
     * suits a first conversion) fails it instead, so that converting a book
     * again never puts a conversion missing pictures in place of a whole one.
     */
    private fun ingestInto(
        book: BookEntry,
        root: File,
        cancelled: () -> Boolean,
        onChunk: ((Int, ChunkInfo) -> Unit)? = null,
        progress: (Double) -> Unit = {},
        meta: ((BookMeta) -> Unit)? = null,
        whole: Boolean = false,
    ): Manifest {
        var lost: Exception? = null
        return FileSource(library.sourceFile(book)).use { src ->
            val files = FileSink(root, onChunk)
            fun picture(write: () -> Unit) {
                try {
                    write()
                } catch (e: Exception) {
                    if (lost == null) lost = e
                    throw e
                }
            }
            val sink = object : BookSink {
                override fun writeChunk(index: Int, json: String, info: ChunkInfo) = files.writeChunk(index, json, info)
                override fun writeImage(name: String, data: ByteArray) = picture { files.writeImage(name, data) }
                override fun writeImageBase64(name: String, base64: String) = picture { files.writeImageBase64(name, base64) }
            }
            val ctx = IngestContext(src, sink, titleFromFileName(book.fileName), progress, cancelled, meta)
            val manifest = ingestBook(ctx, book.fileName)
            lost?.let { if (whole) throw it }
            writeManifest(File(root, "manifest.json"), manifest)
            manifest
        }
    }

    /** First conversion of a book, or "Try again": converted in place, readable as it goes. Deleting the book cancels it. */
    private fun convert(book: BookEntry) {
        val id = book.id
        // Without its file nothing can be converted: what it has stays.
        if (!library.sourceExists(book)) {
            val readable = library.loadManifest(id) != null
            library.updateBook(id) {
                if (readable) it.copy(status = BookStatus.READY, progress = 1.0, sourceMissing = true, error = null)
                else it.copy(status = BookStatus.ERROR, error = MISSING_SOURCE, sourceMissing = true)
            }
            library.flush()
            if (readable) noteMissingSources(listOf(book.title))
            return
        }
        // Converted before ("Try again"): its marks are kept with their text first, to find them again once it's done.
        try {
            keepOwnMarks(id)
        } catch (e: Exception) {
            if (library.getBook(id) == null) return
            // Its old conversion and marks stay as they are.
            library.updateBook(id) { it.copy(status = BookStatus.ERROR, error = describeError(e)) }
            return
        }
        clearConversion(id)

        val chunks = ArrayList<ChunkStart>()
        var weights: ArrayList<Int>? = null
        var opens: ArrayList<Int>? = null
        var totalBlocks = 0
        var totalChars = 0
        var progress = 0.0
        library.setLive(id, LiveBook(emptyList(), totalBlocks = 0, totalChars = 0, progress = 0.0), quiet = true)
        var lastEmit = 0L
        // Progress goes to the live store only: it changes many times a second and
        // isn't worth saving (an interrupted conversion starts over anyway).
        fun publish(force: Boolean = false) {
            val now = clock()
            if (!force && now - lastEmit < 250) return
            lastEmit = now
            library.setLive(id, LiveBook(chunks.toList(), weights?.toList(), opens?.toList(), totalBlocks, totalChars, progress))
        }
        val gone = { library.getBook(id) == null }

        try {
            val manifest = ingestInto(
                book,
                storage.bookDir(id),
                cancelled = gone,
                onChunk = { index, info ->
                    while (chunks.size <= index) chunks.add(ChunkStart(0, 0))
                    chunks[index] = ChunkStart(info.firstBlock, info.firstChar)
                    info.weight?.let { w ->
                        val list = weights ?: ArrayList<Int>().also { weights = it }
                        while (list.size <= index) list.add(0)
                        list[index] = w
                    }
                    if (info.opens) (opens ?: ArrayList<Int>().also { opens = it }).add(index)
                    totalBlocks = info.firstBlock + info.blocks
                    totalChars = info.firstChar + info.chars
                    // The very first chunk is published right away so the book can be opened.
                    publish(index == 0)
                },
                progress = { f ->
                    progress = f
                    publish()
                },
                meta = { info ->
                    library.updateBook(id) {
                        val edited = it.titleEdited == true
                        it.copy(
                            title = if (!info.title.isNullOrEmpty() && !edited) info.title else it.title,
                            author = if (!info.author.isNullOrEmpty() && !edited) info.author else it.author,
                            coverFile = info.coverFile ?: it.coverFile,
                        )
                    }
                },
            )
            // Marks kept from before, or a backup's (claimed when the book was
            // added, before it was listed), find their places before the book counts
            // as ready: it is never shown with marks on the wrong words.
            if (library.getBook(id)?.marksWaiting == true || hasWaitingMarks(id)) {
                try {
                    placeWaitingMarks(id) { if (gone()) throw CancelledError() }
                } catch (e: CancelledError) {
                    throw e
                } catch (e: Exception) {
                    crashLog.recordCrash(CrashKind.ERROR, e)
                }
            }
            library.updateBook(id) {
                val edited = it.titleEdited == true
                it.copy(
                    status = BookStatus.READY,
                    progress = 1.0,
                    attempts = null,
                    engine = manifest.v,
                    upgradeFailed = null,
                    sourceMissing = null,
                    title = if (edited) it.title else manifest.title,
                    author = if (edited) it.author else manifest.author,
                    format = manifest.format,
                    coverFile = coverOf(manifest) ?: it.coverFile,
                )
            }
        } catch (e: Exception) {
            // (A book deleted meanwhile has no entry to change.)
            library.updateBook(id) { it.copy(status = BookStatus.ERROR, error = describeError(e), attempts = null) }
        } finally {
            library.setLive(id, null)
            // Deleted while converting: a chunk written after deleteBook removed the
            // folder would bring it back, and the next start would recover it as a book.
            if (gone()) {
                try {
                    storage.bookDir(id).deleteRecursively()
                } catch (_: Exception) {
                    // the next start drops a folder without a book in it
                }
            }
        }
    }

    /**
     * Before a book that was converted before is converted again in place ("Try
     * again"): its marks, anchored by their text on the old conversion (as far as
     * it can still be read), wait in marks.json, and a copy of its annotations is
     * kept. Done once: after a restart the old conversion may be gone.
     */
    private fun keepOwnMarks(id: String) {
        val book = library.getBook(id) ?: return
        val old = library.loadManifest(id) ?: return
        if (waitingMarks(id).any { !it.merge }) return
        val ann = annotations.get(id)
        if (ann.highlights.isEmpty() && ann.bookmarks.isEmpty() && book.position == null) return
        swap.keepAnnotations(id, old.v)
        queueMarks(id, ownMarks(conversionAt(storage.bookDir(id), old), ann, book.position, book.percent))
    }

    /** The next book to convert again with this converter (most recently read first), if any. */
    private fun toUpgrade(): BookEntry? {
        for (b in library.books().sortedByDescending { it.openedAt }) {
            if (b.status != BookStatus.READY || b.id in skipped || b.upgradeFailed == ENGINE_VERSION) continue
            var v = b.engine
            if (v == null) {
                // Converted by a version that didn't note it: its manifest says (none: damaged, so converted again).
                val known = library.loadManifest(b.id)?.v ?: 0
                v = known
                library.updateBook(b.id) { it.copy(engine = known) }
            }
            if (v >= ENGINE_VERSION) continue
            if (!library.sourceExists(b)) {
                if (b.sourceMissing != true) {
                    // Said once (noteMissingSources), so noted on disk at once.
                    library.updateBook(b.id) { it.copy(sourceMissing = true) }
                    library.flush()
                    synchronized(missing) { missing.add(b.title) }
                }
                continue
            }
            // Its new conversion is ready and waits for the book to be closed (or a backup to finish).
            if ((library.isBookOpen(b.id) || library.swapsAreHeld()) && swap.finishedNext(b.id) != null) continue
            return b
        }
        return null
    }

    /**
     * Convert a ready book again with this converter, into next/ while it is
     * read as it was, then swap it in with its marks moved (once it isn't open).
     * A conversion complete in next/ from before the app was closed is used as
     * it is.
     */
    private fun upgrade(book: BookEntry) {
        val id = book.id
        val pause = makePause(id)
        var m = swap.finishedNext(id)
        if (m == null) {
            swap.dropNext(id)
            // Room for a second conversion of it beside the first, or not now.
            if (freeSpace() < conversionSize(id) + SPARE_BYTES) {
                skipped.add(id)
                return
            }
            try {
                m = ingestInto(book, storage.nextDir(id), cancelled = { runCatching(pause).isFailure }, whole = true)
            } catch (e: Exception) {
                swap.dropNext(id)
                // A new book to convert first, or the book was removed: back to it later, or never.
                if (e is CancelledError || library.getBook(id) == null) return
                // The phone is full: not the book's fault, tried again another time.
                if (isNoSpace(e)) {
                    skipped.add(id)
                    return
                }
                // It keeps the conversion it has; not tried again until a newer converter.
                library.updateBook(id) { it.copy(upgradeFailed = ENGINE_VERSION) }
                crashLog.recordCrash(CrashKind.ERROR, e)
                return
            }
        }
        try {
            // Open: swapped in once it's closed (toUpgrade() passes it over until then).
            if (swap.swapIn(id, m, pause) == SwapResult.BUSY) skipped.add(id)
        } catch (_: CancelledError) {
            // back to it later
        } catch (e: Exception) {
            skipped.add(id)
            // The moved marks couldn't be saved: the space the new conversion takes is given back.
            if (isNoSpace(e)) swap.dropNext(id) else crashLog.recordCrash(CrashKind.ERROR, e)
        }
    }

    /** Bytes a book's conversion takes (its chunks and pictures). */
    private fun conversionSize(id: String): Long {
        var n = 0L
        for (sub in listOf("c", "img")) {
            try {
                File(storage.bookDir(id), sub).walkTopDown().filter { it.isFile }.forEach { n += it.length() }
            } catch (_: Exception) {
                // not there
            }
        }
        return n
    }

    /**
     * Run `job` with no book's new conversion swapped in meanwhile: a backup
     * reads each book's marks and the conversion they belong to, which must not
     * change half way.
     */
    fun <T> withoutSwaps(job: () -> T): T {
        library.holdSwaps(1)
        try {
            return job()
        } finally {
            if (library.holdSwaps(-1) == 0 && library.isLoaded) runQueue()
        }
    }

    /** The reader opened (true) or closed (false) a book. Opening waits for a swap of the book being made to finish. */
    fun setBookOpen(id: String, open: Boolean) {
        if (library.countOpen(id, open)) return
        // Its new conversion, or a backup's marks, may be waiting for it to be closed.
        skipped.remove(id)
        if (!open && library.isLoaded) runQueue()
    }

    /** Convert a book again from its original file (after damage or an engine upgrade). */
    fun reprocessBook(id: String) {
        library.updateBook(id) { it.copy(status = BookStatus.PROCESSING, progress = 0.0, error = null, attempts = 0) }
        runQueue()
    }

    /** Tell once about books found without their original file. */
    fun noteMissingSources(titles: List<String> = emptyList()) {
        val list = synchronized(missing) { (missing + titles).also { missing.clear() } }
        if (list.isEmpty()) return
        val one = list.size == 1
        notices.notice(
            if (one) "A book needs its file again" else "Some books need their files again",
            "An earlier version of the app lost the original ${if (one) "file of this book" else "files of these books"} when ${if (one) "it was" else "they were"} opened from another app. " +
                "${if (one) "It" else "They"} can still be read, but pictures in ${if (one) "it" else "them"} can’t be shown and ${if (one) "it doesn’t" else "they don’t"} get this update’s improvements. " +
                "To repair one, add its file again (or open it with this app again): its highlights, notes and place stay.\n\n${list.joinToString("\n")}",
        )
    }

    override fun close() {
        worker.shutdownNow()
    }
}

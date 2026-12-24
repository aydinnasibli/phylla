// The shelf as the app holds it: which books exist and their reading
// progress, saved to library.json, and what screens observe. The rest of the
// library (PhyllaLibrary, LibraryImport, LibraryQueue, LibrarySwap) changes it
// only through here.
//
// Listeners are called on the thread that made the change: the background
// conversion thread as well as the UI thread.
package com.aydinnasibli.phylla.core.library

import com.aydinnasibli.phylla.core.engine.BookFormat
import com.aydinnasibli.phylla.core.engine.ChunkStart
import com.aydinnasibli.phylla.core.engine.FileSource
import com.aydinnasibli.phylla.core.engine.Manifest
import com.aydinnasibli.phylla.core.engine.Position
import kotlinx.serialization.SerialName
import kotlinx.serialization.Serializable
import kotlinx.serialization.builtins.ListSerializer
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonElement
import java.io.File
import java.util.concurrent.ConcurrentHashMap
import java.util.concurrent.Future

@Serializable
enum class BookStatus(val code: String) {
    @SerialName("processing") PROCESSING("processing"),
    @SerialName("ready") READY("ready"),
    @SerialName("error") ERROR("error");

    companion object {
        fun of(code: String?): BookStatus? = entries.firstOrNull { it.code == code }
    }
}

@Serializable
data class BookEntry(
    val id: String,
    val title: String,
    val author: String,
    val format: BookFormat? = null,
    val fileName: String,
    val sourceName: String,
    val size: Long,
    val addedAt: Long,
    val openedAt: Long,
    val status: BookStatus,
    /** Conversion progress 0..1 while processing. */
    val progress: Double,
    val error: String? = null,
    /** Where the reader left off. */
    val position: Position? = null,
    /** Reading progress 0..1, for the shelf. */
    val percent: Double? = null,
    /** Cover image file name inside the book's img folder. */
    val coverFile: String? = null,
    /** Collection ids this book belongs to. */
    val collections: List<String>? = null,
    /** Marked as finished by the reader (or by reaching the end). */
    val finished: Boolean? = null,
    /** When it was finished (books finished before this was kept don't have it). */
    val finishedAt: Long? = null,
    /** Hidden from friends, whatever is shared. */
    val unshared: Boolean? = null,
    /** Conversions started and not finished; a book that keeps killing the app stops being retried. */
    val attempts: Int? = null,
    /** Title/author were edited by hand: conversion must not overwrite them. */
    val titleEdited: Boolean? = null,
    /** Identity of the original file, to notice it being added again (see Fingerprint.kt). */
    val fp: String? = null,
    /** The book's language as set by hand in Book details (two-letter code); overrides the manifest's. */
    val lang: String? = null,
    /** ENGINE_VERSION of the conversion in the book's folder (unknown for books from before it was kept: read from the manifest). */
    val engine: Int? = null,
    /** The converter version that failed to convert this book again: it keeps the conversion it has until a newer one. */
    val upgradeFailed: Int? = null,
    /** Its original file is gone (an earlier version lost it); adding the same file again repairs the book. */
    val sourceMissing: Boolean? = null,
    /** Marks wait in marks.json to be put on its conversion (a backup's, or its own from before "Try again"). */
    val marksWaiting: Boolean? = null,
)

/** What the reader needs about a book that is still being converted. */
data class LiveBook(
    val chunks: List<ChunkStart>,
    /** Page space of each chunk so far (see Manifest.weights). */
    val weights: List<Int>? = null,
    /** The chunks so far that start a chapter (see Manifest.opens). */
    val opens: List<Int>? = null,
    val totalBlocks: Int,
    val totalChars: Int,
    val progress: Double,
)

/** Shown for a book whose original file an earlier version lost. */
const val MISSING_SOURCE =
    "The book’s file is missing: an earlier version of the app lost it. Add the same file again (or open it with this app again) to repair the book; its highlights, notes and place stay."

/** A saved entry with what the app can't do without; anything else (a damaged or hand-edited file) is left out. */
internal fun bookEntryOf(v: JsonElement?): BookEntry? {
    val o = v.obj() ?: return null
    val id = o["id"].str()?.takeIf { it.isNotEmpty() } ?: return null
    val sourceName = o["sourceName"].str() ?: return null
    val status = BookStatus.of(o["status"].str()) ?: return null
    val pos = o["position"].obj()?.let { p -> p["b"].index()?.let { b -> p["o"].index()?.let { off -> Position(b, off) } } }
    return BookEntry(
        id = id,
        title = o["title"].str() ?: "Untitled",
        author = o["author"].str() ?: "",
        format = o["format"].str()?.let(BookFormat::of),
        fileName = o["fileName"].str() ?: sourceName,
        sourceName = sourceName,
        size = o["size"].num()?.toLong() ?: 0,
        addedAt = o["addedAt"].num()?.toLong() ?: 0,
        openedAt = o["openedAt"].num()?.toLong() ?: 0,
        status = status,
        progress = o["progress"].num() ?: 0.0,
        error = o["error"].str(),
        position = pos,
        percent = o["percent"].num(),
        coverFile = o["coverFile"].str(),
        collections = (o["collections"] as? JsonArray)?.mapNotNull { it.str() },
        finished = o["finished"].bool(),
        finishedAt = o["finishedAt"].num()?.toLong(),
        unshared = o["unshared"].bool(),
        attempts = o["attempts"].num()?.toInt(),
        titleEdited = o["titleEdited"].bool(),
        fp = o["fp"].str(),
        lang = o["lang"].str(),
        engine = o["engine"].num()?.toInt(),
        upgradeFailed = o["upgradeFailed"].num()?.toInt(),
        sourceMissing = o["sourceMissing"].bool(),
        marksWaiting = o["marksWaiting"].bool(),
    )
}

private val MANIFEST_SHAPE: (JsonElement) -> Boolean = { v -> v.obj()?.get("chunks") is JsonArray }

/** A manifest file (a book's, or one in its next/) read the way loadManifest() reads one. */
fun readManifest(file: File): Manifest? = readJson(file, Manifest.serializer(), MANIFEST_SHAPE)

/** A save is made this long after a change, however often things change. */
private const val SAVE_DELAY_MS = 400L
/** A failed save is tried again this much later, if nothing saves first. */
private const val RETRY_MS = 15_000L

/**
 * The shelf. `timers`: where delayed saves run (null: only flush() saves,
 * as in tests).
 */
class LibraryStore(
    val storage: Storage,
    private val notices: Notices,
    private val timers: Timers? = null,
) : Store() {
    /** Told when a book being converted makes progress (see live()). */
    val liveStore = Store()

    @Volatile
    private var books: List<BookEntry> = emptyList()
    private val lock = Any()
    private val live = ConcurrentHashMap<String, LiveBook>()

    @Volatile
    var isLoaded = false
        private set

    private val libraryFile get() = storage.file("library.json")

    /** The shelf now: a new list after every change, so observers see it changed. */
    fun books(): List<BookEntry> = books

    fun getBook(id: String): BookEntry? = books.firstOrNull { it.id == id }

    internal fun markLoaded() {
        isLoaded = true
    }

    /** library.json as saved (its saved copies if it's damaged); an empty shelf if there's none. */
    internal fun readLibraryFile(): List<BookEntry> = readJson(libraryFile, isList).list().mapNotNull(::bookEntryOf)

    /** Change the whole list; `emit`: tell observers (else the caller does with emit()). */
    internal fun edit(emit: Boolean = true, change: (MutableList<BookEntry>) -> Unit) {
        synchronized(lock) {
            val next = books.toMutableList()
            change(next)
            books = next
        }
        if (emit) notifyChanged()
    }

    /** The shelf changed: tell observers. */
    fun emit() = notifyChanged()

    /**
     * Change a book's entry (nothing if it isn't on the shelf), save soon and
     * tell observers. `patch` may run more than once; it must only compute.
     */
    fun updateBook(id: String, patch: (BookEntry) -> BookEntry): Boolean {
        val changed = synchronized(lock) {
            val i = books.indexOfFirst { it.id == id }
            if (i < 0) return false
            val next = books.toMutableList()
            next[i] = patch(next[i])
            books = next
            true
        }
        if (changed) {
            notifyChanged()
            scheduleSave()
        }
        return changed
    }

    // ---------- saving ----------

    private var saveTask: Future<*>? = null
    private val saveLock = Any()

    /** Told the person that saving the library fails; not again until a save works. */
    private var warned = false

    /** Save soon: at most every 400 ms, however often things change. */
    fun scheduleSave() {
        val t = timers ?: return
        synchronized(saveLock) {
            if (saveTask == null) saveTask = t.after(SAVE_DELAY_MS) { flush() }
        }
    }

    /**
     * Save pending changes now (the app is going to the background, or before
     * risky work). A save that fails (the phone is full) keeps the changes in
     * memory, says so once, and is tried again. Returns whether it was saved.
     */
    fun flush(): Boolean {
        var tell = false
        val ok = synchronized(saveLock) {
            saveTask?.cancel(false)
            saveTask = null
            if (!isLoaded) return true
            if (saveJson(libraryFile, ListSerializer(BookEntry.serializer()), books)) {
                warned = false
                true
            } else {
                saveTask = timers?.after(RETRY_MS) { flush() }
                if (!warned) {
                    warned = true
                    tell = true
                }
                false
            }
        }
        if (tell) {
            notices.notice(
                "Couldn’t save",
                "Your reading places and changes to the library couldn’t be saved, probably because the phone is out of space. They’re kept while the app is open and saved as soon as there’s room.",
            )
        }
        return ok
    }

    // ---------- books being converted ----------

    /** A book's conversion so far, while it is being converted (null: it's over). Observe liveStore. */
    fun live(id: String): LiveBook? = live[id]

    /** A conversion's progress so far (null: it's over), for the reader; `quiet`: observers aren't told yet. */
    fun setLive(id: String, state: LiveBook?, quiet: Boolean = false) {
        if (state != null) live[id] = state else live.remove(id)
        if (!quiet) liveStore.notifyChanged()
    }

    // ---------- a book's files ----------

    fun loadManifest(id: String): Manifest? = readManifest(storage.manifestFile(id))

    /** The cover picture's file, if the book has one. */
    fun coverFile(b: BookEntry): File? = b.coverFile?.let { storage.imageFile(b.id, it) }

    /** The book's original file, as it was added. */
    fun sourceFile(b: BookEntry): File = File(storage.bookDir(b.id), b.sourceName)

    fun sourceExists(b: BookEntry): Boolean = try {
        sourceFile(b).isFile
    } catch (_: Exception) {
        false
    }

    /** The book file's fingerprint; worked out (and kept) for books added by older versions. */
    fun fingerprintBook(b: BookEntry): String? {
        b.fp?.let { return it }
        val fp = fingerprintFile(sourceFile(b))
        if (fp != null) updateBook(b.id) { it.copy(fp = fp) }
        return fp
    }

    // ---------- books open in the reader, and backups being made ----------

    /** Books open in the reader now: a book converted again is swapped in only once it's closed. */
    private val openBooks = HashMap<String, Int>()

    /** Backups running: no new conversion is swapped in meanwhile. */
    private var swapsHeld = 0

    /**
     * Held while a new conversion is swapped in, and while a book is opened
     * or a backup starts: a book is never opened half way through its swap.
     */
    internal val swapLock = Any()

    /** Count a reader opening (true) or closing (false) a book; returns whether it is still open. */
    internal fun countOpen(id: String, open: Boolean): Boolean = synchronized(swapLock) {
        val n = (openBooks[id] ?: 0) + if (open) 1 else -1
        if (n > 0) openBooks[id] = n else openBooks.remove(id)
        n > 0
    }

    fun isBookOpen(id: String): Boolean = synchronized(swapLock) { openBooks.containsKey(id) }

    internal fun holdSwaps(by: Int): Int = synchronized(swapLock) {
        swapsHeld += by
        swapsHeld
    }

    fun swapsAreHeld(): Boolean = synchronized(swapLock) { swapsHeld > 0 }
}

/** Fingerprint of a file, or null when it can't be read. */
internal fun fingerprintFile(file: File): String? = try {
    FileSource(file).use { src -> fingerprintOf(src) }
} catch (_: Exception) {
    null
}

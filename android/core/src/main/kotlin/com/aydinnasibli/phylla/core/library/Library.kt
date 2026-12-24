// The app's data in one place: the shelf, the background job that converts
// newly imported files (and converts every book again when the converter
// changes, with its highlights, bookmarks and place moved along), and the
// stores beside it (settings, annotations, collections, stats, crash log).
// The app makes one PhyllaLibrary at start and keeps it.
//
// The parts: the shelf itself (LibraryStore), books coming in
// (LibraryImport), the background job (LibraryQueue) and putting a new
// conversion in place (LibrarySwap). Here: starting up, and what the person
// does to a book.
package com.aydinnasibli.phylla.core.library

import com.aydinnasibli.phylla.core.engine.ENGINE_VERSION
import com.aydinnasibli.phylla.core.engine.Position
import com.aydinnasibli.phylla.core.engine.friendlyStoredError
import com.aydinnasibli.phylla.core.engine.jsTrim
import com.aydinnasibli.phylla.core.engine.normaliseLanguage
import com.aydinnasibli.phylla.core.engine.titleFromFileName
import java.io.File

/**
 * `root`: the app's files folder (Context.filesDir); `cacheDir`: its cache
 * folder (Context.cacheDir), where incoming files are copied first. `build`:
 * the app's build number (crash log, backups); `device`: the platform as the
 * crash report names it ("android 36"). `systemDark` and `fontScale` describe
 * the phone for the first run's settings. `freeSpace`: bytes free (by default,
 * where `root` is). `http`: how look-ups and update checks reach the network.
 */
class PhyllaLibrary(
    val root: File,
    private val cacheDir: File = File(root, "cache"),
    val build: Int = 0,
    device: String = "android",
    systemDark: () -> Boolean = { false },
    fontScale: () -> Double = { 1.0 },
    clock: () -> Long = System::currentTimeMillis,
    freeSpace: (() -> Long)? = null,
    http: Http = UrlConnectionHttp(),
) : AutoCloseable {
    val storage = Storage(root)
    private val timers = Timers()
    private val space: () -> Long = freeSpace ?: { freeSpaceOf(root) }

    val notices = Notices()
    val crashLog = CrashLog(storage.file("crashes.json"), build, device, clock)
    val settings = SettingsStore(storage.file("settings.json"), systemDark, fontScale)
    val stats = StatsStore(storage.file("stats.json"), timers, clock)
    val annotations = AnnotationsStore(storage, notices, clock)

    /** The shelf: observe it, read books, change an entry (updateBook). */
    val library = LibraryStore(storage, notices, timers)
    val collections = CollectionsStore(storage.file("shelves.json"), library)
    val swap = LibrarySwap(storage, library, annotations)
    val queue = LibraryQueue(storage, library, swap, annotations, crashLog, notices, space, clock = clock)
    val restore = RestoreStore(storage.file("restore.json"), annotations, stats)
    val imports = LibraryImport(storage, library, queue, restore, crashLog, space, cacheDir, clock = clock)
    val backups = Backups(settings, collections, stats, annotations, library, swap, queue, restore, build, clock)
    val lookup = Lookup(http)
    val launches = LaunchMemory(storage.file("launch.json"))

    private val clockFn = clock
    private val loadLock = Any()

    /**
     * Read the shelf and start the background job. Call once at start, off the
     * main thread (it may finish a swap cut short and look through books' folders);
     * later calls do nothing.
     */
    fun load() {
        synchronized(loadLock) {
            if (library.isLoaded) return
            library.markLoaded()
        }
        ensureDir(storage.booksDir)
        val saved = library.readLibraryFile()
        library.edit(emit = false) { it.addAll(saved) }
        for (id in saved.map { it.id }) {
            // A new conversion that was being put in place when the app closed: done
            // first, before anything reads the book. (Only books not yet on this
            // converter can have one.)
            if (library.getBook(id)?.engine != ENGINE_VERSION) {
                try {
                    swap.finishSwap(id)
                } catch (e: Exception) {
                    crashLog.recordCrash(CrashKind.ERROR, e)
                }
            }
            // Taken again: finishing a swap changes the entry.
            library.edit(emit = false) { list ->
                val i = list.indexOfFirst { it.id == id }
                if (i >= 0) list[i] = startState(list[i])
            }
        }
        recoverOrphans()
        library.emit()
        queue.runQueue()
    }

    /** A book as the app finds it at start. */
    private fun startState(b: BookEntry): BookEntry = when {
        b.status == BookStatus.ERROR -> b.copy(error = if (library.sourceExists(b)) friendlyStoredError(b.error) else MISSING_SOURCE)
        b.status == BookStatus.READY -> {
            // Converting it again kept closing the app: it keeps the conversion it has.
            if ((b.attempts ?: 0) >= MAX_ATTEMPTS) {
                swap.dropNext(b.id)
                b.copy(attempts = null, upgradeFailed = ENGINE_VERSION)
            } else {
                b
            }
        }
        // Interrupted mid-conversion (app closed) starts over, unless converting
        // it is what keeps closing the app.
        (b.attempts ?: 0) >= MAX_ATTEMPTS ->
            b.copy(progress = 0.0, status = BookStatus.ERROR, error = "Preparing this book stopped the app. The file may be damaged or unusual.")
        else -> b.copy(progress = 0.0)
    }

    /**
     * Book folders the library doesn't list (the list was lost, or the app died
     * right after an import): put books back on the shelf, drop empty leftovers.
     */
    private fun recoverOrphans() {
        val dirs = try {
            storage.booksDir.listFiles()?.filter { it.isDirectory } ?: return
        } catch (_: Exception) {
            return
        }
        val known = library.books().map { it.id }.toSet()
        var changed = false
        for (d in dirs) {
            if (d.name in known) continue
            try {
                val source = d.listFiles()?.firstOrNull { it.isFile && it.name.startsWith("source.") }
                val m = library.loadManifest(d.name)
                if (source == null && m == null) {
                    d.deleteRecursively()
                    continue
                }
                val now = clockFn()
                val name = source?.name ?: "source.${m!!.format.code}"
                val entry = BookEntry(
                    id = d.name,
                    title = m?.title?.ifEmpty { null } ?: "Recovered book",
                    author = m?.author ?: "",
                    format = m?.format,
                    fileName = name,
                    sourceName = name,
                    size = source?.length() ?: 0,
                    addedAt = now,
                    openedAt = 0,
                    status = if (m != null) BookStatus.READY else BookStatus.PROCESSING,
                    progress = if (m != null) 1.0 else 0.0,
                    engine = m?.v,
                    sourceMissing = if (source == null) true else null,
                )
                library.edit(emit = false) { it.add(entry) }
                changed = true
            } catch (_: Exception) {
                // leave it for next time
            }
        }
        if (changed) library.scheduleSave()
    }

    // ---------- books coming in ----------

    /** Add picked files (see LibraryImport.importBooks). Blocking. */
    fun importBooks(files: List<IncomingFile>): ImportResult {
        load()
        return imports.importBooks(files)
    }

    /** Add a file another app handed over (see LibraryImport.addSharedFile). Blocking. */
    fun importSharedFile(file: IncomingFile): SharedFileResult {
        load()
        return imports.addSharedFile(file)
    }

    // ---------- what the person does to a book ----------

    fun getBook(id: String): BookEntry? = library.getBook(id)

    fun books(): List<BookEntry> = library.books()

    fun updateBook(id: String, patch: (BookEntry) -> BookEntry) = library.updateBook(id, patch)

    /** Where the reader left off, and how far through the book that is (0..1). */
    fun savePlace(id: String, position: Position, percent: Double) =
        library.updateBook(id) { it.copy(position = position, percent = percent, openedAt = clockFn()) }

    /** Mark a book as finished, or not. When it was first finished is kept. */
    fun setFinished(id: String, on: Boolean) = library.updateBook(id) {
        when {
            !on -> it.copy(finished = false, finishedAt = null)
            it.finished == true -> it
            else -> it.copy(finished = true, finishedAt = clockFn())
        }
    }

    /** The reader opened (true) or closed (false) a book. */
    fun setBookOpen(id: String, open: Boolean) = queue.setBookOpen(id, open)

    /** Convert a book again from its original file ("Try again"). */
    fun reprocessBook(id: String) = queue.reprocessBook(id)

    /** Edit a book's title and/or author; kept even if the book is converted again. */
    fun renameBook(id: String, title: String? = null, author: String? = null) {
        val t = title?.let(::jsTrim)
        val a = author?.let(::jsTrim)
        library.updateBook(id) { b -> b.copy(title = if (!t.isNullOrEmpty()) t else b.title, author = a ?: b.author, titleEdited = true) }
    }

    /** Set the book's language by hand (Book details); null goes back to the book's own or guessed one. */
    fun setBookLanguage(id: String, lang: String?) {
        val l = normaliseLanguage(lang)
        library.updateBook(id) { it.copy(lang = l) }
    }

    /** Go back to the title and author the book file itself gives. */
    fun restoreBookTitle(id: String) {
        val m = library.loadManifest(id)
        library.updateBook(id) { b ->
            b.copy(title = m?.title?.ifEmpty { null } ?: titleFromFileName(b.fileName), author = m?.author ?: "", titleEdited = false)
        }
    }

    /** Remove a book and its files. A conversion of it under way stops. */
    fun deleteBook(id: String) {
        library.edit { list -> list.removeAll { it.id == id } }
        library.setLive(id, null, quiet = true)
        annotations.forget(id)
        library.flush()
        removeFolderSoon(storage.bookDir(id), cacheDir)
    }

    // ---------- the app's own life ----------

    /** The app came to the front (true) or went to the background (false): pending saves are made when it leaves. */
    fun setAppForeground(on: Boolean) {
        queue.setAppForeground(on)
        if (!on) flushAll()
    }

    /** Save everything pending now. Returns whether it all was saved. */
    fun flushAll(): Boolean {
        stats.flush()
        val a = annotations.flush()
        val l = library.flush()
        return a && l
    }

    /** Highlights and notes of these books (all by default) as Markdown, with books without highlights left out. */
    fun exportNotes(ids: List<String> = library.books().map { it.id }): String =
        notesMarkdown(ids.mapNotNull { id -> library.getBook(id)?.let { exportBook(it, annotations.get(id)) } })

    override fun close() {
        flushAll()
        queue.close()
        timers.close()
        lookup.close()
    }
}

/**
 * Take `dir` off the shelf at once and delete its files in the background: a big book is thousands of
 * chunk files, and removing them on the main thread froze the screen. The move is a rename into
 * `cacheDir` (the same volume); folders left there by an app that died mid-delete go in the next sweep.
 */
internal fun removeFolderSoon(dir: File, cacheDir: File) {
    if (!dir.exists()) return
    val gone = File(cacheDir, "removed-${java.util.UUID.randomUUID()}")
    val moved = runCatching { cacheDir.mkdirs(); dir.renameTo(gone) }.getOrDefault(false)
    if (!moved) {
        // leftover files are harmless
        runCatching { dir.deleteRecursively() }
        return
    }
    Thread({
        cacheDir.listFiles { f -> f.name.startsWith("removed-") }?.forEach { runCatching { it.deleteRecursively() } }
    }, "phylla-remove").apply { isDaemon = true; priority = Thread.MIN_PRIORITY }.start()
}

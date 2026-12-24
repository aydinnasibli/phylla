// Books coming in: picked with the document picker, or handed over by another
// app ("Open with"). Each file is copied into the app, recognised from its
// bytes when its name can't be trusted, checked against the shelf (the same
// file twice is the same book), and put on the shelf to be converted.
package com.aydinnasibli.phylla.core.library

import com.aydinnasibli.phylla.core.engine.FileSource
import com.aydinnasibli.phylla.core.engine.JS_SPACE_CLASS
import com.aydinnasibli.phylla.core.engine.SniffedFormat
import com.aydinnasibli.phylla.core.engine.bookExtension
import com.aydinnasibli.phylla.core.engine.bookFileName
import com.aydinnasibli.phylla.core.engine.isSupportedName
import com.aydinnasibli.phylla.core.engine.sniffFormat
import com.aydinnasibli.phylla.core.engine.titleFromFileName
import java.io.File
import java.io.InputStream

/**
 * A file to add. `name`: what the picker or the sending app calls it.
 * `size`: as reported, when known (null or 0: unknown). `file`: set when it
 * is a plain file on this phone (recognised where it is, so that a huge video
 * isn't copied just to be refused). `open`: reads it (a content:// stream).
 */
class IncomingFile(
    val name: String,
    val size: Long? = null,
    val file: File? = null,
    val open: () -> InputStream,
) {
    companion object {
        fun of(file: File, name: String = file.name) = IncomingFile(name, file.length(), file) { file.inputStream() }
    }
}

data class ImportResult(
    val added: Int = 0,
    /** Not a supported format. */
    val skipped: List<String> = emptyList(),
    /** Couldn't be stored: not enough free space. */
    val failed: List<String> = emptyList(),
    /** Couldn't be read: the app or service holding it didn't allow it, or it's gone. */
    val unreadable: List<String> = emptyList(),
    /** Couldn't be added for another reason (kept in the crash log). */
    val other: List<String> = emptyList(),
    /** Already on the shelf: file name to the title of the book on the shelf. */
    val duplicates: List<Pair<String, String>> = emptyList(),
    /** The books added, in order (their ids, to follow their conversion). */
    val books: List<BookEntry> = emptyList(),
)

sealed interface SharedFileResult {
    /** The book (`duplicate`: it was already on the shelf). */
    data class Book(val book: BookEntry, val duplicate: Boolean) : SharedFileResult
    /** Not a book this app reads. */
    data object Unsupported : SharedFileResult
    /** Couldn't be read (no permission, gone), there's no room for it, or something else went wrong (in the crash log). */
    data class Failed(val reason: FailReason) : SharedFileResult
}

enum class FailReason { UNREADABLE, SPACE, OTHER }

/** What adding one file came to. */
private sealed interface Incoming {
    data class Added(val book: BookEntry) : Incoming
    data class Duplicate(val book: BookEntry) : Incoming
    data object Failed : Incoming
    data object Unsupported : Incoming
    data object Unreadable : Incoming
    data object NoRoom : Incoming
}

/** What a file is from its bytes. */
private sealed interface Sniffed {
    data class Book(val format: SniffedFormat) : Sniffed
    data object NotABook : Sniffed
    data object CantTell : Sniffed
}

class LibraryImport(
    private val storage: Storage,
    private val library: LibraryStore,
    private val queue: LibraryQueue,
    private val restore: RestoreStore,
    private val crashLog: CrashLog,
    private val freeSpace: () -> Long,
    /** Where incoming files are copied first (the app's cache folder). */
    private val cacheDir: File,
    private val ids: () -> String = ::newId,
    private val clock: () -> Long = System::currentTimeMillis,
) {
    /** One file comes in at a time: duplicates are told by the shelf as it is. */
    private val lock = Any()

    /**
     * The book on the shelf that is this file, if any. Books added by older
     * versions get their fingerprint here, the first time a file of the same
     * size comes in. A book that failed to prepare counts too: adding it again
     * would only add another failed copy, and the one on the shelf offers to
     * try again.
     */
    private fun findDuplicate(fp: String, size: Long): BookEntry? {
        for (b in library.books()) {
            if (b.fp == null && b.size == size) {
                val f = fingerprintFile(library.sourceFile(b))
                if (f != null) library.edit(emit = false) { list -> list.replaceAll { if (it.id == b.id) it.copy(fp = f) else it } }
                if (f == fp) return library.getBook(b.id)
            }
            if (b.fp == fp) return b
        }
        return null
    }

    /**
     * Put one file on the shelf by moving it into the book's folder; a file
     * that is already on the shelf is dropped instead, unless that book lost its
     * own file: then this one repairs it. `file` must be the app's own copy, so
     * moving it is instant even for huge files. The caller saves and starts
     * conversion with finishAdding().
     */
    private fun addFile(file: File, name: String, size: Long): Incoming {
        val fp = fingerprintFile(file)
        val dup = fp?.let { findDuplicate(it, size) }
        if (dup != null) {
            if (!library.sourceExists(dup) && repairSource(dup, file)) return Incoming.Added(library.getBook(dup.id)!!)
            file.delete()
            return Incoming.Duplicate(dup)
        }
        val id = ids()
        val dir = storage.bookDir(id)
        try {
            ensureDir(dir)
            val dest = File(dir, "source.${bookExtension(name) ?: "bin"}")
            moveFile(file, dest)
            val now = clock()
            var book = BookEntry(
                id = id,
                title = titleFromFileName(name),
                author = "",
                fileName = name,
                sourceName = dest.name,
                size = dest.length(),
                addedAt = now,
                openedAt = now,
                status = BookStatus.PROCESSING,
                progress = 0.0,
                fp = fp,
            )
            // A restored backup may hold this book's highlights, place and collections.
            try {
                restore.claimPending(id, book, queue::queueMarks)?.let { book = it(book) }
            } catch (_: Exception) {
                // adding the book matters more; the saved data stays waiting
            }
            val added = book
            library.edit(emit = false) { it.add(0, added) }
            return Incoming.Added(added)
        } catch (e: Exception) {
            // Usually storage full; kept in the crash log in case it's something else.
            crashLog.recordCrash(CrashKind.ERROR, e)
            // Don't leave a half-copied book behind.
            try {
                if (dir.exists()) dir.deleteRecursively()
            } catch (_: Exception) {
                // the orphan is tidied at the next start
            }
            return Incoming.Failed
        }
    }

    /**
     * A book whose original file was lost gets this copy of it: its pictures
     * show again, and it is converted again (with its marks) if it needs to be.
     */
    private fun repairSource(book: BookEntry, file: File): Boolean {
        try {
            ensureDir(storage.bookDir(book.id))
            moveFile(file, library.sourceFile(book))
        } catch (_: Exception) {
            return false
        }
        val failed = book.status == BookStatus.ERROR
        library.updateBook(book.id) {
            val fixed = it.copy(sourceMissing = null, upgradeFailed = null)
            if (failed) fixed.copy(status = BookStatus.PROCESSING, progress = 0.0, error = null, attempts = 0) else fixed
        }
        return true
    }

    /** Save what addFile() did and start converting the new books. */
    private fun finishAdding(added: Int) {
        if (added > 0) {
            library.emit()
            library.flush()
            queue.runQueue()
        } else {
            library.scheduleSave() // fingerprints filled in by findDuplicate()
        }
    }

    /**
     * Copy a file from elsewhere (picked, or handed over by another app) into the
     * app, recognise it and put it on the shelf. A shared file's name could be
     * anything: it is always recognised from its bytes.
     */
    private fun addIncoming(src: IncomingFile, shared: Boolean): Incoming {
        val trustName = !shared && isSupportedName(src.name)
        var format: Sniffed? = null
        // A plain file is recognised where it is, so that a huge video isn't
        // copied just to be refused. Anything from another app is copied first:
        // reading it in place can mean waiting for a download (a cloud file),
        // and some apps hand over a stream whose size isn't known.
        if (!trustName && src.file != null) {
            format = sniffFile(src.file)
            if (format == Sniffed.NotABook) return Incoming.Unsupported
            if (format == Sniffed.CantTell) format = null
        }
        val size = src.size ?: 0
        if (size > 0 && freeSpace() < size + SPARE_BYTES) return Incoming.NoRoom
        // Copied under a name of our own. Under the name the sending app reports,
        // the file could land anywhere ("../../files/library.json").
        val incoming = File(cacheDir, "incoming")
        val copy = File(incoming, ids())
        try {
            try {
                ensureDir(incoming)
                src.open().use { input -> copy.outputStream().use { input.copyTo(it, 256 * 1024) } }
            } catch (e: Exception) {
                if (isNoSpace(e) || (size > 0 && freeSpace() < size)) return Incoming.NoRoom
                // Why it couldn't be read (a permission, a provider that went away) is kept for the crash log.
                crashLog.recordCrash(CrashKind.ERROR, e)
                return Incoming.Unreadable
            }
            val copied = copy.length()
            if (copied == 0L) return Incoming.Unsupported // an empty file
            // Chat apps usually only let the file be read from start to end: recognised once copied.
            if (format == null && !trustName) {
                format = sniffFile(copy)
                if (format == Sniffed.NotABook) return Incoming.Unsupported
                if (format == Sniffed.CantTell) return Incoming.Unreadable
            }
            val sniffed = (format as? Sniffed.Book)?.format
            val name = if (trustName || sniffed == null) src.name else bookFileName(if (shared) sharedFileName(src.name) else src.name, sniffed)
            val r = synchronized(lock) { addFile(copy, name, copied) }
            return if (r == Incoming.Failed && freeSpace() < copied + SPARE_BYTES) Incoming.NoRoom else r
        } finally {
            try {
                if (copy.exists()) copy.delete()
            } catch (_: Exception) {
                // the cache is cleared by the system anyway
            }
        }
    }

    /** Add picked files to the shelf. Blocking (copies and reads them): run it off the main thread. */
    fun importBooks(files: List<IncomingFile>): ImportResult {
        var added = 0
        val skipped = ArrayList<String>()
        val failed = ArrayList<String>()
        val unreadable = ArrayList<String>()
        val other = ArrayList<String>()
        val duplicates = ArrayList<Pair<String, String>>()
        val books = ArrayList<BookEntry>()
        try {
            for (f in files) {
                when (val r = addIncoming(f, shared = false)) {
                    is Incoming.Added -> {
                        added++
                        books.add(r.book)
                        finishAdding(1)
                    }
                    is Incoming.Duplicate -> duplicates.add(f.name to r.book.title)
                    Incoming.Unsupported -> skipped.add(f.name)
                    Incoming.Unreadable -> unreadable.add(f.name)
                    Incoming.NoRoom -> failed.add(f.name)
                    Incoming.Failed -> other.add(f.name)
                }
            }
        } finally {
            if (added == 0) finishAdding(0)
        }
        return ImportResult(added, skipped, failed, unreadable, other, duplicates, books)
    }

    /**
     * Add a file another app handed over ("Open with"). Its stream is only
     * readable for a short while, so it's copied right away. Shared files
     * often come without a usable name ("document", a number), so the format
     * is recognised from the bytes. `name`: the end of its URI, or the name
     * the sending app gives. Blocking: run it off the main thread.
     */
    fun addSharedFile(src: IncomingFile): SharedFileResult {
        val r = addIncoming(src, shared = true)
        finishAdding(if (r is Incoming.Added) 1 else 0)
        return when (r) {
            is Incoming.Added -> SharedFileResult.Book(r.book, false)
            is Incoming.Duplicate -> SharedFileResult.Book(r.book, true)
            Incoming.Unsupported -> SharedFileResult.Unsupported
            Incoming.Unreadable -> SharedFileResult.Failed(FailReason.UNREADABLE)
            Incoming.NoRoom -> SharedFileResult.Failed(FailReason.SPACE)
            Incoming.Failed -> SharedFileResult.Failed(FailReason.OTHER)
        }
    }

    /** What book a file is from its bytes. */
    private fun sniffFile(file: File): Sniffed = try {
        FileSource(file).use { src ->
            // A size of 0 can also mean "unknown" (a pipe): not readable here.
            if (src.size > 0) sniffFormat(src)?.let { Sniffed.Book(it) } ?: Sniffed.NotABook else Sniffed.CantTell
        }
    } catch (_: Exception) {
        Sniffed.CantTell
    }
}

/** Move a file within the app's storage: a rename, or a copy where that can't be done. */
internal fun moveFile(from: File, to: File) {
    if (from.renameTo(to)) return
    from.copyTo(to, overwrite = true)
    from.delete()
}

private val CONTROL = Regex("\\p{Cc}")
private val LEADING_DOTS = Regex("^(?:[.]|$JS_SPACE_CLASS)+")
private val FOLDERS = Regex("[/\\\\]")

/**
 * A name for a shared file to show as its title, from the end of its URI
 * ("My%20Book.epub"): no folders, control characters or leading dots, and
 * not endless. Many apps share a file under an id (".../item/48213",
 * "msf:1000001234") rather than its name: then none (the book's own title,
 * or a text's first line, is used instead).
 */
fun sharedFileName(raw: String): String {
    val name = try {
        java.net.URLDecoder.decode(raw.replace("+", "%2B"), Charsets.UTF_8)
    } catch (_: Exception) {
        raw // not percent-encoded after all
    }
    val clean = LEADING_DOTS.replace(CONTROL.replace(name.split(FOLDERS).last(), ""), "").take(120)
    return if (bookExtension(clean) != null) clean else ""
}

// A book's data from a backup (see Backup.kt), put back on the book: at once
// if it's on this phone, otherwise kept in restore.json until the same book
// file is added (LibraryImport). Books are recognised by their file's
// fingerprint, whatever the file is called. Marks are block numbers of the
// conversion the backup was made from: where this phone's conversion of the
// book is another (another converter version), they are found again by their
// text once the book is ready (Remap.kt).
package com.aydinnasibli.phylla.core.library

import com.aydinnasibli.phylla.core.engine.ENGINE_VERSION
import com.aydinnasibli.phylla.core.engine.Position
import kotlinx.serialization.Serializable
import kotlinx.serialization.builtins.ListSerializer
import java.io.File

/** An anchor as a backup keeps it: a highlight's leaves out its text (it's the highlight's own). */
@Serializable
data class SavedAnchor(
    val at: Double? = null,
    val b: Int? = null,
    val o: Int? = null,
    val text: String? = null,
    val before: String? = null,
    val after: String? = null,
)

/** What a backup keeps of one book. The order of the fields is the order of the keys in a backup file. */
@Serializable
data class SavedBook(
    /** The book file's fingerprint (Fingerprint.kt). */
    val fp: String,
    val title: String,
    val author: String,
    val titleEdited: Boolean? = null,
    /** ENGINE_VERSION of the conversion the block numbers below belong to. */
    val engine: Int? = null,
    val position: Position? = null,
    val percent: Double? = null,
    val finished: Boolean? = null,
    val finishedAt: Long? = null,
    val unshared: Boolean? = null,
    val openedAt: Long? = null,
    /** Collection names in a backup file; collection ids once restored. */
    val collections: List<String> = emptyList(),
    val annotations: Annotations,
    /**
     * Where each mark is in that conversion, with its text and the text around
     * it (Remap.kt; `h<id>`, `m<id>`, `place`), to find it in another one.
     * Highlights' anchors leave out their text: it's the highlight's own.
     */
    val anchors: Map<String, SavedAnchor>? = null,
    /** The book's language as set by hand. */
    val lang: String? = null,
    val stats: BookStats? = null,
)

/** Keeps marks to be placed on a book once it's ready (LibraryQueue.queueMarks). */
typealias QueueMarks = (bookId: String, set: MarkSet) -> Unit

/**
 * A backup's marks and place, to be found by their text on another
 * conversion of the book. `hadPlace`: the book had a reading place of its own
 * when the backup was restored (if not, one it gets only by being opened
 * before the marks are placed doesn't count against the backup's).
 */
fun savedMarkSet(saved: SavedBook, hadPlace: Boolean? = null): MarkSet {
    val (highlights, bookmarks) = saved.annotations
    val anchors = LinkedHashMap(savedAnchors(marksOf(highlights, bookmarks, saved.position)))
    // A backup from before anchors were kept: the place is best found at the same share of the book.
    if (anchors.containsKey("place") && saved.percent != null) anchors["place"] = Anchor(at = saved.percent, text = "")
    for ((key, a) in saved.anchors ?: emptyMap()) {
        val mine = anchors[key] ?: continue
        anchors[key] = Anchor(a.at, a.b, a.o, a.text ?: mine.text, a.before, a.after)
    }
    return MarkSet(
        merge = true,
        highlights = highlights,
        bookmarks = bookmarks,
        anchors = anchors,
        place = saved.position?.let { MarkPlace(it, saved.percent, saved.openedAt, hadPlace) },
    )
}

/** restore.json: books' data waiting for their files. */
class RestoreStore(
    private val file: File,
    private val annotations: AnnotationsStore,
    private val stats: StatsStore,
) {
    private var pending: List<SavedBook>? = null

    @Synchronized
    private fun all(): List<SavedBook> = pending ?: readJson(file, isList).list().mapNotNull(::savedBookOf).also { pending = it }

    @Synchronized
    private fun set(list: List<SavedBook>): Boolean {
        pending = list
        return saveJson(file, ListSerializer(SavedBook.serializer()), list)
    }

    /**
     * Keep data for books that aren't on this phone yet. A later backup of the
     * same book replaces an earlier one. False if it couldn't be saved (the
     * phone is full): it's kept only until the app is closed.
     */
    @Synchronized
    fun addPending(list: List<SavedBook>): Boolean {
        val fps = list.map { it.fp }.toSet()
        return set(all().filter { it.fp !in fps } + list)
    }

    fun pendingRestores(): List<SavedBook> = all()

    /**
     * Put saved data on a book in the library: its annotations and stats are
     * added; the returned change is for its library entry (null: none). The
     * saved reading place wins when it is newer, or the book has none yet.
     * `here`: the converter version of the book's conversion on this phone
     * (the one it is about to get, for a book being converted); when it isn't
     * the backup's, the marks and place are handed to `queue`, to be found by
     * their text once the book is ready.
     */
    fun applySaved(bookId: String, current: BookEntry, saved: SavedBook, here: Int?, queue: QueueMarks): ((BookEntry) -> BookEntry)? {
        val changes = ArrayList<(BookEntry) -> BookEntry>()
        val (highlights, bookmarks) = saved.annotations
        val marks = highlights.size + bookmarks.size > 0 || saved.position != null
        if (marks && (saved.engine == null || saved.engine != here)) {
            // Throws if it can't be saved (a full phone): the caller says so.
            queue(bookId, savedMarkSet(saved, current.position != null))
            changes += { it.copy(marksWaiting = true) }
        } else {
            annotations.merge(bookId, saved.annotations)
            val pos = saved.position
            if (pos != null && (current.position == null || (saved.openedAt ?: 0) > current.openedAt)) {
                val openedAt = maxOf(current.openedAt, saved.openedAt ?: 0)
                changes += { it.copy(position = pos, percent = saved.percent ?: it.percent, openedAt = openedAt) }
            }
        }
        saved.stats?.let { stats.mergeBookStats(bookId, it) }
        if (saved.finished == true && current.finished != true) changes += { it.copy(finished = true, finishedAt = saved.finishedAt) }
        if (saved.unshared == true && current.unshared == null) changes += { it.copy(unshared = true) }
        if (saved.titleEdited == true && current.titleEdited != true) changes += { it.copy(title = saved.title, author = saved.author, titleEdited = true) }
        if (saved.lang != null && current.lang == null) changes += { it.copy(lang = saved.lang) }
        val mine = current.collections ?: emptyList()
        val cols = (mine + saved.collections).distinct()
        if (cols.size != mine.size) changes += { it.copy(collections = cols) }
        if (changes.isEmpty()) return null
        return { b -> changes.fold(b) { acc, f -> f(acc) } }
    }

    /** For a book just added: the saved data waiting for it, applied (null if there is none). */
    fun claimPending(bookId: String, current: BookEntry, queue: QueueMarks): ((BookEntry) -> BookEntry)? {
        val saved = synchronized(this) { current.fp?.let { fp -> all().firstOrNull { it.fp == fp } } } ?: return null
        // It is about to be converted by this version of the converter.
        val patch = applySaved(bookId, current, saved, ENGINE_VERSION, queue)
        synchronized(this) { set(all().filter { it !== saved }) }
        return patch ?: { it }
    }
}

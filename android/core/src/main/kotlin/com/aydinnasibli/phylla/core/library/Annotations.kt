// Bookmarks and highlights (with optional notes), stored per book in
// books/<id>/annotations.json. Positions use block index + character offset
// (UTF-16 units) within the block, so they survive font and layout changes.
package com.aydinnasibli.phylla.core.library

import kotlinx.serialization.Serializable
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonElement
import java.io.File

@Serializable
data class Bookmark(
    val id: String,
    val b: Int,
    val o: Int,
    val snippet: String,
    val chapter: String? = null,
    val createdAt: Long = 0,
    /** What the reader calls it. */
    val name: String? = null,
)

@Serializable
data class Highlight(
    override val id: String,
    /** Block index and [s, e) character range inside it. */
    override val b: Int,
    override val s: Int,
    override val e: Int,
    val color: HighlightColor,
    override val text: String,
    override val note: String? = null,
    val chapter: String? = null,
    val createdAt: Long = 0,
) : Ranged<Highlight> {
    override fun withRange(id: String, s: Int, e: Int, text: String, note: String?) = copy(id = id, s = s, e = e, text = text, note = note)
}

@Serializable
data class Annotations(
    val highlights: List<Highlight> = emptyList(),
    val bookmarks: List<Bookmark> = emptyList(),
) {
    companion object {
        val EMPTY = Annotations()
    }
}

/** A highlight read from a file someone else may have written, checked field by field; null if unusable. */
internal fun highlightOf(v: JsonElement?): Highlight? {
    val o = v.obj() ?: return null
    val id = o["id"].str() ?: return null
    val b = o["b"].index() ?: return null
    val s = o["s"].index() ?: return null
    val e = o["e"].index() ?: return null
    val text = o["text"].str() ?: return null
    if (e <= s) return null
    val color = o["color"].str()?.let(HighlightColor::of) ?: return null
    return Highlight(id, b, s, e, color, text, o["note"].str(), o["chapter"].str(), o["createdAt"].num()?.toLong() ?: 0)
}

internal fun bookmarkOf(v: JsonElement?): Bookmark? {
    val o = v.obj() ?: return null
    val id = o["id"].str() ?: return null
    val b = o["b"].index() ?: return null
    val off = o["o"].index() ?: return null
    return Bookmark(id, b, off, o["snippet"].str() ?: "", o["chapter"].str(), o["createdAt"].num()?.toLong() ?: 0, o["name"].str())
}

internal fun annotationsOf(v: JsonElement?): Annotations {
    val o = v.obj()
    return Annotations(o?.get("highlights").list().mapNotNull(::highlightOf), o?.get("bookmarks").list().mapNotNull(::bookmarkOf))
}

private val isAnnotations: (JsonElement) -> Boolean = { v -> v.obj()?.let { it["highlights"] is JsonArray && it["bookmarks"] is JsonArray } == true }

private val byPosition: Comparator<Highlight> = compareBy({ it.b }, { it.s })
private val bookmarkOrder: Comparator<Bookmark> = compareBy({ it.b }, { it.o })

/**
 * Every book's annotations. `write`: how a book's file is saved (tests make
 * it fail, as a full phone does).
 */
class AnnotationsStore(
    private val storage: Storage,
    private val notices: Notices,
    private val clock: () -> Long = System::currentTimeMillis,
    private val ids: () -> String = ::newId,
    private val write: (File, Annotations) -> Unit = { f, a -> writeJson(f, Annotations.serializer(), a) },
) : Store() {
    private val cache = HashMap<String, Annotations>()
    private val byBlock = HashMap<String, Map<Int, List<Highlight>>>()

    /** Books whose latest annotations aren't on disk yet (a save failed: storage full, file locked). */
    private val unsaved = LinkedHashSet<String>()

    /** Told the person that saving fails; not again until a save works. */
    private var warned = false

    /** Bumped on every change, for screens that show several books' annotations. */
    @Volatile
    var version = 0
        private set

    fun file(bookId: String) = File(storage.bookDir(bookId), "annotations.json")

    @Synchronized
    fun get(bookId: String): Annotations = cache.getOrPut(bookId) {
        readJson(file(bookId), isAnnotations)?.let(::annotationsOf) ?: Annotations.EMPTY
    }

    private fun writeBook(bookId: String): Boolean {
        val a = cache[bookId] ?: return true
        val f = file(bookId)
        // The book was deleted meanwhile: nothing to keep (and its folder isn't made again).
        if (!f.parentFile.isDirectory) {
            unsaved.remove(bookId)
            return true
        }
        return try {
            write(f, a)
            unsaved.remove(bookId)
            true
        } catch (_: Exception) {
            if (!f.parentFile.isDirectory) {
                unsaved.remove(bookId)
                true
            } else {
                unsaved.add(bookId)
                false
            }
        }
    }

    /**
     * Write annotations whose earlier save failed. Called before every save and
     * when the app goes to the background. Returns whether everything is saved.
     */
    @Synchronized
    fun flush(): Boolean {
        for (id in unsaved.toList()) writeBook(id)
        if (unsaved.isEmpty()) warned = false
        return unsaved.isEmpty()
    }

    private fun save(bookId: String, a: Annotations) {
        var tell = false
        synchronized(this) {
            cache[bookId] = a
            byBlock.remove(bookId)
            // The change stays in memory (and on screen) and is written again later:
            // a highlight must not vanish when the app is next closed.
            flush()
            if (!writeBook(bookId) && !warned) {
                warned = true
                tell = true
            } else if (unsaved.isEmpty()) {
                warned = false
            }
            version++
        }
        if (tell) {
            notices.notice(
                "Couldn’t save",
                "Your highlights and bookmarks couldn’t be saved, probably because the phone is out of space. They’re kept while the app is open and saved as soon as there’s room.",
            )
        }
        notifyChanged()
    }

    private inline fun change(bookId: String, f: (Annotations) -> Annotations) {
        val next = synchronized(this) { f(get(bookId)) }
        save(bookId, next)
    }

    /** Highlights grouped by block, for drawing. Stable until annotations change. */
    @Synchronized
    fun highlightsByBlock(bookId: String): Map<Int, List<Highlight>> = byBlock.getOrPut(bookId) {
        get(bookId).highlights.groupBy { it.b }
    }

    fun addBookmark(bookId: String, b: Int, o: Int, snippet: String, chapter: String? = null): Bookmark {
        val bm = Bookmark(ids(), b, o, snippet, chapter, clock())
        change(bookId) { a -> a.copy(bookmarks = (a.bookmarks + bm).sortedWith(bookmarkOrder)) }
        return bm
    }

    /** Name a bookmark; "" takes the name off. */
    fun nameBookmark(bookId: String, id: String, name: String) =
        change(bookId) { a -> a.copy(bookmarks = a.bookmarks.map { if (it.id == id) it.copy(name = name.trim().ifEmpty { null }) else it }) }

    fun removeBookmark(bookId: String, id: String) = change(bookId) { a -> a.copy(bookmarks = a.bookmarks.filter { it.id != id }) }

    fun addHighlight(bookId: String, b: Int, s: Int, e: Int, color: HighlightColor, text: String, note: String? = null, chapter: String? = null): Highlight {
        val full = Highlight(ids(), b, s, e, color, text, note, chapter, clock())
        // The new highlight takes over its range; older ones keep the parts outside it.
        change(bookId) { a -> a.copy(highlights = (cutRange(a.highlights, b, s, e, ids) + full).sortedWith(byPosition)) }
        return full
    }

    /**
     * The highlights with a note (or comments: `isNoted`) that highlighting
     * [s, e) of block `b` would take over whole (addHighlight), losing them: to
     * ask first. One that keeps a part outside the range keeps its note there.
     */
    fun notedHighlightsTakenOver(bookId: String, b: Int, s: Int, e: Int, isNoted: (Highlight) -> Boolean = ::hasNote): List<Highlight> {
        val noted = get(bookId).highlights.filter { it.b == b && isNoted(it) }
        if (noted.isEmpty()) return emptyList()
        // A part left over keeps the highlight's id (and note); a right-hand part split off gets another.
        val kept = cutRange(noted, b, s, e) { "" }.map { it.id }.toSet()
        return noted.filter { it.id !in kept }
    }

    /** Remove highlighting from [s, e) of a block, trimming or splitting highlights. */
    fun clearHighlightRange(bookId: String, b: Int, s: Int, e: Int) =
        change(bookId) { a -> a.copy(highlights = cutRange(a.highlights, b, s, e, ids).sortedWith(byPosition)) }

    /** Change a highlight's colour and/or note (null leaves it as it is; "" clears the note). */
    fun updateHighlight(bookId: String, id: String, color: HighlightColor? = null, note: String? = null) =
        change(bookId) { a ->
            a.copy(highlights = a.highlights.map { if (it.id == id) it.copy(color = color ?: it.color, note = if (note != null) note.ifEmpty { null } else it.note) else it })
        }

    fun removeHighlight(bookId: String, id: String) = change(bookId) { a -> a.copy(highlights = a.highlights.filter { it.id != id }) }

    /**
     * Add annotations from a backup: ones already here (same id) stay as they
     * are, the others are added. Returns how many were added.
     */
    fun merge(bookId: String, incoming: Annotations): Int {
        var added = 0
        val next = synchronized(this) {
            val a = get(bookId)
            val hl = a.highlights.map { it.id }.toSet()
            val bm = a.bookmarks.map { it.id }.toSet()
            val highlights = incoming.highlights.filter { it.id !in hl }
            val bookmarks = incoming.bookmarks.filter { it.id !in bm }
            if (highlights.isEmpty() && bookmarks.isEmpty()) return 0
            added = highlights.size + bookmarks.size
            Annotations((a.highlights + highlights).sortedWith(byPosition), (a.bookmarks + bookmarks).sortedWith(bookmarkOrder))
        }
        save(bookId, next)
        return added
    }

    /**
     * Put annotations in place of a book's own: its marks moved onto a new
     * conversion of it. Unlike an edit, saved at once or not at all: a failed
     * write throws and changes nothing, so a book is never left with marks
     * placed for one conversion and the text of another.
     */
    fun replace(bookId: String, a: Annotations) {
        val sorted = Annotations(a.highlights.sortedWith(byPosition), a.bookmarks.sortedWith(bookmarkOrder))
        synchronized(this) {
            write(file(bookId), sorted)
            unsaved.remove(bookId)
            cache[bookId] = sorted
            byBlock.remove(bookId)
            version++
        }
        notifyChanged()
    }

    /** Drop what is kept in memory for a deleted book. */
    @Synchronized
    fun forget(bookId: String) {
        unsaved.remove(bookId)
        cache.remove(bookId)
        byBlock.remove(bookId)
    }
}

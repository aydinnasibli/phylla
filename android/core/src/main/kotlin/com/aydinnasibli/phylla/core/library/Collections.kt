// User-made collections (shelves) and the library's view preferences, in shelves.json.
package com.aydinnasibli.phylla.core.library

import com.aydinnasibli.phylla.core.engine.jsTrim
import kotlinx.serialization.SerialName
import kotlinx.serialization.Serializable
import java.io.File
import java.text.CollationKey
import java.text.Collator

/** A collection ("Collection" in the TypeScript app; renamed so it doesn't hide Kotlin's own). */
@Serializable
data class BookCollection(val id: String, val name: String)

@Serializable
enum class SortKey(val code: String, val label: String) {
    @SerialName("recent") RECENT("recent", "Recently read"),
    @SerialName("added") ADDED("added", "Recently added"),
    @SerialName("title") TITLE("title", "Title"),
    @SerialName("author") AUTHOR("author", "Author"),
    @SerialName("progress") PROGRESS("progress", "Progress");

    companion object {
        fun of(code: String?): SortKey? = entries.firstOrNull { it.code == code }
    }
}

@Serializable
enum class ViewMode(val code: String) {
    @SerialName("grid") GRID("grid"),
    @SerialName("list") LIST("list");

    companion object {
        fun of(code: String?): ViewMode? = entries.firstOrNull { it.code == code }
    }
}

@Serializable
data class Shelves(
    val collections: List<BookCollection> = emptyList(),
    val sort: SortKey = SortKey.RECENT,
    val view: ViewMode = ViewMode.GRID,
)

/** Built-in filters plus user collections. */
sealed interface Filter {
    data object All : Filter
    data object Reading : Filter
    data object Unread : Filter
    data object Finished : Filter
    data class InCollection(val id: String) : Filter
}

fun isFinished(b: BookEntry): Boolean = b.finished ?: ((b.percent ?: 0.0) >= 0.995)

/** The book being read: the last one opened that isn't finished. */
fun currentBook(books: List<BookEntry>): BookEntry? =
    books.filter { (it.percent ?: 0.0) > 0 && !isFinished(it) && it.status != BookStatus.ERROR }.maxByOrNull { it.openedAt }

fun matches(b: BookEntry, f: Filter): Boolean = when (f) {
    Filter.All -> true
    Filter.Reading -> !isFinished(b) && (b.percent ?: 0.0) > 0
    Filter.Unread -> !isFinished(b) && (b.percent ?: 0.0) <= 0
    Filter.Finished -> isFinished(b)
    is Filter.InCollection -> b.collections?.contains(f.id) == true
}

/** Compares titles and names as the phone's language sorts them, ignoring case (made once: making one is slow). */
private val collator: Collator by lazy { Collator.getInstance().apply { strength = Collator.SECONDARY } }

/** Books sorted by `key`. Runs on every library change (each saved reading place), so each book's sort text is worked out once. */
fun sortBooks(books: List<BookEntry>, key: SortKey): List<BookEntry> = when (key) {
    SortKey.RECENT -> books.sortedByDescending { it.openedAt }
    SortKey.ADDED -> books.sortedByDescending { it.addedAt }
    SortKey.PROGRESS -> books.sortedByDescending { it.percent ?: 0.0 }
    SortKey.TITLE, SortKey.AUTHOR -> {
        class Keyed(val b: BookEntry, val hasAuthor: Boolean, val author: CollationKey?, val title: CollationKey)
        // A Collator isn't safe to share between threads.
        val keyed = synchronized(collator) {
            books.map { b ->
                val author = jsTrim(b.author)
                Keyed(b, author.isNotEmpty(), if (key == SortKey.AUTHOR) collator.getCollationKey(author) else null, collator.getCollationKey(jsTrim(b.title)))
            }
        }
        keyed.sortedWith { x, y ->
            // Books without an author go last.
            if (key == SortKey.AUTHOR && x.hasAuthor != y.hasAuthor) return@sortedWith if (x.hasAuthor) -1 else 1
            val byAuthor = if (key == SortKey.AUTHOR) x.author!!.compareTo(y.author!!) else 0
            if (byAuthor != 0) byAuthor else x.title.compareTo(y.title)
        }.map { it.b }
    }
}

/** shelves.json, and the collection marks on the books (kept in their library entries). */
class CollectionsStore(
    private val file: File,
    private val library: LibraryStore,
    private val ids: () -> String = ::newId,
) : Store() {
    private var state: Shelves? = null

    /**
     * shelves.json checked field by field: a sort or view this version doesn't
     * have (a damaged file, a hand edit) would leave the library screen with
     * nothing to draw.
     */
    private fun saved(): Shelves {
        val raw = readJson(file, isRecord).obj()
        return Shelves(
            collections = raw?.get("collections").list().mapNotNull { c ->
                val o = c.obj() ?: return@mapNotNull null
                val id = o["id"].str() ?: return@mapNotNull null
                val name = o["name"].str() ?: return@mapNotNull null
                BookCollection(id, name)
            },
            sort = SortKey.of(raw?.get("sort").str()) ?: SortKey.RECENT,
            view = if (raw?.get("view").str() == "list") ViewMode.LIST else ViewMode.GRID,
        )
    }

    @Synchronized
    fun get(): Shelves = state ?: saved().also { state = it }

    private fun set(change: (Shelves) -> Shelves) {
        synchronized(this) {
            val next = change(get())
            state = next
            saveJson(file, Shelves.serializer(), next)
        }
        notifyChanged()
    }

    fun setSort(sort: SortKey) = set { it.copy(sort = sort) }

    fun setView(view: ViewMode) = set { it.copy(view = view) }

    /** The collection with this name, made if there is none (restoring a backup). */
    fun collectionNamed(name: String): BookCollection = synchronized(this) {
        get().collections.firstOrNull { it.name == name } ?: createCollection(name)
    }

    fun createCollection(name: String): BookCollection {
        val c = BookCollection(ids(), name)
        set { it.copy(collections = it.collections + c) }
        return c
    }

    fun renameCollection(id: String, name: String) = set { s -> s.copy(collections = s.collections.map { if (it.id == id) it.copy(name = name) else it }) }

    /** Delete a collection; its books stay, out of it. */
    fun deleteCollection(id: String) {
        set { s -> s.copy(collections = s.collections.filter { it.id != id }) }
        for (b in library.books()) {
            if (b.collections?.contains(id) == true) library.updateBook(b.id) { e -> e.copy(collections = e.collections?.filter { it != id }) }
        }
    }

    fun toggleInCollection(bookId: String, collectionId: String) {
        library.updateBook(bookId) { b ->
            val has = b.collections?.contains(collectionId) == true
            b.copy(collections = if (has) b.collections.filter { it != collectionId } else (b.collections ?: emptyList()) + collectionId)
        }
    }
}

val SORT_LABELS: Map<SortKey, String> = SortKey.entries.associateWith { it.label }

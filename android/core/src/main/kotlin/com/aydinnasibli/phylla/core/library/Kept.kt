// What was kept in a book, as one list in the book's order: its highlights,
// notes and bookmarks. Pure.
package com.aydinnasibli.phylla.core.library

import com.aydinnasibli.phylla.core.engine.Position
import com.aydinnasibli.phylla.core.engine.hasNonSpace

/** The highlight has a note worth keeping. */
fun hasNote(h: Highlight): Boolean = h.note?.let { hasNonSpace(it) } == true

/** The bookmark's name, if it was given one. */
val Bookmark.title: String? get() = name?.takeIf { hasNonSpace(it) }

sealed interface Kept {
    val id: String
    val pos: Position
    val chapter: String?
    val createdAt: Long

    data class Passage(val h: Highlight) : Kept {
        override val id get() = h.id
        override val pos get() = Position(h.b, h.s)
        override val chapter get() = h.chapter
        override val createdAt get() = h.createdAt
    }

    data class Page(val bm: Bookmark) : Kept {
        override val id get() = bm.id
        override val pos get() = Position(bm.b, bm.o)
        override val chapter get() = bm.chapter
        override val createdAt get() = bm.createdAt
    }
}

enum class KeptFilter(val label: String) { ALL("All"), NOTES("Notes"), BOOKMARKS("Bookmarks") }

data class KeptCount(val notes: Int, val highlights: Int, val bookmarks: Int) {
    val all get() = notes + highlights + bookmarks

    fun of(f: KeptFilter): Int = when (f) {
        KeptFilter.ALL -> all
        KeptFilter.NOTES -> notes
        KeptFilter.BOOKMARKS -> bookmarks
    }

    /** "3 notes, 1 highlight, 1 bookmark": `highlights` are the ones without a note. */
    val line: String
        get() = listOf(notes to "note", highlights to "highlight", bookmarks to "bookmark").filter { it.first > 0 }.joinToString(", ") { (n, what) -> "$n $what${if (n == 1) "" else "s"}" }
}

fun keptCount(a: Annotations): KeptCount {
    val notes = a.highlights.count(::hasNote)
    return KeptCount(notes, a.highlights.size - notes, a.bookmarks.size)
}

fun keptIn(a: Annotations, filter: KeptFilter = KeptFilter.ALL): List<Kept> {
    val passages = when (filter) {
        KeptFilter.ALL -> a.highlights
        KeptFilter.NOTES -> a.highlights.filter(::hasNote)
        KeptFilter.BOOKMARKS -> emptyList()
    }
    val pages = if (filter == KeptFilter.NOTES) emptyList() else a.bookmarks
    return (pages.map { Kept.Page(it) } + passages.map { Kept.Passage(it) }).sortedWith(compareBy({ it.pos.b }, { it.pos.o }))
}

/** How many of `list` come before `pos`: "You are here" goes after them. */
fun keptBefore(list: List<Kept>, pos: Position): Int = list.count { it.pos.b < pos.b || (it.pos.b == pos.b && it.pos.o < pos.o) }

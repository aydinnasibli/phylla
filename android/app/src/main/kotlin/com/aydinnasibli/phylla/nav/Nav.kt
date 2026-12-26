// The app's screens as a small back stack: the four main ones at the bottom,
// a tab each, then a shelf, a book's page or the reader over them.
package com.aydinnasibli.phylla.nav

import android.os.SystemClock
import androidx.compose.foundation.layout.size
import androidx.compose.runtime.getValue
import androidx.compose.runtime.key
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import com.aydinnasibli.phylla.core.library.Catalog
import com.aydinnasibli.phylla.core.library.Filter
import com.aydinnasibli.phylla.core.library.KeptFilter
import com.aydinnasibli.phylla.core.social.Friend
import com.aydinnasibli.phylla.ui.Shelf

/** The main screens; `path`: the crash log's name for each. */
enum class Tab(val path: String, val icon: String, val label: String) {
    LIBRARY("/", "book-outline", "Library"),
    FRIENDS("/friends", "people-outline", "Friends"),
    NOTES("/notes", "pencil-outline", "Notes"),
    YOU("/you", "person-outline", "You"),
}

sealed interface Route {
    /** The crash log's name for the screen, like the React Native app's route paths. */
    val path: String

    /** The main screens, whichever is picked. */
    data object Home : Route {
        override val path get() = Nav.tab.path
    }

    /** One shelf's books. */
    data class Shelf(val filter: Filter) : Route {
        override val path = "/shelf"
    }

    data class Book(val id: String) : Route {
        override val path = "/book/$id"
    }

    /** What was kept in one book: its highlights, notes and bookmarks. */
    data class Notes(val id: String, val filter: KeptFilter) : Route {
        override val path = "/notes/$id"
    }

    /** Free books to add. */
    data object Catalog : Route {
        override val path = "/catalog"
    }

    /** A finished book, looked back on. */
    data class Finished(val id: String) : Route {
        override val path = "/finished/$id"
    }

    /** A year in review. */
    data class Year(val year: Int) : Route {
        override val path = "/year/$year"
    }

    /** The account, backups and the app itself. */
    data object Settings : Route {
        override val path = "/settings"
    }

    /** A friend's shelf. */
    data class Friend(val id: String) : Route {
        override val path = "/friend"
    }

    /** A book read together. */
    data class Together(val id: String) : Route {
        override val path = "/together"
    }

    /** Who to read a book with; `reading`: invite them to one already started. */
    data class PickFriends(val title: String, val author: String, val fp: String?, val reading: String?) : Route {
        override val path = "/together/friends"
    }

    /** `b`/`o`: open at that place instead of where reading left off (from the highlights screen). */
    data class Reader(val id: String, val b: Int? = null, val o: Int? = null) : Route {
        override val path = "/reader/$id"
    }
}

/** A route on the stack, with a key of its own (the same book can be on the stack twice). */
data class Entry(val route: Route, val key: Long)

object Nav {
    /**
     * How long after one opening another is taken for the same tap again: a
     * quick double tap would otherwise open two readers.
     */
    const val REPEAT_MS = 600L

    private var nextKey = 1L
    private var last = Long.MIN_VALUE / 2

    var stack by mutableStateOf(listOf(Entry(Route.Home, 0)))
        private set

    /** Which main screen shows. */
    var tab by mutableStateOf(Tab.LIBRARY)

    val top: Route get() = stack.last().route

    private fun entry(r: Route) = Entry(r, nextKey++)

    fun push(r: Route) {
        stack = stack + entry(r)
    }

    /** push, unless a screen was opened less than REPEAT_MS ago. */
    fun pushOnce(r: Route) {
        val now = SystemClock.uptimeMillis()
        if (now - last < REPEAT_MS) return
        last = now
        push(r)
    }

    fun replace(r: Route) {
        stack = stack.dropLast(1) + entry(r)
    }

    /** Close the top screen; false at the main screens (the app should go to the background). */
    fun back(): Boolean {
        if (stack.size <= 1) return false
        stack = stack.dropLast(1)
        return true
    }

    /** Back to the library, whatever is open. */
    fun home() = show(Tab.LIBRARY)

    /** One of the main screens, with nothing over it. */
    fun show(t: Tab) {
        tab = t
        stack = stack.take(1)
    }

    /** Close every screen showing this book (it was removed). */
    fun dropBook(id: String) {
        stack = stack.filter { e ->
            val r = e.route
            !(r is Route.Book && r.id == id) && !(r is Route.Notes && r.id == id) && !(r is Route.Finished && r.id == id) && !(r is Route.Reader && r.id == id)
        }.ifEmpty { listOf(Entry(Route.Home, 0)) }
    }

    /**
     * Open a book in the reader. A book being read is replaced rather than
     * covered: each reader left underneath keeps its page (a web view) in memory.
     */
    fun openReader(id: String, b: Int? = null, o: Int? = null) {
        val r = Route.Reader(id, b, o)
        if (top is Route.Reader) replace(r) else push(r)
    }
}

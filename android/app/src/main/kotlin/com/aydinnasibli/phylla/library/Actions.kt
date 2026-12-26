// What the library's books and buttons do: open a book, the menus of a book, a
// shelf the person made (a collection) and the View button, removing a book,
// and what adding books from the phone ran into.
package com.aydinnasibli.phylla.library

import androidx.compose.foundation.layout.size
import com.aydinnasibli.phylla.PhyllaApp
import com.aydinnasibli.phylla.core.library.BookEntry
import com.aydinnasibli.phylla.core.library.BookStatus
import com.aydinnasibli.phylla.core.library.ImportResult
import com.aydinnasibli.phylla.core.library.SortKey
import com.aydinnasibli.phylla.core.library.ViewMode
import com.aydinnasibli.phylla.core.library.isFinished
import com.aydinnasibli.phylla.core.library.hasNote
import com.aydinnasibli.phylla.core.reader.plural
import com.aydinnasibli.phylla.friends.Friends
import com.aydinnasibli.phylla.friends.readWithFriends
import com.aydinnasibli.phylla.friends.setHidden
import com.aydinnasibli.phylla.nav.Nav
import com.aydinnasibli.phylla.nav.Route
import com.aydinnasibli.phylla.nav.Tab
import com.aydinnasibli.phylla.ui.Action
import com.aydinnasibli.phylla.ui.AlertButton
import com.aydinnasibli.phylla.ui.Alerts
import com.aydinnasibli.phylla.ui.ButtonStyle
import com.aydinnasibli.phylla.ui.Dialogs
import com.aydinnasibli.phylla.ui.PromptOptions
import com.aydinnasibli.phylla.update.CheckResult
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch

private val lib get() = PhyllaApp.get().lib

/** Run a change to the stores off the main thread (they write their files). */
internal fun inBackground(work: () -> Unit) {
    PhyllaApp.get().scope.launch(Dispatchers.IO) { work() }
}

/** What else goes when a book is removed, e.g. "its 3 highlights and 1 bookmark". */
fun annotationsSummary(bookId: String): String? {
    val a = lib.annotations.get(bookId)
    val notes = a.highlights.count { hasNote(it) }
    val parts = listOfNotNull(
        if (a.highlights.isNotEmpty()) plural(a.highlights.size, "highlight", "highlights") + if (notes > 0) " (${plural(notes, "with a note", "with notes")})" else "" else null,
        if (a.bookmarks.isNotEmpty()) plural(a.bookmarks.size, "bookmark", "bookmarks") else null,
    )
    return if (parts.isNotEmpty()) "its ${parts.joinToString(" and ")}" else null
}

/** `leave` runs just before the book is deleted (e.g. to close a screen showing it). */
fun confirmRemoveBook(book: BookEntry, leave: (() -> Unit)? = null) {
    val also = annotationsSummary(book.id)
    Alerts.alert(
        "Remove book?",
        "\"${book.title}\" will be deleted from this phone${if (also != null) ", with $also" else ""}. This can't be undone.",
        listOf(
            AlertButton("Cancel", ButtonStyle.CANCEL),
            AlertButton("Remove", ButtonStyle.DESTRUCTIVE) {
                leave?.invoke()
                Nav.dropBook(book.id)
                inBackground { lib.deleteBook(book.id) }
            },
        ),
    )
}

/** Open a book in the reader; one that failed to prepare says why, with what can be done. */
fun openBook(b: BookEntry) {
    if (b.status == BookStatus.ERROR) {
        Alerts.alert(
            "Couldn't open this book",
            b.error ?: "Unknown error",
            listOf(
                AlertButton("OK", ButtonStyle.CANCEL),
                // The usual confirmation: it says what else goes (highlights, notes).
                AlertButton("Remove", ButtonStyle.DESTRUCTIVE) { confirmRemoveBook(b) },
                AlertButton("Try again") { inBackground { lib.reprocessBook(b.id) } },
            ),
        )
        return
    }
    Nav.pushOnce(Route.Reader(b.id))
}

fun newCollection(then: ((String) -> Unit)? = null) {
    Dialogs.showPrompt(
        "New shelf",
        PromptOptions(placeholder = "Name", confirm = "Create", onSubmit = { name ->
            inBackground {
                val id = lib.collections.createCollection(name).id
                then?.invoke(id)
            }
        }),
    )
}

/** A book's menu (long press). `extra`: what its own page adds; there's no way there from itself. */
fun bookMenu(b: BookEntry, extra: List<Action>? = null) {
    val finished = isFinished(b)
    Dialogs.showActions(
        b.title,
        extra.orEmpty() + listOfNotNull(
            if (extra == null) Action("Details", "information-circle-outline") { Nav.pushOnce(Route.Book(b.id)) } else null,
            if (Friends.on) Action("Read with a friend", "people-outline") { readWithFriends(b) } else null,
            Action("Put on a shelf", "library-outline") { collectionsMenu(b.id) },
            Action(if (finished) "Mark as unread" else "Mark as finished", if (finished) "book-outline" else "checkmark-done-outline") {
                inBackground { lib.setFinished(b.id, !finished) }
            },
            if (Friends.home?.me?.sharing == true) {
                Action(if (b.unshared == true) "Show to friends" else "Hide from friends", if (b.unshared == true) "people-outline" else "eye-off-outline") { setHidden(b.id, b.unshared != true) }
            } else {
                null
            },
            Action("Remove from library", "trash-outline", destructive = true) { lib.getBook(b.id)?.let { confirmRemoveBook(it) } },
        ),
    )
}

private fun collectionsMenu(bookId: String) {
    val book = lib.getBook(bookId) ?: return
    Dialogs.showActions(
        "Put on a shelf",
        lib.collections.get().collections.map { col ->
            Action(col.name, "library-outline", checked = book.collections?.contains(col.id) == true) {
                inBackground { lib.collections.toggleInCollection(bookId, col.id) }
            }
        } + Action("New shelf…", "add") { newCollection { id -> lib.collections.toggleInCollection(bookId, id) } },
    )
}

/** How the library is laid out. */
fun viewMenu() {
    val shelves = lib.collections.get()
    Dialogs.showActions(
        "View",
        buildList {
            // GRID is the old name shared by both apps' files: books on shelves.
            add(Action("Shelves", "library-outline", checked = shelves.view == ViewMode.GRID) { inBackground { lib.collections.setView(ViewMode.GRID) } })
            add(Action("List", "list-outline", checked = shelves.view == ViewMode.LIST) { inBackground { lib.collections.setView(ViewMode.LIST) } })
            for (k in SortKey.entries) {
                add(Action("Sort by ${k.label.lowercase()}", "swap-vertical-outline", checked = shelves.sort == k) { inBackground { lib.collections.setSort(k) } })
            }
        },
    )
}

/** Look for a newer version: one found shows the update bar in the library, and so do failures. */
fun checkForUpdates() {
    val updater = PhyllaApp.get().updater
    PhyllaApp.get().scope.launch {
        if (updater.check(manual = true) == CheckResult.NONE) {
            Alerts.alert("Up to date", "You have the latest version (1.0.${updater.build}).")
        } else {
            Nav.show(Tab.LIBRARY)
        }
    }
}

/** The menu of a shelf the person made; `onDelete` runs just before it's deleted. */
fun collectionMenu(id: String, name: String, onDelete: () -> Unit = {}) {
    Dialogs.showActions(
        name,
        listOf(
            Action("Rename shelf", "pencil-outline") {
                Dialogs.showPrompt("Rename shelf", PromptOptions(initial = name, onSubmit = { n -> inBackground { lib.collections.renameCollection(id, n) } }))
            },
            Action("Delete shelf", "trash-outline", destructive = true) {
                Alerts.alert(
                    "Delete shelf?",
                    "\"$name\" will be deleted. The books in it stay in your library.",
                    listOf(
                        AlertButton("Cancel", ButtonStyle.CANCEL),
                        AlertButton("Delete", ButtonStyle.DESTRUCTIVE) {
                            onDelete()
                            inBackground { lib.collections.deleteCollection(id) }
                        },
                    ),
                )
            },
        ),
    )
}

/** What couldn't be added, and why. */
fun showImportProblems(res: ImportResult) {
    if (res.failed.isNotEmpty()) Alerts.alert("Couldn't add some books", "There isn't enough free space on this phone:\n\n${res.failed.joinToString("\n")}")
    // Anything else that went wrong is in the crash log.
    if (res.other.isNotEmpty()) Alerts.alert("Couldn't add some books", "Something went wrong; the crash log has the details (in the You tab, under Settings):\n\n${res.other.joinToString("\n")}")
    // Picked from a cloud app or service that wouldn't let this app read them.
    if (res.unreadable.isNotEmpty()) {
        Alerts.alert(
            "Couldn't read some files",
            "The app or service they're in didn't let this app read them. Save them to the phone (Files or Downloads) and add them from there:\n\n${res.unreadable.joinToString("\n")}",
        )
    }
    if (res.skipped.isNotEmpty()) Alerts.alert("Some files were skipped", "Supported formats: EPUB, FB2, MOBI, AZW3 and TXT:\n\n${res.skipped.joinToString("\n")}")
    if (res.duplicates.isNotEmpty()) {
        val list = res.duplicates.joinToString("\n") { (file, title) -> if (file == title || title.isEmpty()) file else "$file — “$title”" }
        Alerts.alert("Already in your library", "Not added again:\n\n$list")
    }
}

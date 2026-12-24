// Every highlight and note across the library: search, open at the spot,
// copy/share/delete, and export as a Markdown file.
package com.aydinnasibli.phylla.notes

import androidx.activity.compose.BackHandler
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.key
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.input.nestedscroll.nestedScroll
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.semantics.clearAndSetSemantics
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.onLongClick
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.aydinnasibli.phylla.PhyllaApp
import com.aydinnasibli.phylla.cards.Quote
import com.aydinnasibli.phylla.cards.QuoteCards
import com.aydinnasibli.phylla.core.engine.fold
import com.aydinnasibli.phylla.core.library.BookEntry
import com.aydinnasibli.phylla.core.library.ExportBook
import com.aydinnasibli.phylla.core.library.ExportHighlight
import com.aydinnasibli.phylla.core.library.Highlight
import com.aydinnasibli.phylla.core.library.exportFileName
import com.aydinnasibli.phylla.core.library.notesMarkdown
import com.aydinnasibli.phylla.core.reader.hasNote
import com.aydinnasibli.phylla.core.reader.plural
import com.aydinnasibli.phylla.library.Cover
import com.aydinnasibli.phylla.library.inBackground
import com.aydinnasibli.phylla.library.rememberKeyboardDismiss
import com.aydinnasibli.phylla.nav.Nav
import com.aydinnasibli.phylla.nav.Route
import com.aydinnasibli.phylla.platform.Clipboard
import com.aydinnasibli.phylla.platform.Share
import com.aydinnasibli.phylla.ui.Action
import com.aydinnasibli.phylla.ui.AlertButton
import com.aydinnasibli.phylla.ui.Alerts
import com.aydinnasibli.phylla.ui.ButtonStyle
import com.aydinnasibli.phylla.ui.Chip
import com.aydinnasibli.phylla.ui.Dialogs
import com.aydinnasibli.phylla.ui.Feedback
import com.aydinnasibli.phylla.ui.Icon
import com.aydinnasibli.phylla.ui.QuoteCard
import com.aydinnasibli.phylla.ui.RoundButton
import com.aydinnasibli.phylla.ui.ScreenHead
import com.aydinnasibli.phylla.ui.SearchHead
import com.aydinnasibli.phylla.ui.Tap
import com.aydinnasibli.phylla.ui.WALL
import com.aydinnasibli.phylla.ui.appColors
import com.aydinnasibli.phylla.ui.columnPadding
import com.aydinnasibli.phylla.ui.highlightComposeColor
import com.aydinnasibli.phylla.ui.rememberStore
import com.aydinnasibli.phylla.ui.tap
import java.text.DateFormat
import java.util.Date

private data class Section(val book: BookEntry, val data: List<Highlight>)

/** A section with what a search looks through, folded: per highlight its text, note and chapter, and the book's title. */
private data class Searchable(val book: BookEntry, val data: List<Highlight>, val title: String, val folded: List<String>)

private fun exportBooks(sections: List<Section>) =
    sections.map { s -> ExportBook(s.book.title, s.book.author, s.data.map { ExportHighlight(it.text, it.note, it.chapter, it.color.code) }) }

private fun confirmDeleteHighlight(withNote: Boolean, onDelete: () -> Unit) {
    Alerts.alert(
        if (withNote) "Delete highlight and its note?" else "Delete highlight?",
        null,
        listOf(AlertButton("Cancel", ButtonStyle.CANCEL), AlertButton("Delete", ButtonStyle.DESTRUCTIVE, onDelete)),
    )
}

@Composable
fun NotesScreen() {
    val c = appColors()
    val context = LocalContext.current
    val lib = PhyllaApp.get().lib
    val books = rememberStore(lib.library) { lib.books() }
    // Annotations of every book, read again whenever any of them changes.
    val all = rememberStore(lib.annotations, books) {
        books.sortedByDescending { it.openedAt }
            .map { book ->
                val data = lib.annotations.get(book.id).highlights
                Searchable(book, data, fold(book.title), data.map { h -> fold("${h.text}\n${h.note ?: ""}\n${h.chapter ?: ""}") })
            }
            .filter { it.data.isNotEmpty() }
    }
    var query by rememberSaveable { mutableStateOf("") }
    var searching by rememberSaveable { mutableStateOf(false) }
    var notesOnly by rememberSaveable { mutableStateOf(false) }
    val sections = remember(all, query, notesOnly) {
        // Case, accents and the Turkish I/ı/İ/i don't matter: "istanbul" finds "İstanbul".
        val q = fold(query.trim())
        all.map { s ->
            Section(s.book, s.data.filterIndexed { i, h -> (!notesOnly || hasNote(h)) && (q.isEmpty() || s.folded[i].contains(q) || s.title.contains(q)) })
        }.filter { it.data.isNotEmpty() }
    }
    val count = all.sumOf { it.data.size }
    val column = columnPadding()
    val closeSearch = {
        searching = false
        query = ""
    }
    BackHandler(enabled = searching, onBack = closeSearch)

    val open = { book: BookEntry, h: Highlight -> Nav.pushOnce(Route.Reader(book.id, h.b, h.s)) }
    val menu = { book: BookEntry, h: Highlight ->
        Dialogs.showActions(
            null,
            listOf(
                Action("Open in book", "book-outline") { open(book, h) },
                Action("Copy", "copy-outline") { Clipboard.copy(context, if (h.note != null) "${h.text}\n\n${h.note}" else h.text) },
                Action("Share", "share-outline") { QuoteCards.show(Quote(h.text, book.title, book.author, book.id, h.note)) },
                Action("Delete highlight", "trash-outline", destructive = true) {
                    confirmDeleteHighlight(hasNote(h)) { inBackground { lib.annotations.removeHighlight(book.id, h.id) } }
                },
            ),
        )
    }

    Column(Modifier.fillMaxSize().background(c.bg)) {
        if (searching) {
            SearchHead("Search highlights and notes", query, { query = it }, c, closeSearch)
        } else {
            ScreenHead("Notes", c) {
                if (count > 0) {
                    RoundButton("search", "Search", c) { searching = true }
                    RoundButton("share-outline", "Export highlights", c) { Share.textFile(context, "Highlights.md", notesMarkdown(exportBooks(sections))) }
                }
            }
        }
        if (count > 0) {
            Row(Modifier.padding(start = WALL, end = WALL, bottom = 6.dp), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                Chip("All", !notesOnly, c) { notesOnly = false }
                Chip("With notes", notesOnly, c) { notesOnly = true }
            }
        }
        LazyColumn(
            Modifier.fillMaxSize().nestedScroll(rememberKeyboardDismiss()),
            contentPadding = PaddingValues(start = column.left, end = column.right, bottom = 40.dp),
        ) {
            if (sections.isEmpty()) {
                item(key = "empty") {
                    Column(Modifier.fillMaxWidth().padding(top = 80.dp).padding(32.dp), horizontalAlignment = Alignment.CenterHorizontally, verticalArrangement = Arrangement.spacedBy(8.dp)) {
                        Text(if (count > 0) "Nothing matches" else "No highlights yet", color = c.text, fontSize = 24.sp, fontWeight = FontWeight.Bold)
                        Text(
                            if (count > 0) "Try other words, or show highlights without notes too." else "While reading, use Highlight in the menu and drag over text, or long-press a word.",
                            color = c.secondary,
                            fontSize = 17.sp,
                            textAlign = TextAlign.Center,
                        )
                    }
                }
            }
            for (s in sections) {
                item(key = "h:${s.book.id}") {
                    Row(Modifier.fillMaxWidth().padding(start = WALL, end = WALL - 10.dp, top = 20.dp, bottom = 12.dp), verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(12.dp)) {
                        Row(Modifier.weight(1f).tap({ Nav.pushOnce(Route.Book(s.book.id)) }, Feedback.CARD), verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(12.dp)) {
                            Cover(s.book, 34.dp)
                            Column(verticalArrangement = Arrangement.spacedBy(2.dp)) {
                                Text(s.book.title, color = c.text, fontSize = 20.sp, fontWeight = FontWeight.Bold, maxLines = 2, overflow = TextOverflow.Ellipsis)
                                Text(plural(s.data.size, "highlight", "highlights"), color = c.secondary, fontSize = 15.sp)
                            }
                        }
                        Tap(
                            { Share.textFile(context, exportFileName(s.book.title), notesMarkdown(exportBooks(listOf(s)))) },
                            Modifier.size(44.dp),
                            label = "Export ${s.book.title}",
                        ) { Icon("share-outline", 20.dp, c.text) }
                    }
                }
                items(s.data, key = { it.id }) { h -> HighlightRow(h, { open(s.book, h) }, { menu(s.book, h) }) }
            }
        }
    }
}

@Composable
private fun HighlightRow(h: Highlight, onOpen: () -> Unit, onMenu: () -> Unit) {
    val c = appColors()
    val day = if (h.createdAt > 0) DateFormat.getDateInstance(DateFormat.SHORT).format(Date(h.createdAt)) else null
    val where = listOfNotNull(h.chapter?.takeIf { it.isNotEmpty() }, day)
    // Read out as the quote, its note and where it is.
    val label = (listOf(h.text, if (h.note != null) "note: ${h.note}" else "") + where).filter { it.isNotEmpty() }.joinToString(", ")
    QuoteCard(
        highlightComposeColor(h.color, c.dark), h.text, h.note?.takeIf { hasNote(h) }, where.joinToString(", "), c,
        Modifier.padding(start = WALL, end = WALL, bottom = 12.dp).tap(onOpen, Feedback.CARD, onLongClick = onMenu).clearAndSetSemantics { contentDescription = label },
        lines = 5,
    )
}

// Every highlight, note and bookmark across the library, or one book's:
// search, open at the spot, copy/share/delete, and export as a Markdown file.
package com.aydinnasibli.phylla.notes

import androidx.activity.compose.BackHandler
import androidx.compose.foundation.background
import androidx.compose.foundation.horizontalScroll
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
import androidx.compose.foundation.rememberScrollState
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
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
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.aydinnasibli.phylla.PhyllaApp
import com.aydinnasibli.phylla.core.engine.fold
import com.aydinnasibli.phylla.core.library.Annotations
import com.aydinnasibli.phylla.core.library.BookEntry
import com.aydinnasibli.phylla.core.library.ExportBook
import com.aydinnasibli.phylla.core.library.ExportHighlight
import com.aydinnasibli.phylla.core.library.Kept
import com.aydinnasibli.phylla.core.library.KeptFilter
import com.aydinnasibli.phylla.core.library.exportFileName
import com.aydinnasibli.phylla.core.library.keptCount
import com.aydinnasibli.phylla.core.library.keptIn
import com.aydinnasibli.phylla.core.library.notesMarkdown
import com.aydinnasibli.phylla.library.Cover
import com.aydinnasibli.phylla.library.rememberKeyboardDismiss
import com.aydinnasibli.phylla.nav.Nav
import com.aydinnasibli.phylla.nav.Route
import com.aydinnasibli.phylla.platform.Share
import com.aydinnasibli.phylla.ui.Chip
import com.aydinnasibli.phylla.ui.Feedback
import com.aydinnasibli.phylla.ui.HeaderButton
import com.aydinnasibli.phylla.ui.Icon
import com.aydinnasibli.phylla.ui.RoundButton
import com.aydinnasibli.phylla.ui.ScreenBar
import com.aydinnasibli.phylla.ui.ScreenHead
import com.aydinnasibli.phylla.ui.SearchHead
import com.aydinnasibli.phylla.ui.Tap
import com.aydinnasibli.phylla.ui.WALL
import com.aydinnasibli.phylla.ui.appColors
import com.aydinnasibli.phylla.ui.columnPadding
import com.aydinnasibli.phylla.ui.rememberStore
import com.aydinnasibli.phylla.ui.tap
import java.text.DateFormat
import java.util.Date

private data class Section(val book: BookEntry, val data: List<Kept>)

/** A section with what a search looks through, folded: the words of each thing kept, and the book's title. */
private data class Searchable(val book: BookEntry, val ann: Annotations, val title: String, val folded: Map<String, String>)

private fun wordsOf(k: Kept): String = when (k) {
    is Kept.Passage -> "${k.h.text}\n${k.h.note ?: ""}\n${k.h.chapter ?: ""}"
    is Kept.Page -> "${k.bm.name ?: ""}\n${k.bm.snippet}\n${k.bm.chapter ?: ""}"
}

private fun exportBooks(sections: List<Section>) = sections.map { s -> ExportBook(s.book.title, s.book.author, s.data.filterIsInstance<Kept.Passage>().map { ExportHighlight(it.h.text, it.h.note, it.h.chapter, it.h.color.code) }) }.filter { it.highlights.isNotEmpty() }

/** Every highlight, note and bookmark. `only`: one book's, over the main screens, opened at `start`. */
@Composable
fun NotesScreen(only: String? = null, start: KeptFilter = KeptFilter.ALL) {
    val c = appColors()
    val context = LocalContext.current
    val lib = PhyllaApp.get().lib
    val books = rememberStore(lib.library) { lib.books() }
    // Annotations of every book, read again whenever any of them changes.
    val all = rememberStore(lib.annotations, books) {
        books.filter { only == null || it.id == only }.sortedByDescending { it.openedAt }
            .map { book ->
                val ann = lib.annotations.get(book.id)
                Searchable(book, ann, fold(book.title), keptIn(ann).associate { it.id to fold(wordsOf(it)) })
            }
            .filter { it.folded.isNotEmpty() }
    }
    var query by rememberSaveable { mutableStateOf("") }
    var searching by rememberSaveable { mutableStateOf(false) }
    var filter by rememberSaveable { mutableStateOf(start) }
    val sections = remember(all, query, filter) {
        // Case, accents and the Turkish I/ı/İ/i don't matter: "istanbul" finds "İstanbul".
        val q = fold(query.trim())
        all.map { s ->
            Section(s.book, keptIn(s.ann, filter).filter { q.isEmpty() || s.folded[it.id]?.contains(q) == true || s.title.contains(q) })
        }.filter { it.data.isNotEmpty() }
    }
    val any = all.isNotEmpty()
    val column = columnPadding()
    val closeSearch = {
        searching = false
        query = ""
    }
    BackHandler(enabled = searching, onBack = closeSearch)

    val open = { book: BookEntry, k: Kept -> Nav.pushOnce(Route.Reader(book.id, k.pos.b, k.pos.o)) }
    val export = { name: String, of: List<Section> -> exportBooks(of).let { if (it.isNotEmpty()) Share.textFile(context, name, notesMarkdown(it)) } }

    Column(Modifier.fillMaxSize().background(c.bg)) {
        if (searching) {
            SearchHead("Search notes and bookmarks", query, { query = it }, c, closeSearch)
        } else if (only != null) {
            ScreenBar("Notes") { if (any) HeaderButton("search", c.text, "Search", { searching = true }) }
        } else {
            ScreenHead("Notes", c) {
                if (any) {
                    RoundButton("search", "Search", c) { searching = true }
                    if (sections.any { it.data.any { k -> k is Kept.Passage } }) RoundButton("share-outline", "Export highlights", c) { export("Highlights.md", sections) }
                }
            }
        }
        if (any) {
            Row(Modifier.horizontalScroll(rememberScrollState()).padding(start = WALL, end = WALL, bottom = 6.dp), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                for (f in KeptFilter.entries) Chip(f.label, filter == f, c) { filter = f }
            }
        }
        LazyColumn(
            Modifier.fillMaxSize().nestedScroll(rememberKeyboardDismiss()),
            contentPadding = PaddingValues(start = column.left, end = column.right, bottom = 40.dp),
        ) {
            if (sections.isEmpty()) {
                item(key = "empty") {
                    val (title, text) = when {
                        !any -> "Nothing here yet" to "While reading, use Highlight in the menu and drag over text, or tap Bookmark to keep a page."
                        query.isNotBlank() -> "Nothing matches" to "Try other words."
                        filter == KeptFilter.NOTES -> "No notes yet" to "Tap a highlight in a book to write a note on it."
                        else -> "No bookmarks yet" to "Open the menu while reading and tap Bookmark to keep a page."
                    }
                    Column(Modifier.fillMaxWidth().padding(top = 80.dp).padding(32.dp), horizontalAlignment = Alignment.CenterHorizontally, verticalArrangement = Arrangement.spacedBy(8.dp)) {
                        Text(title, color = c.text, fontSize = 24.sp, fontWeight = FontWeight.Bold)
                        Text(text, color = c.secondary, fontSize = 17.sp, textAlign = TextAlign.Center)
                    }
                }
            }
            for (s in sections) {
                item(key = "h:${s.book.id}") {
                    Row(Modifier.fillMaxWidth().padding(start = WALL, end = WALL - 10.dp, top = 20.dp, bottom = 12.dp), verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(12.dp)) {
                        val toBook = if (only == null) Modifier.tap({ Nav.pushOnce(Route.Book(s.book.id)) }, Feedback.CARD) else Modifier
                        Row(Modifier.weight(1f).then(toBook), verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(12.dp)) {
                            Cover(s.book, 34.dp)
                            Column(verticalArrangement = Arrangement.spacedBy(2.dp)) {
                                Text(s.book.title, color = c.text, fontSize = 20.sp, fontWeight = FontWeight.Bold, maxLines = 2, overflow = TextOverflow.Ellipsis)
                                val shown = Annotations(s.data.filterIsInstance<Kept.Passage>().map { it.h }, s.data.filterIsInstance<Kept.Page>().map { it.bm })
                                Text(keptCount(shown).line, color = c.secondary, fontSize = 15.sp)
                            }
                        }
                        if (s.data.any { it is Kept.Passage }) {
                            Tap({ export(exportFileName(s.book.title), listOf(s)) }, Modifier.size(44.dp), label = "Export ${s.book.title}") { Icon("share-outline", 20.dp, c.text) }
                        }
                    }
                }
                items(s.data, key = { "${s.book.id}:${it.id}" }) { k ->
                    val day = if (k.createdAt > 0) DateFormat.getDateInstance(DateFormat.SHORT).format(Date(k.createdAt)) else null
                    val where = listOfNotNull(k.chapter?.takeIf { it.isNotEmpty() }, day).joinToString(", ")
                    KeptCard(
                        k, where, c,
                        Modifier.padding(start = WALL, end = WALL, bottom = 12.dp)
                            .tap({ open(s.book, k) }, Feedback.CARD, onLongClick = { keptMenu(context, s.book.id, k) { open(s.book, k) } })
                            .clearAndSetSemantics { contentDescription = keptLabel(k, where) },
                    )
                }
            }
        }
    }
}

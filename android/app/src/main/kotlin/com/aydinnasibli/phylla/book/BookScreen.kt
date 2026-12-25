// A book's page: its cover standing on its shelf, on with reading it, how
// that's going, and what the file is with its language (detected, or set by
// hand).
package com.aydinnasibli.phylla.book

import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.asPaddingValues
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.navigationBars
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.wrapContentWidth
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clipToBounds
import androidx.compose.ui.semantics.clearAndSetSemantics
import androidx.compose.ui.semantics.heading
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.compose.ui.zIndex
import com.aydinnasibli.phylla.PhyllaApp
import com.aydinnasibli.phylla.cards.WideButton
import com.aydinnasibli.phylla.core.engine.Manifest
import com.aydinnasibli.phylla.core.library.BookEntry
import com.aydinnasibli.phylla.core.library.BookStatus
import com.aydinnasibli.phylla.core.library.KeptFilter
import com.aydinnasibli.phylla.core.library.isFinished
import com.aydinnasibli.phylla.core.library.sortBooks
import com.aydinnasibli.phylla.core.library.spineHeight
import com.aydinnasibli.phylla.core.reader.formatBytes
import com.aydinnasibli.phylla.core.reader.formatLongDate
import com.aydinnasibli.phylla.core.reader.formatMinutes
import com.aydinnasibli.phylla.core.library.hasNote
import com.aydinnasibli.phylla.core.reader.pickLanguage
import com.aydinnasibli.phylla.core.reader.plural
import com.aydinnasibli.phylla.friends.Friends
import com.aydinnasibli.phylla.friends.readWithFriends
import com.aydinnasibli.phylla.friends.withWhom
import com.aydinnasibli.phylla.library.Cover
import com.aydinnasibli.phylla.library.ShelfFacts
import com.aydinnasibli.phylla.library.bookMenu
import com.aydinnasibli.phylla.library.confirmRemoveBook
import com.aydinnasibli.phylla.library.inBackground
import com.aydinnasibli.phylla.nav.Nav
import com.aydinnasibli.phylla.nav.Route
import com.aydinnasibli.phylla.ui.Action
import com.aydinnasibli.phylla.ui.AppColors
import com.aydinnasibli.phylla.ui.Board
import com.aydinnasibli.phylla.ui.Dialogs
import com.aydinnasibli.phylla.ui.HeaderButton
import com.aydinnasibli.phylla.ui.Icon
import com.aydinnasibli.phylla.ui.PromptOptions
import com.aydinnasibli.phylla.ui.Ribbon
import com.aydinnasibli.phylla.ui.RoundButton
import com.aydinnasibli.phylla.ui.Rule
import com.aydinnasibli.phylla.ui.RuleRow
import com.aydinnasibli.phylla.ui.ScreenBar
import com.aydinnasibli.phylla.ui.Spine
import com.aydinnasibli.phylla.ui.WALL
import com.aydinnasibli.phylla.ui.appColors
import com.aydinnasibli.phylla.ui.columnPadding
import com.aydinnasibli.phylla.ui.rememberStore
import com.aydinnasibli.phylla.ui.tap
import kotlin.math.min
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext

private val FORMAT_NAMES = mapOf("epub" to "EPUB", "fb2" to "FB2", "txt" to "Plain text", "mobi" to "MOBI", "azw3" to "AZW3 (Kindle)")

private fun date(ms: Long) = if (ms > 0) formatLongDate(ms) else "—"

/**
 * Languages a book can be set to by hand, the ones read most first. A book's
 * language decides how its words are hyphenated, the dictionary Look Up uses
 * and the language translations start from.
 */
private val LANGUAGES = listOf(
    "tr" to "Turkish",
    "en" to "English",
    "az" to "Azerbaijani",
    "ru" to "Russian",
    "de" to "German",
    "fr" to "French",
    "es" to "Spanish",
    "it" to "Italian",
    "pt" to "Portuguese",
    "uk" to "Ukrainian",
)

/** Other languages a book may name or be found to be in. */
private val OTHER_NAMES = mapOf(
    "pl" to "Polish", "nl" to "Dutch", "sv" to "Swedish", "cs" to "Czech", "sk" to "Slovak", "el" to "Greek", "be" to "Belarusian",
    "bg" to "Bulgarian", "kk" to "Kazakh", "uz" to "Uzbek", "ar" to "Arabic", "fa" to "Persian", "he" to "Hebrew", "zh" to "Chinese",
    "ja" to "Japanese", "ko" to "Korean",
)

private fun languageName(code: String) = LANGUAGES.firstOrNull { it.first == code }?.second ?: OTHER_NAMES[code] ?: code.uppercase()

/** A book cover out on its shelf, between the ones it stands with. */
@Composable
fun BookScene(book: BookEntry, c: AppColors, width: Dp = 184.dp) {
    val lib = PhyllaApp.get().lib
    val books = rememberStore(lib.library) { lib.books() }
    val shelves = rememberStore(lib.collections) { lib.collections.get() }
    val all = remember(books, shelves.sort) { sortBooks(books, shelves.sort) }
    val at = maxOf(0, all.indexOfFirst { it.id == book.id })
    val percent = book.percent ?: 0.0
    Column(Modifier.fillMaxWidth().clearAndSetSemantics {}) {
        Row(Modifier.zIndex(1f).fillMaxWidth().height(width * 1.5f), horizontalArrangement = Arrangement.spacedBy(16.dp), verticalAlignment = Alignment.Bottom) {
            Beside(all.take(at).takeLast(4), Alignment.BottomEnd, Modifier.weight(1f))
            Box {
                Cover(book, width)
                if (percent > 0 && !isFinished(book)) Ribbon(percent, c, first = true)
            }
            Beside(all.drop(at + 1).take(4), Alignment.BottomStart, Modifier.weight(1f))
        }
        Board(c)
    }
}

/** The ones next to it, cut off where the screen ends. */
@Composable
private fun Beside(books: List<BookEntry>, edge: Alignment, modifier: Modifier) {
    Box(modifier.fillMaxHeight().clipToBounds(), contentAlignment = edge) {
        Row(Modifier.wrapContentWidth(if (edge == Alignment.BottomEnd) Alignment.End else Alignment.Start, unbounded = true), horizontalArrangement = Arrangement.spacedBy(4.dp), verticalAlignment = Alignment.Bottom) {
            for (b in books) Spine(b.title, ShelfFacts.width(b), (spineHeight(b.id) * 1.15).dp, ShelfFacts.color(b))
        }
    }
}

@Composable
fun BookScreen(id: String) {
    val c = appColors()
    val lib = PhyllaApp.get().lib
    val book = rememberStore(lib.library, id) { lib.getBook(id) }
    var manifest by remember { mutableStateOf<Manifest?>(null) }
    val ready = book?.status == BookStatus.READY
    LaunchedEffect(id, ready) {
        manifest = if (ready) withContext(Dispatchers.IO) { lib.library.loadManifest(id) } else null
    }
    val column = columnPadding(WALL)
    val bottom = WindowInsets.navigationBars.asPaddingValues().calculateBottomPadding()

    Column(Modifier.fillMaxSize().background(c.bg)) {
        ScreenBar("") {
            if (book != null) HeaderButton("ellipsis-horizontal", c.text, "More", { bookMenu(book, editing(book)) })
        }
        if (book == null) {
            Box(Modifier.fillMaxSize(), contentAlignment = Alignment.Center) {
                Text("This book is no longer in the library.", color = c.secondary, fontSize = 17.sp)
            }
            return@Column
        }
        BoxWithConstraints(Modifier.fillMaxSize()) {
            val screen = maxHeight
            Column(Modifier.fillMaxSize().verticalScroll(rememberScrollState())) {
                Box(Modifier.zIndex(1f).padding(top = 8.dp)) { BookScene(book, c) }
                Column(
                    Modifier.fillMaxWidth().heightIn(min = screen - 302.dp).background(c.card)
                        .padding(start = column.left, end = column.right, top = 30.dp, bottom = bottom + 40.dp),
                ) { About(book, manifest, c) }
            }
        }
    }
}

/** What the book's own page adds to its menu. */
private fun editing(book: BookEntry): List<Action> {
    val lib = PhyllaApp.get().lib
    return listOfNotNull(
        Action("Edit title", "pencil-outline") {
            Dialogs.showPrompt("Title", PromptOptions(initial = book.title, confirm = "Save", onSubmit = { t -> if (t.isNotBlank()) inBackground { lib.renameBook(book.id, title = t) } }))
        },
        Action(if (book.author.isEmpty()) "Add author" else "Edit author", "person-outline") {
            Dialogs.showPrompt(
                "Author",
                PromptOptions(initial = book.author, placeholder = "Author", confirm = "Save", allowEmpty = true, onSubmit = { a -> inBackground { lib.renameBook(book.id, author = a) } }),
            )
        },
        if (book.titleEdited == true) Action("Use the book’s own title", "arrow-undo-outline") { inBackground { lib.restoreBookTitle(book.id) } } else null,
    )
}

@Composable
private fun About(book: BookEntry, manifest: Manifest?, c: AppColors) {
    val id = book.id
    val lib = PhyllaApp.get().lib
    val ann = rememberStore(lib.annotations, id) { lib.annotations.get(id) }
    // Read again as reading time changes.
    val timeMs = rememberStore(lib.stats, id) { lib.stats.bookTimeMs(id) }
    var about by rememberSaveable { mutableStateOf(false) }
    val percent = book.percent ?: 0.0
    val finished = isFinished(book)
    val leftMin = if (manifest != null && !finished) manifest.totalChars * (1 - percent) / lib.stats.readingSpeed(id).cpm else null
    val notes = ann.highlights.count { hasNote(it) }
    val together = if (Friends.on) Friends.readingsOf(id).firstOrNull() else null

    Text(book.title, color = c.text, fontSize = 34.sp, lineHeight = 40.sp, fontWeight = FontWeight.Bold, modifier = Modifier.semantics { heading() })
    if (book.author.isNotEmpty()) Text(book.author, color = c.secondary, fontSize = 18.sp, modifier = Modifier.padding(top = 4.dp))
    Row(Modifier.padding(top = 20.dp, bottom = 14.dp), horizontalArrangement = Arrangement.spacedBy(10.dp)) {
        WideButton(if (percent > 0 && !finished) "Continue" else if (finished) "Read again" else "Read", c, Modifier.weight(1f)) { Nav.pushOnce(Route.Reader(id)) }
        if (Friends.on) RoundButton("people", if (together != null) "Reading with ${withWhom(together)}" else "Read with a friend", c, 54.dp) { readWithFriends(book) }
    }
    if (together != null) {
        val ahead = Friends.notesOf(together.id).count { it.locked }
        val news = Friends.newIn(together.id).size
        RuleRow("people-outline", "With ${withWhom(together)}", c, if (news > 0) plural(news, "new comment", "new comments") else if (ahead > 0) "${plural(ahead, "note", "notes")} ahead" else "", onClick = { Nav.pushOnce(Route.Together(together.id)) })
        Rule(c)
    }
    if (finished) {
        RuleRow("checkmark-circle-outline", "Look back", c, book.finishedAt?.let(::date) ?: "Finished", onClick = { Nav.pushOnce(Route.Finished(id)) })
        Rule(c)
    }
    if (leftMin != null) {
        RuleRow("book-outline", "Time left", c, formatMinutes(leftMin))
        Rule(c)
    }
    RuleRow("time-outline", "Time read", c, if (timeMs >= 30_000) formatMinutes(timeMs / 60_000) else "None yet")
    Rule(c)
    RuleRow("pencil-outline", "Highlights", c, if (notes > 0) "${ann.highlights.size}, ${plural(notes, "note", "notes")}" else "${ann.highlights.size}", onClick = if (ann.highlights.isEmpty()) null else ({ Nav.pushOnce(Route.Notes(id, KeptFilter.ALL)) }))
    Rule(c)
    RuleRow("bookmark-outline", "Bookmarks", c, "${ann.bookmarks.size}", onClick = if (ann.bookmarks.isEmpty()) null else ({ Nav.pushOnce(Route.Notes(id, KeptFilter.BOOKMARKS)) }))
    Rule(c)
    RuleRow("calendar-outline", "Last opened", c, date(book.openedAt))
    Rule(c)
    RuleRow("list-outline", "About this file", c, FORMAT_NAMES[book.format?.code ?: ""] ?: "", onClick = { about = !about }, more = if (about) "chevron-up" else "chevron-down")
    if (about || book.status != BookStatus.READY) Column(Modifier.padding(start = 38.dp, bottom = 8.dp)) { FileRows(book, manifest?.lang, c) }
    Rule(c)
    RuleRow("trash-outline", "Remove from library", c, ink = c.danger, onClick = { confirmRemoveBook(book) }, more = null)
}

/** `detected`: the language the app found (the book's own, or guessed from its text). */
@Composable
private fun FileRows(book: BookEntry, detected: String?, c: AppColors) {
    val lib = PhyllaApp.get().lib
    val shelves = rememberStore(lib.collections) { lib.collections.get() }.collections.filter { book.collections?.contains(it.id) == true }.map { it.name }
    val language = book.lang?.let(::languageName) ?: detected?.let { "${languageName(it)} (automatic)" } ?: "Automatic"
    val pickLanguage = {
        Dialogs.showActions(
            "Book language",
            listOf(Action(if (detected != null) "Automatic (${languageName(detected)})" else "Automatic", checked = book.lang == null) { inBackground { lib.setBookLanguage(book.id, null) } }) +
                LANGUAGES.map { (code, name) -> Action(name, checked = book.lang == code) { inBackground { lib.setBookLanguage(book.id, code) } } },
        )
    }
    if (book.status == BookStatus.PROCESSING) InfoRow("Status", "Still being prepared", c)
    if (book.status == BookStatus.ERROR) InfoRow("Status", "Could not be opened", c)
    InfoRow("Size", formatBytes(book.size), c)
    InfoRow("File name", book.fileName, c)
    InfoRow("Added", date(book.addedAt), c)
    if (shelves.isNotEmpty()) InfoRow("Shelves", shelves.joinToString(", "), c)
    Row(Modifier.fillMaxWidth().tap(pickLanguage, label = "Book language, $language").heightIn(min = 44.dp), verticalAlignment = Alignment.CenterVertically) {
        Text("Language", color = c.secondary, fontSize = 17.sp)
        Text(language, color = c.text, fontSize = 17.sp, maxLines = 1, overflow = TextOverflow.Ellipsis, textAlign = TextAlign.End, modifier = Modifier.weight(1f).padding(start = 16.dp, end = 6.dp))
        Icon("chevron-down", 16.dp, c.text)
    }
}

@Composable
private fun InfoRow(label: String, value: String, c: AppColors) {
    Row(Modifier.fillMaxWidth().heightIn(min = 40.dp).padding(vertical = 8.dp).semantics(mergeDescendants = true) {}, horizontalArrangement = Arrangement.spacedBy(16.dp)) {
        Text(label, color = c.secondary, fontSize = 17.sp)
        Text(value, color = c.text, fontSize = 17.sp, maxLines = 3, overflow = TextOverflow.Ellipsis, textAlign = TextAlign.End, modifier = Modifier.weight(1f))
    }
}

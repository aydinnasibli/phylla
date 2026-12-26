// The library: the book being read on the top shelf, the rest on shelves
// under it, or all of them as a list; search, and adding books.
package com.aydinnasibli.phylla.library

import android.net.Uri
import androidx.activity.compose.BackHandler
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.asPaddingValues
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.navigationBars
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.statusBarsPadding
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.LazyListScope
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.lazy.itemsIndexed
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.key
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.produceState
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.drawBehind
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.PathEffect
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.input.nestedscroll.NestedScrollConnection
import androidx.compose.ui.input.nestedscroll.NestedScrollSource
import androidx.compose.ui.input.nestedscroll.nestedScroll
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalFocusManager
import androidx.compose.ui.semantics.clearAndSetSemantics
import androidx.compose.ui.semantics.heading
import androidx.compose.ui.semantics.onLongClick
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.compose.ui.zIndex
import com.aydinnasibli.phylla.PhyllaApp
import com.aydinnasibli.phylla.catalog.FreeBooks
import com.aydinnasibli.phylla.catalog.FreeShelf
import com.aydinnasibli.phylla.catalog.rememberCatalog
import com.aydinnasibli.phylla.core.engine.fold
import com.aydinnasibli.phylla.core.library.BookEntry
import com.aydinnasibli.phylla.core.library.Filter
import com.aydinnasibli.phylla.core.library.Shelves
import com.aydinnasibli.phylla.core.library.ViewMode
import com.aydinnasibli.phylla.core.library.chapterAt
import com.aydinnasibli.phylla.core.library.matches
import com.aydinnasibli.phylla.core.library.shelfGroups
import com.aydinnasibli.phylla.core.library.sortBooks
import com.aydinnasibli.phylla.core.reader.formatMinutes
import com.aydinnasibli.phylla.core.reader.plural
import com.aydinnasibli.phylla.core.social.Reading
import com.aydinnasibli.phylla.nav.Nav
import com.aydinnasibli.phylla.nav.Route
import com.aydinnasibli.phylla.platform.ContentFiles
import com.aydinnasibli.phylla.platform.OpenWith
import com.aydinnasibli.phylla.ui.Action
import com.aydinnasibli.phylla.ui.Alerts
import com.aydinnasibli.phylla.ui.AppColors
import com.aydinnasibli.phylla.ui.Board
import com.aydinnasibli.phylla.ui.COLUMN_WIDTH
import com.aydinnasibli.phylla.ui.COVER_BIG
import com.aydinnasibli.phylla.ui.COVER_SMALL
import com.aydinnasibli.phylla.ui.Dialogs
import com.aydinnasibli.phylla.ui.Feedback
import com.aydinnasibli.phylla.ui.HeaderButton
import com.aydinnasibli.phylla.ui.Icon
import com.aydinnasibli.phylla.ui.MainButton
import com.aydinnasibli.phylla.ui.Rule
import com.aydinnasibli.phylla.ui.ScreenBar
import com.aydinnasibli.phylla.ui.ScreenHead
import com.aydinnasibli.phylla.ui.SearchHead
import com.aydinnasibli.phylla.ui.Shelf
import com.aydinnasibli.phylla.ui.ShelfTitle
import com.aydinnasibli.phylla.ui.Tap
import com.aydinnasibli.phylla.ui.UpdateBanner
import com.aydinnasibli.phylla.ui.WALL
import com.aydinnasibli.phylla.ui.appColors
import com.aydinnasibli.phylla.ui.columnPadding
import com.aydinnasibli.phylla.ui.rememberStore
import com.aydinnasibli.phylla.ui.tap
import java.util.WeakHashMap
import kotlin.math.max
import kotlin.math.min
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

/**
 * A book's title and author, folded for searching (case, accents and the
 * Turkish I/ı/İ/i don't matter). Kept per book entry, which is replaced
 * whenever the book changes, so only that book is folded again.
 */
private val folded = WeakHashMap<BookEntry, String>()

private fun searchText(b: BookEntry): String = synchronized(folded) { folded.getOrPut(b) { fold("${b.title}\n${b.author}") } }

private fun filterFrom(code: String): Filter = when {
    code == "reading" -> Filter.Reading
    code == "unread" -> Filter.Unread
    code == "finished" -> Filter.Finished
    code.startsWith("c:") -> Filter.InCollection(code.removePrefix("c:"))
    else -> Filter.All
}

private fun codeOf(f: Filter): String = when (f) {
    Filter.All -> "all"
    Filter.Reading -> "reading"
    Filter.Unread -> "unread"
    Filter.Finished -> "finished"
    is Filter.InCollection -> "c:${f.id}"
}

/** Scrolling puts the keyboard away. */
@Composable
fun rememberKeyboardDismiss(): NestedScrollConnection {
    val focus = LocalFocusManager.current
    return remember(focus) {
        object : NestedScrollConnection {
            override fun onPreScroll(available: Offset, source: NestedScrollSource): Offset {
                if (source == NestedScrollSource.UserInput && available.y != 0f) focus.clearFocus()
                return Offset.Zero
            }
        }
    }
}

@Composable
fun LibraryScreen() {
    val c = appColors()
    val context = LocalContext.current
    val lib = PhyllaApp.get().lib
    val books = rememberStore(lib.library) { lib.books() }
    val shelves = rememberStore(lib.collections) { lib.collections.get() }
    var query by rememberSaveable { mutableStateOf("") }
    var searching by rememberSaveable { mutableStateOf(false) }
    var filterCode by rememberSaveable { mutableStateOf("all") }
    val filter = filterFrom(filterCode)
    // A shelf deleted elsewhere (a restored backup) leaves its filter.
    if (filter is Filter.InCollection && shelves.collections.none { it.id == filter.id }) filterCode = "all"
    var picking by remember { mutableStateOf(false) }
    var importing by remember { mutableStateOf(false) }
    val scope = rememberCoroutineScope()

    val pick = rememberLauncherForActivityResult(ActivityResultContracts.OpenMultipleDocuments()) { uris: List<Uri> ->
        picking = false
        if (uris.isEmpty()) return@rememberLauncherForActivityResult
        importing = true
        scope.launch {
            try {
                val res = withContext(Dispatchers.IO) { lib.importBooks(uris.map { ContentFiles.incoming(context.applicationContext, it) }) }
                showImportProblems(res)
            } catch (e: Exception) {
                Alerts.alert("Import failed", e.message ?: e.toString())
            } finally {
                importing = false
            }
        }
    }
    val add = {
        if (!importing && !picking) {
            picking = true
            try {
                pick.launch(arrayOf("*/*"))
            } catch (_: Exception) {
                picking = false
                Alerts.alert("Couldn’t open the file picker", "Please try again in a moment.")
            }
        }
    }
    val addMenu = {
        Dialogs.showActions(
            "Add books",
            listOf(
                Action("Find a free book", "globe-outline") { FreeBooks.browse() },
                Action("Add from this phone", "folder-open-outline", onPress = add),
            ),
        )
    }
    val closeSearch = {
        searching = false
        query = ""
    }
    // Back closes the search first, rather than leaving the app.
    BackHandler(enabled = searching, onBack = closeSearch)
    LaunchedEffect(books) { ShelfFacts.look(books) }

    val q = fold(query.trim())
    Column(Modifier.fillMaxSize().background(c.bg)) {
        if (searching) {
            SearchHead("Search title or author", query, { query = it }, c, closeSearch)
        } else if (books.isNotEmpty()) {
            ScreenHead("Your books", c) {
                HeaderButton("search", c.text, "Search", { searching = true }, 23.dp)
                HeaderButton("options-outline", c.text, "View options", ::viewMenu, 23.dp)
                MainButton("add", "Add books", c, addMenu)
            }
        } else {
            Spacer(Modifier.statusBarsPadding())
        }
        LazyColumn(Modifier.fillMaxSize().nestedScroll(rememberKeyboardDismiss()), contentPadding = PaddingValues(bottom = 40.dp)) {
            item(key = "news") {
                Column {
                    UpdateBanner(Modifier.padding(start = WALL, end = WALL, bottom = 12.dp).widthIn(max = COLUMN_WIDTH))
                    if (OpenWith.adding > 0 || importing) {
                        Row(Modifier.padding(start = WALL, end = WALL, bottom = 10.dp), verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                            CircularProgressIndicator(Modifier.size(20.dp), color = c.secondary, strokeWidth = 2.dp)
                            Text("Adding book…", color = c.secondary, fontSize = 15.sp)
                        }
                    }
                }
            }
            when {
                books.isEmpty() -> item(key = "welcome") { Welcome(c, add) }
                q.isNotEmpty() -> bookList(sortBooks(books.filter { searchText(it).contains(q) }, shelves.sort), "No books match.", c)
                shelves.view == ViewMode.LIST -> {
                    item(key = "chips") { FilterChips(c, filter, shelves.collections) { filterCode = codeOf(it) } }
                    bookList(sortBooks(books.filter { matches(it, filter) }, shelves.sort), "No books here yet.", c)
                }
                else -> bookcase(books, shelves, c, addMenu)
            }
        }
    }
}

/** Up to this many books on a shelf stand cover out: a few spines alone would leave it looking empty. */
private const val FEW = 4
/** With fewer than this a shelf has room for one more on the narrowest phones. */
private const val ROOM = 3

/** The library as shelves. */
private fun LazyListScope.bookcase(books: List<BookEntry>, shelves: Shelves, c: AppColors, onAdd: () -> Unit) {
    val groups = shelfGroups(books, shelves.sort)
    val first = groups.reading.firstOrNull()
    val others = groups.reading.drop(1)
    if (first != null) item(key = "reading") { ReadOn(first, c) }
    if (others.isNotEmpty()) {
        item(key = "also") {
            Column(Modifier.padding(top = 22.dp)) {
                RowTitle("Also reading", Filter.Reading, others.size, c)
                Shelf(c, height = COVER_SMALL * 1.5f, spacing = 12.dp) { items(others, key = { it.id }) { b -> BookFacing(b, COVER_SMALL, c, reading = true) } }
            }
        }
    }
    // Under a ribbon the next title needs more room.
    row("Not started", Filter.Unread, groups.unread, c, top = if (first != null) 22.dp else 6.dp, empty = true, onAdd = onAdd)
    row("Finished", Filter.Finished, groups.finished, c)
    for (col in shelves.collections) {
        val f = Filter.InCollection(col.id)
        row(col.name, f, sortBooks(books.filter { matches(it, f) }, shelves.sort), c, empty = true) { collectionMenu(col.id, col.name) }
    }
    item(key = "new") {
        Tap({ newCollection() }, Modifier.padding(start = WALL, top = 20.dp).heightIn(min = 48.dp)) {
            Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                Icon("add", 20.dp, c.secondary)
                Text("New shelf", color = c.secondary, fontSize = 17.sp, fontWeight = FontWeight.SemiBold)
            }
        }
    }
}

/** `empty`: shown with nothing on it too. `onAdd`: a place at the end of a shelf with room on it, to add a book. */
private fun LazyListScope.row(
    title: String, filter: Filter, books: List<BookEntry>, c: AppColors, top: Dp = 14.dp, empty: Boolean = false, onAdd: (() -> Unit)? = null, onMenu: (() -> Unit)? = null,
) {
    if (books.isEmpty() && !empty) return
    item(key = "shelf:${codeOf(filter)}") {
        Column(Modifier.padding(top = top)) {
            RowTitle(title, filter, books.size, c, onMenu)
            when {
                books.size > FEW -> Shelf(c) { items(books, key = { it.id }) { b -> BookSpine(b, c) } }
                books.isEmpty() && onAdd == null -> Shelf(c, height = 60.dp) {}
                else -> Shelf(c, height = COVER_SMALL * 1.5f, spacing = 10.dp) {
                    items(books, key = { it.id }) { b -> BookFacing(b, COVER_SMALL, c) }
                    if (onAdd != null && books.size < ROOM) item(key = "add") { AddSlot(c, onAdd) }
                }
            }
        }
    }
}

@Composable
private fun RowTitle(title: String, filter: Filter, count: Int, c: AppColors, onMenu: (() -> Unit)? = null) {
    ShelfTitle(
        title, c,
        Modifier.tap({ Nav.pushOnce(Route.Shelf(filter)) }, Feedback.CARD, onLongClick = onMenu).heightIn(min = 44.dp).padding(horizontal = WALL, vertical = 9.dp),
        note = if (count == 0) "Empty" else plural(count, "book", "books"),
    )
}

/** Room on the shelf for one more book. */
@Composable
private fun AddSlot(c: AppColors, onAdd: () -> Unit) {
    val line = if (c.dark) c.board else c.edge
    Tap(
        onAdd,
        Modifier.size(COVER_SMALL, COVER_SMALL * 1.5f).drawBehind {
            val w = 1.5.dp.toPx()
            // Open at the foot, where it stands on the board.
            val outline = Path().apply {
                moveTo(w / 2, size.height)
                lineTo(w / 2, w / 2)
                lineTo(size.width - w / 2, w / 2)
                lineTo(size.width - w / 2, size.height)
            }
            drawPath(outline, line, style = Stroke(w, pathEffect = PathEffect.dashPathEffect(floatArrayOf(5.dp.toPx(), 4.dp.toPx()))))
        },
        Feedback.CARD, label = "Add a book",
    ) {
        Column(horizontalAlignment = Alignment.CenterHorizontally, verticalArrangement = Arrangement.spacedBy(4.dp)) {
            Icon("add", 22.dp, c.secondary)
            Text("Add", color = c.secondary, fontSize = 15.sp, fontWeight = FontWeight.SemiBold, modifier = Modifier.clearAndSetSemantics {})
        }
    }
}

/** The first shelf: the book read last, where it was left, and on with it. */
@Composable
private fun ReadOn(book: BookEntry, c: AppColors) {
    val lib = PhyllaApp.get().lib
    val at = book.position?.b
    val chapter by produceState<String?>(null, book.id, at, book.engine) {
        value = if (at == null) null else withContext(Dispatchers.IO) { runCatching { chapterAt(lib.library.loadManifest(book.id)?.toc, at) }.getOrNull() }
    }
    val left = ShelfFacts.chars(book.id)?.let { it * (1 - (book.percent ?: 0.0)) / lib.stats.readingSpeed(book.id).cpm }
    val under = statusText(book)?.let(::listOf) ?: listOfNotNull(chapter, left?.let { "${formatMinutes(it)} left" })
    Column(Modifier.padding(top = 4.dp)) {
        Row(Modifier.zIndex(1f).fillMaxWidth().padding(horizontal = WALL), verticalAlignment = Alignment.Bottom, horizontalArrangement = Arrangement.spacedBy(18.dp)) {
            BookFacing(book, COVER_BIG, c, reading = true, first = true)
            Column(Modifier.weight(1f).padding(bottom = 16.dp)) {
                Text(book.title, color = c.text, fontSize = 22.sp, lineHeight = 27.sp, fontWeight = FontWeight.Bold, maxLines = 2, overflow = TextOverflow.Ellipsis)
                if (book.author.isNotEmpty()) Text(book.author, color = c.secondary, fontSize = 15.sp, maxLines = 1, overflow = TextOverflow.Ellipsis)
                Column(Modifier.padding(top = 8.dp, bottom = 12.dp)) {
                    for (line in under) Text(line, color = c.secondary, fontSize = 15.sp, lineHeight = 21.sp, maxLines = 1, overflow = TextOverflow.Ellipsis)
                }
                Tap({ openBook(book) }, Modifier.widthIn(max = 320.dp).fillMaxWidth().heightIn(min = 50.dp).background(c.accent, CircleShape).padding(horizontal = 12.dp), label = "Continue ${book.title}") {
                    Text("Continue", color = c.accentText, fontSize = 17.sp, fontWeight = FontWeight.Bold, maxLines = 1)
                }
            }
        }
        Board(c)
    }
}

fun LazyListScope.bookList(books: List<BookEntry>, nothing: String, c: AppColors) {
    if (books.isEmpty()) {
        item(key = "nothing") {
            Box(Modifier.fillMaxWidth().heightIn(min = 260.dp).padding(40.dp), contentAlignment = Alignment.Center) {
                Text(nothing, color = c.secondary, fontSize = 17.sp, textAlign = TextAlign.Center)
            }
        }
    }
    itemsIndexed(books, key = { _, b -> b.id }) { i, b ->
        Column {
            ListRow(b, c)
            if (i < books.size - 1) Rule(c, Modifier.padding(start = WALL + 64.dp))
        }
    }
}

/** One shelf's books, as a list. */
@Composable
fun ShelfScreen(filter: Filter) {
    val c = appColors()
    val lib = PhyllaApp.get().lib
    val books = rememberStore(lib.library) { lib.books() }
    val shelves = rememberStore(lib.collections) { lib.collections.get() }
    val col = (filter as? Filter.InCollection)?.let { f -> shelves.collections.firstOrNull { it.id == f.id } }
    val name = col?.name ?: when (filter) {
        Filter.Finished -> "Finished"
        Filter.Unread -> "Not started"
        else -> "Reading"
    }
    val column = columnPadding()
    val bottom = WindowInsets.navigationBars.asPaddingValues().calculateBottomPadding()
    Column(Modifier.fillMaxSize().background(c.bg)) {
        ScreenBar(name) {
            if (col != null) HeaderButton("ellipsis-horizontal", c.text, "More", { collectionMenu(col.id, col.name) { if (Nav.top == Route.Shelf(filter)) Nav.back() } })
        }
        LazyColumn(Modifier.fillMaxSize(), contentPadding = PaddingValues(start = column.left, end = column.right, bottom = bottom + 40.dp)) {
            bookList(
                sortBooks(books.filter { matches(it, filter) }, shelves.sort),
                if (col == null) "No books here yet." else "No books here yet. Hold a book in your library, then Put on a shelf.", c,
            )
        }
    }
}

/** An empty library: a free book to start with, or the person's own. */
@Composable
private fun Welcome(c: AppColors, onAdd: () -> Unit) {
    val start = rememberCatalog()?.shelves?.firstOrNull()?.books.orEmpty()
    Column(Modifier.fillMaxWidth().padding(top = 26.dp)) {
        Text("What will you read first?", color = c.text, fontSize = 30.sp, lineHeight = 36.sp, fontWeight = FontWeight.Bold, modifier = Modifier.padding(horizontal = WALL).semantics { heading() })
        Text("Start one of these free classics, or add your own.", color = c.secondary, fontSize = 17.sp, lineHeight = 24.sp, modifier = Modifier.padding(start = WALL, end = WALL, top = 10.dp, bottom = 30.dp))
        FreeShelf(start, c, 122.dp)
        Column(Modifier.padding(start = WALL, end = WALL, top = 28.dp).widthIn(max = COLUMN_WIDTH), verticalArrangement = Arrangement.spacedBy(12.dp)) {
            BigChoice("globe-outline", "Browse free books", "Classics, ready to read", c) { FreeBooks.browse() }
            BigChoice("folder-open-outline", "Add from this phone", "EPUB, FB2, MOBI, AZW3 or TXT", c, onAdd)
        }
    }
}

@Composable
private fun BigChoice(icon: String, label: String, under: String, c: AppColors, onClick: () -> Unit) {
    Row(
        Modifier.fillMaxWidth().tap(onClick, Feedback.CARD).background(c.card, RoundedCornerShape(24.dp)).heightIn(min = 84.dp).padding(horizontal = 20.dp, vertical = 14.dp),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(18.dp),
    ) {
        Icon(icon, 27.dp, c.text)
        Column(verticalArrangement = Arrangement.spacedBy(2.dp)) {
            Text(label, color = c.text, fontSize = 17.sp, fontWeight = FontWeight.SemiBold)
            Text(under, color = c.secondary, fontSize = 15.sp)
        }
    }
}

// Free books: shelves to browse, a search over the whole catalog, and a sheet
// for the book tapped, with "Read now".
package com.aydinnasibli.phylla.catalog

import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.asPaddingValues
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.imePadding
import androidx.compose.foundation.layout.navigationBars
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.key
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.produceState
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.input.nestedscroll.nestedScroll
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalFocusManager
import androidx.compose.ui.semantics.clearAndSetSemantics
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.aydinnasibli.phylla.PhyllaApp
import com.aydinnasibli.phylla.core.library.Catalog
import com.aydinnasibli.phylla.core.library.CatalogBook
import com.aydinnasibli.phylla.library.CoverBox
import com.aydinnasibli.phylla.library.rememberKeyboardDismiss
import com.aydinnasibli.phylla.nav.Nav
import com.aydinnasibli.phylla.ui.AppColors
import com.aydinnasibli.phylla.ui.Feedback
import com.aydinnasibli.phylla.ui.ProgressBar
import com.aydinnasibli.phylla.ui.ScreenBar
import com.aydinnasibli.phylla.ui.SearchPill
import com.aydinnasibli.phylla.ui.Sheet
import com.aydinnasibli.phylla.ui.SheetColors
import com.aydinnasibli.phylla.ui.Shelf
import com.aydinnasibli.phylla.ui.ShelfTitle
import com.aydinnasibli.phylla.ui.Tap
import com.aydinnasibli.phylla.ui.WALL
import com.aydinnasibli.phylla.ui.appColors
import com.aydinnasibli.phylla.ui.columnPadding
import com.aydinnasibli.phylla.ui.rememberStore
import com.aydinnasibli.phylla.ui.tap
import java.util.Locale
import kotlin.math.min
import kotlin.math.roundToInt
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.cancel
import kotlinx.coroutines.delay
import kotlinx.coroutines.withContext

@Composable
fun rememberCatalog(): Catalog? {
    val context = LocalContext.current
    val catalog by produceState<Catalog?>(null) { value = FreeBooks.catalog(context) }
    return catalog
}

@Composable
fun FreeCover(book: CatalogBook, width: Dp) {
    val context = LocalContext.current
    var image by remember(book.id) { mutableStateOf(FreeBooks.cachedCover(book.id)) }
    LaunchedEffect(book.id) { if (image == null) image = FreeBooks.cover(context, book) }
    CoverBox(key = book.id.toString(), title = book.title, author = book.author, width = width) {
        image?.let { Image(it.asImageBitmap(), null, Modifier.fillMaxSize(), contentScale = ContentScale.Crop) }
    }
}

/** Free books cover out on a shelf, to scroll sideways. */
@Composable
fun FreeShelf(books: List<CatalogBook>, c: AppColors, width: Dp = 108.dp) {
    Shelf(c, height = width * 1.5f, spacing = 8.dp) {
        items(books, key = { it.id }) { b ->
            Box(Modifier.tap({ FreeBooks.picked = b }, Feedback.CARD).clearAndSetSemantics { contentDescription = "${b.title}, ${b.author}" }) { FreeCover(b, width) }
        }
    }
}

@Composable
fun CatalogScreen() {
    val c = appColors()
    val catalog = rememberCatalog()
    var query by rememberSaveable { mutableStateOf("") }
    val results by produceState<List<CatalogBook>?>(null, catalog, query) {
        val q = query.trim()
        if (catalog == null || q.length < 2) {
            value = null
            return@produceState
        }
        delay(120) // typing goes on
        value = withContext(Dispatchers.Default) { catalog.search(q) }
    }
    val focus = LocalFocusManager.current
    val dismiss = rememberKeyboardDismiss()
    val column = columnPadding()
    val bottom = WindowInsets.navigationBars.asPaddingValues().calculateBottomPadding()
    Box(Modifier.fillMaxSize().background(c.bg)) {
        Column(Modifier.fillMaxSize().imePadding()) {
            ScreenBar("Free books")
            SearchPill("Search title or author", query, { query = it }, c, Modifier.padding(start = WALL + column.left, end = WALL + column.right, top = 6.dp, bottom = 10.dp).fillMaxWidth())
            val found = results
            if (catalog == null) {
                Box(Modifier.fillMaxSize(), contentAlignment = Alignment.Center) { CircularProgressIndicator(color = c.secondary) }
            } else if (found != null) {
                LazyColumn(Modifier.fillMaxSize().nestedScroll(dismiss), contentPadding = PaddingValues(start = column.left, end = column.right, bottom = bottom + 40.dp)) {
                    if (found.isEmpty()) {
                        item { Text("No free book matches. Newer books usually aren’t free to share.", color = c.secondary, fontSize = 17.sp, textAlign = TextAlign.Center, modifier = Modifier.fillMaxWidth().padding(40.dp)) }
                    }
                    items(found, key = { it.id }) { b -> ResultRow(b, c) { focus.clearFocus(); FreeBooks.picked = b } }
                }
            } else {
                LazyColumn(Modifier.fillMaxSize().nestedScroll(dismiss), contentPadding = PaddingValues(bottom = bottom + 40.dp)) {
                    items(catalog.shelves, key = { it.name }) { s ->
                        ShelfTitle(s.name, c, Modifier.padding(start = WALL, end = WALL, top = 22.dp, bottom = 16.dp))
                        FreeShelf(s.books, c)
                    }
                    item {
                        Text(
                            "Tap a book to add it. They come from Project Gutenberg, free in the United States because their copyright has run out. Elsewhere the rules can differ.",
                            color = c.secondary, fontSize = 15.sp, lineHeight = 21.sp, modifier = Modifier.padding(start = WALL, end = WALL, top = 24.dp),
                        )
                    }
                }
            }
        }
    }
}

@Composable
private fun ResultRow(b: CatalogBook, c: AppColors, onClick: () -> Unit) {
    val lang = languageOf(b)
    Row(
        Modifier.fillMaxWidth().tap(onClick, Feedback.DIM).padding(horizontal = WALL, vertical = 10.dp),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(14.dp),
    ) {
        FreeCover(b, 44.dp)
        Column(Modifier.weight(1f)) {
            Text(b.title, color = c.text, fontSize = 18.sp, fontWeight = FontWeight.SemiBold, maxLines = 2, overflow = TextOverflow.Ellipsis)
            Text(listOfNotNull(b.author, lang).joinToString(", "), color = c.secondary, fontSize = 16.sp, maxLines = 1, overflow = TextOverflow.Ellipsis)
        }
    }
}

/** The language of a book that isn't in English. */
private fun languageOf(b: CatalogBook): String? = if (b.lang == "en") null else Locale.forLanguageTag(b.lang).getDisplayLanguage(Locale.ENGLISH)

/** The book tapped: get it and read, or keep it for later. Mounted at the app root. */
@Composable
fun FreeBookSheet(book: CatalogBook?, onClose: () -> Unit) {
    val c = appColors()
    val lib = PhyllaApp.get().lib
    val books = rememberStore(lib.library) { lib.books() }
    // Kept while the sheet slides away.
    var last by remember { mutableStateOf(book) }
    if (book != null) last = book
    Sheet(book != null, onClose, SheetColors(c.elevated, c.text, c.border)) {
        val b = last ?: return@Sheet
        val mine = FreeBooks.onShelf(books, b)
        val got = FreeBooks.progress[b.id]
        Column(Modifier.padding(horizontal = 20.dp, vertical = 10.dp), verticalArrangement = Arrangement.spacedBy(18.dp)) {
            Row(horizontalArrangement = Arrangement.spacedBy(16.dp)) {
                FreeCover(b, 96.dp)
                Column(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(4.dp)) {
                    Text(b.title, color = c.text, fontSize = 24.sp, fontWeight = FontWeight.Bold, maxLines = 4, overflow = TextOverflow.Ellipsis)
                    Text(b.author, color = c.secondary, fontSize = 17.sp)
                    languageOf(b)?.let { Text("In $it", color = c.secondary, fontSize = 15.sp) }
                    Text("Free, from Project Gutenberg", color = c.secondary, fontSize = 15.sp)
                }
            }
            if (got != null) {
                Column(verticalArrangement = Arrangement.spacedBy(10.dp)) {
                    ProgressBar(got, c.text, c.border, height = 5.dp)
                    Row(verticalAlignment = Alignment.CenterVertically) {
                        Text(if (got > 0) "Getting the book… ${(got * 100).roundToInt()}%" else "Getting the book…", color = c.secondary, fontSize = 14.sp, modifier = Modifier.weight(1f))
                        Tap({ FreeBooks.cancel(b.id) }, Modifier.heightIn(min = 44.dp).padding(horizontal = 8.dp)) { Text("Cancel", color = c.text, fontSize = 16.sp, fontWeight = FontWeight.SemiBold) }
                    }
                }
            } else {
                Row(horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                    if (mine != null) {
                        SheetButton("Open", c.accent, c.accentText, Modifier.weight(1f)) {
                            onClose()
                            Nav.openReader(mine.id)
                        }
                    } else {
                        SheetButton("Add to library", c.chip, c.text, Modifier.weight(1f)) { FreeBooks.add(b, open = false) }
                        SheetButton("Read now", c.accent, c.accentText, Modifier.weight(1f)) { FreeBooks.add(b, open = true) }
                    }
                }
            }
        }
    }
}

@Composable
private fun SheetButton(label: String, bg: androidx.compose.ui.graphics.Color, fg: androidx.compose.ui.graphics.Color, modifier: Modifier, onClick: () -> Unit) {
    Tap(onClick, modifier.background(bg, CircleShape).heightIn(min = 52.dp).padding(horizontal = 12.dp)) {
        Text(label, color = fg, fontSize = 18.sp, fontWeight = FontWeight.Bold)
    }
}

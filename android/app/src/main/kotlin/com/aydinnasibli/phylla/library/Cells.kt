// The library's books as they're drawn: spine out, cover out and as a list's
// row, and the list's filter chips.
package com.aydinnasibli.phylla.library

import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.combinedClickable
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.interaction.collectIsPressedAsState
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.remember
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.alpha
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalView
import androidx.compose.ui.semantics.clearAndSetSemantics
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.onClick
import androidx.compose.ui.semantics.onLongClick
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.aydinnasibli.phylla.PhyllaApp
import com.aydinnasibli.phylla.core.library.BookCollection
import com.aydinnasibli.phylla.core.library.BookEntry
import com.aydinnasibli.phylla.core.library.BookStatus
import com.aydinnasibli.phylla.core.library.Filter
import com.aydinnasibli.phylla.core.library.isFinished
import com.aydinnasibli.phylla.core.library.spineHeight
import com.aydinnasibli.phylla.core.reader.formatBytes
import com.aydinnasibli.phylla.core.social.Reading
import com.aydinnasibli.phylla.nav.Nav
import com.aydinnasibli.phylla.nav.Route
import com.aydinnasibli.phylla.platform.Haptics
import com.aydinnasibli.phylla.ui.AppColors
import com.aydinnasibli.phylla.ui.COVER_BIG
import com.aydinnasibli.phylla.ui.COVER_SMALL
import com.aydinnasibli.phylla.ui.Chip
import com.aydinnasibli.phylla.ui.Feedback
import com.aydinnasibli.phylla.ui.Icon
import com.aydinnasibli.phylla.ui.Ribbon
import com.aydinnasibli.phylla.ui.Spine
import com.aydinnasibli.phylla.ui.Tap
import com.aydinnasibli.phylla.ui.WALL
import com.aydinnasibli.phylla.ui.rememberStore
import com.aydinnasibli.phylla.ui.tap
import kotlin.math.roundToInt

@Composable
private fun preparing(b: BookEntry): Int {
    val store = PhyllaApp.get().lib.library
    return (rememberStore(store.liveStore, b.id) { store.live(b.id)?.progress ?: 0.0 } * 100).roundToInt()
}

/** "Preparing 40%" while converting (live, so only this cell redraws), or the failure. */
@Composable
private fun statusText(b: BookEntry): String? {
    if (b.status == BookStatus.PROCESSING) return "Preparing ${preparing(b)}%"
    return if (b.status == BookStatus.ERROR) "Failed to open" else null
}

private fun pct(b: BookEntry) = ((b.percent ?: 0.0) * 100).roundToInt()

/** How far it's been read, as the list says it. */
private fun readText(b: BookEntry): String = when {
    isFinished(b) -> "Finished"
    (b.percent ?: 0.0) > 0 -> "${pct(b)}% read"
    else -> "New"
}

/** What a screen reader says for a book: what the cell shows, once. */
fun bookLabel(b: BookEntry, status: String?, more: List<String> = emptyList()): String =
    (listOf(b.title, b.author, status ?: readText(b)) + more).filter { it.isNotEmpty() }.joinToString(", ")

/** Long press opens the book's menu, with a tick. */
@Composable
private fun bookMenuAction(b: BookEntry): () -> Unit {
    val view = LocalView.current
    return {
        Haptics.select(view)
        bookMenu(b)
    }
}

/** A book standing with the others, spine out: a tap opens its page. */
@Composable
fun BookSpine(book: BookEntry, c: AppColors) {
    val status = statusText(book)
    val error = book.status == BookStatus.ERROR
    val label = bookLabel(book, status)
    val width = ShelfFacts.width(book).let { if (status == null) it else maxOf(it, 44.dp) }
    Box(
        Modifier
            .tap({ if (error) openBook(book) else Nav.pushOnce(Route.Book(book.id)) }, Feedback.CARD, onLongClick = bookMenuAction(book))
            .clearAndSetSemantics { contentDescription = label },
        contentAlignment = Alignment.Center,
    ) {
        Spine(book.title, width, spineHeight(book.id).dp, ShelfFacts.color(book), Modifier.alpha(if (status == null) 1f else 0.55f))
        if (status != null) {
            Box(Modifier.size(38.dp, 26.dp).background(if (error) c.danger else c.text, CircleShape), contentAlignment = Alignment.Center) {
                Text(if (error) "!" else "${preparing(book)}%", color = if (error) c.dangerText else c.bg, fontSize = if (error) 15.sp else 12.sp, fontWeight = FontWeight.Bold)
            }
        }
    }
}

/** A book being read, cover out: a tap reads on. */
@Composable
fun BookFacing(book: BookEntry, first: Boolean, c: AppColors) {
    val status = statusText(book)
    val label = bookLabel(book, status)
    Box(
        Modifier
            .tap({ openBook(book) }, Feedback.CARD, onLongClick = bookMenuAction(book))
            .clearAndSetSemantics { contentDescription = label },
    ) {
        Cover(book, if (first) COVER_BIG else COVER_SMALL)
        Ribbon(book.percent ?: 0.0, c, first)
        if (status != null) {
            val error = book.status == BookStatus.ERROR
            Text(
                status, color = if (error) c.dangerText else c.bg, fontSize = 13.sp, fontWeight = FontWeight.SemiBold,
                modifier = Modifier.align(Alignment.TopCenter).padding(top = 10.dp).background(if (error) c.danger else c.text, CircleShape).padding(horizontal = 10.dp, vertical = 5.dp),
            )
        }
    }
}

@Composable
fun ListRow(book: BookEntry, c: AppColors) {
    val status = statusText(book)
    val format = book.format?.code?.uppercase() ?: ""
    val size = formatBytes(book.size)
    val source = remember { MutableInteractionSource() }
    val pressed by source.collectIsPressedAsState()
    val label = bookLabel(book, status, listOf(format, size))
    val menu = bookMenuAction(book)
    Row(
        Modifier
            .fillMaxWidth()
            .background(if (pressed) c.chip else Color.Transparent)
            .combinedClickable(source, null, onLongClick = menu) { openBook(book) }
            .clearAndSetSemantics {
                contentDescription = label
                onClick { openBook(book); true }
                onLongClick { menu(); true }
            }
            .padding(horizontal = WALL, vertical = 10.dp),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(14.dp),
    ) {
        Cover(book, 50.dp)
        Column(Modifier.weight(1f)) {
            Text(book.title, color = c.text, fontSize = 18.sp, fontWeight = FontWeight.SemiBold, maxLines = 2, overflow = TextOverflow.Ellipsis)
            if (book.author.isNotEmpty()) Text(book.author, color = c.secondary, fontSize = 16.sp, maxLines = 1, overflow = TextOverflow.Ellipsis)
            Text(
                "${status ?: readText(book)}, $format $size",
                color = if (status != null && book.status == BookStatus.ERROR) c.danger else c.secondary,
                fontSize = 14.sp,
                modifier = Modifier.padding(top = 4.dp),
            )
        }
        Icon("chevron-forward", 18.dp, c.secondary)
    }
}

/** Which books the list shows: all of them, being read, not started, finished, or a shelf's. */
@Composable
fun FilterChips(c: AppColors, filter: Filter, collections: List<BookCollection>, onFilter: (Filter) -> Unit) {
    val view = LocalView.current
    Row(
        Modifier.horizontalScroll(rememberScrollState()).padding(start = WALL, end = WALL, bottom = 6.dp),
        horizontalArrangement = Arrangement.spacedBy(8.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        for ((name, f) in listOf("All" to Filter.All, "Reading" to Filter.Reading, "Not started" to Filter.Unread, "Finished" to Filter.Finished)) {
            Chip(name, f == filter, c) { onFilter(f) }
        }
        for (col in collections) {
            val f = Filter.InCollection(col.id)
            Chip(
                col.name, f == filter, c,
                onLongClick = {
                    Haptics.select(view)
                    collectionMenu(col.id, col.name) { if (f == filter) onFilter(Filter.All) }
                },
            ) { onFilter(f) }
        }
        Tap({ newCollection() }, Modifier.height(44.dp).padding(vertical = 2.dp).width(46.dp).border(2.dp, c.text, CircleShape), label = "New shelf") { Icon("add", 20.dp, c.text) }
    }
}

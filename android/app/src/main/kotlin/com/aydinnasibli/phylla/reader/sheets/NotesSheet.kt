// Everything kept in the open book, in the book's order, with where the reader
// is among it.
package com.aydinnasibli.phylla.reader.sheets

import androidx.compose.foundation.background
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.IntrinsicSize
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.itemsIndexed
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.semantics.clearAndSetSemantics
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.aydinnasibli.phylla.core.engine.Position
import com.aydinnasibli.phylla.core.library.Annotations
import com.aydinnasibli.phylla.core.library.Kept
import com.aydinnasibli.phylla.core.library.KeptFilter
import com.aydinnasibli.phylla.core.library.hasNote
import com.aydinnasibli.phylla.core.library.keptBefore
import com.aydinnasibli.phylla.core.library.keptCount
import com.aydinnasibli.phylla.core.library.keptIn
import com.aydinnasibli.phylla.core.library.title
import com.aydinnasibli.phylla.core.reader.BookData
import com.aydinnasibli.phylla.core.reader.keptFractions
import com.aydinnasibli.phylla.notes.keptLabel
import com.aydinnasibli.phylla.notes.keptMenu
import com.aydinnasibli.phylla.ui.AppColors
import com.aydinnasibli.phylla.ui.Chip
import com.aydinnasibli.phylla.ui.Feedback
import com.aydinnasibli.phylla.ui.HAIRLINE
import com.aydinnasibli.phylla.ui.Icon
import com.aydinnasibli.phylla.ui.QuoteFont
import com.aydinnasibli.phylla.ui.RIBBON_RED
import com.aydinnasibli.phylla.ui.RibbonShape
import com.aydinnasibli.phylla.ui.Sheet
import com.aydinnasibli.phylla.ui.SheetColors
import com.aydinnasibli.phylla.ui.Tap
import com.aydinnasibli.phylla.ui.highlightComposeColor
import com.aydinnasibli.phylla.ui.tap
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext

/** How far into the book each thing kept is: near enough at once, exact soon after `needed`. */
@Composable
fun rememberFractions(book: BookData, kept: List<Kept>, version: Int, needed: Boolean): Map<String, Double> {
    val rough = remember(book, kept, version) { keptFractions(book, kept, load = false) }
    var exact by remember(book, kept, version) { mutableStateOf<Map<String, Double>?>(null) }
    LaunchedEffect(book, kept, version, needed) {
        if (needed && exact == null) exact = withContext(Dispatchers.IO) { keptFractions(book, kept, load = true) }
    }
    return exact ?: rough
}

@Composable
fun NotesSheet(
    visible: Boolean, onClose: () -> Unit, c: AppColors, book: BookData, ann: Annotations, pos: Position,
    /** "page 9" or "3%", for a place. */
    placeOf: (Kept) -> String,
    here: String,
    onGo: (Kept) -> Unit,
) {
    val context = LocalContext.current
    var filter by remember { mutableStateOf(KeptFilter.ALL) }
    val list = remember(ann, filter) { keptIn(ann, filter) }
    val count = remember(ann) { keptCount(ann) }
    val before = keptBefore(list, pos)
    Sheet(visible, onClose, SheetColors(c.card, c.text, c.border), title = "Notes in this book", height = 0.85f, right = {
        Tap(onClose, Modifier.size(44.dp), label = "Close") { Icon("close", 22.dp, c.text) }
    }) {
        Row(Modifier.horizontalScroll(rememberScrollState()).padding(start = 20.dp, end = 20.dp, bottom = 6.dp), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            for (f in KeptFilter.entries) Chip("${f.label} ${count.of(f)}", filter == f, c) { filter = f }
        }
        if (list.isEmpty()) {
            Text(
                when (filter) {
                    KeptFilter.ALL -> "Nothing here yet. Highlight something, or tap Bookmark to keep a page."
                    KeptFilter.NOTES -> "No notes yet. Tap a highlight on the page to write one."
                    KeptFilter.BOOKMARKS -> "No bookmarks yet. Tap Bookmark in the menu to keep a page."
                },
                color = c.secondary, fontSize = 17.sp, lineHeight = 23.sp, modifier = Modifier.padding(horizontal = 20.dp, vertical = 24.dp),
            )
            return@Sheet
        }
        val state = rememberLazyListState()
        // Opened where the reader is.
        LaunchedEffect(visible, filter) { if (visible) state.scrollToItem(maxOf(0, before - 2)) }
        LazyColumn(Modifier.weight(1f), state = state) {
            itemsIndexed(list, key = { _, k -> k.id }) { i, k ->
                if (i == before) HereLine(here, c)
                val where = listOfNotNull((k.chapter ?: book.chapterAt(k.pos.b)?.t)?.takeIf { it.isNotEmpty() }, placeOf(k)).joinToString(", ")
                KeptRow(k, where, c, { onGo(k) }) { keptMenu(context, book.id, k) { onGo(k) } }
                if (i == list.size - 1 && before == list.size) HereLine(here, c)
            }
        }
    }
}

@Composable
private fun HereLine(text: String, c: AppColors) {
    Row(Modifier.fillMaxWidth().padding(horizontal = 20.dp, vertical = 14.dp), verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(10.dp)) {
        Box(Modifier.weight(1f).height(2.dp).background(c.accent))
        Text("You are here, $text", color = c.accent, fontSize = 14.sp, fontWeight = FontWeight.SemiBold)
        Box(Modifier.weight(1f).height(2.dp).background(c.accent))
    }
}

@Composable
private fun KeptRow(k: Kept, where: String, c: AppColors, onOpen: () -> Unit, onMenu: () -> Unit) {
    val (own, quote) = when (k) {
        is Kept.Passage -> k.h.note?.takeIf { hasNote(k.h) } to k.h.text
        is Kept.Page -> k.bm.title to k.bm.snippet.ifEmpty { "…" }
    }
    Column {
        Row(Modifier.fillMaxWidth().padding(start = 20.dp, end = 6.dp), verticalAlignment = Alignment.CenterVertically) {
            Row(
                Modifier.weight(1f).height(IntrinsicSize.Min).tap(onOpen, Feedback.CARD, onLongClick = onMenu).clearAndSetSemantics { contentDescription = keptLabel(k, where) }.padding(vertical = 13.dp),
                horizontalArrangement = Arrangement.spacedBy(12.dp),
            ) {
                Box(Modifier.width(16.dp).fillMaxHeight(), contentAlignment = Alignment.TopCenter) {
                    if (k is Kept.Passage) Box(Modifier.width(5.dp).fillMaxHeight().background(highlightComposeColor(k.h.color, c.dark), RoundedCornerShape(3.dp)))
                    else Box(Modifier.padding(top = 2.dp).size(16.dp, 24.dp).background(RIBBON_RED, RibbonShape))
                }
                Column(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(4.dp)) {
                    if (own != null) Text(own, color = c.text, fontSize = 18.sp, lineHeight = 23.sp, fontWeight = FontWeight.SemiBold, maxLines = 6, overflow = TextOverflow.Ellipsis)
                    Text(quote, color = if (own != null) c.secondary else c.text, fontFamily = QuoteFont, fontSize = 15.sp, lineHeight = 21.sp, maxLines = if (own != null) 2 else 4, overflow = TextOverflow.Ellipsis)
                    Text(where, color = c.secondary, fontSize = 13.sp, maxLines = 1, overflow = TextOverflow.Ellipsis)
                }
            }
            Tap(onMenu, Modifier.size(44.dp), label = "More") { Icon("ellipsis-horizontal", 18.dp, c.secondary) }
        }
        Box(Modifier.padding(horizontal = 20.dp).fillMaxWidth().height(HAIRLINE).background(c.border))
    }
}

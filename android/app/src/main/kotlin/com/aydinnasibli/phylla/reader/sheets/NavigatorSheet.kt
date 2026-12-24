// The navigator: contents, bookmarks and highlights of the open book.
package com.aydinnasibli.phylla.reader.sheets

import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ColumnScope
import androidx.compose.foundation.layout.IntrinsicSize
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.gestures.scrollBy
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.itemsIndexed
import androidx.compose.foundation.lazy.rememberLazyListState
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
import androidx.compose.ui.text.font.FontStyle
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.aydinnasibli.phylla.PhyllaApp
import com.aydinnasibli.phylla.core.engine.Position
import com.aydinnasibli.phylla.core.library.Bookmark
import com.aydinnasibli.phylla.core.library.Highlight
import com.aydinnasibli.phylla.core.library.Theme
import com.aydinnasibli.phylla.core.reader.BookData
import com.aydinnasibli.phylla.core.reader.hasNote
import com.aydinnasibli.phylla.ui.AlertButton
import com.aydinnasibli.phylla.ui.Alerts
import com.aydinnasibli.phylla.ui.ButtonStyle
import com.aydinnasibli.phylla.ui.Feedback
import com.aydinnasibli.phylla.ui.HAIRLINE
import com.aydinnasibli.phylla.ui.Icon
import com.aydinnasibli.phylla.ui.Sheet
import com.aydinnasibli.phylla.ui.highlightComposeColor
import com.aydinnasibli.phylla.ui.rememberStore
import com.aydinnasibli.phylla.ui.tap
import kotlinx.coroutines.delay
import java.text.DateFormat
import java.util.Date
import kotlin.math.roundToInt

private enum class NavTab(val label: String) { CONTENTS("Contents"), BOOKMARKS("Bookmarks"), HIGHLIGHTS("Highlights") }

/** Contents, bookmarks and highlights. `onGo(pos, mark)`: mark is (s, e) in pos.b, or null. */
@Composable
fun NavigatorSheet(visible: Boolean, onClose: () -> Unit, theme: Theme, book: BookData, currentBlock: Int, onGo: (Position, Pair<Int, Int>?) -> Unit) {
    val t = remember(theme) { ThemeColors(theme) }
    var tab by remember { mutableStateOf(NavTab.CONTENTS) }
    val store = PhyllaApp.get().lib.annotations
    val ann = rememberStore(store, book.id) { store.get(book.id) }
    fun count(k: NavTab) = when (k) {
        NavTab.CONTENTS -> 0
        NavTab.BOOKMARKS -> ann.bookmarks.size
        NavTab.HIGHLIGHTS -> ann.highlights.size
    }
    Sheet(visible = visible, onClose = onClose, colors = sheetColors(t), height = 0.8f) {
        Segmented(
            value = tab,
            options = NavTab.entries,
            onPick = { tab = it },
            track = t.bg,
            thumb = t.chrome,
            fill = true,
            modifier = Modifier.padding(start = 16.dp, end = 16.dp, bottom = 8.dp),
        ) { k, on ->
            val n = count(k)
            Text(k.label + if (n > 0) " $n" else "", color = t.text, fontSize = 14.sp, fontWeight = if (on) FontWeight.Bold else FontWeight.Medium, maxLines = 1)
        }
        when (tab) {
            NavTab.CONTENTS -> TocList(book, t, currentBlock, visible) { onGo(it, null) }
            NavTab.BOOKMARKS -> AnnotationList(
                items = ann.bookmarks,
                key = Bookmark::id,
                t = t,
                empty = "No bookmarks yet. Open the menu and tap the bookmark icon to save a page.",
                onPress = { onGo(Position(it.b, it.o), null) },
                onDelete = { store.removeBookmark(book.id, it.id) },
            ) { bm ->
                Icon("bookmark", 18.dp, t.accent, Modifier.padding(top = 2.dp))
                Column(Modifier.weight(1f)) {
                    Text(bm.snippet.ifEmpty { "…" }, color = t.text, fontSize = 15.sp, maxLines = 2, overflow = TextOverflow.Ellipsis)
                    val date = if (bm.createdAt > 0) DateFormat.getDateInstance(DateFormat.SHORT).format(Date(bm.createdAt)) else null
                    Text(
                        listOfNotNull(bm.chapter?.ifEmpty { null }, date).joinToString(" · "),
                        color = t.muted,
                        fontSize = 12.sp,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis,
                        modifier = Modifier.padding(top = 4.dp),
                    )
                }
            }
            NavTab.HIGHLIGHTS -> AnnotationList(
                items = ann.highlights,
                key = Highlight::id,
                t = t,
                empty = "No highlights yet. Open the menu and tap Highlight, then tap or drag over the text.",
                onPress = { onGo(Position(it.b, it.s), null) },
                onDelete = { h -> confirmDeleteHighlight(hasNote(h)) { store.removeHighlight(book.id, h.id) } },
            ) { h ->
                Box(Modifier.width(4.dp).fillMaxHeight().background(highlightComposeColor(h.color, t.dark), RoundedCornerShape(2.dp)))
                Column(Modifier.weight(1f)) {
                    Text(h.text, color = t.text, fontSize = 15.sp, maxLines = 3, overflow = TextOverflow.Ellipsis)
                    if (!h.note.isNullOrEmpty()) {
                        Text(
                            h.note!!,
                            color = t.text.copy(alpha = 0.8f),
                            fontSize = 14.sp,
                            fontStyle = FontStyle.Italic,
                            maxLines = 3,
                            overflow = TextOverflow.Ellipsis,
                            modifier = Modifier.padding(top = 4.dp),
                        )
                    }
                    if (!h.chapter.isNullOrEmpty()) {
                        Text(h.chapter!!, color = t.muted, fontSize = 12.sp, maxLines = 1, overflow = TextOverflow.Ellipsis, modifier = Modifier.padding(top = 4.dp))
                    }
                }
            }
        }
    }
}

internal fun confirmDeleteHighlight(withNote: Boolean, onDelete: () -> Unit) {
    Alerts.alert(
        if (withNote) "Delete highlight and its note?" else "Delete highlight?",
        null,
        listOf(AlertButton("Cancel", ButtonStyle.CANCEL), AlertButton("Delete", ButtonStyle.DESTRUCTIVE, onDelete)),
    )
}

@Composable
private fun ColumnScope.TocList(book: BookData, t: ThemeColors, currentBlock: Int, visible: Boolean, onGo: (Position) -> Unit) {
    val toc = book.toc
    var current = -1
    for (i in toc.indices) {
        if (toc[i].b > currentBlock) break
        current = i
    }
    if (toc.isEmpty()) {
        EmptyText(if (book.complete) "This book has no table of contents." else "The contents will appear when the book has finished preparing.", t)
        return
    }
    val list = rememberLazyListState()
    LaunchedEffect(visible, current) {
        if (visible && current > 3) {
            delay(60)
            list.scrollToItem(current)
            // A little below the top, as the React Native list placed it.
            list.scrollBy(-list.layoutInfo.viewportSize.height * 0.3f)
        }
    }
    LazyColumn(Modifier.weight(1f), state = list) {
        itemsIndexed(toc) { i, item ->
            val on = i == current
            Row(
                Modifier
                    .fillMaxWidth()
                    .height(50.dp)
                    .tap({ onGo(Position(item.b, 0)) }, Feedback.DIM)
                    .padding(start = (20 + minOf(item.l, 4) * 18).dp, end = 20.dp),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(12.dp),
            ) {
                Text(
                    item.t,
                    color = if (on) t.accent else t.text,
                    fontSize = 16.sp,
                    fontWeight = if (on) FontWeight.Bold else FontWeight.Normal,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                    modifier = Modifier.weight(1f),
                )
                val pct = if (book.totalChars > 0) {
                    book.chunks.getOrNull(book.chunkOf(item.b))?.let { "${(it.chars / book.estimatedChars * 100).roundToInt()}%" } ?: ""
                } else {
                    ""
                }
                Text(pct, color = t.muted, fontSize = 13.sp)
            }
        }
    }
}

@Composable
internal fun EmptyText(text: String, t: ThemeColors) {
    Text(
        text,
        color = t.muted,
        fontSize = 15.sp,
        lineHeight = 22.sp,
        textAlign = TextAlign.Center,
        modifier = Modifier.fillMaxWidth().padding(horizontal = 24.dp, vertical = 28.dp),
    )
}

@Composable
private fun <T> ColumnScope.AnnotationList(
    items: List<T>,
    key: (T) -> String,
    t: ThemeColors,
    empty: String,
    onPress: (T) -> Unit,
    onDelete: (T) -> Unit,
    content: @Composable androidx.compose.foundation.layout.RowScope.(T) -> Unit,
) {
    if (items.isEmpty()) {
        EmptyText(empty, t)
        return
    }
    LazyColumn(Modifier.weight(1f)) {
        itemsIndexed(items, key = { _, it -> key(it) }) { i, item ->
            if (i > 0) Box(Modifier.padding(start = 20.dp).fillMaxWidth().height(HAIRLINE).background(t.border))
            Row(
                Modifier
                    .fillMaxWidth()
                    .height(IntrinsicSize.Min)
                    .tap({ onPress(item) }, Feedback.DIM)
                    .padding(horizontal = 20.dp, vertical = 14.dp),
                horizontalArrangement = Arrangement.spacedBy(12.dp),
            ) {
                content(item)
                Box(Modifier.size(28.dp).tap({ onDelete(item) }, label = "Delete"), contentAlignment = Alignment.Center) {
                    Icon("trash-outline", 19.dp, t.muted)
                }
            }
        }
    }
}

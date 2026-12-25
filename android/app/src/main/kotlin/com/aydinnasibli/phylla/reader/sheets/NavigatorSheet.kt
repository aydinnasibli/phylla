// The contents of the open book.
package com.aydinnasibli.phylla.reader.sheets

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.ColumnScope
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.gestures.scrollBy
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.itemsIndexed
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.remember
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.aydinnasibli.phylla.core.engine.Position
import com.aydinnasibli.phylla.core.library.Theme
import com.aydinnasibli.phylla.core.reader.BookData
import com.aydinnasibli.phylla.ui.Feedback
import com.aydinnasibli.phylla.ui.Sheet
import com.aydinnasibli.phylla.ui.tap
import kotlinx.coroutines.delay
import kotlin.math.roundToInt

@Composable
fun NavigatorSheet(visible: Boolean, onClose: () -> Unit, theme: Theme, book: BookData, currentBlock: Int, onGo: (Position) -> Unit) {
    val t = remember(theme) { ThemeColors(theme) }
    Sheet(visible = visible, onClose = onClose, colors = sheetColors(t), title = "Contents", height = 0.8f) {
        TocList(book, t, currentBlock, visible, onGo)
    }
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

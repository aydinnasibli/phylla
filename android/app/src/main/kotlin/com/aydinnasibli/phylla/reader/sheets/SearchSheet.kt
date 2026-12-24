// Search in the open book: hits stream in as the chunks are searched.
package com.aydinnasibli.phylla.reader.sheets

import android.os.Handler
import android.os.Looper
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.itemsIndexed
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.BasicTextField
import androidx.compose.foundation.text.KeyboardActions
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.graphics.SolidColor
import androidx.compose.ui.text.SpanStyle
import androidx.compose.ui.text.buildAnnotatedString
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.text.input.KeyboardCapitalization
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.text.withStyle
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.aydinnasibli.phylla.PhyllaApp
import com.aydinnasibli.phylla.core.engine.Position
import com.aydinnasibli.phylla.core.engine.jsTrim
import com.aydinnasibli.phylla.core.library.Theme
import com.aydinnasibli.phylla.core.reader.BookData
import com.aydinnasibli.phylla.core.reader.MAX_HITS
import com.aydinnasibli.phylla.core.reader.SearchProgress
import com.aydinnasibli.phylla.core.reader.searchBook
import com.aydinnasibli.phylla.ui.Feedback
import com.aydinnasibli.phylla.ui.HAIRLINE
import com.aydinnasibli.phylla.ui.Icon
import com.aydinnasibli.phylla.ui.Sheet
import com.aydinnasibli.phylla.ui.fieldStyle
import com.aydinnasibli.phylla.ui.hexColor
import com.aydinnasibli.phylla.ui.tap
import java.util.concurrent.atomic.AtomicBoolean
import kotlin.math.roundToInt
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch

private val main = Handler(Looper.getMainLooper())

/** Search in the book. `onGo(pos, mark)`: mark is the hit's (s, e) in pos.b. */
@Composable
fun SearchSheet(visible: Boolean, onClose: () -> Unit, theme: Theme, book: BookData, onGo: (Position, Pair<Int, Int>) -> Unit) {
    val t = remember(theme) { ThemeColors(theme) }
    var query by remember { mutableStateOf("") }
    var result by remember { mutableStateOf<SearchProgress?>(null) }
    var running by remember { mutableStateOf<AtomicBoolean?>(null) }
    val cancel = {
        running?.set(true)
        running = null
    }
    val run = run@{ q: String ->
        cancel()
        result = null
        if (jsTrim(q).length < 2) return@run
        result = SearchProgress(emptyList(), 0.0, false)
        val stop = AtomicBoolean(false)
        running = stop
        PhyllaApp.get().scope.launch(Dispatchers.IO) {
            searchBook(book, q, { p -> main.post { if (!stop.get()) result = p } }, { stop.get() })
        }
    }
    DisposableEffect(Unit) { onDispose { cancel() } }
    val hits = result?.hits ?: emptyList()
    val hitBg = remember(theme) { hexColor(theme.accent + "44") }
    Sheet(visible = visible, onClose = onClose, colors = sheetColors(t), height = 0.85f) {
        val focus = remember { FocusRequester() }
        LaunchedEffect(visible) { if (visible) runCatching { focus.requestFocus() } }
        Row(
            Modifier.padding(horizontal = 16.dp).fillMaxWidth().height(44.dp).background(t.bg, RoundedCornerShape(12.dp)).padding(horizontal = 12.dp),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(8.dp),
        ) {
            Icon("search", 18.dp, t.muted)
            BasicTextField(
                value = query,
                onValueChange = { query = it },
                modifier = Modifier.weight(1f).focusRequester(focus),
                singleLine = true,
                textStyle = fieldStyle(t.text, 16.sp),
                cursorBrush = SolidColor(t.accent),
                keyboardOptions = KeyboardOptions(imeAction = ImeAction.Search, autoCorrectEnabled = false, capitalization = KeyboardCapitalization.None),
                keyboardActions = KeyboardActions(onSearch = { run(query) }),
                decorationBox = { inner ->
                    if (query.isEmpty()) Text("Search in book", color = t.muted, fontSize = 16.sp)
                    inner()
                },
            )
            if (query.isNotEmpty()) {
                Box(
                    Modifier.size(28.dp).tap({
                        query = ""
                        cancel()
                        result = null
                    }, label = "Clear"),
                    contentAlignment = Alignment.Center,
                ) { Icon("close-circle", 18.dp, t.muted) }
            }
        }
        result?.let { r ->
            Row(Modifier.padding(horizontal = 20.dp, vertical = 10.dp), verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                if (!r.finished) CircularProgressIndicator(color = t.muted, strokeWidth = 2.dp, modifier = Modifier.size(16.dp))
                val status = when {
                    !r.finished -> "${hits.size} so far · searched ${(r.done * 100).roundToInt()}%"
                    hits.size >= MAX_HITS -> "First $MAX_HITS results"
                    else -> "${hits.size} result${if (hits.size == 1) "" else "s"}"
                }
                Text(status, color = t.muted, fontSize = 13.sp)
            }
        }
        LazyColumn(Modifier.weight(1f)) {
            itemsIndexed(hits, key = { i, h -> "${h.b}:${h.o}:$i" }) { i, h ->
                if (i > 0) Box(Modifier.padding(start = 20.dp).fillMaxWidth().height(HAIRLINE).background(t.border))
                androidx.compose.foundation.layout.Column(
                    Modifier.fillMaxWidth().tap({ onGo(Position(h.b, h.o), h.o to h.o + h.len) }, Feedback.DIM).padding(horizontal = 20.dp, vertical = 12.dp),
                ) {
                    Text(
                        buildAnnotatedString {
                            append(h.before)
                            withStyle(SpanStyle(background = hitBg, fontWeight = FontWeight.Bold)) { append(h.match) }
                            append(h.after)
                        },
                        color = t.text,
                        fontSize = 15.sp,
                        lineHeight = 21.sp,
                        maxLines = 3,
                        overflow = TextOverflow.Ellipsis,
                    )
                    Text(book.chapterAt(h.b)?.t ?: "", color = t.muted, fontSize = 12.sp, modifier = Modifier.padding(top = 4.dp))
                }
            }
        }
    }
}

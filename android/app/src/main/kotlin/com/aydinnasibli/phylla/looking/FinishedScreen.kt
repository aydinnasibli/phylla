// A finished book looked back on: when, how long it took, and the lines and
// notes kept from it.
package com.aydinnasibli.phylla.looking

import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.asPaddingValues
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.navigationBars
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.key
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.semantics.heading
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.aydinnasibli.phylla.PhyllaApp
import com.aydinnasibli.phylla.book.BookScene
import com.aydinnasibli.phylla.cards.Quote
import com.aydinnasibli.phylla.cards.QuoteCards
import com.aydinnasibli.phylla.cards.WideButton
import com.aydinnasibli.phylla.core.reader.formatLongDate
import com.aydinnasibli.phylla.core.reader.formatMinutes
import com.aydinnasibli.phylla.core.library.hasNote
import com.aydinnasibli.phylla.nav.Nav
import com.aydinnasibli.phylla.ui.Feedback
import com.aydinnasibli.phylla.ui.QuoteCard
import com.aydinnasibli.phylla.ui.ScreenBar
import com.aydinnasibli.phylla.ui.WALL
import com.aydinnasibli.phylla.ui.appColors
import com.aydinnasibli.phylla.ui.columnPadding
import com.aydinnasibli.phylla.ui.highlightComposeColor
import com.aydinnasibli.phylla.ui.rememberStore
import com.aydinnasibli.phylla.ui.tap

@Composable
fun FinishedScreen(id: String) {
    val c = appColors()
    val lib = PhyllaApp.get().lib
    val book = rememberStore(lib.library, id) { lib.getBook(id) }
    val lines = rememberStore(lib.annotations, id) { lib.annotations.get(id).highlights.sortedWith(compareBy({ it.b }, { it.s })) }
    val timeMs = rememberStore(lib.stats, id) { lib.stats.bookTimeMs(id) }
    val column = columnPadding(WALL)
    val bottom = WindowInsets.navigationBars.asPaddingValues().calculateBottomPadding()

    Column(Modifier.fillMaxSize().background(c.bg)) {
        ScreenBar("Finished")
        if (book == null) {
            Box(Modifier.fillMaxSize(), contentAlignment = Alignment.Center) { Text("This book is no longer in the library.", color = c.secondary) }
            return@Column
        }
        LazyColumn(Modifier.fillMaxSize(), contentPadding = PaddingValues(top = 8.dp, bottom = bottom + 48.dp)) {
            item(key = "book") { BookScene(book, c) }
            item(key = "top") {
                Column(Modifier.fillMaxWidth().padding(start = column.left, end = column.right)) {
                    Text(book.title, color = c.text, fontSize = 34.sp, lineHeight = 40.sp, fontWeight = FontWeight.Bold, modifier = Modifier.padding(top = 24.dp).semantics { heading() })
                    if (book.author.isNotEmpty()) Text(book.author, color = c.secondary, fontSize = 18.sp, modifier = Modifier.padding(top = 4.dp))
                    book.finishedAt?.let { Text("Finished on ${formatLongDate(it)}", color = c.secondary, fontSize = 17.sp, modifier = Modifier.padding(top = 10.dp)) }
                    Tiles(
                        listOf(
                            "Time read" to if (timeMs >= 30_000) formatMinutes(timeMs / 60_000) else "—",
                            "Highlights" to lines.size.toString(),
                            "Notes" to lines.count(::hasNote).toString(),
                        ),
                        c, Modifier.padding(top = 24.dp),
                    )
                    WideButton("Back to library", c, Modifier.padding(top = 20.dp)) { Nav.home() }
                    if (lines.isNotEmpty()) SmallHeading("Lines you kept", c)
                }
            }
            items(lines, key = { it.id }) { h ->
                QuoteCard(
                    highlightComposeColor(h.color, c.dark), h.text, h.note?.takeIf { hasNote(h) }, h.chapter.orEmpty(), c,
                    Modifier.padding(start = column.left, end = column.right, bottom = 8.dp).tap({ QuoteCards.show(Quote(h.text, book.title, book.author, book.id, h.note)) }, Feedback.CARD),
                )
            }
        }
    }
}

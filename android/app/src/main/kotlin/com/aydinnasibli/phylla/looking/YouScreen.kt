// The person's own tab: how much they've read, the books they finished, and
// the way to a year in review and the settings.
package com.aydinnasibli.phylla.looking

import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalConfiguration
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.aydinnasibli.phylla.PhyllaApp
import com.aydinnasibli.phylla.core.library.Filter
import com.aydinnasibli.phylla.core.library.HistoryRange
import com.aydinnasibli.phylla.core.library.historyBars
import com.aydinnasibli.phylla.core.library.isFinished
import com.aydinnasibli.phylla.core.library.reviewYears
import com.aydinnasibli.phylla.core.library.yearReview
import com.aydinnasibli.phylla.core.reader.formatMinutes
import com.aydinnasibli.phylla.core.reader.plural
import com.aydinnasibli.phylla.library.Cover
import com.aydinnasibli.phylla.nav.Nav
import com.aydinnasibli.phylla.nav.Route
import com.aydinnasibli.phylla.ui.COLUMN_WIDTH
import com.aydinnasibli.phylla.ui.COVER_SMALL
import com.aydinnasibli.phylla.ui.Feedback
import com.aydinnasibli.phylla.ui.HeaderButton
import com.aydinnasibli.phylla.ui.Icon
import com.aydinnasibli.phylla.ui.ScreenHead
import com.aydinnasibli.phylla.ui.Segments
import com.aydinnasibli.phylla.ui.Shelf
import com.aydinnasibli.phylla.ui.ShelfTitle
import com.aydinnasibli.phylla.ui.Tap
import com.aydinnasibli.phylla.ui.WALL
import com.aydinnasibli.phylla.ui.appColors
import com.aydinnasibli.phylla.ui.rememberStore
import com.aydinnasibli.phylla.ui.tap
import java.time.LocalDate
import java.time.format.DateTimeFormatter
import kotlin.math.roundToInt

/** Average characters per word, to show speed as words per minute. */
private const val CHARS_PER_WORD = 6

private val RANGES = listOf(HistoryRange.WEEK to "7 days", HistoryRange.MONTH to "30 days", HistoryRange.YEAR to "12 months")

@Composable
fun YouScreen() {
    val c = appColors()
    val lib = PhyllaApp.get().lib
    val stats = rememberStore(lib.stats) { lib.stats.get() }
    val books = rememberStore(lib.library) { lib.books() }
    var range by rememberSaveable { mutableStateOf(HistoryRange.WEEK) }
    val locale = LocalConfiguration.current.locales[0]
    val today = LocalDate.now()
    val bars = historyBars(stats.days, range, today)
    val rangeMs = bars.sumOf { it.ms }
    val totalMs = stats.books.values.sumOf { it.ms }
    val speed = lib.stats.readingSpeed()
    val wpm = (speed.cpm / CHARS_PER_WORD).roundToInt()
    val span = when (range) {
        HistoryRange.WEEK -> "this week"
        HistoryRange.MONTH -> "in 30 days"
        HistoryRange.YEAR -> "in 12 months"
    }
    Column(Modifier.fillMaxSize().background(c.bg)) {
        ScreenHead("You", c, plainEnd = true) { HeaderButton("settings-outline", c.text, "Settings", { Nav.pushOnce(Route.Settings) }, 23.dp) }
        Column(Modifier.fillMaxSize().verticalScroll(rememberScrollState()).padding(bottom = 32.dp)) {
            Column(Modifier.padding(horizontal = WALL)) {
                Text(if (rangeMs > 0) "${formatMinutes(rangeMs / 60_000)} $span" else "No reading $span", color = c.text, fontSize = 38.sp, lineHeight = 42.sp, fontWeight = FontWeight.Bold)
                Text(
                    "${if (speed.measured) "" else "About "}$wpm words a minute" + if (totalMs > rangeMs) ", ${formatMinutes(totalMs / 60_000)} read in all" else "",
                    color = c.secondary, fontSize = 15.sp, modifier = Modifier.padding(top = 4.dp),
                )
                Segments(RANGES, range, c, Modifier.padding(top = 18.dp, bottom = 20.dp).widthIn(max = COLUMN_WIDTH)) { range = it }
            }
            Bars(
                bars.mapIndexed { i, b ->
                    // The weekday, the month, or the date of every seventh day (today's is one of them).
                    val label = when (range) {
                        HistoryRange.WEEK -> if (b.now) "Today" else DateTimeFormatter.ofPattern("EEEEE", locale).format(b.start)
                        HistoryRange.YEAR -> DateTimeFormatter.ofPattern("LLLLL", locale).format(b.start)
                        HistoryRange.MONTH -> if (i % 7 == 1) dayText(b.start, "dMMM", locale) else ""
                    }
                    Bar(label, b.ms, b.now)
                },
                c, height = 118.dp,
            )
            val thisYear = remember(stats, books, today.year) { yearReview(today.year, stats, books, emptyList()).finished.reversed().mapNotNull { id -> books.firstOrNull { it.id == id } } }
            // Early in a year, or with books finished before dates were kept: all of them.
            val done = thisYear.ifEmpty { books.filter(::isFinished).sortedByDescending { it.finishedAt ?: 0 } }
            if (done.isNotEmpty()) {
                ShelfTitle(
                    if (thisYear.isEmpty()) "Finished" else "Finished in ${today.year}", c,
                    Modifier.padding(top = 18.dp).tap({ Nav.pushOnce(Route.Shelf(Filter.Finished)) }, Feedback.CARD).heightIn(min = 44.dp).padding(horizontal = WALL, vertical = 9.dp),
                    note = plural(done.size, "book", "books"),
                )
                Shelf(c, height = COVER_SMALL * 1.5f, spacing = 10.dp) {
                    items(done, key = { it.id }) { b -> Tap({ Nav.pushOnce(Route.Finished(b.id)) }, feedback = Feedback.CARD, label = "${b.title}, ${b.author}") { Cover(b, COVER_SMALL) } }
                }
            }
            reviewYears(stats, books).firstOrNull()?.let { y ->
                Tap({ Nav.pushOnce(Route.Year(y)) }, Modifier.padding(start = WALL, top = if (done.isEmpty()) 18.dp else 8.dp).heightIn(min = 48.dp)) {
                    Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                        Text("$y in review", color = c.text, fontSize = 17.sp, fontWeight = FontWeight.SemiBold)
                        Icon("chevron-forward", 17.dp, c.text)
                    }
                }
            }
        }
    }
}

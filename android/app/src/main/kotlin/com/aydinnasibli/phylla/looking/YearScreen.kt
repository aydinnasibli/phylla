// A year in review: time read, month by month, and the books finished.
package com.aydinnasibli.phylla.looking

import androidx.compose.foundation.background
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.asPaddingValues
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.navigationBars
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalConfiguration
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.aydinnasibli.phylla.PhyllaApp
import com.aydinnasibli.phylla.cards.CardImages
import com.aydinnasibli.phylla.cards.CardStyle
import com.aydinnasibli.phylla.cards.WideButton
import com.aydinnasibli.phylla.cards.count
import com.aydinnasibli.phylla.cards.shareCard
import com.aydinnasibli.phylla.cards.yearTime
import com.aydinnasibli.phylla.core.library.reviewYears
import com.aydinnasibli.phylla.core.library.yearReview
import com.aydinnasibli.phylla.core.reader.formatMinutes
import com.aydinnasibli.phylla.library.Cover
import com.aydinnasibli.phylla.nav.Nav
import com.aydinnasibli.phylla.nav.Route
import com.aydinnasibli.phylla.platform.Share
import com.aydinnasibli.phylla.ui.AppColors
import com.aydinnasibli.phylla.ui.Chip
import com.aydinnasibli.phylla.ui.Feedback
import com.aydinnasibli.phylla.ui.ScreenBar
import com.aydinnasibli.phylla.ui.Tap
import com.aydinnasibli.phylla.ui.WALL
import com.aydinnasibli.phylla.ui.appColors
import com.aydinnasibli.phylla.ui.columnPadding
import com.aydinnasibli.phylla.ui.rememberStore
import java.text.DateFormat
import java.time.LocalDate
import java.time.Month
import java.time.format.DateTimeFormatter
import java.time.format.TextStyle
import java.util.Locale

/** A date in the phone's own order of day and month ("5 January", "January 5"). */
fun dayText(d: LocalDate, skeleton: String, locale: Locale): String =
    DateTimeFormatter.ofPattern(android.text.format.DateFormat.getBestDateTimePattern(locale, skeleton), locale).format(d)

@OptIn(ExperimentalLayoutApi::class)
@Composable
fun YearScreen(first: Int) {
    val c = appColors()
    val context = LocalContext.current
    val locale = LocalConfiguration.current.locales[0]
    val lib = PhyllaApp.get().lib
    val stats = rememberStore(lib.stats) { lib.stats.get() }
    val books = rememberStore(lib.library) { lib.books() }
    val highlights = rememberStore(lib.annotations, books) { books.flatMap { lib.annotations.get(it.id).highlights } }
    var year by rememberSaveable { mutableIntStateOf(first) }
    val years = remember(stats, books) { reviewYears(stats, books) }
    val r = remember(year, stats, books, highlights) { yearReview(year, stats, books, highlights) }
    val done = r.finished.mapNotNull { id -> books.firstOrNull { it.id == id } }
    val column = columnPadding(WALL)
    val bottom = WindowInsets.navigationBars.asPaddingValues().calculateBottomPadding()

    Column(Modifier.fillMaxSize().background(c.bg)) {
        ScreenBar("$year in review")
        Column(
            Modifier.fillMaxSize().verticalScroll(rememberScrollState()).padding(start = column.left, end = column.right, top = 12.dp, bottom = bottom + 40.dp),
        ) {
            if (years.size > 1) {
                Row(Modifier.horizontalScroll(rememberScrollState()).padding(bottom = 12.dp), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    for (y in years) {
                        Chip(y.toString(), y == year, c) { year = y }
                    }
                }
            }
            Text(if (r.ms > 0) yearTime(r.ms) else "No reading time yet", color = c.text, fontSize = if (r.ms > 0) 40.sp else 26.sp, lineHeight = 46.sp, fontWeight = FontWeight.Bold)
            if (r.ms > 0) {
                Text("of reading on ${count(r.daysRead, "day", "days")}", color = c.secondary, fontSize = 17.sp)
                Bars(
                    r.months.mapIndexed { i, ms -> Bar(Month.of(i + 1).getDisplayName(TextStyle.NARROW_STANDALONE, locale), ms) },
                    c, Modifier.padding(top = 26.dp), side = 0.dp,
                )
            }
            Tiles(
                listOf("Books finished" to done.size.toString(), "Highlights" to r.highlights.toString(), "Notes" to r.notes.toString()),
                c, Modifier.padding(top = 26.dp),
            )
            r.bestDay?.let { Line("Your longest day", "${dayText(it, "dMMMM", locale)}, ${formatMinutes(r.bestDayMs / 60_000)}", c) }
            done.firstOrNull { it.id == r.longest }?.let { b ->
                Line("Most time spent on", "${b.title}, ${formatMinutes((stats.books[b.id]?.ms ?: 0.0) / 60_000)}", c)
            }
            if (done.isNotEmpty()) {
                SmallHeading("Finished", c)
                FlowRow(horizontalArrangement = Arrangement.spacedBy(14.dp), verticalArrangement = Arrangement.spacedBy(16.dp)) {
                    for (b in done) {
                        Tap({ Nav.pushOnce(Route.Finished(b.id)) }, Modifier.width(84.dp), Feedback.CARD, label = b.title) {
                            Column {
                                Cover(b, 84.dp)
                                Text(b.title, color = c.text, fontSize = 14.sp, lineHeight = 17.sp, maxLines = 2, overflow = TextOverflow.Ellipsis, modifier = Modifier.padding(top = 6.dp))
                            }
                        }
                    }
                }
            }
            if (r.ms > 0) {
                WideButton("Share my $year", c, Modifier.padding(top = 30.dp)) {
                    shareCard(context, "My $year in books.png") { CardImages.year(context, r, done.map { it.title }, CardStyle.BLUE) }
                }
            }
        }
    }
}

@Composable
private fun Line(label: String, value: String, c: AppColors) {
    Column(Modifier.padding(top = 10.dp).fillMaxWidth().background(c.card, RoundedCornerShape(16.dp)).padding(14.dp).semantics(mergeDescendants = true) {}) {
        Text(label, color = c.secondary, fontSize = 14.sp)
        Text(value, color = c.text, fontSize = 18.sp, fontWeight = FontWeight.SemiBold, modifier = Modifier.padding(top = 4.dp))
    }
}

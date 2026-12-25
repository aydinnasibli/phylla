// The person's own tab: how much they've read, the way to a year in review,
// their account, backups, updates and the crash log.
package com.aydinnasibli.phylla.looking

import android.net.Uri
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.background
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.Switch
import androidx.compose.material3.SwitchDefaults
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalConfiguration
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.aydinnasibli.phylla.BuildConfig
import com.aydinnasibli.phylla.PhyllaApp
import com.aydinnasibli.phylla.core.library.BookEntry
import com.aydinnasibli.phylla.core.library.Filter
import com.aydinnasibli.phylla.core.library.HistoryRange
import com.aydinnasibli.phylla.core.library.Stats
import com.aydinnasibli.phylla.core.library.historyBars
import com.aydinnasibli.phylla.core.library.isFinished
import com.aydinnasibli.phylla.core.library.reviewYears
import com.aydinnasibli.phylla.core.reader.CHARS_PER_WORD
import com.aydinnasibli.phylla.core.reader.formatMinutes
import com.aydinnasibli.phylla.friends.Friends
import com.aydinnasibli.phylla.friends.account
import com.aydinnasibli.phylla.library.backUp
import com.aydinnasibli.phylla.library.checkForUpdates
import com.aydinnasibli.phylla.library.restoreFromFile
import com.aydinnasibli.phylla.nav.Nav
import com.aydinnasibli.phylla.nav.Route
import com.aydinnasibli.phylla.nav.Tab
import com.aydinnasibli.phylla.ui.Action
import com.aydinnasibli.phylla.ui.Alerts
import com.aydinnasibli.phylla.ui.AppColors
import com.aydinnasibli.phylla.ui.COLUMN_WIDTH
import com.aydinnasibli.phylla.ui.Chip
import com.aydinnasibli.phylla.ui.Dialogs
import com.aydinnasibli.phylla.ui.Rule
import com.aydinnasibli.phylla.ui.RuleRow
import com.aydinnasibli.phylla.ui.ScreenHead
import com.aydinnasibli.phylla.ui.Shelf
import com.aydinnasibli.phylla.ui.WALL
import com.aydinnasibli.phylla.ui.appColors
import com.aydinnasibli.phylla.ui.measure
import com.aydinnasibli.phylla.ui.rememberStore
import com.aydinnasibli.phylla.ui.showCrashLog
import java.time.LocalDate
import java.time.format.DateTimeFormatter
import kotlin.math.max
import kotlin.math.min
import kotlin.math.roundToInt
import kotlinx.coroutines.launch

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
    val todayMs = historyBars(stats.days, HistoryRange.WEEK, today).last().ms
    val speed = lib.stats.readingSpeed()
    val wpm = (speed.cpm / CHARS_PER_WORD).roundToInt()
    val span = when (range) {
        HistoryRange.WEEK -> "this week"
        HistoryRange.MONTH -> "in 30 days"
        HistoryRange.YEAR -> "in 12 months"
    }
    Column(Modifier.fillMaxSize().background(c.bg)) {
        ScreenHead("You", c)
        BoxWithConstraints(Modifier.fillMaxSize()) {
            val screen = maxHeight
            Column(Modifier.fillMaxSize().verticalScroll(rememberScrollState())) {
                Column(Modifier.padding(start = WALL, end = WALL, bottom = 14.dp), verticalArrangement = Arrangement.spacedBy(6.dp)) {
                    Text(if (rangeMs > 0) "${formatMinutes(rangeMs / 60_000)} $span" else "No reading $span", color = c.text, fontSize = 38.sp, lineHeight = 44.sp, fontWeight = FontWeight.Bold)
                    Text("${if (todayMs > 0) formatMinutes(todayMs / 60_000) else "Nothing"} today, ${if (speed.measured) "" else "about "}$wpm words a minute", color = c.secondary, fontSize = 17.sp)
                }
                Row(Modifier.horizontalScroll(rememberScrollState()).padding(start = WALL, end = WALL, bottom = 18.dp), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    for ((r, name) in RANGES) Chip(name, r == range, c) { range = r }
                }
                Bars(
                    bars.mapIndexed { i, b ->
                        // The weekday, the month, or the date of every seventh day.
                        val label = when (range) {
                            HistoryRange.WEEK -> DateTimeFormatter.ofPattern("EEEEE", locale).format(b.start)
                            HistoryRange.YEAR -> DateTimeFormatter.ofPattern("LLLLL", locale).format(b.start)
                            HistoryRange.MONTH -> if (i % 7 == 1) dayText(b.start, "dMMM", locale) else ""
                        }
                        Bar(label, b.ms)
                    },
                    c,
                )
                // White down to the tab bar, however few the rows.
                Box(Modifier.padding(top = 14.dp).fillMaxWidth().heightIn(min = screen - 340.dp).background(c.card), contentAlignment = Alignment.TopCenter) {
                    Rows(stats, books, c)
                }
            }
        }
    }
}

@Composable
private fun Rows(stats: Stats, books: List<BookEntry>, c: AppColors) {
    val context = LocalContext.current
    val app = PhyllaApp.get()
    val crashes = rememberStore(app.lib.crashLog) { app.lib.crashLog.all() }
    val restorePick = rememberLauncherForActivityResult(ActivityResultContracts.OpenDocument()) { uri: Uri? ->
        if (uri != null) restoreFromFile(context, uri)
    }
    val restore = {
        try {
            restorePick.launch(arrayOf("*/*"))
        } catch (_: Exception) {
            Alerts.alert("Couldn’t open the file picker", "Please try again in a moment.")
        }
    }
    val home = Friends.home
    val me = home?.me
    val totalMs = stats.books.values.sumOf { it.ms }
    Column(Modifier.widthIn(max = COLUMN_WIDTH).padding(start = WALL, end = WALL, top = 10.dp, bottom = 32.dp)) {
        RuleRow("book-outline", "Books finished", c, "${books.count(::isFinished)} of ${books.size}", onClick = { Nav.pushOnce(Route.Shelf(Filter.Finished)) })
        if (totalMs > 0) {
            Rule(c)
            RuleRow("time-outline", "All time", c, formatMinutes(totalMs / 60_000))
        }
        reviewYears(stats, books).firstOrNull()?.let { y ->
            Rule(c)
            RuleRow("bookmark-outline", "$y in review", c, onClick = { Nav.pushOnce(Route.Year(y)) })
        }
        if (Friends.on && me != null) {
            val set = { on: Boolean -> Friends.setProfile(me.name, on) }
            Rule(c)
            RuleRow("people-outline", "Share my shelf", c, onClick = { set(!me.sharing) }, more = null) { AppSwitch(me.sharing, c, set) }
        }
        Rule(c)
        RuleRow("folder-open-outline", "Back up and restore", c, onClick = {
            Dialogs.showActions(
                "Back up and restore",
                listOf(
                    Action("Back up highlights & notes", "share-outline") { backUp(context) },
                    Action("Restore a backup…", "arrow-undo-outline", onPress = restore),
                ),
            )
        })
        if (Friends.on) {
            Rule(c)
            RuleRow("person-outline", "Account", c, me?.name ?: "Sign in", onClick = { if (me != null) account(home) else Nav.show(Tab.FRIENDS) })
        }
        if (app.updater.canSelfUpdate) {
            Rule(c)
            RuleRow("cloud-download-outline", "Check for updates", c, "1.0.${app.updater.build}", onClick = ::checkForUpdates)
        }
        if (crashes.isNotEmpty()) {
            Rule(c)
            RuleRow("bug-outline", "Crash log", c, "${crashes.size}", onClick = { showCrashLog(context, crashes) })
        }
        Text(
            "Time counts while a book is open in front of you: breaks, other apps and flipping quickly through pages don’t count. Your speed comes from pages read at a normal pace, and makes the “time left” estimates fit you.",
            color = c.secondary, fontSize = 14.sp, lineHeight = 20.sp, modifier = Modifier.padding(top = 18.dp).widthIn(max = measure(14f)),
        )
        Text("Version ${BuildConfig.VERSION_NAME}", color = c.secondary, fontSize = 13.sp, modifier = Modifier.padding(top = 18.dp))
    }
}

@Composable
fun AppSwitch(on: Boolean, c: AppColors, onChange: (Boolean) -> Unit) {
    Switch(
        on, onChange,
        colors = SwitchDefaults.colors(
            checkedTrackColor = c.switchOn, checkedThumbColor = Color.White, uncheckedTrackColor = c.chip, uncheckedThumbColor = c.secondary, uncheckedBorderColor = c.secondary,
        ),
    )
}

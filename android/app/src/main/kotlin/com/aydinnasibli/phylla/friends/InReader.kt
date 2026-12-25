// Reading together, in the book: friends' highlights and notes drawn on the
// page, a chip when the page has one, and everyone's progress.
package com.aydinnasibli.phylla.friends

import androidx.compose.foundation.border
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.LifecycleEventObserver
import androidx.lifecycle.compose.LocalLifecycleOwner
import androidx.lifecycle.repeatOnLifecycle
import com.aydinnasibli.phylla.PhyllaApp
import com.aydinnasibli.phylla.core.engine.Position
import com.aydinnasibli.phylla.core.library.HighlightColor
import com.aydinnasibli.phylla.core.library.Located
import com.aydinnasibli.phylla.core.library.Theme
import com.aydinnasibli.phylla.core.library.conversionAt
import com.aydinnasibli.phylla.core.library.highlightColor
import com.aydinnasibli.phylla.core.library.isFinished
import com.aydinnasibli.phylla.core.reader.BookData
import com.aydinnasibli.phylla.core.reader.Mark
import com.aydinnasibli.phylla.core.reader.ReadingPlace
import com.aydinnasibli.phylla.core.social.HIGHLIGHT
import com.aydinnasibli.phylla.core.social.REACTION
import com.aydinnasibli.phylla.core.social.Reading
import com.aydinnasibli.phylla.core.social.ReadingNote
import com.aydinnasibli.phylla.core.social.onPage
import com.aydinnasibli.phylla.core.social.placeNotes
import com.aydinnasibli.phylla.core.library.Highlight
import com.aydinnasibli.phylla.core.library.hasNote
import com.aydinnasibli.phylla.core.library.highlightLine
import com.aydinnasibli.phylla.core.reader.web.PageBadge
import com.aydinnasibli.phylla.core.social.Comment
import com.aydinnasibli.phylla.library.coverColor
import com.aydinnasibli.phylla.ui.hex
import com.aydinnasibli.phylla.looking.SmallHeading
import com.aydinnasibli.phylla.ui.Action
import com.aydinnasibli.phylla.ui.AppColors
import com.aydinnasibli.phylla.ui.Dialogs
import com.aydinnasibli.phylla.ui.Sheet
import com.aydinnasibli.phylla.ui.SheetColors
import com.aydinnasibli.phylla.ui.appColors
import com.aydinnasibli.phylla.ui.hexColor
import com.aydinnasibli.phylla.ui.onAccent
import com.aydinnasibli.phylla.ui.rememberStore
import java.io.File
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.delay
import kotlinx.coroutines.withContext

/** A friend's note or highlight, or this person's own note, where it is in this copy of the book. */
data class PlacedNote(val reading: String, val note: ReadingNote, val at: Located)

/** How far this reader is, and has read. */
@Composable
private fun rememberProgress(id: String, book: BookData, place: ReadingPlace): () -> Pair<Double, Double>? {
    val lib = PhyllaApp.get().lib
    // The place read is saved a moment after a page turn: look again then.
    rememberStore(lib.library) { lib.getBook(id)?.position }
    return {
        lib.getBook(id)?.let { e ->
            if (isFinished(e)) {
                1.0 to 1.0
            } else {
                val percent = e.percent ?: 0.0
                // A page only looked at (a jump ahead) isn't read: its notes stay closed.
                val end = place.end.takeIf { e.position == place.pos }
                percent to (if (end != null) book.fraction(end) else percent)
            }
        }
    }
}

/** The open notes of `readings` found in this copy. */
@Composable
fun rememberPlacedNotes(id: String, book: BookData, place: ReadingPlace, dir: File, readings: List<Reading>): List<PlacedNote> {
    val read = rememberProgress(id, book, place)()?.second ?: 0.0
    var places by remember(book) { mutableStateOf(emptyMap<String, Located?>()) }
    val open = readings.flatMap { r -> Friends.passagesOf(r.id).filter { !it.locked }.map { r.id to it } }
    val missing = open.map { it.second }.filter { it.id !in places }
    val manifest = book.manifest
    LaunchedEffect(missing.map { it.id }, manifest) {
        if (manifest == null || missing.isEmpty()) return@LaunchedEffect
        val found = withContext(Dispatchers.IO) { runCatching { placeNotes(conversionAt(dir, manifest), missing) }.getOrNull() } ?: return@LaunchedEffect
        places = places + missing.associate { it.id to found[it.id] }
    }
    val total = manifest?.totalChars ?: 0
    return open.mapNotNull { (r, n) ->
        val at = places[n.id] ?: return@mapNotNull null
        // Another edition may have the passage further on than the friend had it: not before it's read here.
        if (n.by != Friends.meId && total > 0 && at.chars.toDouble() / total > maxOf(read, Friends.reachedIn(r))) null else PlacedNote(r, n, at)
    }
}

/** What a mark on the page stands for, as its id there. */
sealed interface Marked {
    /** One's own highlight. */
    data class Mine(val id: String) : Marked
    /** A friend's highlight, or a note. */
    data class Theirs(val reading: String, val note: String) : Marked

    companion object {
        fun of(id: String): Marked? {
            val parts = id.split(':')
            return if (parts.size == 2 && parts[0] == "m") Mine(parts[1]) else if (parts.size == 3 && parts[0] == "f") Theirs(parts[1], parts[2]) else null
        }
    }
}

/** A highlight of one's own: a line under it and a mark in the margin when something is written on it. `said`: the comments on it. */
fun ownMark(h: Highlight, theme: Theme, said: List<Comment>): Mark {
    val line = highlightLine(h.color, theme.dark)
    val badge = if (said.isNotEmpty()) PageBadge("${said.size}", theme.text, theme.bg) else if (hasNote(h)) PageBadge("", line, theme.bg) else null
    return Mark(h.s, h.e, highlightColor(h.color, theme.dark), "m:${h.id}", if (badge != null) line else null, badge)
}

/** Friends' passages, as drawable marks per block, under the highlights. */
fun marksOf(placed: List<PlacedNote>, theme: Theme): Map<Int, List<Mark>> {
    val out = HashMap<Int, List<Mark>>()
    for (p in placed) {
        val n = p.note
        val highlight = n.kind == HIGHLIGHT
        val hue = HighlightColor.of(n.body) ?: HighlightColor.YELLOW
        // Paler than this reader's own.
        val color = if (highlight) highlightColor(hue, theme.dark) + "99" else theme.accent + "2A"
        val said = n.ref?.let { Friends.commentsOn(p.reading, n.by, it).size } ?: 0
        val name = Friends.nameOf(n.by)
        val badge = when {
            said > 0 -> PageBadge("$said", coverColor(n.by).hex(), "#FFFFFF")
            n.by == Friends.meId -> null
            else -> PageBadge(name.take(name.offsetByCodePoints(0, minOf(1, name.length))).uppercase(), coverColor(n.by).hex(), "#FFFFFF")
        }
        for (b in p.at.b..p.at.endB) {
            // The page stops at the paragraph's end.
            val m = Mark(
                if (b == p.at.b) p.at.o else 0, if (b == p.at.endB) p.at.endO else 1_000_000, color, "f:${p.reading}:${n.id}",
                if (said > 0) highlightLine(hue, theme.dark) else null, if (b == p.at.endB) badge else null,
            )
            out[b] = (out[b] ?: emptyList()) + m
        }
    }
    return out
}

/** Friends' notes on the page shown. */
fun notesHere(placed: List<PlacedNote>, pos: Position, end: Position?): List<PlacedNote> = placed.filter { it.note.by != Friends.meId && onPage(it.at, pos, end) }

fun chipLabel(here: List<PlacedNote>): String {
    val one = here.singleOrNull()?.note ?: return "${here.size} ${passageWord(here.map { it.note })} here"
    val name = Friends.nameOf(one.by)
    return when (one.kind) {
        REACTION -> "$name ${one.body}"
        HIGHLIGHT -> "$name highlighted this"
        else -> "$name left a note"
    }
}

/** Tells the others how far this reader is: at opening, at a note (to open it here), now and then, and at leaving. */
@Composable
fun TellProgress(id: String, book: BookData, place: ReadingPlace, readings: List<Reading>) {
    if (readings.isEmpty()) return
    val progress = rememberProgress(id, book, place)
    val tell = {
        progress()?.let { (percent, reached) -> Friends.readOn(id, percent, reached) }
        Unit
    }
    val latest by rememberUpdatedState(tell)
    val reached = progress()?.second ?: 0.0
    val due = readings.flatMap { Friends.passagesOf(it.id) }.filter { it.locked && it.at <= reached }.map { it.id }
    LaunchedEffect(due) { if (due.isNotEmpty()) latest() }
    val owner = LocalLifecycleOwner.current
    LaunchedEffect(readings.map { it.id }) {
        // Started again at every return to the app: what friends said meanwhile is there at once.
        owner.repeatOnLifecycle(Lifecycle.State.STARTED) {
            while (true) {
                latest()
                delay(45_000)
            }
        }
    }
    DisposableEffect(owner) {
        val obs = LifecycleEventObserver { _, e -> if (e == Lifecycle.Event.ON_STOP) latest() }
        owner.lifecycle.addObserver(obs)
        onDispose {
            owner.lifecycle.removeObserver(obs)
            latest()
        }
    }
}

/** The app's colours, taken from the reader's bars. */
fun colorsOf(t: Theme, c: AppColors) = c.copy(
    bg = hexColor(t.bg), card = hexColor(t.chrome), elevated = hexColor(t.bg), text = hexColor(t.text), secondary = hexColor(t.muted),
    border = hexColor(t.border), accent = hexColor(t.accent), accentText = onAccent(t), chip = hexColor(t.border), dark = t.dark,
)

/** Something in the sheet's list: a friend's note or highlight, or a highlight of one's own that's talked about. */
private class Entry(val at: Double, val note: ReadingNote?, val own: Highlight?)

/**
 * Who else is reading the book, and what's been said so far. `only`: just these
 * notes (the page's). `own`: one's highlights in this copy, with how far in they are.
 */
@Composable
fun TogetherSheet(
    visible: Boolean, theme: Theme, readings: List<Reading>, placed: List<PlacedNote>, own: List<Pair<Highlight, Double>>, only: Set<String>?,
    onClose: () -> Unit, onThread: (Thread) -> Unit, onGo: (Located) -> Unit,
) {
    val c = colorsOf(theme, appColors())
    Sheet(visible, onClose, SheetColors(c.elevated, c.text, c.border), title = if (only != null) "On this page" else "Reading together", scroll = true) {
        Column(Modifier.padding(start = 16.dp, end = 16.dp, bottom = 16.dp)) {
            for (r in readings) {
                val notes = Friends.passagesOf(r.id)
                val me = Friends.meId
                val said = if (only == null && me != null) own.filter { (h, _) -> Friends.commentsOn(r.id, me, h.id).isNotEmpty() } else emptyList()
                val entries = (notes.filter { !it.locked && (only == null || it.id in only) }.map { Entry(it.at, it, null) } + said.map { (h, at) -> Entry(at, null, h) }).sortedByDescending { it.at }
                if (only == null) {
                    if (readings.size > 1) SmallHeading("With ${withWhom(r)}", c)
                    Card(c) { for (m in r.members) MemberRow(m, c) }
                }
                for (e in entries) {
                    val n = e.note
                    if (n == null) {
                        val h = e.own!!
                        val t = Thread(r.id, me!!, h.id)
                        SharedHighlightCard(t, me, h.text, h.color, percentText(e.at), c, Modifier.padding(top = 8.dp)) { onThread(t) }
                        continue
                    }
                    val at = placed.firstOrNull { it.note.id == n.id }?.at
                    // Found in this copy, but not read up to yet: it waits, and in another edition it may not be here at all.
                    if (at == null && n.by != me) continue
                    if (n.kind == HIGHLIGHT) {
                        val t = n.ref?.let { Thread(r.id, n.by, it) }
                        SharedHighlightCard(t, n.by, n.quote, HighlightColor.of(n.body) ?: HighlightColor.YELLOW, percentText(n.at), c, Modifier.padding(top = 8.dp)) { if (t != null) onThread(t) else if (at != null) onGo(at) }
                    } else {
                        Card(c, Modifier.padding(top = 8.dp)) { NoteLine(r.id, n, c, if (at == null || only != null) null else ({ onGo(at) })) }
                    }
                }
                if (only == null) {
                    val locked = notes.filter { it.locked }
                    if (locked.isNotEmpty()) LockedLine(locked.size, locked.first().at, c)
                    if (notes.isEmpty() && entries.isEmpty()) {
                        Text("Highlights you share show up here once they’re commented on, and your friends’ once you reach them.", color = c.secondary, fontSize = 16.sp, lineHeight = 22.sp, modifier = Modifier.padding(vertical = 12.dp))
                    }
                }
            }
        }
    }
}

/** With the same book read in two groups, asks which one it's for. */
fun toReading(readings: List<Reading>, then: (String) -> Unit) {
    if (readings.size == 1) return then(readings[0].id)
    Dialogs.showActions("With whom?", readings.map { r -> Action(withWhom(r), "people-outline") { then(r.id) } })
}

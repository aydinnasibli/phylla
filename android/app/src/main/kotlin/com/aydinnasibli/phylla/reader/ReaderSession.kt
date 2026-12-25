// What the reader screen keeps for the book it shows, outside Compose: the
// book (read once, kept in step while it's still converting, marked open for
// as long as it's read), the place read, auto reading, the Display panel's
// draft and the highlight tool. Their changes bump `tick`, which the screen
// reads, so it draws again.
package com.aydinnasibli.phylla.reader

import android.os.Handler
import android.os.Looper
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import com.aydinnasibli.phylla.core.engine.Position
import com.aydinnasibli.phylla.core.library.BookEntry
import com.aydinnasibli.phylla.core.library.BookStatus
import com.aydinnasibli.phylla.core.library.PhyllaLibrary
import com.aydinnasibli.phylla.core.reader.AutoReader
import com.aydinnasibli.phylla.core.reader.BookData
import com.aydinnasibli.phylla.core.reader.Confirm
import com.aydinnasibli.phylla.core.reader.DisplayDraft
import com.aydinnasibli.phylla.core.reader.HighlightEdits
import com.aydinnasibli.phylla.core.reader.HighlightTool
import com.aydinnasibli.phylla.core.reader.PlaceSaver
import com.aydinnasibli.phylla.core.reader.ReadingPlace
import com.aydinnasibli.phylla.core.reader.bookTextOf
import com.aydinnasibli.phylla.friends.Friends
import com.aydinnasibli.phylla.ui.AlertButton
import com.aydinnasibli.phylla.ui.Alerts
import com.aydinnasibli.phylla.ui.ButtonStyle

class ReaderSession(val id: String, private val lib: PhyllaLibrary, entry: BookEntry, atB: Int?, atO: Int?) {
    private val main = Handler(Looper.getMainLooper())

    /** Bumped by every change in the core's reader state. */
    var tick by mutableIntStateOf(0)
        private set

    private fun changed() {
        tick++
    }

    val bookDir = lib.storage.bookDir(id)

    // The library doesn't swap in a book converted again while it's open here.
    // It's marked open before its manifest is read: a swap in between would
    // leave the reader with the old manifest over the new chunks.
    val book: BookData = run {
        lib.setBookOpen(id, true)
        BookData(id, lib.storage, lib.library.sourceFile(entry), imageUrl = { bookFileUrl(bookDir, it) }).also { b ->
            if (entry.status == BookStatus.READY) lib.library.loadManifest(id)?.let(b::setManifest)
        }
    }

    /** Goes up as the book grows or finishes converting. */
    var version by mutableIntStateOf(0)
        private set

    /** The book's data couldn't be read: what went wrong. */
    var failed by mutableStateOf<String?>(null)
        private set

    init {
        // Chunks are read off the main thread too.
        book.onError = { e -> main.post { failed = e.message ?: e.toString() } }
    }

    val savedPos: Position = entry.position ?: Position(0, 0)
    val openedElsewhere = atB != null
    val startPos: Position = if (atB != null) Position(atB, atO ?: 0) else savedPos

    /** What's over the page goes when a jump is made (set by the screen). */
    var onJump: () -> Unit = {}

    val place = ReadingPlace(
        book = book,
        startPos = startPos,
        savedPos = savedPos,
        savedPercent = entry.percent,
        openedElsewhere = openedElsewhere,
        tracker = lib.stats.tracker(id),
        scheduler = MainScheduler,
        saver = PlaceSaver { p, pct ->
            val now = System.currentTimeMillis()
            lib.updateBook(id) { e -> if (p == null) e.copy(openedAt = now) else e.copy(position = p, percent = pct ?: e.percent, openedAt = now) }
        },
        onFinished = { if (lib.getBook(id)?.finished != true) lib.setFinished(id, true) },
        onJump = { onJump() },
        onChange = ::changed,
    )

    /** Asks the page for a page turn (auto page turn). */
    var turn by mutableStateOf<Turn?>(null)
        private set

    val auto = AutoReader(MainScheduler, onTurn = { turn = Turn(1, (turn?.n ?: 0) + 1) }, onChange = ::changed)

    val listener = Listener(id, book, place, onTurn = { turn = Turn(1, (turn?.n ?: 0) + 1) })

    val draft = DisplayDraft(MainScheduler, save = { patch -> lib.settings.set(patch) }, onChange = ::changed)

    /** A light tap of feedback (set by the screen: haptics go through its view). */
    var feedback: () -> Unit = {}

    val tool = HighlightTool(
        edits = HighlightEdits.of(lib.annotations, id) { Friends.commentsOnMine(it.id).isNotEmpty() },
        textOf = bookTextOf(book),
        chapterOf = { book.chapterAt(it)?.t },
        confirm = ::confirm,
        feedback = { feedback() },
        onChange = ::changed,
    )

    private fun confirm(kind: Confirm, yes: () -> Unit) = when (kind) {
        Confirm.HIGHLIGHT_OVER_NOTE -> Alerts.alert(
            "Highlight over what’s written here?",
            "Text here is already highlighted, with a note or comments on it. The new highlight replaces it, and they’re deleted.",
            listOf(AlertButton("Cancel", ButtonStyle.CANCEL), AlertButton("Highlight", ButtonStyle.DESTRUCTIVE, yes)),
        )
        Confirm.DELETE_NOTED_HIGHLIGHT -> Alerts.alert(
            "Delete highlight and what’s written on it?",
            null,
            listOf(AlertButton("Cancel", ButtonStyle.CANCEL), AlertButton("Delete", ButtonStyle.DESTRUCTIVE, yes)),
        )
    }

    /** Converting: what's been converted so far. */
    fun liveChanged() {
        val live = lib.library.live(id) ?: return
        book.setLive(live)
        bookChanged()
    }

    /** Conversion just finished: its manifest, taken while drawing so a finished book is never seen without it. */
    fun takeManifest() {
        if (!book.complete) lib.library.loadManifest(id)?.let(book::setManifest)
    }

    /** The book's status changed. */
    fun statusChanged(status: BookStatus?) {
        if (status != BookStatus.READY) return
        takeManifest()
        bookChanged()
    }

    private fun bookChanged() {
        version++
        place.bookChanged()
    }

    fun close() {
        listener.close()
        place.close()
        auto.close()
        draft.close()
        book.onError = null
        book.close()
        lib.setBookOpen(id, false)
    }
}

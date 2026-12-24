// The place read on the reader screen: where the page shows (`pos`, `end`),
// jumps to other places (`goTo`) and the chip back from them, saving the place
// and the reading time, and the book counted finished when it's read to its
// end. Driven from the main thread.
package com.aydinnasibli.phylla.core.reader

import com.aydinnasibli.phylla.core.engine.Position
import com.aydinnasibli.phylla.core.library.ReadingTracker
import com.aydinnasibli.phylla.core.reader.web.PageInfo

/** Something to run later on the thread the reader runs on (the app: a main-thread Handler). */
fun interface Scheduler {
    fun after(ms: Long, task: () -> Unit): Cancellable
}

fun interface Cancellable {
    fun cancel()
}

/** The place is saved a moment after it stops changing, and at least this often while it keeps changing (auto-scroll). */
private const val SAVE_DEBOUNCE_MS = 800L
private const val SAVE_EVERY_MS = 5000L

/** The page number the footer showed at a place, in its layout. */
data class ShownPage(val page: Int, val key: String)

/**
 * The chip's way back: the place, page turns since, the page number the
 * footer showed there in its layout (the chip says the same while the
 * layout hasn't changed), and how far into its chunk the place is (for
 * the page it's on, in another layout).
 */
data class Back(val pos: Position, val turns: Int, val shown: ShownPage? = null, val f: Double? = null)

/** Where the reader is told to go: `key` goes up with every jump; `page`: to that page by its number (page mode). */
data class Jump(val pos: Position, val key: Int, val page: Int? = null)

data class SearchMark(val b: Int, val s: Int, val e: Int)

/** Saves the place read: `position` and `percent` (null: left as they are), and that the book was opened now. */
fun interface PlaceSaver {
    fun save(position: Position?, percent: Double?)
}

class ReadingPlace(
    private val book: BookData?,
    startPos: Position,
    /** Where reading left off, and its percent as saved. */
    savedPos: Position,
    savedPercent: Double?,
    /** Opened at another place than where reading left off (a highlight): the way back is offered. */
    openedElsewhere: Boolean,
    /** Reading time and speed (library Stats): page turns feed it, jumps reset it. */
    private val tracker: ReadingTracker?,
    private val scheduler: Scheduler,
    private val saver: PlaceSaver,
    /** The book is read to its end: the library marks it finished (if it isn't) and the end chip shows. */
    private val onFinished: () -> Unit,
    /** A jump was made (see `jump`): what was over the page (a sheet, the menu) goes. */
    private val onJump: () -> Unit = {},
    /** Something shown changed (`pos`, `back`, `endChip`...). */
    private val onChange: () -> Unit = {},
    private val now: () -> Long = System::currentTimeMillis,
) {
    /** Readers open at `jump.pos`; a new `jump.key` makes them jump there. */
    var jump = Jump(startPos, 0)
        private set
    var pos: Position = startPos
        private set
    var end: Position? = null
        private set
    var searchMark: SearchMark? = null
        private set
    /** The place read last (it moves at once with a jump; `pos` when the page shows it). */
    var latest: Position = startPos
        private set
    var back: Back? = if (openedElsewhere) Back(savedPos, 0) else null
        private set
    var endChip = false
        private set

    /** Auto page turn or auto-scroll is running (its time counts as reading at its pace). */
    var autoRunning: () -> Boolean = { false }
    /** The page numbers the reader reported last. */
    var pageInfo: () -> PageInfo? = { null }

    /** First block of the back matter (see Finish.kt), for a complete book. */
    private var storyEndBlock: Int? = null
    /** Where reading started since the last jump: the place the jump landed (or the book opened). */
    private var runStart: Position? = null
    private var finishedHere = false
    /** A jump (or opening the book) whose place hasn't been read on from yet. */
    private var jumped = true
    private var saveTimer: Cancellable? = null
    // Opening the book isn't a save: the first one waits for the place to change.
    private var lastSave = now()
    /**
     * The place read before jumps not read on from yet, with its percent
     * (worked out while it was read: its chunk may be out of memory by the time
     * it's saved); null when the place read is where the reader is.
     */
    private var jumpedFrom: Pair<Position, Double?>? = if (openedElsewhere) savedPos to savedPercent else null

    init {
        bookChanged()
    }

    /** The book grew or finished converting. */
    fun bookChanged() {
        val bk = book
        storyEndBlock = if (bk != null && bk.complete) storyEnd(bk.toc, { b -> bk.chunks.getOrNull(bk.chunkOf(b))?.chars ?: 0 }, bk.totalChars) else null
    }

    /** Where the back matter (notes, about the author) starts, once known. */
    val storyEndsAt: Int? get() = storyEndBlock

    fun setBack(b: Back?) {
        back = b
        onChange()
    }

    fun hideEndChip() {
        endChip = false
        onChange()
    }

    fun markFinished() {
        finishedHere = true
        onFinished()
        endChip = true
        onChange()
    }

    // Once per visit: dismissing the chip at the end must not bring it back on every scroll.
    private fun reachEnd() {
        if (!finishedHere) markFinished()
    }

    /** Reading since the last jump started in the story (not in notes jumped to). */
    fun readingStory(): Boolean {
        val start = runStart?.b ?: return false
        val se = storyEndBlock
        return se == null || start < se
    }

    /** Scroll mode: the end came into view while reading on from the story. */
    fun onScrolledToEnd() {
        if (readingStory()) reachEnd()
    }

    private fun save() {
        val bk = book ?: return
        lastSave = now()
        val kept = jumpedFrom
        val place = kept?.first ?: latest
        // Still converting up to the saved place: its percent can't be worked out yet.
        if (!bk.complete && place.b >= bk.totalBlocks) return saver.save(null, null)
        val percent = if (kept != null) kept.second else bk.fraction(place)
        saver.save(place, percent)
    }

    /**
     * The first and last position shown. `turned`: the reader got there by
     * reading on (a page turn, scrolling), not by a jump or the page being laid
     * out again; `turnedToLast`: a page turn arrived at the book's last page.
     */
    fun onPosition(p: Position, e: Position?, turned: Boolean, turnedToLast: Boolean) {
        val prev = latest
        latest = p
        pos = p
        end = e
        val bk = book
        if (bk != null) {
            val ch = bk.charOffset(p)
            if (!turned) {
                // A jump landing (or the page laid out again): reading starts here, once the reader reads on.
                if (jumped) {
                    runStart = p
                    tracker?.reset(ch)
                }
            } else {
                // Only reading on finishes a book: not a jump, nor the same page laid out again.
                val step = Step(runStart?.b, prev.b, p.b, turnedToLast, storyEndBlock)
                if (finishesBook(step)) reachEnd()
                if (autoRunning()) tracker?.autoTurn(ch) else tracker?.turn(ch)
                jumped = false
                // Read on from a jump: this is the place read now.
                jumpedFrom = null
                back = back?.let { if (it.turns >= 10) null else it.copy(turns = it.turns + 1) }
            }
        }
        scheduleSave()
        onChange()
    }

    private fun scheduleSave() {
        saveTimer?.cancel()
        // Saved at least every few seconds while the place keeps changing (auto-scroll reports it all the time).
        if (now() - lastSave > SAVE_EVERY_MS) save() else saveTimer = scheduler.after(SAVE_DEBOUNCE_MS) { save() }
    }

    /** Read aloud up to `p` while the page isn't on screen to follow: it's the place read. */
    fun heard(p: Position) {
        latest = p
        jumpedFrom = null
        scheduleSave()
    }

    /** The app went to the background (`active` false) or came back. Time in other apps (or with the screen locked) isn't reading. */
    fun setActive(active: Boolean) {
        if (!active) {
            tracker?.pause()
            save()
        } else {
            tracker?.resume()
        }
    }

    /** The reader closes. */
    fun close() {
        saveTimer?.cancel()
        tracker?.stop()
        save()
    }

    /**
     * Jump to `p` (with `page`, to that page by its number: the page mode
     * reader lands on it exactly). `mark`: a search hit there to show.
     * `remember`: offer the way back here ("Back to where I was": the place
     * before the last jump, until used, dismissed, or read past, about ten
     * page turns on). `quiet`: the page follows the voice; nothing over it
     * closes, and this is the place read.
     */
    fun goTo(p: Position, mark: Pair<Int, Int>? = null, remember: Boolean = true, page: Int? = null, quiet: Boolean = false) {
        val info = pageInfo()
        val here = latest
        if (remember) {
            back = Back(here, 0, info?.let { ShownPage(it.page, it.key) }, book?.fractionInChunk(here))
            // The place read stays where it was until the reader reads on from where this lands.
            if (jumpedFrom == null) jumpedFrom = here to book?.fraction(here)
        } else {
            val from = jumpedFrom
            // Back at the place read: it's where the reader is again (not so for a place only jumped to).
            if (from != null && from.first.b == p.b && from.first.o == p.o) jumpedFrom = null
        }
        if (quiet) jumpedFrom = null
        latest = p
        jumped = true
        searchMark = mark?.let { SearchMark(p.b, it.first, it.second) }
        jump = Jump(p, jump.key + 1, page)
        if (!quiet) onJump()
        onChange()
    }

    /**
     * The chunk to read for the page the chip goes back to (opened at a
     * highlight, it may not be in memory), or null if none is needed. Read it
     * (BookData.tryLoadChunk, off the main thread), then call backChunkLoaded.
     */
    val backNeedsChunk: Int?
        get() {
            val bk = book ?: return null
            val b = back ?: return null
            return if (b.f == null) bk.chunkOf(b.pos.b) else null
        }

    fun backChunkLoaded() {
        val bk = book ?: return
        val b = back ?: return
        if (b.f != null || bk.cached(bk.chunkOf(b.pos.b)) == null) return
        back = b.copy(f = bk.fractionInChunk(b.pos))
        onChange()
    }
}

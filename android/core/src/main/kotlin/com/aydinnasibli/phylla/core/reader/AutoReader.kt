// Auto page turn (page mode) and auto-scroll (scroll mode) on the reader
// screen: whether they run, at what speed, the turns they ask for and the
// time the page on screen is given, shown filling up in the auto bar.
// Driven from the main thread.
package com.aydinnasibli.phylla.core.reader

import com.aydinnasibli.phylla.core.engine.Position
import com.aydinnasibli.phylla.core.engine.jsRound
import com.aydinnasibli.phylla.core.library.ReadMode
import com.aydinnasibli.phylla.core.library.ReaderSettings

/** The speed auto reading goes at: the one set, or the reader's own (`cpm`: characters a minute), in words a minute. */
fun autoWpm(settings: ReaderSettings, cpm: Double): Int =
    if (settings.autoWpm != 0.0) jsRound(settings.autoWpm).toInt() else maxOf(60, (jsRound(cpm / CHARS_PER_WORD / 10) * 10).toInt())

/** How long the page on screen stays (`ms`); `n` goes up with each page, for the auto bar to start filling again. */
data class PageTimer(val ms: Double, val n: Int)

class AutoReader(
    private val scheduler: Scheduler,
    /** Turn to the next page (send ToPage.Turn(1)); asked again after the same time if the page didn't move. */
    private val onTurn: () -> Unit,
    /** Something shown changed (`running`, `pageTimer`, `scrollSpeed`). */
    private val onChange: () -> Unit = {},
) {
    /** Null: off. A tap in the middle of the page pauses it rather than opening the menu. */
    var running: Boolean? = null
        private set
    var pageTimer: PageTimer? = null
        private set
    /** Scroll mode: the auto-scroll speed to send the page (ToPage.Auto), points a second; 0 = off. */
    var scrollSpeed = 0.0
        private set

    private var timer: Cancellable? = null
    private var armedFor: Any? = null
    private var inputs: Inputs? = null

    data class Inputs(
        val book: BookData?,
        val settings: ReaderSettings,
        /** Characters a minute this reader reads (library Stats readingSpeed). */
        val cpm: Double,
        /** The place shown, and where the next page starts. */
        val pos: Position,
        val end: Position?,
        /** Something is in front of the page (the menu, a sheet, a note, a selection, the highlighter): it waits. */
        val covered: Boolean,
        /** The window's width, for scroll mode's speed. */
        val width: Double,
    )

    /** Runs only while nothing else is in front of the page. */
    val active: Boolean get() = running == true && inputs?.covered == false

    fun start() = set(true)

    fun pause() = set(false)

    /** The end of the book: auto reading is over. */
    fun stop() = set(null)

    private fun set(r: Boolean?) {
        running = r
        refresh()
    }

    /** What auto reading goes by changed (the place shown, settings, what's over the page). */
    fun update(i: Inputs) {
        inputs = i
        refresh()
    }

    private fun refresh() {
        val i = inputs
        val wpm = i?.let { autoWpm(it.settings, it.cpm) } ?: 0
        val book = i?.book
        // How long the page on screen is read for (null: auto page turn isn't running).
        var delay: Double? = null
        var last = false
        if (i != null && active && i.settings.mode == ReadMode.PAGE && book != null) {
            val from = book.charOffset(i.pos)
            val to = i.end?.let { book.charOffset(it) } ?: (from + 1500)
            delay = pageDelay(maxOf(1, to - from).toDouble(), wpm.toDouble())
            last = book.complete && to >= book.totalChars
        }
        val wasSpeed = scrollSpeed
        scrollSpeed = if (i != null && active && i.settings.mode == ReadMode.SCROLL) {
            scrollSpeed(wpm.toDouble(), i.width - i.settings.margin * 2, i.settings.fontSize, jsRound(i.settings.fontSize * i.settings.lineSpacing).toDouble())
        } else {
            0.0
        }
        // The bar starts filling once a page: when a page comes (or its time changes), not when a turn is asked for.
        val key = if (delay == null) null else listOf(delay, last, i?.pos, i?.end)
        if (key != armedFor) {
            armedFor = key
            timer?.cancel()
            timer = null
            pageTimer = if (delay == null) null else PageTimer(delay, (pageTimer?.n ?: 0) + 1)
            if (delay != null) arm(delay, last)
            onChange()
        } else if (wasSpeed != scrollSpeed) {
            onChange()
        }
    }

    private fun arm(delay: Double, last: Boolean) {
        timer = scheduler.after(delay.toLong()) {
            timer = null
            // The last page: stop when it's read.
            if (last) {
                stop()
            } else {
                // Re-armed by every turn (and retried if a turn had to wait for text).
                arm(delay, false)
                onTurn()
            }
        }
    }

    fun close() {
        timer?.cancel()
        timer = null
    }
}

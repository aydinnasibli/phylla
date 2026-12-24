// Reading time and speed. The reader reports how many characters were read
// over how much time (idle time capped), which gives time-left estimates and
// daily totals. Times are milliseconds as doubles: a capped step is a
// fraction of a millisecond off a whole one, as in the TypeScript app.
package com.aydinnasibli.phylla.core.library

import kotlinx.serialization.Serializable
import kotlinx.serialization.json.JsonElement
import java.io.File
import java.time.Instant
import java.time.LocalDate
import java.time.ZoneId
import java.util.concurrent.Future

@Serializable
data class BookStats(
    /** Time spent reading (breaks capped, background and flipping excluded). */
    val ms: Double,
    /** Older versions' character count (its speed was skewed by fast flipping; unused). */
    val chars: Double? = null,
    /** Speed sample: only page turns read at a believable pace. */
    val sMs: Double? = null,
    val sChars: Double? = null,
)

@Serializable
data class Stats(
    /** Local date "YYYY-MM-DD" -> milliseconds read. */
    val days: Map<String, Double> = emptyMap(),
    val books: Map<String, BookStats> = emptyMap(),
)

data class ReadingSpeed(val cpm: Double, val measured: Boolean)

/** Roughly 200 words per minute until we know better. */
const val DEFAULT_CHARS_PER_MIN = 1200.0
/** Below this much measured reading, estimates use the default/global speed. */
const val MIN_SAMPLE_MS = 3 * 60_000.0
/** Faster than this (about 900 words a minute) is flipping through, not reading. */
const val MAX_CHARS_PER_MIN = 5400.0
/** A step this long, too fast to read, is a page flipped (smaller ones are scroll bursts). */
private const val FLIP_CHARS = 1000.0
/** About one screen of text, the least a step's break cap allows for. */
private const val SCREEN_CHARS = 1500.0
/** Shorter stretches of reading aren't used for speed. */
private const val MIN_RUN_MS = 20_000.0
private const val STATS_SAVE_MS = 2000L

internal fun bookStatsOf(v: JsonElement?): BookStats? {
    val o = v.obj() ?: return null
    val ms = o["ms"].num() ?: return null
    return BookStats(ms, o["chars"].num(), o["sMs"].num(), o["sChars"].num())
}

/** stats.json. `timers`: where the delayed save runs (null: flush() saves). */
class StatsStore(
    private val file: File,
    private val timers: Timers? = null,
    private val clock: () -> Long = System::currentTimeMillis,
    private val zone: () -> ZoneId = ZoneId::systemDefault,
) : Store() {
    private var stats: Stats? = null
    private var saveTask: Future<*>? = null
    private var dirty = false

    @Synchronized
    fun get(): Stats {
        stats?.let { return it }
        val raw = readJson(file, isRecord).obj()
        val days = LinkedHashMap<String, Double>()
        raw?.get("days").obj()?.forEach { (d, ms) -> ms.num()?.let { days[d] = it } }
        val books = LinkedHashMap<String, BookStats>()
        raw?.get("books").obj()?.forEach { (id, b) -> bookStatsOf(b)?.let { books[id] = it } }
        return Stats(days, books).also { stats = it }
    }

    fun dayKey(at: Long = clock()): String = LocalDate.ofInstant(Instant.ofEpochMilli(at), zone()).toString()

    /**
     * Add reading to the totals: `ms` of reading time, and a speed sample of
     * `sChars` characters read in `sMs` (a subset of that time).
     */
    fun recordReading(bookId: String, ms: Double, sMs: Double = 0.0, sChars: Double = 0.0) {
        if (ms <= 0 && sMs <= 0) return
        synchronized(this) {
            val s = get()
            val day = dayKey()
            val b = s.books[bookId] ?: BookStats(0.0)
            stats = Stats(
                days = s.days + (day to (s.days[day] ?: 0.0) + ms),
                books = s.books + (bookId to b.copy(ms = b.ms + ms, sMs = (b.sMs ?: 0.0) + sMs, sChars = (b.sChars ?: 0.0) + sChars)),
            )
            dirty = true
            if (saveTask == null) saveTask = timers?.after(STATS_SAVE_MS) { flush() }
        }
        notifyChanged()
    }

    /** Save pending reading time now (the app is going to the background). */
    @Synchronized
    fun flush() {
        saveTask?.cancel(false)
        saveTask = null
        val s = stats
        if (s != null && dirty) dirty = !saveJson(file, Stats.serializer(), s)
    }

    private fun replace(next: Stats) {
        synchronized(this) {
            stats = next
            dirty = !saveJson(file, Stats.serializer(), next)
        }
        notifyChanged()
    }

    // Stats from a backup: per day and per book, the larger of the two, so that
    // restoring onto the phone the backup came from doesn't count anything twice.

    fun mergeDays(days: Map<String, Double>) {
        synchronized(this) {
            val s = get()
            val merged = LinkedHashMap(s.days)
            for ((day, ms) in days) merged[day] = maxOf(merged[day] ?: 0.0, ms)
            replace(s.copy(days = merged))
        }
    }

    fun mergeBookStats(bookId: String, saved: BookStats) {
        synchronized(this) {
            val s = get()
            val here = s.books[bookId]
            if (here != null && here.ms >= saved.ms) return
            replace(s.copy(books = s.books + (bookId to saved)))
        }
    }

    /**
     * Reading speed (characters a minute) for a book, falling back to the speed
     * over all books, then a default. `measured` is false while it's the default.
     */
    fun readingSpeed(bookId: String? = null): ReadingSpeed {
        val s = get()
        val b = bookId?.let { s.books[it] }
        val bMs = b?.sMs ?: 0.0
        val bChars = b?.sChars ?: 0.0
        if (bMs != 0.0 && bMs >= MIN_SAMPLE_MS && bChars != 0.0) return ReadingSpeed(bChars / bMs * 60_000, true)
        var ms = 0.0
        var chars = 0.0
        for (x in s.books.values) {
            ms += x.sMs ?: 0.0
            chars += x.sChars ?: 0.0
        }
        if (ms >= MIN_SAMPLE_MS && chars > 0) return ReadingSpeed(chars / ms * 60_000, true)
        return ReadingSpeed(DEFAULT_CHARS_PER_MIN, false)
    }

    fun charsPerMinute(bookId: String? = null): Double = readingSpeed(bookId).cpm

    fun bookTimeMs(bookId: String): Double = get().books[bookId]?.ms ?: 0.0

    /** A tracker for reading `bookId` that records into these stats. */
    fun tracker(bookId: String, now: () -> Long = clock, speed: () -> Double = { charsPerMinute(bookId) }): ReadingTracker =
        ReadingTracker(bookId, now, speed) { id, ms, sMs, sChars -> recordReading(id, ms, sMs, sChars) }
}

/**
 * Turns position changes (page turns, or paragraphs scrolling past) into
 * reading time and speed.
 *
 * Time: each step counts up to a cap of about three times what reading it
 * should take; beyond that it was a break. Time in the background doesn't
 * count (pause/resume); the page open when reading stops does.
 *
 * Speed comes from stretches of continuous reading: a stretch ends at a
 * break, a jump, going back, or flipping through (whole pages faster than
 * anyone reads), and only counts if its overall pace is believable. Judging
 * whole stretches rather than single steps makes scroll mode work, where
 * paragraphs pass in quick bursts between long reads of the screen.
 *
 * Not thread-safe: the reader drives it from one thread.
 */
class ReadingTracker(
    private val bookId: String,
    private val now: () -> Long,
    private val speed: () -> Double,
    private val record: (bookId: String, ms: Double, sMs: Double, sChars: Double) -> Unit,
) {
    /** When the clock last started on the current position; null while paused. */
    private var at: Double? = now().toDouble()
    /** Time already spent on the current position before a pause. */
    private var pending = 0.0
    private var char: Double? = null
    // The current stretch of continuous reading: where it started, and time in it.
    private var runChar: Double? = null
    private var runMs = 0.0
    // Totals not yet recorded.
    private var ms = 0.0
    private var sMs = 0.0
    private var sChars = 0.0
    private var flushAt: Double = at!!

    private fun t() = now().toDouble()

    /** Longest believable time for a step of `chars` characters (at least a screenful). */
    private fun cap(chars: Double): Double {
        val expected = maxOf(chars, SCREEN_CHARS) / speed() * 60_000
        return minOf(10 * 60_000.0, maxOf(60_000.0, expected * 3))
    }

    /** Close the current stretch (up to the current position) and start a new one there. */
    private fun endRun() {
        val c = char
        val r = runChar
        val chars = if (c != null && r != null) c - r else 0.0
        if (runMs >= MIN_RUN_MS && chars > 0 && chars / runMs * 60_000 <= MAX_CHARS_PER_MIN) {
            sMs += runMs
            sChars += chars
        }
        runChar = char
        runMs = 0.0
    }

    /** Move to `char` and start a new stretch there. */
    private fun restart(to: Double) {
        endRun()
        char = to
        runChar = to
    }

    /** Time on the current position so far, up to what a page could believably take. */
    private fun settle(now: Double) {
        val a = at
        if (char != null && a != null) ms += maxOf(0.0, minOf(now - a, cap(0.0) - pending))
        pending = 0.0
        at = now
        if (now - flushAt > 30_000) flush()
    }

    /** A jump: the time on the page jumped from counts; start a new stretch here. */
    fun reset(char: Int) {
        settle(t())
        restart(char.toDouble())
    }

    /**
     * A page turned (or scrolled) by auto page turn: the time counts as reading,
     * but the pace is the machine's, so it isn't a sample of the reader's speed.
     */
    fun autoTurn(char: Int) = reset(char)

    fun turn(char: Int) {
        val now = t()
        val to = char.toDouble()
        val a = at ?: now.also { at = it } // a turn while paused shouldn't happen; treat as resumed
        val from = this.char
        if (from == null) {
            reset(char)
            return
        }
        val live = now - a
        val dt = pending + live // whole time spent on the position just left
        val d = to - from
        val cap = cap(kotlin.math.abs(d))
        if (d >= 0 && d < 12_000) {
            if (d >= FLIP_CHARS && dt < d / MAX_CHARS_PER_MIN * 60_000) {
                // Flipping through whole pages: not reading. What came before stands.
                restart(to)
            } else if (dt > cap) {
                // A break: capped time; the stretch before it stands, this step isn't a sample.
                ms += maxOf(0.0, minOf(live, cap - pending))
                restart(to)
            } else {
                ms += live
                runMs += dt
                this.char = to
            }
        } else if (d < 0 && d > -12_000) {
            // Going back to re-read: time, but a new stretch.
            ms += maxOf(0.0, minOf(live, cap - pending))
            restart(to)
        } else {
            restart(to)
        }
        pending = 0.0
        at = now
        if (now - flushAt > 30_000) flush()
    }

    /** The app goes to the background: time so far on this page counts, the clock stops. */
    fun pause() {
        val a = at ?: return
        val add = maxOf(0.0, minOf(t() - a, cap(0.0) - pending))
        pending += add
        ms += add
        at = null
        // Steps completed so far are a finished stretch; the open page carries over.
        endRun()
        flush()
    }

    /** Back in the app: the current page continues from now. */
    fun resume() {
        if (at == null) at = t()
    }

    /** Reading ends (the book is closed). */
    fun stop() {
        pause()
        flush()
    }

    fun flush() {
        record(bookId, ms, sMs, sChars)
        ms = 0.0
        sMs = 0.0
        sChars = 0.0
        flushAt = t()
    }
}

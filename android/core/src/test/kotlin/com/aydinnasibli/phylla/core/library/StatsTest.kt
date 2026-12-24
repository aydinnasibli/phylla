package com.aydinnasibli.phylla.core.library

import org.junit.jupiter.api.Test
import org.junit.jupiter.api.io.TempDir
import java.io.File
import java.time.ZoneOffset
import kotlin.math.roundToLong
import kotlin.test.assertEquals
import kotlin.test.assertTrue

private const val PAGE = 1500 // characters on a page
private const val SEC = 1000L
private const val MIN = 60 * SEC

class StatsTest {
    @TempDir
    lateinit var root: File

    private var clock = 1_000_000L
    private var n = 0
    private val stats by lazy { StatsStore(File(root, "stats.json"), clock = { clock }, zone = { ZoneOffset.UTC }) }

    /** A tracker for a fresh book, on a fake clock, assuming 1200 characters a minute. */
    private fun reader(): Pair<String, ReadingTracker> {
        val id = "book${++n}"
        val t = stats.tracker(id, { clock }, { 1200.0 })
        t.reset(0)
        return id to t
    }

    /** Read `pages` pages forward, `perPage` ms each. */
    private fun read(t: ReadingTracker, from: Int, pages: Int, perPage: Long): Int {
        var c = from
        repeat(pages) {
            clock += perPage
            c += PAGE
            t.turn(c)
        }
        return c
    }

    private fun cpm(id: String? = null) = stats.readingSpeed(id).cpm.roundToLong()

    @Test
    fun `normal reading - time and speed are what they were`() {
        val (id, t) = reader()
        read(t, 0, 4, 75 * SEC) // 1500 chars in 75 s = 1200 chars/min
        t.stop()
        assertEquals((4 * 75 * SEC).toDouble(), stats.bookTimeMs(id))
        assertEquals(1200, cpm(id))
        assertTrue(stats.readingSpeed(id).measured)
    }

    @Test
    fun `tapping quickly through pages counts for nothing`() {
        val (id, t) = reader()
        var c = read(t, 0, 4, 75 * SEC)
        c = read(t, c, 30, 400) // 30 pages flipped in 12 s
        read(t, c, 1, 75 * SEC)
        t.stop()
        assertEquals((5 * 75 * SEC).toDouble(), stats.bookTimeMs(id))
        assertEquals(1200, cpm(id)) // not thousands of words a minute
    }

    @Test
    fun `a long break on a page adds capped time and is left out of the speed`() {
        val (id, t) = reader()
        val c = read(t, 0, 4, 75 * SEC)
        read(t, c, 1, 60 * MIN) // phone left on the table for an hour
        t.stop()
        // The page counts at most 3x its normal reading time (75 s -> 225 s).
        assertEquals((4 * 75 * SEC + 225 * SEC).toDouble(), stats.bookTimeMs(id))
        assertEquals(1200, cpm(id))
    }

    @Test
    fun `time in other apps does not count - the page open when leaving does`() {
        val (id, t) = reader()
        val c = read(t, 0, 4, 75 * SEC)
        clock += 40 * SEC // reading the current page...
        t.pause() // ...then switching to another app
        clock += 30 * MIN
        t.resume()
        clock += 35 * SEC
        t.turn(c + PAGE)
        t.stop()
        assertEquals((4 * 75 * SEC + 40 * SEC + 35 * SEC).toDouble(), stats.bookTimeMs(id))
    }

    @Test
    fun `going back to re-read counts time but not speed - jumps count nothing`() {
        val (id, t) = reader()
        val c = read(t, 0, 4, 75 * SEC)
        clock += 20 * SEC
        t.turn(c - PAGE) // back one page
        t.reset(500_000) // jump with the slider
        clock += 75 * SEC
        t.turn(500_000 + PAGE) // the first page after the jump, read normally
        t.stop()
        assertEquals((4 * 75 * SEC + 20 * SEC + 75 * SEC).toDouble(), stats.bookTimeMs(id))
        assertEquals(1200, cpm(id))
    }

    @Test
    fun `scroll mode - a minute reading the screen, then paragraphs passing in a quick burst`() {
        val (id, t) = reader()
        var c = 0
        repeat(6) {
            clock += 60 * SEC // reading what's on screen
            repeat(4) {
                c += 300 // a paragraph scrolls past
                t.turn(c)
                clock += 150
            }
        }
        t.stop()
        // About six minutes of reading at 1200 characters a minute, not a break per screen.
        assertTrue(stats.bookTimeMs(id) > 6 * 60 * SEC)
        assertEquals(Math.round((6 * 1200) / (6 * 60.6) * 6), Math.round(stats.readingSpeed(id).cpm / 10))
    }

    @Test
    fun `a page read partly before switching apps and finished after is timed as one page`() {
        val (id, t) = reader()
        var c = read(t, 0, 3, 75 * SEC)
        clock += 40 * SEC
        t.pause()
        clock += 20 * MIN
        t.resume()
        clock += 35 * SEC
        c += PAGE
        t.turn(c)
        t.stop()
        assertEquals((4 * 75 * SEC).toDouble(), stats.bookTimeMs(id))
        assertEquals(1200, cpm(id))
    }

    @Test
    fun `under 3 minutes of real reading, the speed is an estimate`() {
        val (id, t) = reader()
        read(t, 0, 1, 75 * SEC)
        t.stop()
        assertEquals((75 * SEC).toDouble(), stats.bookTimeMs(id))
        assertEquals(false, stats.readingSpeed(id).measured)
    }

    @Test
    fun `a jump keeps the time spent on the page jumped from`() {
        val (id, t) = reader()
        clock += 90 * SEC
        t.reset(50_000) // contents, search, slider...
        t.stop()
        assertEquals((90 * SEC).toDouble(), stats.bookTimeMs(id))
    }

    @Test
    fun `auto page turn counts as reading time but not as the reader's speed`() {
        val (first, ft) = reader()
        read(ft, 0, 4, 75 * SEC)
        ft.stop()
        val before = stats.readingSpeed().cpm
        val (id, t) = reader()
        var c = 0
        repeat(20) {
            clock += 30 * SEC // 3000 chars a minute, the machine's pace
            c += PAGE
            t.autoTurn(c)
        }
        t.stop()
        assertEquals((20 * 30 * SEC).toDouble(), stats.bookTimeMs(id))
        // This book has no speed of its own, and the overall speed is unchanged.
        assertEquals(before, stats.readingSpeed(id).cpm)
        assertEquals(1200, cpm(first))
    }

    @Test
    fun `reading time is kept by day and saved`() {
        val (_, t) = reader()
        read(t, 0, 4, 75 * SEC)
        t.stop()
        stats.flush()
        val again = StatsStore(File(root, "stats.json"), zone = { ZoneOffset.UTC }).get()
        assertEquals(mapOf("1970-01-01" to (4 * 75 * SEC).toDouble()), again.days)
        assertEquals(1, again.books.size)
    }
}

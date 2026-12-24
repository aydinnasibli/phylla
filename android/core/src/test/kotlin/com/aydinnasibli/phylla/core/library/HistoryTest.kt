package com.aydinnasibli.phylla.core.library

import java.time.LocalDate
import java.time.LocalDateTime
import java.time.ZoneOffset
import kotlin.test.Test
import kotlin.test.assertEquals

private val UTC = ZoneOffset.UTC

private fun at(y: Int, m: Int, d: Int) = LocalDateTime.of(y, m, d, 21, 0).toInstant(UTC).toEpochMilli()

private fun book(id: String, finished: Boolean?, t: Long?) = BookEntry(
    id = id, title = id, author = "", fileName = id, sourceName = "source.epub", size = 1, addedAt = 0, openedAt = 0,
    status = BookStatus.READY, progress = 1.0, finished = finished, finishedAt = t,
)

private fun mark(note: String?, t: Long) = Highlight(id = "h", b = 0, s = 0, e = 1, color = HighlightColor.YELLOW, text = "x", note = note, createdAt = t)

class HistoryTest {
    @Test
    fun `bars end today`() {
        val days = mapOf("2026-03-01" to 5.0, "2026-02-27" to 7.0, "2025-04-30" to 3.0, "2025-03-31" to 100.0)
        val week = historyBars(days, HistoryRange.WEEK, LocalDate.of(2026, 3, 1))
        assertEquals("2026-02-23", week.first().start.toString())
        assertEquals(listOf(0.0, 0.0, 0.0, 0.0, 7.0, 0.0, 5.0), week.map { it.ms })
        assertEquals(listOf(6), week.indices.filter { week[it].now })
        assertEquals(30, historyBars(days, HistoryRange.MONTH, LocalDate.of(2026, 3, 1)).size)
        // Twelve months: last March is out.
        val year = historyBars(days, HistoryRange.YEAR, LocalDate.of(2026, 3, 31))
        assertEquals(HistoryBar(LocalDate.of(2025, 4, 1), 3.0, false), year.first())
        assertEquals(HistoryBar(LocalDate.of(2026, 3, 1), 5.0, true), year.last())
        assertEquals(7.0, year[10].ms)
    }

    @Test
    fun `a year in review`() {
        val stats = Stats(
            mapOf("2026-01-02" to 10.0, "2026-01-05" to 30.0, "2026-12-31" to 20.0, "2025-12-31" to 500.0, "2026-02-01" to 0.0),
            mapOf("a" to BookStats(5.0), "b" to BookStats(50.0), "old" to BookStats(900.0)),
        )
        val books = listOf(
            book("b", true, at(2026, 6, 1)), book("a", true, at(2026, 2, 1)), book("old", true, at(2025, 6, 1)), book("reopened", false, at(2026, 6, 1)),
        )
        val r = yearReview(2026, stats, books, listOf(mark("yes", at(2026, 5, 5)), mark(" ", at(2026, 5, 6)), mark("no", at(2025, 5, 5))), UTC)
        assertEquals(60.0, r.ms)
        assertEquals(40.0, r.months[0])
        assertEquals(3, r.daysRead)
        assertEquals("2026-01-05", r.bestDay.toString())
        assertEquals(listOf("a", "b"), r.finished)
        assertEquals("b", r.longest)
        assertEquals(2, r.highlights)
        assertEquals(1, r.notes)
        assertEquals(listOf(2026, 2025), reviewYears(stats, books, UTC))
    }
}

// Looking back on reading: time per day or month, and a year in review. Only
// something to look back on: nothing here counts days missed.
package com.aydinnasibli.phylla.core.library

import java.time.Instant
import java.time.LocalDate
import java.time.ZoneId

enum class HistoryRange { WEEK, MONTH, YEAR }

/** A bar of the reading history: a day, or a month (`start` is its first day). `now`: today, or this month. */
data class HistoryBar(val start: LocalDate, val ms: Double, val now: Boolean)

/** The last 7 days, the last 30 days, or the last 12 months, up to `today`. */
fun historyBars(days: Map<String, Double>, range: HistoryRange, today: LocalDate): List<HistoryBar> {
    if (range == HistoryRange.YEAR) {
        val byMonth = HashMap<String, Double>()
        for ((d, ms) in days) byMonth.merge(d.take(7), ms, Double::plus)
        val first = today.withDayOfMonth(1)
        return (0L until 12).map { i ->
            val start = first.minusMonths(11 - i)
            HistoryBar(start, byMonth[start.toString().take(7)] ?: 0.0, i == 11L)
        }
    }
    val n = if (range == HistoryRange.WEEK) 7L else 30L
    return (0 until n).map { i ->
        val d = today.minusDays(n - 1 - i)
        HistoryBar(d, days[d.toString()] ?: 0.0, i == n - 1)
    }
}

data class YearReview(
    val year: Int,
    val ms: Double,
    /** Reading time of each month, January first. */
    val months: List<Double>,
    val daysRead: Int,
    /** The day with the most reading. */
    val bestDay: LocalDate?,
    val bestDayMs: Double,
    /** Books finished that year, in the order they were (their ids). */
    val finished: List<String>,
    /** Of those, the one with the most reading time. */
    val longest: String?,
    val highlights: Int,
    val notes: Int,
)

private fun yearOf(ms: Long, zone: ZoneId) = Instant.ofEpochMilli(ms).atZone(zone).year

/** Years with any reading or a finished book, latest first. */
fun reviewYears(stats: Stats, books: List<BookEntry>, zone: ZoneId = ZoneId.systemDefault()): List<Int> {
    val read = stats.days.filter { it.value > 0 }.keys.mapNotNull { it.take(4).toIntOrNull() }
    val done = books.filter(::isFinished).mapNotNull { b -> b.finishedAt?.let { yearOf(it, zone) } }
    return (read + done).distinct().sortedDescending()
}

fun yearReview(year: Int, stats: Stats, books: List<BookEntry>, highlights: List<Highlight>, zone: ZoneId = ZoneId.systemDefault()): YearReview {
    val months = DoubleArray(12)
    var daysRead = 0
    var best: LocalDate? = null
    var bestMs = 0.0
    for ((key, ms) in stats.days.toSortedMap()) {
        if (ms <= 0) continue
        val d = runCatching { LocalDate.parse(key) }.getOrNull() ?: continue
        if (d.year != year) continue
        months[d.monthValue - 1] += ms
        daysRead++
        if (ms > bestMs) {
            best = d
            bestMs = ms
        }
    }
    val done = books.filter { b -> isFinished(b) && b.finishedAt?.let { yearOf(it, zone) == year } == true }.sortedBy { it.finishedAt }
    val marked = highlights.filter { it.createdAt > 0 && yearOf(it.createdAt, zone) == year }
    return YearReview(
        year = year,
        ms = months.sum(),
        months = months.toList(),
        daysRead = daysRead,
        bestDay = best,
        bestDayMs = bestMs,
        finished = done.map { it.id },
        longest = done.filter { (stats.books[it.id]?.ms ?: 0.0) > 0 }.maxByOrNull { stats.books[it.id]!!.ms }?.id,
        highlights = marked.size,
        notes = marked.count { !it.note.isNullOrBlank() },
    )
}

// Sizes, durations and dates as the reader and library screens say them.
package com.aydinnasibli.phylla.core.reader

import com.aydinnasibli.phylla.core.engine.jsRound
import java.time.Instant
import java.time.ZoneId
import java.time.format.DateTimeFormatter
import java.time.format.FormatStyle
import java.util.Locale

fun formatBytes(n: Long): String {
    if (n >= 1024L * 1024) return "${jsToFixed(n / 1024.0 / 1024.0, if (n >= 100L * 1024 * 1024) 0 else 1)} MB"
    return "${maxOf(1L, jsRound(n / 1024.0))} KB"
}

/** "< 1 min", "3 min", "1 h 20 min". */
fun formatMinutes(min: Double): String {
    if (min < 0.5) return "< 1 min"
    val m = maxOf(1L, jsRound(min))
    if (m < 60) return "$m min"
    val h = m / 60
    val r = m % 60
    return if (r != 0L) "$h h $r min" else "$h h"
}

/** "1 highlight", "3 highlights". */
fun plural(n: Int, one: String, many: String): String = "$n ${if (n == 1) one else many}"

/** "27 October 2026", in the phone's language (`locale`) and time zone. */
fun formatLongDate(ms: Long, locale: Locale = Locale.getDefault(), zone: ZoneId = ZoneId.systemDefault()): String =
    DateTimeFormatter.ofLocalizedDate(FormatStyle.LONG).withLocale(locale).format(Instant.ofEpochMilli(ms).atZone(zone))

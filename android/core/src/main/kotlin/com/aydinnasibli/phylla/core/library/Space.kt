// Room on the phone: how much is free, and whether an error says there was none.
package com.aydinnasibli.phylla.core.library

import java.io.File

/** Free space where `dir` is, in bytes (Long.MAX_VALUE when it can't be told). */
fun freeSpaceOf(dir: File): Long = try {
    val n = dir.usableSpace
    // 0 also means "no such place": only believed where the folder exists.
    if (n > 0 || dir.exists()) n else Long.MAX_VALUE
} catch (_: Exception) {
    Long.MAX_VALUE
}

private val NO_SPACE = Regex("ENOSPC|no space|not enough (free )?space|disk full|storage full", RegexOption.IGNORE_CASE)

/** The error (from a write, a copy or a download) says the phone is full. */
fun isNoSpace(e: Any?): Boolean {
    var t: Any? = e
    var depth = 0
    while (t != null && depth++ < 8) {
        if (NO_SPACE.containsMatchIn(t.toString())) return true
        t = (t as? Throwable)?.cause
    }
    return false
}

// Text folded for matching what someone typed against a book, a title or a
// note: capitals, accents and the Turkish dotted and dotless i make no
// difference, so "kirmizi" finds "Kırmızı", "istanbul" finds "İstanbul" and
// "ILIK" finds "ılık". Every UTF-16 unit folds to exactly one unit, so a
// match's offsets in the folded text are its offsets in the original. Text
// is expected in composed form (NFC): the converter stores it that way.
package com.aydinnasibli.phylla.core.engine

import java.text.Normalizer

// 0 = not folded yet (no character folds to U+0000), so one array write publishes a result.
private val folded = CharArray(0x10000)

private fun foldUnit(c: Char): Char {
    // Turkish: I/ı and İ/i are separate pairs; matching treats all four alike.
    if (c == 'I' || c == 'ı' || c == 'İ') return 'i'
    val i = c.code
    val known = folded[i]
    if (known.code != 0) return known
    // The letter without its accents (é → e, ş → s, ğ → g, ё → е), in lower case.
    val nfd = Normalizer.normalize(c.toString(), Normalizer.Form.NFD)
    val base = if (nfd.isEmpty()) c else nfd[0]
    val lower = base.toString().lowercase()
    val f = if (lower.length == 1) lower[0] else base
    folded[i] = f
    return f
}

/** `text` folded for matching; the same length as `text`. */
fun fold(text: String): String {
    var i = 0
    while (i < text.length) {
        val c = text[i]
        if ((c in 'A'..'Z') || c.code >= 0x80) break
        i++
    }
    if (i == text.length) return text
    val out = text.toCharArray()
    while (i < out.size) {
        val c = out[i]
        if ((c in 'A'..'Z') || c.code >= 0x80) out[i] = foldUnit(c)
        i++
    }
    return String(out)
}

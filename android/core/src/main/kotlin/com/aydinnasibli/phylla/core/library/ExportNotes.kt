// Highlights and notes as a Markdown document, for sharing or keeping.
package com.aydinnasibli.phylla.core.library

import com.aydinnasibli.phylla.core.engine.collapseSpaces
import com.aydinnasibli.phylla.core.engine.hasNonSpace
import com.aydinnasibli.phylla.core.engine.jsTrim
import java.time.LocalDate
import java.time.format.DateTimeFormatter
import java.time.format.FormatStyle
import java.util.Locale

data class ExportHighlight(val text: String, val note: String? = null, val chapter: String? = null, val color: String)

data class ExportBook(val title: String, val author: String, val highlights: List<ExportHighlight>)

/** A book's highlights as exported (in the order they're in the book). */
fun exportBook(b: BookEntry, a: Annotations): ExportBook =
    ExportBook(b.title, b.author, a.highlights.map { ExportHighlight(it.text, it.note, it.chapter, it.color.code) })

private val NEWLINE = Regex("\r?\n")

private fun quote(s: String) = jsTrim(s).split(NEWLINE).joinToString("\n") { "> $it" }

fun notesMarkdown(books: List<ExportBook>, date: LocalDate = LocalDate.now(), locale: Locale = Locale.getDefault()): String {
    val day = date.format(DateTimeFormatter.ofLocalizedDate(FormatStyle.MEDIUM).withLocale(locale))
    val out = mutableListOf("# Highlights & notes", "", "_Exported from Phylla on ${day}_")
    for (b in books) {
        if (b.highlights.isEmpty()) continue
        out += listOf("", "## ${b.title}${if (b.author.isNotEmpty()) " — ${b.author}" else ""}")
        var chapter: String? = null
        for (h in b.highlights) {
            if (!h.chapter.isNullOrEmpty() && h.chapter != chapter) {
                chapter = h.chapter
                out += listOf("", "### $chapter")
            }
            out += listOf("", quote(h.text))
            if (h.note != null && hasNonSpace(h.note)) out += listOf("", "**Note:** ${jsTrim(h.note)}")
        }
    }
    return out.joinToString("\n") + "\n"
}

private val UNSAFE_NAME = Regex("[\\\\/:*?\"<>|\\u0000-\\u001f]+")

/** A file name safe on every system. */
fun exportFileName(title: String): String {
    val clean = jsTrim(collapseSpaces(UNSAFE_NAME.replace(title, " "))).take(60)
    return "${clean.ifEmpty { "Highlights" }}.md"
}

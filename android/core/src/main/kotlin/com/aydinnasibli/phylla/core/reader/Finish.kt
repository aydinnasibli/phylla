// When a book counts as read. Most books don't end on their last page: notes,
// acknowledgements, "about the author" or a preview of another book follow
// the story, and readers stop before them. So a book is finished on turning
// pages onto its last page, or from the story into the back matter that ends
// it (not by jumping there, e.g. to read a note).
package com.aydinnasibli.phylla.core.reader

import com.aydinnasibli.phylla.core.engine.TocEntry
import com.aydinnasibli.phylla.core.engine.fold
import com.aydinnasibli.phylla.core.engine.isJsSpace
import com.aydinnasibli.phylla.core.engine.jsTrim
import java.text.Normalizer

// Titles of back matter, in the languages the app is used with. Matched
// against a whole contents entry, folded (capitals, accents and the Turkish
// dotted and dotless i make no difference: "İÇİNDEKİLER", "YAZAR HAKKINDA"),
// trailing punctuation ignored.
private val BACK_MATTER = Regex(
    "^(?:" +
        listOf(
            // English
            "notes?",
            "end ?notes",
            "foot ?notes",
            "acknowledge?ments?",
            "about the authors?",
            "about the translators?",
            "also by .*",
            "other (?:books|titles|works) by .*",
            "books by .*",
            "bibliography",
            "references",
            "sources",
            "further reading",
            "index",
            "glossary",
            "copyright",
            "credits",
            "colophon",
            "praise for .*",
            "reading group guide",
            "discussion questions",
            "(?:a )?(?:preview|sneak peek|excerpt)(?: .*)?",
            // Russian
            "примечани[ея]",
            "комментари[ий]",
            "сноски",
            "об авторе",
            "благодарност[иь]",
            "библиография",
            "список литературы",
            "литература",
            "указатель",
            "словарь",
            "содержание",
            "оглавление",
            // Azerbaijani, Turkish
            "qeydlər",
            "izahlar",
            "müəllif haqqında",
            "təşəkkür(?:lər)?",
            "mündəricat",
            "notlar",
            "dipnotlar",
            "yazar hakkında",
            "teşekkür(?:ler)?",
            "kaynakça",
            "dizin",
            "içindekiler",
        ).joinToString("|") { fold(it) } +
        ")$",
)

private fun isTrailingPunct(c: Char) = isJsSpace(c) || c == '.' || c == ':' || c == ';' || c == '!' || c == '*'

fun isBackMatter(title: String): Boolean {
    val t = jsTrim(Normalizer.normalize(title, Normalizer.Form.NFC))
    var end = t.length
    while (end > 0 && isTrailingPunct(t[end - 1])) end--
    return BACK_MATTER.matches(fold(t.substring(0, end)))
}

/**
 * First block of the back matter at the end of the book, or null if it
 * doesn't end with any. Entries nested under a back matter entry ("Notes" ›
 * "Chapter 1") belong to it. Only trusted in the second half of the book's
 * text (`charAt` gives a block's position in characters, roughly), so a stray
 * "Notes" near the start never ends it early.
 */
fun storyEnd(toc: List<TocEntry>, charAt: (Int) -> Int, totalChars: Int): Int? {
    // The run of back matter entries that lasts to the end of the contents.
    var start: TocEntry? = null
    for (t in toc) {
        val s = start
        if (s != null && t.l > s.l) continue // nested under it
        start = if (isBackMatter(t.t)) s ?: t else null
    }
    val s = start ?: return null
    return if (charAt(s.b) >= totalChars / 2.0) s.b else null
}

data class Step(
    /** Where reading started since the last jump (block), or null right after one. */
    val runStart: Int?,
    /** Block of the page shown before, and now. */
    val prev: Int,
    val now: Int,
    /** A page turn arrived at the book's last page (not a layout change showing it). */
    val turnedToLast: Boolean,
    /** First block of the back matter, if the book has any (see storyEnd). */
    val storyEnd: Int?,
)

/**
 * Whether this move finishes the book: turning pages, in a stretch of
 * reading that started in the story, onto the last page or across into the
 * back matter.
 */
fun finishesBook(s: Step): Boolean {
    val runStart = s.runStart ?: return false // a jump
    if (s.storyEnd != null && runStart >= s.storyEnd) return false // reading notes, not the story
    if (s.turnedToLast) return true
    return s.storyEnd != null && s.prev < s.storyEnd && s.now >= s.storyEnd
}

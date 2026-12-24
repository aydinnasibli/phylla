// Text selected on the page, and the highlight tool's strokes, in book
// positions; kept free of the UI so it is tested on its own.
package com.aydinnasibli.phylla.core.reader

import com.aydinnasibli.phylla.core.engine.isJsSpace

/** A point in the book: block and character offset in its text. */
data class TextPoint(val b: Int, val o: Int)

/** [s, e) of block `b`'s text. */
data class BlockSpan(val b: Int, val s: Int, val e: Int)

/** A block's text, or null for blocks that aren't text (images). */
typealias TextOf = (Int) -> String?

/** Whether block `b` goes on with the paragraph before it (a long paragraph is stored in parts: Block.c). */
typealias Continues = (Int) -> Boolean

private fun isSpaceAt(text: String, i: Int) = i < 0 || i >= text.length || isJsSpace(text[i])

private fun ordered(a: TextPoint, z: TextPoint): Pair<TextPoint, TextPoint> =
    if (a.b < z.b || (a.b == z.b && a.o <= z.o)) a to z else z to a

/** The end (exclusive) after character `o`: a selection's last character may be past the text (Int.MAX_VALUE: to its end). */
private fun after(o: Int, length: Int): Int = minOf(o.toLong() + 1, length.toLong()).toInt()

/**
 * The highlight ranges for a finger dragged from `a` to `z` (either order,
 * possibly across paragraphs), widened to whole words at both ends.
 */
fun dragRanges(a: TextPoint, z: TextPoint, textOf: TextOf): List<BlockSpan> {
    val (from, to) = ordered(a, z)
    val out = ArrayList<BlockSpan>()
    for (b in from.b..to.b) {
        val text = textOf(b)
        if (text.isNullOrEmpty()) continue
        var s = if (b == from.b) minOf(from.o, text.length) else 0
        // `to.o` is the character under the finger, so the range ends after it.
        var e = if (b == to.b) after(to.o, text.length) else text.length
        // Ends inside a word take the whole word; ends on a space don't reach out.
        if (b == from.b && !isSpaceAt(text, s)) while (s > 0 && !isSpaceAt(text, s - 1)) s--
        if (b == to.b && !isSpaceAt(text, e - 1)) while (e < text.length && !isSpaceAt(text, e)) e++
        // Don't start or end on spaces.
        while (s < e && isSpaceAt(text, s)) s++
        while (e > s && isSpaceAt(text, e - 1)) e--
        if (e > s) out.add(BlockSpan(b, s, e))
    }
    return out
}

/**
 * Text selected on the page: its first and last character (inclusive), in
 * reading order, possibly in different paragraphs; not necessarily whole
 * words (its handles on the page move by characters).
 */
data class TextSel(val a: TextPoint, val z: TextPoint)

/** The selection between two points (either order), widened to whole words; null if only spaces. */
fun selectBetween(p: TextPoint, q: TextPoint, textOf: TextOf): TextSel? {
    val r = dragRanges(p, q, textOf)
    if (r.isEmpty()) return null
    val first = r.first()
    val last = r.last()
    return TextSel(TextPoint(first.b, first.s), TextPoint(last.b, last.e - 1))
}

/** The ranges a selection covers, one per paragraph. */
fun selectionRanges(sel: TextSel, textOf: TextOf): List<BlockSpan> = dragRanges(sel.a, sel.z, textOf)

/** The selected text widened to whole words, paragraphs on separate lines. */
fun selectionText(sel: TextSel, textOf: TextOf, continues: Continues? = null): String {
    val whole = selectBetween(sel.a, sel.z, textOf) ?: return ""
    return exactText(whole, textOf, continues)
}

/**
 * Exactly the characters selected, from `a` to `z` (either order),
 * paragraphs on separate lines; the parts of a long paragraph run on.
 */
fun exactText(sel: TextSel, textOf: TextOf, continues: Continues? = null): String {
    val (from, to) = ordered(sel.a, sel.z)
    val out = StringBuilder()
    var any = false
    for (b in from.b..to.b) {
        val text = textOf(b)
        if (text.isNullOrEmpty()) continue
        val s = if (b == from.b) minOf(from.o, text.length) else 0
        // `z` is the last character selected.
        val e = if (b == to.b) after(to.o, text.length) else text.length
        if (e <= s) continue
        if (any && continues?.invoke(b) != true) out.append('\n')
        out.append(text, s, e)
        any = true
    }
    return out.toString()
}

/** A point between words means the closer of the two words. */
fun nearestWord(text: String, o: Int): Int {
    if (o < 0 || o >= text.length || !isJsSpace(text[o])) return o
    var l = o
    while (l >= 0 && isJsSpace(text[l])) l--
    var r = o
    while (r < text.length && isJsSpace(text[r])) r++
    if (l < 0) return if (r < text.length) r else o
    if (r >= text.length) return l
    return if (o - l <= r - o) l else r
}

// Reading aloud: a book's text cut into pieces for the phone's voices, each
// with its place in the book, so the page can follow what is being said.
package com.aydinnasibli.phylla.core.reader

import com.aydinnasibli.phylla.core.engine.Block
import com.aydinnasibli.phylla.core.engine.LINK
import com.aydinnasibli.phylla.core.engine.Position
import com.aydinnasibli.phylla.core.engine.SUP
import java.text.BreakIterator
import java.util.Locale

/** Characters [s, e) of block `b`, as said. */
data class SpokenPiece(val b: Int, val s: Int, val e: Int, val text: String)

/** Longer sentences are cut: voices take only so much at once. */
private const val MAX_PIECE = 600

/** Ends of a piece that aren't the end of a sentence ("Mr. Bennet", "J. Austen"). */
private val ABBREVIATION = Regex("(?:^|[\\s(“\"‘'])(?:Mr|Mrs|Ms|Dr|St|Prof|Sr|Jr|Mme|Mlle|vs|No|Nr|\\p{Lu})\\.\\s*$")

/** A block's text as it's said: note marks are left out, with blanks in their place so offsets stay the book's. */
fun spokenText(block: Block): String =
    block.r?.joinToString("") { if (it.style and SUP != 0 && it.style and LINK != 0) " ".repeat(it.text.length) else it.text } ?: ""

private fun isBlank(c: Char) = c <= ' ' || c == '\u00A0' || c in '\u2000'..'\u200B' || c == '\u3000'

/** The sentences of a paragraph, without the space around them. */
fun spokenRanges(text: String, locale: Locale = Locale.ROOT): List<IntRange> {
    val it = BreakIterator.getSentenceInstance(locale)
    it.setText(text)
    val sentences = ArrayList<Pair<Int, Int>>()
    var from = it.first()
    var to = it.next()
    while (to != BreakIterator.DONE) {
        val last = sentences.lastOrNull()
        if (last != null && ABBREVIATION.containsMatchIn(text.substring(last.first, last.second))) sentences[sentences.size - 1] = last.first to to
        else sentences += from to to
        from = to
        to = it.next()
    }
    val out = ArrayList<IntRange>()
    for ((start, end) in sentences) {
        var s = start
        while (s < end) {
            var e = end
            if (e - s > MAX_PIECE) {
                val cut = s + MAX_PIECE
                e = (s + MAX_PIECE / 2 until cut).lastOrNull { text[it] == ',' || text[it] == ';' || text[it] == ':' }?.plus(1)
                    ?: (s + 1 until cut).lastOrNull { text[it] == ' ' } ?: cut
            }
            var a = s
            var z = e
            while (a < z && isBlank(text[a])) a++
            while (z > a && isBlank(text[z - 1])) z--
            // Only rows of stars or dashes are left out.
            if ((a until z).any { text[it].isLetterOrDigit() || text[it].isSurrogate() }) out += a until z
            s = e
        }
    }
    return out
}

/**
 * The pieces of a book one after another. `block`: a block of the book (its
 * chunk read if needed: call off the main thread), null when it can't be
 * read; `count`: blocks so far.
 */
class ListenScript(private val block: (Int) -> Block?, private val count: () -> Int, private val locale: Locale = Locale.ROOT) {
    private fun pieces(b: Int): List<SpokenPiece> {
        val text = spokenText(block(b) ?: return emptyList())
        return spokenRanges(text, locale).map { SpokenPiece(b, it.first, it.last + 1, text.substring(it)) }
    }

    /** The first piece to say from `p` on; one that starts before `p` is said from there. */
    fun from(p: Position): SpokenPiece? {
        for (b in p.b until count()) {
            for (piece in pieces(b)) {
                if (b > p.b || piece.s >= p.o) return piece
                if (piece.e > p.o) return SpokenPiece(b, p.o, piece.e, piece.text.substring(p.o - piece.s))
            }
        }
        return null
    }

    fun after(p: SpokenPiece): SpokenPiece? = from(Position(p.b, p.e))

    /** The piece before `p`; `p`'s own beginning when it's the first of the book. */
    fun before(p: SpokenPiece): SpokenPiece? {
        for (b in p.b downTo 0) pieces(b).lastOrNull { b < p.b || it.e <= p.s }?.let { return it }
        return from(Position(0, 0))
    }
}

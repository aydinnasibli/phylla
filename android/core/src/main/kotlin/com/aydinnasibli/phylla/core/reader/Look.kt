// How each kind of block looks. Measuring (for pagination) and drawing use
// exactly these values, so a measured page is the page you see.
package com.aydinnasibli.phylla.core.reader

import com.aydinnasibli.phylla.core.engine.BOLD
import com.aydinnasibli.phylla.core.engine.Block
import com.aydinnasibli.phylla.core.engine.BlockKind
import com.aydinnasibli.phylla.core.engine.ITALIC
import com.aydinnasibli.phylla.core.engine.MONO
import com.aydinnasibli.phylla.core.engine.Run
import com.aydinnasibli.phylla.core.engine.SMALLCAPS
import com.aydinnasibli.phylla.core.engine.SUB
import com.aydinnasibli.phylla.core.engine.SUP
import com.aydinnasibli.phylla.core.engine.jsNum
import com.aydinnasibli.phylla.core.engine.jsRound
import com.aydinnasibli.phylla.core.engine.makeRun
import com.aydinnasibli.phylla.core.library.ReaderSettings
import com.aydinnasibli.phylla.core.library.Weight
import java.util.Collections
import java.util.WeakHashMap

data class Look(
    val fontSize: Double,
    val lineHeight: Int,
    /** Font id and weight; the concrete family comes from the font list (library Fonts). */
    val font: String,
    val weight: Weight,
    val bold: Boolean,
    val letterSpacing: Double,
    /** "left", "right", "center" or "justify", as CSS names them. */
    val textAlign: String,
    val marginTop: Int,
    val marginBottom: Int,
    val paddingLeft: Int,
    /** Text prepended to the block (first-line indent). */
    val prefix: String,
    /** Hyphenate: the book's language code, or "" to guess from the text. Null = off. */
    val hyph: String? = null,
)

/** The native text's monospace family (Android). */
const val MONO_FONT = "monospace"

/** An em space and an en space: the first-line indent. */
const val INDENT = "\u2003\u2002"

private fun round(x: Double): Int = jsRound(x).toInt()

/** A block going on from the one before (Block.c). */
internal fun continues(b: Block): Boolean = (b.c ?: 0) != 0

fun lineHeightOf(s: ReaderSettings): Int = round(s.fontSize * s.lineSpacing)

/** Everything that changes where lines break; part of the page cache key. */
fun layoutKeyOf(s: ReaderSettings): String =
    listOf(jsNum(s.fontSize), jsNum(s.lineSpacing), jsNum(s.letterSpacing), jsNum(s.paraSpacing), s.font, s.weight.code, s.align.code, s.indent, s.hyphenate)
        .joinToString("|")

/**
 * `lang` is the book's language (from its metadata), used for hyphenation.
 * A block the book centres or sets right is drawn so, without an indent.
 */
fun lookOf(b: Block, s: ReaderSettings, lang: String? = null): Look {
    val look = kindLook(b, s, lang)
    if (b.a.isNullOrEmpty()) return look
    return look.copy(textAlign = if (b.a == "c") "center" else "right", prefix = "")
}

private fun kindLook(b: Block, s: ReaderSettings, lang: String?): Look {
    val fs = s.fontSize
    val lh = lineHeightOf(s)
    val gap = round(lh * s.paraSpacing)
    val cont = continues(b)
    val body = Look(
        fontSize = fs,
        lineHeight = lh,
        font = s.font,
        weight = s.weight,
        bold = false,
        letterSpacing = s.letterSpacing,
        textAlign = s.align.code,
        marginTop = if (cont) 0 else gap,
        marginBottom = 0,
        paddingLeft = 0,
        prefix = if (s.indent && !cont) INDENT else "",
        hyph = if (s.hyphenate && (b.k == BlockKind.P || b.k == BlockKind.Q || b.k == BlockKind.V)) lang ?: "" else null,
    )
    return when (b.k) {
        BlockKind.H -> {
            val level = b.l ?: 1
            val scale = when (level) {
                1 -> 1.45
                2 -> 1.3
                3 -> 1.15
                else -> 1.05
            }
            val size = round(fs * scale)
            body.copy(
                fontSize = size.toDouble(),
                lineHeight = round(size * 1.3),
                bold = true,
                textAlign = "center",
                marginTop = if (cont) 0 else round(lh * (if (level <= 2) 1.5 else 1.0)),
                marginBottom = round(lh * 0.6),
                prefix = "",
            )
        }
        BlockKind.Q -> body.copy(
            fontSize = round(fs * 0.94).toDouble(),
            paddingLeft = round(fs * 1.5),
            marginTop = if (cont) 0 else maxOf(gap, round(lh * 0.3)),
            prefix = "",
        )
        BlockKind.V -> body.copy(textAlign = "left", paddingLeft = round(fs * 1.5), marginTop = 0, prefix = "")
        BlockKind.PRE -> {
            val size = round(fs * 0.82)
            body.copy(fontSize = size.toDouble(), lineHeight = round(size * 1.35), textAlign = "left", letterSpacing = 0.0, prefix = "")
        }
        else -> body
    }
}

/**
 * A block as drawn: indent prefix first, then the text with soft hyphens
 * inserted when hyphenating. Positions in the book (block text offsets) and
 * on screen (drawn offsets) are converted with toDrawn()/toBlock().
 */
class Drawn(
    val runs: List<Run>,
    val text: String,
    val prefix: Int,
    /** Block offsets with a soft hyphen inserted before them, ascending. */
    val hyphens: IntArray,
)

// Blocks are compared by value here, which is right: what's drawn depends only on what's in them.
private val drawnCache: MutableMap<Block, HashMap<String, Drawn>> = Collections.synchronizedMap(WeakHashMap())

fun drawn(b: Block, look: Look): Drawn {
    val key = "${look.prefix}|${look.hyph ?: "-"}"
    drawnCache[b]?.let { per -> synchronized(per) { per[key] }?.let { return it } }
    var runs: List<Run> = b.r ?: emptyList()
    var hyphens = IntArray(0)
    if (look.hyph != null && runs.isNotEmpty()) {
        val sb = StringBuilder()
        for (r in runs) sb.append(r.text)
        val text = sb.toString()
        val lang = pickLanguage(look.hyph.ifEmpty { null }, text)
        if (lang != null) hyphens = hyphenPoints(text, lang)
        if (hyphens.isNotEmpty()) runs = insertSoftHyphens(runs, hyphens)
    }
    if (look.prefix.isNotEmpty()) runs = listOf(Run(look.prefix)) + runs
    val sb = StringBuilder()
    for (r in runs) sb.append(r.text)
    val d = Drawn(runs, sb.toString(), look.prefix.length, hyphens)
    val per = synchronized(drawnCache) { drawnCache.getOrPut(b) { HashMap() } }
    synchronized(per) { per[key] = d }
    return d
}

private fun insertSoftHyphens(runs: List<Run>, points: IntArray): List<Run> {
    val out = ArrayList<Run>(runs.size)
    var pos = 0
    var k = 0
    for (r in runs) {
        val t = r.text
        val piece = StringBuilder(t.length + 4)
        var from = 0
        while (k < points.size && points[k] < pos + t.length) {
            val at = points[k] - pos
            piece.append(t, from, at).append('­')
            from = at
            k++
        }
        piece.append(t, from, t.length)
        out.add(makeRun(piece.toString(), r.style, r.link))
        pos += t.length
    }
    return out
}

/** Book offset -> drawn offset. */
fun toDrawn(d: Drawn, o: Int): Int {
    var n = 0
    while (n < d.hyphens.size && d.hyphens[n] <= o) n++
    return d.prefix + o + n
}

/** Drawn offset -> book offset. */
fun toBlock(d: Drawn, i: Int): Int {
    val k = i - d.prefix
    if (k <= 0) return 0
    // Hyphen n sits at drawn (unprefixed) offset hyphens[n] + n.
    var n = 0
    while (n < d.hyphens.size && d.hyphens[n] + n < k) n++
    return k - n
}

fun drawnRuns(b: Block, look: Look): List<Run> = drawn(b, look).runs

fun drawnText(b: Block, look: Look): String = drawn(b, look).text

/**
 * A run's own style over its block's look, for native text (previews drawn
 * outside the page): null for plain text. `fontFamily` is MONO_FONT for code;
 * otherwise the look's font with `bold` and `italic`.
 */
data class RunTextStyle(
    val fontFamily: String? = null,
    val bold: Boolean = false,
    val italic: Boolean = false,
    val fontSize: Double? = null,
    val smallCaps: Boolean = false,
)

fun runTextStyle(bits: Int, look: Look): RunTextStyle? {
    if (bits == 0) return null
    val mono = bits and MONO != 0
    val face = !mono && bits and (BOLD or ITALIC) != 0
    return RunTextStyle(
        fontFamily = if (mono) MONO_FONT else null,
        bold = face && (look.bold || bits and BOLD != 0),
        italic = face && bits and ITALIC != 0,
        fontSize = if (bits and (SUP or SUB) != 0) round(look.fontSize * 0.7).toDouble() else null,
        smallCaps = bits and SMALLCAPS != 0,
    )
}

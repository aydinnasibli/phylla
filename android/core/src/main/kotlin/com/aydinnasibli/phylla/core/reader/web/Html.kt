// A chunk's blocks as HTML for the page. Each block element carries data-b
// and holds exactly the block's drawn text (Look.kt drawn(): the indent and
// soft hyphens included), so offsets on the page are drawn offsets.
//
// A long paragraph is stored as several blocks (the first, then continuation
// blocks, `c`): they're drawn as one paragraph, a wrapper (data-w) holding
// each block as an inline part, so its lines run on where the blocks meet.
package com.aydinnasibli.phylla.core.reader.web

import com.aydinnasibli.phylla.core.engine.BOLD
import com.aydinnasibli.phylla.core.engine.Block
import com.aydinnasibli.phylla.core.engine.BlockKind
import com.aydinnasibli.phylla.core.engine.CHUNK_BLOCKS
import com.aydinnasibli.phylla.core.engine.CHUNK_CHARS
import com.aydinnasibli.phylla.core.engine.ITALIC
import com.aydinnasibli.phylla.core.engine.MONO
import com.aydinnasibli.phylla.core.engine.Run
import com.aydinnasibli.phylla.core.engine.SMALLCAPS
import com.aydinnasibli.phylla.core.engine.SUB
import com.aydinnasibli.phylla.core.engine.SUP
import com.aydinnasibli.phylla.core.engine.isJsSpace
import com.aydinnasibli.phylla.core.engine.jsNum
import com.aydinnasibli.phylla.core.engine.makeRun
import com.aydinnasibli.phylla.core.library.ReaderSettings
import com.aydinnasibli.phylla.core.reader.ImageInfo
import com.aydinnasibli.phylla.core.reader.continues
import com.aydinnasibli.phylla.core.reader.drawn
import com.aydinnasibli.phylla.core.reader.jsToFixed
import com.aydinnasibli.phylla.core.reader.lookOf

/**
 * Text as HTML, every character still one character in the page, so offsets
 * after it stay put: a NUL (which the HTML parser drops) becomes U+FFFD, a
 * carriage return (which it merges into a line feed after it) a space.
 */
fun escapeHtml(s: String): String {
    var i = 0
    while (i < s.length) {
        val c = s[i]
        if (c == '&' || c == '<' || c == '>' || c == '"' || c == '\r' || c == '\u0000') break
        i++
    }
    if (i == s.length) return s
    val sb = StringBuilder(s.length + 16)
    sb.append(s, 0, i)
    while (i < s.length) {
        when (val c = s[i++]) {
            '&' -> sb.append("&amp;")
            '<' -> sb.append("&lt;")
            '>' -> sb.append("&gt;")
            '"' -> sb.append("&quot;")
            '\r' -> sb.append(' ')
            '\u0000' -> sb.append('�')
            else -> sb.append(c)
        }
    }
    return sb.toString()
}

private fun runHtml(r: Run, out: StringBuilder) {
    val text = escapeHtml(r.text)
    val bits = r.style
    val link = r.link?.takeIf { it.isNotEmpty() }
    val cls = ArrayList<String>(2)
    if (bits and BOLD != 0) cls.add("b")
    if (bits and ITALIC != 0) cls.add("i")
    if (bits and MONO != 0) cls.add("mono")
    if (bits and SUP != 0) cls.add("sup")
    if (bits and SUB != 0) cls.add("sub")
    if (bits and SMALLCAPS != 0) cls.add("sc")
    if (link != null) cls.add("a")
    if (cls.isEmpty()) {
        out.append(text)
        return
    }
    out.append("<span class=\"").append(cls.joinToString(" ")).append('"')
    if (link != null) out.append(" data-link=\"").append(escapeHtml(link)).append('"')
    out.append('>').append(text).append("</span>")
}

/** The class a block's look is styled by (see Css.kt). */
fun blockClass(b: Block): String {
    if (b.k == BlockKind.H) return "h${minOf(6, maxOf(1, b.l ?: 1))}"
    return b.k.code
}

/** Its classes: its look, and the alignment the book gives it. */
private fun classes(b: Block, continued: Boolean): String =
    blockClass(b) + (if (continued) " c" else "") + when (b.a) {
        "c" -> " ac"
        "r" -> " ar"
        else -> ""
    }

/** A footnote mark ("¹", "[12]", "*"): a superscript or a link, short and without spaces. */
private fun isNoteMark(r: Run): Boolean {
    val t = r.text
    return (r.style and SUP != 0 || !r.link.isNullOrEmpty()) && t.isNotEmpty() && t.length <= 8 && t.none { isJsSpace(it) }
}

private fun withText(r: Run, text: String): Run = makeRun(text, r.style, r.link)

private fun isMark(cp: Int): Boolean = when (Character.getType(cp)) {
    Character.NON_SPACING_MARK.toInt(), Character.COMBINING_SPACING_MARK.toInt(), Character.ENCLOSING_MARK.toInt() -> true
    else -> false
}

/** Where the last letter (or mark) of a text starts, with any accents on it; -1 if it ends in a space or soft hyphen. */
private fun lastLetter(t: String): Int {
    if (t.isEmpty()) return -1
    var j = t.length
    while (j > 0) {
        val cp = Character.codePointBefore(t, j)
        if (!isMark(cp)) break
        j -= Character.charCount(cp)
    }
    if (j == 0) return 0
    val cp = Character.codePointBefore(t, j)
    val start = j - Character.charCount(cp)
    val ok = cp != 0xAD && !(cp < 0x10000 && isJsSpace(cp.toChar()))
    return when {
        ok -> start
        j < t.length -> j
        else -> -1
    }
}

/**
 * A block's drawn runs as HTML. A footnote mark never starts a line: the
 * space before it is drawn as one that doesn't break (U+00A0: one character
 * for one, so offsets stay as they are), and one straight after a word
 * ("word.[1]") is kept on the line with the word's last letter.
 */
private fun runsHtml(blk: Block, settings: ReaderSettings, lang: String?, out: StringBuilder) {
    val runs = drawn(blk, lookOf(blk, settings, lang)).runs
    var k = 0
    while (k < runs.size) {
        val r = runs[k]
        val next = runs.getOrNull(k + 1)
        val t = r.text
        if (next == null || !isNoteMark(next) || isNoteMark(r)) {
            runHtml(r, out)
        } else if (t.endsWith(' ')) {
            runHtml(withText(r, t.substring(0, t.length - 1) + ' '), out)
        } else {
            val at = lastLetter(t)
            if (at < 0) {
                runHtml(r, out)
                k++
                continue
            }
            val head = t.substring(0, at)
            if (head.isNotEmpty()) runHtml(withText(r, head), out)
            out.append("<span class=\"nw\">")
            runHtml(withText(r, t.substring(at)), out)
            runHtml(next, out)
            out.append("</span>")
            k++
        }
        k++
    }
}

/** One block as HTML. `image`: its picture, for an image block (null: none to show). */
fun blockHtml(blk: Block, b: Int, settings: ReaderSettings, lang: String?, image: ImageInfo? = null): String {
    val out = StringBuilder()
    blockHtml(blk, b, settings, lang, image, out)
    return out.toString()
}

private fun blockHtml(blk: Block, b: Int, settings: ReaderSettings, lang: String?, image: ImageInfo?, out: StringBuilder) {
    when (blk.k) {
        BlockKind.SP -> out.append("<div data-b=\"").append(b).append("\" class=\"sp\"></div>")
        BlockKind.HR -> out.append("<div data-b=\"").append(b).append("\" class=\"hr\"><i></i></div>")
        BlockKind.IMG -> {
            if (image == null) {
                out.append("<div data-b=\"").append(b).append("\" class=\"img\"></div>")
                return
            }
            val (uri, width, height) = image
            // Its own shape, never over twice its size, as wide as the column at most and as high as a page (Css.kt --page-h).
            val shape = if (height > 0) width.toDouble() / height else 1.0
            out.append("<div data-b=\"").append(b).append("\" class=\"img\"><img src=\"").append(escapeHtml(uri))
                .append("\" width=\"").append(width).append("\" height=\"").append(height)
                .append("\" style=\"width:min(100%,").append(width * 2).append("px,calc(var(--page-h) * ")
                .append(jsNum(jsToFixed(shape, 5).toDouble())).append("));height:auto\" alt=\"\"></div>")
        }
        else -> {
            val cls = classes(blk, continues(blk))
            val tag = if (blk.k == BlockKind.H) cls.substring(0, 2) else "p"
            out.append('<').append(tag).append(" data-b=\"").append(b).append("\" class=\"").append(cls).append("\">")
            runsHtml(blk, settings, lang, out)
            out.append("</").append(tag).append('>')
        }
    }
}

/** A paragraph's blocks (the first, or a continuation going on from the chunk before, then continuations) as one paragraph. */
private fun paragraphHtml(blocks: List<Block>, from: Int, to: Int, first: Int, settings: ReaderSettings, lang: String?, out: StringBuilder) {
    out.append("<div data-w class=\"").append(classes(blocks[from], continues(blocks[from]))).append("\">")
    for (k in from until to) {
        out.append("<p data-b=\"").append(first + k).append("\">")
        runsHtml(blocks[k], settings, lang, out)
        out.append("</p>")
    }
    out.append("</div>")
}

private fun isText(b: Block) = b.k == BlockKind.P || b.k == BlockKind.Q || b.k == BlockKind.V || b.k == BlockKind.PRE || b.k == BlockKind.H

/** A chunk's blocks as HTML, a paragraph (or a paragraph in parts) at a time; `pause` between them. */
private fun chunkPieces(blocks: List<Block>, first: Int, settings: ReaderSettings, lang: String?, images: Map<String, ImageInfo?>, out: StringBuilder, pause: (() -> Unit)?) {
    var k = 0
    while (k < blocks.size) {
        val blk = blocks[k]
        var end = k + 1
        if (isText(blk)) while (end < blocks.size && continues(blocks[end]) && blocks[end].k == blk.k) end++
        // A paragraph in parts, or the rest of one from the chunk before (which the page may join to it).
        if (end - k > 1 || (k == 0 && continues(blk) && isText(blk))) paragraphHtml(blocks, k, end, first, settings, lang, out)
        else blockHtml(blk, first + k, settings, lang, blk.s?.takeIf { it.isNotEmpty() }?.let { images[it] }, out)
        k = end
        pause?.invoke()
    }
}

/** A chunk's blocks (the first one is block `first`), with the pictures of its image blocks. */
fun chunkHtml(blocks: List<Block>, first: Int, settings: ReaderSettings, lang: String?, images: Map<String, ImageInfo?>): String {
    val out = StringBuilder()
    chunkPieces(blocks, first, settings, lang, images, out, null)
    return out.toString()
}

/**
 * The same, made a paragraph at a time with `pause` called after each: work
 * in the background can stop there (throw) or let other work go first.
 */
fun chunkHtmlSliced(blocks: List<Block>, first: Int, settings: ReaderSettings, lang: String?, images: Map<String, ImageInfo?>, pause: () -> Unit): String {
    val out = StringBuilder()
    chunkPieces(blocks, first, settings, lang, images, out, pause)
    return out.toString()
}

/** Whether chunk `x` was cut where it was only for its size (chapters always start a chunk of their own). */
private fun cutForSize(chars: Int, blocks: Int): Boolean =
    // The converter (engine writer) starts a new chunk at CHUNK_CHARS characters or CHUNK_BLOCKS blocks.
    chars >= CHUNK_CHARS || blocks >= CHUNK_BLOCKS

/**
 * Whether chunk `c` goes on from the chunk before on its last page (Chunk.joins)
 * rather than starting a page of its own: where a chapter was cut into chunks
 * only for size, the chunks of each pair (its first and second, third and
 * fourth...) are laid out as one. Longer runs would make a page depend on
 * chunks the page doesn't have. `opens`: the chunks that start a chapter
 * (Manifest.opens); a book converted before the converter told them has its
 * chapters' starts told from size, where the chunk before ends short of the
 * limit. `chars(x)` and `blocks(x)`: chunk x's size.
 */
fun joinsBefore(c: Int, chars: (Int) -> Int, blocks: (Int) -> Int, opens: Collection<Int>? = null): Boolean {
    val chapters = opens as? Set<Int> ?: opens?.toHashSet()
    fun opensAt(x: Int) = if (chapters != null) x in chapters else !cutForSize(chars(x - 1), blocks(x - 1))
    if (c <= 0 || opensAt(c)) return false
    // Where this run of chunks cut for size starts: the chapter's first chunk.
    var start = c - 1
    while (start > 0 && !opensAt(start)) start--
    return (c - start) % 2 == 1
}

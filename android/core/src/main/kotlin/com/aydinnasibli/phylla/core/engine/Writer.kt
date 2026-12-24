// Collects inline text into blocks and blocks into chunk files.
package com.aydinnasibli.phylla.core.engine

import java.text.Normalizer
import kotlin.math.ceil

/** Target characters per chunk file (~10-15 pages). */
const val CHUNK_CHARS = 30_000
/** Most blocks per chunk file (many short lines: a contents list, verse). */
const val CHUNK_BLOCKS = 600
/** Paragraphs longer than this are split so no single text view is ever huge. */
const val MAX_BLOCK = 2_000

private fun isWs(c: Char) = c == ' ' || c == '\n' || c == '\r' || c == '\t' || c == '\u000C' || c == '\u000B'

// Combining marks: text written decomposed (as macOS tools often save it) needs composing.
private fun isCombining(c: Char) = (c in '̀'..'ͯ') || (c in '҃'..'҉') || (c in 'ᄀ'..'ᇿ') ||
    (c in '᷀'..'᷿') || (c in '⃐'..'⃿') || c == '゙' || c == '゚' || (c in '︠'..'︯')

private fun hasCombining(s: String): Boolean {
    for (c in s) if (c.code >= 0x300 && isCombining(c)) return true
    return false
}

/**
 * Text as it's stored: composed (NFC), so the same word is the same
 * characters whoever made the file and search finds it, and without NUL
 * characters, which would cut the text short where it's handed on.
 */
fun cleanText(s: String, composed: Boolean = false): String {
    val t = if (s.indexOf('\u0000') >= 0) s.replace('\u0000', '�') else s
    return if (!composed && hasCombining(t)) Normalizer.normalize(t, Normalizer.Form.NFC) else t
}

// Page space, measured in lines of body text on a phone held upright (about
// 36 characters each), so that pages per weight hardly vary from chunk to
// chunk: a paragraph takes whole lines, a heading its bigger lines and the
// space around it, a picture a good part of a page. (Characters alone would
// make a chunk of short lines or pictures look many times shorter than it is.)
private const val LINE_CHARS = 36.0
/** A picture of unknown size: about half a page. */
private const val IMAGE_LINES = 12.0
// The page of a phone held upright, in CSS pixels at the reader's default text size.
private const val COLUMN_PX = 340.0
private const val PAGE_PX = 680.0
private const val LINE_PX = 29.0

/** Lines a picture `w` × `h` pixels takes: shown at most a column wide and a page high, as the reader page does. */
fun pictureLines(w: Double, h: Double): Double = maxOf(1.0, minOf(PAGE_PX, h * minOf(1.0, COLUMN_PX / w)) / LINE_PX)

/** Characters of text sampled from a chunk for guessing the language. */
private const val SAMPLE_CHARS = 1000

/** Lines the runs' text takes at `perLine` characters a line, each forced line break starting a new one. */
private fun linesOf(runs: List<Run>, perLine: Double): Double {
    var lines = 0.0
    var line = 0
    for (r in runs) {
        val t = r.text
        var from = 0
        var nl = t.indexOf('\n')
        while (nl >= 0) {
            lines += maxOf(1.0, ceil((line + nl - from) / perLine))
            line = 0
            from = nl + 1
            nl = t.indexOf('\n', from)
        }
        line += t.length - from
    }
    return lines + maxOf(1.0, ceil(line / perLine))
}

/** How much page space a block takes, in lines (see LINE_CHARS). */
fun blockWeight(b: Block): Double = when (b.k) {
    BlockKind.IMG -> IMAGE_LINES
    BlockKind.SP, BlockKind.HR -> 1.0
    BlockKind.H -> {
        // Bigger letters, and space above and below: level 1 is 1.45 times the body size.
        val level = b.l ?: 1
        val scale = when (level) {
            1 -> 1.45
            2 -> 1.3
            3 -> 1.15
            else -> 1.05
        }
        val lines = linesOf(b.r ?: emptyList(), LINE_CHARS / scale) * scale * 0.87
        if (b.c != null) lines else lines + (if (level <= 2) 2.1 else 1.6)
    }
    // Smaller but wider (monospaced) letters on shorter lines.
    BlockKind.PRE -> linesOf(b.r ?: emptyList(), LINE_CHARS) * 0.74
    BlockKind.Q, BlockKind.V -> linesOf(b.r ?: emptyList(), LINE_CHARS * 0.93)
    else -> linesOf(b.r ?: emptyList(), LINE_CHARS)
}

private class PendingRun(val text: StringBuilder, val style: Int, val link: String?)

/** A place marked in the block being built, `at` characters into its text so far. Filled in when the block is written. */
class MarkedPlace(var b: Int, var o: Int) {
    fun position() = Position(b, o)
}

private class Mark(val place: MarkedPlace, var at: Int)

/**
 * `composed`: the text can't hold combining marks (it's decoded from a
 * one-byte encoding), so it needn't be checked for them.
 */
class BookWriter(private val sink: BookSink, private val composed: Boolean = false) {
    var totalBlocks = 0
        private set
    var totalChars = 0
        private set
    val chunks = ArrayList<ChunkStart>()
    /** Page space of each chunk written (Manifest.weights). */
    val weights = ArrayList<Int>()
    /** The chunks after the first that start a chapter, not cut for size (Manifest.opens). */
    val opens = ArrayList<Int>()
    /** Level 1-2 headings, used as a table of contents when the book has none. */
    val headings = ArrayList<TocEntry>()

    private var chunk = ArrayList<Block>()
    private var chunkChars = 0
    private var chunkWeight = 0.0
    /** Text from the start of every `sampleStride`-th chunk, for telling the book's language. */
    private var samples = ArrayList<String>()
    private var sampleStride = 1
    private val sample = StringBuilder()

    private var kind = BlockKind.P
    private var level = 0
    private var align: String? = null
    private var runs = ArrayList<PendingRun>()
    private var curLen = 0
    private var pendingSpace = false
    /** The text so far ends with a line break: whitespace after it is source indentation. */
    private var lineStart = false
    private var continuation = false
    private var wantChunkBreak = false
    /** Places marked in the block being built (in text order). */
    private var marks = ArrayList<Mark>()
    /** A chapter starts with the next block: the chunk it starts (or begins) opens a chapter. */
    private var opening = false
    /** The chunk being filled opens a chapter. */
    private var chunkOpens = false

    /** Index the block currently being built (or the next one) will get. */
    val blockIndex: Int get() = totalBlocks

    /** The block being built has text in it already. */
    val inBlock: Boolean get() = curLen > 0

    /**
     * This place inside the block being built (an element with an id begins
     * here): its block, and the offset in that block's text of the character
     * that follows (the block's end if none does). Filled in when the block is
     * written, as a long paragraph may be split by then. Null when no text is
     * waiting: the place is the start of the next block, blockIndex.
     */
    fun mark(): MarkedPlace? {
        if (curLen == 0) return null
        val place = MarkedPlace(totalBlocks, 0)
        marks.add(Mark(place, curLen))
        return place
    }

    /** Kind used for text that follows. Ends the current block if the kind changes. */
    fun setKind(kind: BlockKind, level: Int = 0) {
        if (kind != this.kind || level != this.level) {
            endBlock()
            this.kind = kind
            this.level = level
        }
    }

    /** Alignment (from the book's styles) of text that follows. Ends the current block if it changes. */
    fun setAlign(align: String?) {
        if (align != this.align) {
            endBlock()
            this.align = align
        }
    }

    /** Add inline text. `link` marks it as part of an internal link (e.g. a footnote reference). */
    fun text(input: String, style: Int = 0, link: String? = null) {
        if (input.isEmpty()) return
        var s = if (input.indexOf('­') >= 0) input.replace("­", "") else input
        if (s.isEmpty()) return
        s = cleanText(s, composed)
        // Text cut between a letter and its accent (where a slice of the file ended): compose them.
        if (curLen > 0 && !composed && !pendingSpace && isCombining(s[0])) {
            var i = 1
            while (i < s.length && isCombining(s[i])) i++
            composeTail(s.substring(0, i))
            s = s.substring(i)
            if (s.isEmpty()) return
        }
        if (kind == BlockKind.PRE) {
            append(if (s.indexOf('\r') >= 0) s.replace("\r\n", "\n").replace('\r', '\n') else s, style, link)
            return
        }
        val lead = isWs(s[0])
        val trail = isWs(s[s.length - 1])
        var core = if (s.indexOf("  ") >= 0 || needsCollapse(s)) collapseWs(s) else s
        // After collapsing there is at most one space at each end.
        val a = if (core.isNotEmpty() && core[0] == ' ') 1 else 0
        val b = if (core.length > a && core[core.length - 1] == ' ') core.length - 1 else core.length
        if (a != 0 || b < core.length) core = core.substring(a, b)
        if (core.isEmpty()) {
            if (lead && curLen > 0 && !lineStart) pendingSpace = true
            return
        }
        // The gap belongs to the text before it, so a space never turns italic or bold.
        // (Except superscript/subscript: a raised space after a note number looks odd.)
        // No gap at the start of a line: that's the source file's indentation.
        if ((lead || pendingSpace) && curLen > 0 && !lineStart) append(" ", runs[runs.size - 1].style and (SUP or SUB).inv(), null)
        append(core, style, link)
        pendingSpace = trail
    }

    private fun needsCollapse(s: String): Boolean {
        for (c in s) if (c == '\t' || c == '\n' || c == '\r' || c == '\u000C' || c == '\u000B') return true
        return false
    }

    /** s.replace(/[ \t\n\r\f\v]+/g, ' ') */
    private fun collapseWs(s: String): String {
        val sb = StringBuilder(s.length)
        var inWs = false
        for (c in s) {
            if (isWs(c)) {
                if (!inWs) sb.append(' ')
                inWs = true
            } else {
                sb.append(c)
                inWs = false
            }
        }
        return sb.toString()
    }

    /** Join combining marks to the end of the text so far, composed (NFC). */
    private fun composeTail(marksText: String) {
        val last = runs[runs.size - 1]
        val t = last.text
        val tailStart = maxOf(0, t.length - 4)
        val tail = t.substring(tailStart)
        val composedText = Normalizer.normalize(tail + marksText, Normalizer.Form.NFC)
        t.setLength(tailStart)
        t.append(composedText)
        curLen += composedText.length - tail.length
        var i = marks.size - 1
        while (i >= 0 && marks[i].at > curLen) {
            marks[i].at = curLen
            i--
        }
    }

    /** Hard line break inside the current block. */
    fun lineBreak() {
        if (curLen > 0) {
            append("\n", 0, null)
            lineStart = true
        }
        pendingSpace = false
    }

    fun endBlock() {
        pendingSpace = false
        lineStart = false
        if (curLen == 0) return
        val pending = runs
        val first = pending[0].text
        val last = pending[pending.size - 1].text
        var out: List<Run> = pending.map { makeRun(it.text.toString(), it.style, it.link) }
        var len = curLen
        var start = 0
        // Only blocks starting or ending in whitespace (line breaks, <pre>) need trimming.
        if (isWs(first[0]) || isWs(last[last.length - 1])) {
            val text = out.joinToString("") { it.text }
            start = 0
            while (start < text.length && isJsSpace(text[start])) start++
            if (start == text.length) {
                resetCurrent()
                continuation = false
                return
            }
            val end = jsTrimEnd(text).length
            out = sliceRuns(out, start, end)
            len = end - start
        }
        if (marks.isNotEmpty()) place(Int.MAX_VALUE, start, len)
        commit(makeBlock(out), len)
        resetCurrent()
        continuation = false
    }

    /** A picture; `lines`: the page space it takes, when its size is known (pictureLines). */
    fun image(key: String, lines: Double? = null) {
        endBlock()
        commit(Block(BlockKind.IMG, s = key), 1, lines)
    }

    fun separator() {
        endBlock()
        commit(Block(BlockKind.HR))
    }

    fun emptyLine() {
        endBlock()
        commit(Block(BlockKind.SP))
    }

    /** A new chapter starts here: begin a fresh chunk so it starts on a new page. */
    fun chapterBreak() {
        endBlock()
        if (chunk.isNotEmpty()) wantChunkBreak = true
        // (Also when the chunk before was just filled up: the next one still starts a chapter.)
        opening = true
    }

    fun finish() {
        endBlock()
        flushChunk()
    }

    /** Some of the book's text, from all through it: up to about 50 KB. */
    fun textSample(): String = samples.joinToString(" ")

    private fun makeBlock(runs: List<Run>): Block = Block(
        k = kind,
        r = runs,
        l = if (kind == BlockKind.H) (if (level != 0) level else 1) else null,
        c = if (continuation) 1 else null,
        a = align,
    )

    private fun append(s: String, style: Int, link: String?) {
        // A place marked where a gap or line break now goes is where the next word starts.
        if (marks.isNotEmpty() && isWs(s[0])) {
            var n = 1
            while (n < s.length && isWs(s[n])) n++
            var i = marks.size - 1
            while (i >= 0 && marks[i].at == curLen) {
                marks[i].at += n
                i--
            }
        }
        val last = runs.lastOrNull()
        if (last != null && last.style == style && last.link == link) last.text.append(s)
        else runs.add(PendingRun(StringBuilder(s), style, link))
        curLen += s.length
        lineStart = false
        if (curLen > MAX_BLOCK + MAX_BLOCK / 2) splitLong()
    }

    /** Emit full-size pieces of an over-long paragraph, keeping the tail open. */
    private fun splitLong() {
        val all = runs.map { makeRun(it.text.toString(), it.style, it.link) }
        val text = all.joinToString("") { it.text }
        var pos = 0
        while (text.length - pos > MAX_BLOCK + MAX_BLOCK / 2) {
            var cut = text.lastIndexOf(' ', pos + MAX_BLOCK)
            if (cut <= pos + MAX_BLOCK / 2) {
                cut = pos + MAX_BLOCK
                // Don't split a surrogate pair (emoji and rare CJK).
                if (text[cut - 1].isHighSurrogate()) cut--
            } else {
                cut += 1
            }
            val piece = sliceRuns(all, pos, cut)
            if (marks.isNotEmpty()) place(cut, pos, cut - pos)
            commit(makeBlock(piece), cut - pos)
            continuation = true
            pos = cut
        }
        for (m in marks) m.at -= pos
        val rest = sliceRuns(all, pos, text.length)
        runs = rest.mapTo(ArrayList()) { PendingRun(StringBuilder(it.text), it.style and LINK.inv(), it.link) }
        curLen = text.length - pos
    }

    private fun resetCurrent() {
        runs = ArrayList()
        curLen = 0
        // (Marks left in text that was only spaces: at the start of the next block.)
        for (m in marks) m.place.b = totalBlocks
        marks = ArrayList()
    }

    /**
     * The marks before character `before` of the text being built are in the
     * block about to be written, which holds that text from `start` on and is
     * `len` characters long.
     */
    private fun place(before: Int, start: Int, len: Int) {
        val left = ArrayList<Mark>()
        for (m in marks) {
            if (m.at >= before) {
                left.add(m)
            } else {
                m.place.b = totalBlocks
                m.place.o = maxOf(0, minOf(len, m.at - start))
            }
        }
        marks = left
    }

    private fun commit(b: Block, lenIn: Int = blockLength(b), weight: Double? = null) {
        if (wantChunkBreak) {
            wantChunkBreak = false
            flushChunk()
        }
        if (b.k == BlockKind.H && (b.l ?: 1) <= 2 && b.c == null) {
            val t = jsTrim(collapseSpaces(b.r!!.joinToString("") { it.text }))
            if (t.isNotEmpty()) headings.add(TocEntry(if (t.length > 120) t.substring(0, 117) + "…" else t, (b.l ?: 1) - 1, totalBlocks))
        }
        if (chunk.isEmpty()) {
            chunks.add(ChunkStart(totalBlocks, totalChars))
            chunkOpens = opening && chunks.size > 1
        }
        opening = false
        val len = maxOf(lenIn, 1)
        chunk.add(b)
        chunkChars += len
        chunkWeight += weight ?: blockWeight(b)
        val r = b.r
        if (r != null && sample.length < SAMPLE_CHARS && (chunks.size - 1) % sampleStride == 0) {
            for (run in r) sample.append(run.text)
            sample.append(' ')
        }
        totalChars += len
        totalBlocks++
        if (chunkChars >= CHUNK_CHARS || chunk.size >= CHUNK_BLOCKS) flushChunk()
    }

    private fun flushChunk() {
        if (chunk.isEmpty()) return
        val start = chunks[chunks.size - 1]
        val weight = maxOf(1L, jsRound(chunkWeight)).toInt()
        weights.add(weight)
        val index = chunks.size - 1
        if (chunkOpens) opens.add(index)
        sink.writeChunk(
            index,
            EngineJson.encodeToString(ChunkFile.serializer(), ChunkFile(chunk)),
            ChunkInfo(start.block, start.chars, chunk.size, chunkChars, weight, chunkOpens),
        )
        chunk = ArrayList()
        chunkChars = 0
        chunkWeight = 0.0
        if (sample.isNotEmpty()) {
            samples.add(if (sample.length > SAMPLE_CHARS) sample.substring(0, SAMPLE_CHARS) else sample.toString())
            sample.setLength(0)
            // Keep it spread over the book: past 48 samples, every other one goes and the stride doubles.
            if (samples.size > 48) {
                samples = samples.filterIndexedTo(ArrayList()) { i, _ -> i % 2 == 0 }
                sampleStride *= 2
            }
        }
    }
}

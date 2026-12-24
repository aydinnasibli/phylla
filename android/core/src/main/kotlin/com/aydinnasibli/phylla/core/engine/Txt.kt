// Plain text: detect the encoding and how paragraphs are laid out, then stream
// the file line by line. Lines of any length are fine; a 100 MB file with no
// line breaks at all is fed to the writer in slices, never as one string.
//
// Layouts met in the wild: one paragraph per line; paragraphs separated by
// blank lines; paragraphs starting with an indented line; and any of these
// hard-wrapped at a fixed width (Project Gutenberg wraps at about 70), where a
// paragraph ends at a blank line, an indented line, or a short line ending a
// sentence. Verse keeps its line breaks.
package com.aydinnasibli.phylla.core.engine

// JavaScript's \s, inside a character class.
private const val S = "\\t\\n\\u000B\\f\\r \\u00A0\\u1680\\u2000-\\u200A\\u2028\\u2029\\u202F\\u205F\\u3000\\uFEFF"

private val HEADING_RE = Regex(
    "^(chapter|part|book|volume|letter|prologue|epilogue|introduction|preface|foreword|afterword|appendix|contents|глава|часть|книга|пролог|эпилог|предисловие|послесловие|введение|fəsil|hissə|bolum|kisim|kitap|onsoz|giris|sonsoz|icindekiler|kapitel|teil|chapitre|partie|capitulo|parte|capitolo|rozdział|розділ|частина)(?=\\z|[$S.:,!?0-9…-])",
)
// Turkish chapters by ordinal ("Birinci Bölüm", "On İkinci Kısım", "Son Bölüm") or number first ("1. Bölüm", "IV. KISIM").
private val TR_ORDINAL = Regex(
    "^((on|yirmi|otuz|kirk|elli|altmis|yetmis|seksen|doksan|yuz)[$S]+)?(birinci|ikinci|ucuncu|dorduncu|besinci|altinci|yedinci|sekizinci|dokuzuncu|onuncu|yirminci|otuzuncu|kirkinci|ellinci|altmisinci|yetmisinci|sekseninci|doksaninci|yuzuncu|son)[$S]+(bolum|kisim|kitap|perde)(?=\\z|[$S.:,!?…-])",
)
private val TR_NUMBERED = Regex("^([0-9]{1,3}|[ivxlcdm]{1,7})\\.?[$S]*(bolum|kisim|kitap|perde)(?=\\z|[$S.:,!?…-])")
private val ROMAN_RE = Regex("^[IVXLCDM]{1,8}\\.?\\z")
private val SCENE_BREAK_RE = Regex("^([*][$S]*){3,}\\z|^(-[$S]*){3,}\\z|^#\\z")
private const val LONG_LINE = 64 * 1024

private fun startsIndented(s: String): Boolean {
    if (s.isEmpty()) return false
    val c = s[0]
    return c == ' ' || c == '\t' || c == '　'
}

private val NUMBERED_RE = Regex("^[$S.:—–-]*([0-9]+|[IVXLCDM]+)(?=\\z|[$S.:,—–-])", RegexOption.IGNORE_CASE)
private val ORDINAL_TITLE = Regex("^[$S]*[A-Za-z\\u00c0-\\u024f\\u0400-\\u04ff]{1,12}[$S]*[—–:.][$S]*[^$S]")
private val ONLY_PUNCT = Regex("^[$S.:—–…-]*\\z")
private val ENDS_IN_BRACKET = Regex("[\\])]\\z")
private val HAS_OPEN_BRACKET = Regex("[\\[(]")
private val ENDS_IN_PUNCT = Regex("[.!?,;:]\\z")
private val WRAP_PUNCT = Regex("[.:—–-]")
private val LOWER_WORD = Regex(JS_B + "[a-zçğıöşü]{3,}")
private val SPACES = Regex("[$S]+")

private class HeadingStart(val length: Int, val kind: String)

private fun isAscii(s: String): Boolean {
    for (c in s) if (c.code > 0x7f) return false
    return true
}

/**
 * The heading word or ordinal a line starts with ("Chapter", "Birinci Bölüm",
 * "6. BÖLÜM"), matched folded: capitals, accents and the Turkish dotted and
 * dotless i make no difference. Its length in the line (folding keeps the
 * length, and the longest heading word or ordinal fits in the first 32
 * characters) and its kind ("chapter", "part", "bolum"...); null if none.
 */
private fun headingStart(t: String): HeadingStart? {
    val start = t.take(32)
    val f = if (isAscii(start)) start.lowercase() else fold(start)
    TR_ORDINAL.find(f)?.let { return HeadingStart(it.value.length, it.groupValues[4]) }
    TR_NUMBERED.find(f)?.let { return HeadingStart(it.value.length, it.groupValues[2]) }
    return HEADING_RE.find(f)?.let { HeadingStart(it.value.length, it.groupValues[1]) }
}

/** JS split(/\s+/).length */
private fun wordCount(t: String): Int = t.split(SPACES).size

/**
 * A chapter heading: "Prologue", "Chapter 12", "Part II: The Return",
 * "Глава первая", "Birinci Bölüm", "6. BÖLÜM", "ÖNSÖZ". Not a sentence that
 * happens to start with such a word ("Part of me wanted to stay.").
 */
fun isHeadingLine(t: String): Boolean {
    // (Most lines are rejected at once: too long, or starting in lower case.)
    if (t.length > 80 || (t.isNotEmpty() && t[0] in 'a'..'z')) return false
    if (ROMAN_RE.containsMatchIn(t)) return true
    // The end of something in brackets ("Chapter I.]" closing a caption).
    if (ENDS_IN_BRACKET.containsMatchIn(t) && !HAS_OPEN_BRACKET.containsMatchIn(t)) return false
    val m = headingStart(t) ?: return false
    val rest = t.substring(minOf(m.length, t.length))
    if (ONLY_PUNCT.containsMatchIn(rest)) return true
    if (NUMBERED_RE.containsMatchIn(rest)) return true
    // A word naming which one, then its title: "BOOK FOURTH—SUCCOR FROM BELOW…", "Chapter One: The Start".
    if (ORDINAL_TITLE.containsMatchIn(rest)) return true
    return wordCount(t) <= 5 && !ENDS_IN_PUNCT.containsMatchIn(t)
}

/** What a heading line is a heading of, folded ("chapter", "part", "bolum"...; "roman" for "XII"). */
private fun headingKind(t: String): String {
    if (ROMAN_RE.containsMatchIn(t)) return "roman"
    return headingStart(t)?.kind ?: ""
}

/**
 * A heading line wrapped onto a second: "CHAPTER 56. Of the Less Erroneous
 * Pictures of Whales, and the True" + "Pictures of Whaling Scenes." Its
 * number or keyword is soon followed by punctuation, with no lower-case word
 * before it (not "Part 2 of the agreement says…").
 */
private fun wrapsAsHeading(first: String, second: String): Boolean {
    val t = "$first $second"
    if (t.length > 160) return false
    val m = headingStart(t) ?: return false
    val rest = t.substring(m.length)
    val p = WRAP_PUNCT.find(rest)?.range?.first ?: -1
    return p in 0..12 && !LOWER_WORD.containsMatchIn(rest.substring(0, p))
}

/** How paragraphs are laid out in a file. */
data class TxtLayout(
    /** The width lines are hard-wrapped at; 0 if they aren't (a line is a paragraph, or verse). */
    val wrap: Int = 0,
    /** Blank lines separate the paragraphs. */
    val blank: Boolean = false,
    /** A paragraph starts with an indented line. */
    val indent: Boolean = false,
    /** Lines grouped between blank lines are verse: their breaks stay. */
    val verse: Boolean = false,
)

private fun isSpace(c: Char) = c == ' ' || c == '\t' || c == ' ' || c == '　' || (c in '\n'..'\r')

private fun firstWord(t: String): Int {
    var i = 0
    while (i < t.length && !isSpace(t[i])) i++
    return i
}

private const val CLOSERS = "\"'”’»)]_*"

/** Ends a sentence: . ! ? … or : (before a list), maybe inside closing quotes or brackets. */
private fun endsSentence(t: String): Boolean {
    var i = t.length - 1
    while (i > 0 && CLOSERS.indexOf(t[i]) >= 0) i--
    return i >= 0 && ".!?…:".indexOf(t[i]) >= 0
}

/** The line's first letter is a capital. */
private fun upperStart(t: String): Boolean {
    var i = 0
    while (i < t.length && i < 4) {
        val c = t[i].toString()
        val lower = c.lowercase()
        if (lower != c.uppercase()) return c != lower
        i++
    }
    return false
}

/** A line's length as laid out in the file: its indentation counts, trailing spaces don't. */
private fun visualLength(raw: String): Int {
    var n = raw.length
    while (n > 0 && isSpace(raw[n - 1])) n--
    return n
}

private class LinePair(val len: Int, val fw: Int, val end: Boolean)

/**
 * The layout of a file, from samples of its lines (each list is a run of
 * consecutive lines). Hard wrapping shows as most lines being nearly as long
 * as the longest, with the next line's first word never fitting on a line
 * (verse lines can be just as even, but the next word often would fit).
 */
fun detectLayout(samples: List<List<String>>): TxtLayout {
    var blank = 0
    var indented = 0
    val lens = ArrayList<Int>()
    // Consecutive non-empty lines: the first one's length and the second one's first word.
    val pairs = ArrayList<LinePair>()
    // Lines after the first in groups between blank lines: starting with a capital, ending a sentence.
    var follow = 0
    var followUpper = 0
    var groupEnds = 0
    for (lines in samples) {
        var prev: String? = null
        var prevLen = 0
        for (raw in lines) {
            val t = jsTrim(raw)
            if (t.isEmpty()) {
                blank++
                prev = null
                continue
            }
            val len = visualLength(raw)
            lens.add(len)
            if (startsIndented(raw)) indented++
            if (prev != null) {
                val end = endsSentence(prev)
                pairs.add(LinePair(prevLen, firstWord(t), end))
                follow++
                if (upperStart(t)) followUpper++
                if (end) groupEnds++
            }
            prev = t
            prevLen = len
        }
    }
    val n = lens.size
    if (n == 0) return TxtLayout()
    val wrap = wrapWidth(lens, pairs)
    if (wrap != 0) {
        // Paragraphs ending at blank lines, or at short lines ending a sentence?
        var ends = 0
        for (p in pairs) if (p.end && p.len + 1 + p.fw <= wrap) ends++
        val blankLayout = blank > 0 && blank >= ends
        return TxtLayout(wrap, blankLayout, !blankLayout && indented >= n * 0.03 && indented < n * 0.9, false)
    }
    val blankLayout = blank.toDouble() / n > 0.15
    val indent = indented.toDouble() / n > 0.2 && indented.toDouble() / n < 0.9
    // Verse: lines in a group start with capitals and run on past their ends (prose has a sentence a line, if any).
    val verse = blankLayout && follow >= 4 && followUpper >= follow * 0.6 && groupEnds < follow * 0.6
    return TxtLayout(0, blankLayout, indent, verse)
}

/**
 * The width lines are wrapped at (see detectLayout), or 0. Lines ending a
 * sentence don't count: a paragraph may end on a long line in prose too.
 */
private fun wrapWidth(lens: List<Int>, pairs: List<LinePair>): Int {
    if (lens.size < 20 || pairs.size < 10) return 0
    val sorted = lens.sorted()
    val top = minOf(200, sorted[(sorted.size * 0.99).toInt()])
    val low = maxOf(40, sorted[(sorted.size * 0.5).toInt()])
    // The widest width at which the text reads as wrapped: wider sections (a
    // licence wrapped at 76 before a book wrapped at 70) mustn't set it.
    for (w in top downTo low) {
        var full = 0
        var fits = 0
        for (p in pairs) {
            if (p.end || p.len > w || p.len < w * 0.75) continue
            full++
            if (p.len + 1 + p.fw <= w) fits++
        }
        if (full < 10 || fits > full * 0.05) continue
        var near = 0
        for (l in lens) if (l <= w && l >= w * 0.75) near++
        if (near >= lens.size * 0.4) return w
    }
    return 0
}

/** Windows of the file to sample past its start, spread evenly (all of the rest, if that's less). */
private fun sampleWindows(src: ByteSource, from: Long, count: Int, size: Int): List<ByteArray> {
    val rest = src.size - from
    if (rest <= 0) return emptyList()
    if (rest <= count.toLong() * size) return listOf(src.read(from, rest.toInt()))
    val out = ArrayList<ByteArray>()
    val room = rest - size
    for (i in 1..count) {
        // Even offsets keep UTF-16 text aligned.
        val at = (from + (room * i) / count) and 1L.inv()
        out.add(src.read(at, size))
    }
    return out
}

/** text.split(/\r\n|\n|\r/) */
internal fun splitLines(text: String): MutableList<String> {
    val out = ArrayList<String>()
    var start = 0
    var i = 0
    while (i < text.length) {
        val c = text[i]
        if (c == '\n' || c == '\r') {
            out.add(text.substring(start, i))
            if (c == '\r' && i + 1 < text.length && text[i + 1] == '\n') i++
            start = i + 1
        }
        i++
    }
    out.add(text.substring(start))
    return out
}

/** The whole lines of a sample cut from the file (`mid`: from the middle, so its first line is partial too). */
private fun linesOf(bytes: ByteArray, enc: Encoding, mid: Boolean): List<String> {
    val lines = splitLines(createDecoder(enc).decode(bytes))
    lines.removeAt(lines.size - 1)
    if (mid && lines.isNotEmpty()) lines.removeAt(0)
    return lines
}

private const val HEAD = 64 * 1024
private const val WINDOWS = 8
private const val WINDOW = 16 * 1024

/** How a line joins the one before it: the rest of a wrapped line, a line break kept, or a new paragraph. */
private enum class Break { WRAP, LINE, PARA }

/** Lines of one block, each joined to the one before as `how` says; a kept break only where `keepBreaks`. */
private fun writeLines(w: BookWriter, lines: List<String>, how: List<Break>, keepBreaks: Boolean) {
    lines.forEachIndexed { i, t ->
        if (i != 0 && how[i - 1] == Break.LINE && keepBreaks) w.lineBreak() else if (i != 0) w.text(" ")
        w.text(t)
    }
}

/** A heading as folded words ("chapter i"), and whether two are the same one (one may go on longer). */
private val NOT_KEY = Regex("[^a-z0-9\\u00c0-\\u1fff]+")

private fun keyOf(lines: List<String>): String = jsTrim(NOT_KEY.replace(fold(lines.joinToString(" ")), " "))

private fun sameHeading(a: String?, b: String) = !a.isNullOrEmpty() && b.isNotEmpty() && (a == b || a.startsWith("$b ") || b.startsWith("$a "))

private class QueuedHeading(val lines: List<String>, val how: List<Break>, val kind: String)

/**
 * Headings not written yet. A run of them with no text between is a list
 * of contents when one kind comes twice ("Chapter I.", "Chapter II.") or
 * there are many: not chapters each starting a new page (the last of them
 * is a chapter's start if it repeats one listed). "PART I", "Book I",
 * "Chapter I." in a row are headings.
 */
private class HeadingQueue(private val w: BookWriter, private val keepBreaks: Boolean) {
    private val queue = ArrayDeque<QueuedHeading>()
    private var run = 0
    /** The kinds of heading in the run ("chapter", "part"…), and whether one came twice. */
    private var runKinds = HashSet<String>()
    private var repeated = false
    /**
     * The first heading of each kind written so far, as folded words ("chapter
     * i"): a list of contents ending in "BOOK ONE", "CHAPTER I" again ends with
     * the text's own headings.
     */
    private val firstOfKind = HashMap<String, String>()

    /** A heading of one line, or two (`how` joins them). */
    fun add(lines: List<String>, how: List<Break>) {
        val kind = headingKind(lines[0])
        queue.addLast(QueuedHeading(lines, how, kind))
        run++
        if (kind in runKinds) repeated = true
        runKinds.add(kind)
        if (queue.size >= 64) flush(true)
    }

    /**
     * Write the queued headings. `more`: the run goes on (the queue is long);
     * its last few stay queued, as the text's own headings may be among them.
     */
    fun flush(more: Boolean) {
        val list = run >= 3 && (repeated || run >= 6)
        // At the end of a list of contents, the headings that repeat the first
        // listed of their kind ("BOOK ONE", "CHAPTER I" again) start the text.
        var starts = queue.size
        if (list && !more) {
            val firsts = HashMap(firstOfKind)
            val keys = queue.map { keyOf(it.lines) }
            // The first of its kind (written before, or else the first in the list) is the list's own, not a repeat.
            val own = queue.mapIndexed { i, q ->
                if (firsts.containsKey(q.kind)) {
                    false
                } else {
                    firsts[q.kind] = keys[i]
                    true
                }
            }
            while (starts > 0 && !own[starts - 1] && sameHeading(firsts[queue[starts - 1].kind], keys[starts - 1])) starts--
        }
        val keep = if (more) 8 else 0
        var i = 0
        while (queue.size > keep) {
            val q = queue.removeFirst()
            firstOfKind.putIfAbsent(q.kind, keyOf(q.lines))
            // (A list's own title, "Contents", is a heading.)
            if (list && i < starts && q.kind != "contents" && q.kind != "icindekiler") {
                writeLines(w, q.lines, q.how, keepBreaks)
                w.endBlock()
                i++
                continue
            }
            w.chapterBreak()
            w.setKind(BlockKind.H, 2)
            // Two heading lines keep their break; one wrapped onto the next runs on.
            q.lines.forEachIndexed { k, t ->
                if (k != 0 && q.how[k - 1] == Break.LINE) w.lineBreak() else if (k != 0) w.text(" ")
                w.text(t)
            }
            w.endBlock()
            w.setKind(BlockKind.P)
            i++
        }
        if (!more && run != 0) {
            run = 0
            runKinds = HashSet()
            repeated = false
        }
    }
}

/**
 * A TXT file's text as blocks, from its lines one at a time: which lines make
 * a paragraph, which are headings, scene breaks or verse, as `layout` says.
 */
private class TxtParagraphs(private val w: BookWriter, private val layout: TxtLayout) {
    /** The book's first words: its title when the file came without a name. */
    var opening: String? = null
    /** A very long line is being written in fragments, and some has been. */
    var inLine = false

    /** Inside a paragraph, a line break kept on purpose shows in wrapped text and verse; otherwise lines run on. */
    private val keepBreaks = layout.wrap != 0 || layout.verse
    private val headings = HeadingQueue(w, keepBreaks)
    // The paragraph being built. Its first lines are held back while they could
    // still be a heading (one or two heading lines) or a scene break; after
    // that it streams.
    private var held = ArrayList<String>()
    /** How each held line after the first joins the one before it. */
    private var joins = ArrayList<Break>()
    private var streaming = false
    /** The last line of the open paragraph (null: none open), and its length in the file. */
    private var last: String? = null
    private var lastLen = 0
    /** A blank line after verse: a gap between stanzas. */
    private var gap = false

    /** A whole line, or the end of a very long one whose start came as fragments. */
    fun line(rest: String) {
        if (inLine) {
            w.text(rest)
            inLine = false
            // Too long to be anything but a paragraph of its own.
            endPara()
        } else {
            addLine(rest)
        }
    }

    /** A piece of a very long line, cut at a space. */
    fun fragment(frag: String) {
        if (opening == null) opening = jsTrim(frag).ifEmpty { null }
        if (!inLine) {
            if (last != null && breakBefore(jsTrim(frag), frag, false) == Break.PARA) endPara()
            if (!streaming) releaseHeld()
            // (A space only between this and text before it in the paragraph.)
            w.text(" ")
            last = ""
            inLine = true
        }
        w.text(frag)
    }

    /** The end of the file. */
    fun finish() {
        endPara()
        headings.flush(false)
    }

    /** The held lines turn out to be text. */
    private fun releaseHeld() {
        beginText()
        writeLines(w, held, joins, keepBreaks)
        held = ArrayList()
        joins = ArrayList()
        streaming = true
    }

    /** Before a paragraph's first text: what comes before it, and its kind. */
    private fun beginText() {
        headings.flush(false)
        if (gap) {
            w.emptyLine()
            gap = false
        }
        if (layout.verse) w.setKind(BlockKind.V)
    }

    private fun endPara() {
        if (!streaming && held.isNotEmpty()) {
            if (held.size == 1 && SCENE_BREAK_RE.containsMatchIn(held[0])) {
                headings.flush(false)
                w.separator()
            } else {
                headings.add(held, joins)
                gap = false
            }
        }
        if (held.isNotEmpty()) held = ArrayList()
        if (joins.isNotEmpty()) joins = ArrayList()
        w.endBlock()
        w.setKind(BlockKind.P)
        streaming = false
        last = null
    }

    private fun breakBefore(t: String, raw: String, heading: Boolean): Break {
        if (layout.indent && startsIndented(raw)) return Break.PARA
        if (layout.wrap != 0) {
            // A line the next word would have fitted on was broken on purpose;
            // a heading line after it, or after the end of a sentence, starts afresh.
            if (lastLen + 1 + firstWord(t) > layout.wrap) return if (heading && endsSentence(last!!)) Break.PARA else Break.WRAP
            if (heading) return Break.PARA
            return if (!layout.blank && endsSentence(last!!)) Break.PARA else Break.LINE
        }
        // (A heading starts afresh even unindented, among paragraphs that start with an indent.)
        if (layout.indent) return if (heading) Break.PARA else Break.WRAP
        return if (layout.blank) Break.LINE else Break.PARA
    }

    private fun addLine(raw: String) {
        val t = jsTrim(raw)
        if (t.isEmpty()) {
            if (last != null) {
                val verse = streaming && layout.verse
                endPara()
                if (verse) gap = true
            }
            return
        }
        if (opening == null) opening = t
        val heading = isHeadingLine(t)
        var how: Break? = if (last == null) null else breakBefore(t, raw, heading)
        if (how != null && how != Break.PARA && !streaming) {
            // Held back so far: a heading line or two (or one wrapped onto a second line), or a scene break.
            val scene = held.size == 1 && SCENE_BREAK_RE.containsMatchIn(held[0])
            val headingsHeld = !scene && joins.all { it == Break.LINE } && held.all { isHeadingLine(it) }
            if (how == Break.LINE && headingsHeld && held.size < 2 && heading) {
                held.add(t)
                joins.add(how)
            } else if (how == Break.WRAP && layout.wrap != 0 && headingsHeld && held.size == 1 && wrapsAsHeading(held[0], t)) {
                held.add(t)
                joins.add(how)
            } else if (
                scene ||
                // A heading followed straight by text (or, in text that isn't wrapped, by a line running on) stands on its own.
                (headingsHeld && (if (how == Break.WRAP) layout.wrap == 0 else !heading)) ||
                (!headingsHeld && how == Break.LINE && !heading)
            ) {
                how = Break.PARA
            } else {
                releaseHeld() // not a heading after all (a list of them, or a paragraph starting like one)
            }
        }
        if (how == Break.PARA || how == null) {
            if (how != null) endPara()
            if (heading || SCENE_BREAK_RE.containsMatchIn(t)) {
                held = arrayListOf(t)
                joins = ArrayList()
            } else {
                beginText()
                w.text(t)
                streaming = true
            }
        } else if (streaming) {
            if (how == Break.LINE && keepBreaks) w.lineBreak() else w.text(" ")
            w.text(t)
        }
        last = t
        lastLen = visualLength(raw)
    }
}

fun ingestTxt(ctx: IngestContext): Manifest {
    val src = ctx.src
    val head = src.read(0, minOf(src.size, HEAD.toLong()).toInt())
    val bom = detectBom(head)
    // Samples from further in too: a file can open with pages of plain ASCII
    // (a licence, a preface) or with a layout of its own.
    val windows = sampleWindows(src, head.size.toLong(), WINDOWS, WINDOW)
    val enc = sniffEncoding(head, windows)
    ctx.pause()
    val samples = ArrayList<List<String>>()
    samples.add(linesOf(head.copyOfRange(bom?.skip ?: 0, head.size), enc, false))
    for (win in windows) samples.add(linesOf(win, enc, true))
    val layout = detectLayout(samples)
    ctx.pause()

    // Text from a one-byte encoding has no combining marks to compose.
    val w = BookWriter(ctx.sink, enc != Encoding.UTF_8 && enc != Encoding.UTF_16LE && enc != Encoding.UTF_16BE)
    val paras = TxtParagraphs(w, layout)
    val decoder = createDecoder(enc)
    var carry = ""
    var skipLF = false
    var pos = (bom?.skip ?: 0).toLong()
    while (pos < src.size) {
        val n = minOf(READ_SLICE.toLong(), src.size - pos).toInt()
        var text = carry + decoder.decode(src.read(pos, n))
        pos += n
        if (skipLF && text.startsWith("\n")) text = text.substring(1)
        // A trailing '\r' may be the first half of a '\r\n' split across slices.
        skipLF = text.endsWith("\r")
        val lines = splitLines(text)
        carry = lines.removeAt(lines.size - 1)
        for (line in lines) paras.line(line)
        if (carry.length > LONG_LINE) {
            // Very long lines are written in fragments, cut at a space so words stay whole.
            var cut = carry.lastIndexOf(' ')
            if (cut * 2 < carry.length) cut = carry.length
            paras.fragment(carry.substring(0, cut))
            carry = carry.substring(cut)
        }
        ctx.progress(pos.toDouble() / src.size)
        ctx.pause()
    }
    carry += decoder.end()
    if (carry.isNotEmpty() || paras.inLine) paras.line(carry)
    paras.finish()
    w.finish()
    ctx.pause()

    val opening = paras.opening
    return Manifest(
        v = ENGINE_VERSION,
        format = BookFormat.TXT,
        title = if (ctx.fallbackTitle == UNTITLED && opening != null) shortTitle(cleanText(opening)) else ctx.fallbackTitle,
        author = "",
        lang = guessLanguage(w.textSample()),
        totalBlocks = w.totalBlocks,
        totalChars = w.totalChars,
        chunks = w.chunks.toList(),
        weights = w.weights.toList(),
        opens = w.opens.toList(),
        toc = w.headings.toList(),
        images = emptyMap(),
    )
}

private val TITLE_TAIL = Regex("[$S,;:–—-]+\\z")

/** A line of text as a title: at most about 60 characters, cut between words. */
fun shortTitle(line: String): String {
    if (line.length <= 60) return line
    val cut = line.lastIndexOf(' ', 60)
    return TITLE_TAIL.replace(if (cut > 20) line.substring(0, cut) else line.substring(0, 60), "") + "…"
}

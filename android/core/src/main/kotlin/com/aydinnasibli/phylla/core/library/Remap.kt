// Moving highlights, bookmarks and the reading place onto another conversion
// of the same book. Marks are saved as block numbers, which change when a
// book is converted differently (a newer converter, "Try again", a backup
// made from another conversion), so each mark is found again by its text,
// with a little of the text around it when that is known: first near where
// it was (the same share of the book), then anywhere in the book, then
// ignoring case, accents and punctuation. One whose text can't be found stays
// at the best estimate: a mark is never dropped. Pure, so it is tested
// without the app.
package com.aydinnasibli.phylla.core.library

import com.aydinnasibli.phylla.core.engine.Block
import com.aydinnasibli.phylla.core.engine.CancelledError
import com.aydinnasibli.phylla.core.engine.ChunkStart
import com.aydinnasibli.phylla.core.engine.Position
import com.aydinnasibli.phylla.core.engine.TocEntry
import com.aydinnasibli.phylla.core.engine.blockLength
import com.aydinnasibli.phylla.core.engine.blockText
import com.aydinnasibli.phylla.core.engine.collapseSpaces
import com.aydinnasibli.phylla.core.engine.fold
import com.aydinnasibli.phylla.core.engine.isJsSpace
import com.aydinnasibli.phylla.core.engine.jsRound
import com.aydinnasibli.phylla.core.engine.jsTrim
import com.aydinnasibli.phylla.core.engine.jsTrimStart
import kotlinx.serialization.Serializable
import java.text.Normalizer

/** Read access to a converted book: its chunk table and its chunks. */
interface Conversion {
    /** Per chunk: first block, characters before it. */
    val chunks: List<ChunkStart>
    val totalBlocks: Int
    val totalChars: Int
    fun read(chunk: Int): List<Block>
}

/** Where a mark was, to find it again. */
@Serializable
data class Anchor(
    /** Characters before it in the conversion it was made on, as a share of that book (0..1). */
    val at: Double? = null,
    /** Otherwise (that conversion couldn't be read) its block and offset there. */
    val b: Int? = null,
    val o: Int? = null,
    /** Text at the mark: a highlight's own text, or the text from a place onwards. */
    val text: String = "",
    /** Text just before and after it in its paragraph, to tell apart the same words in other places. */
    val before: String? = null,
    val after: String? = null,
)

/** Characters taken from a place onwards to find it again. */
const val PLACE_SAMPLE = 80
/** Characters of the text around a mark kept with it (on each side). */
private const val CONTEXT = 48
/** Of those, how many are tried when all of it isn't found (the new conversion changed something nearby). */
private const val NEAR_CONTEXT = 16

/** Books with more chunks than this are searched near each mark only, not through and through. */
private const val WHOLE_BOOK_CHUNKS = 600
/** Chunks on either side of the estimate searched first. */
private const val NEAR = 2
/**
 * Chunks read together when going through the whole book. Each is put
 * together a chunk at a time with a pause between, so cancelling (a new book
 * to convert first) is noticed soon.
 */
private const val SPAN = 4

private val NO_PAUSE: () -> Unit = {}

/** JavaScript's String.slice: out-of-range ends are clamped instead of throwing. */
internal fun jsSlice(s: String, from: Int, to: Int = s.length): String {
    val a = from.coerceIn(0, s.length)
    val b = to.coerceIn(0, s.length)
    return if (b <= a) "" else s.substring(a, b)
}

// ---------- text as compared ----------

private fun isSpace(c: Int) =
    c <= 32 || c == 0x85 || c == 0xa0 || c == 0x1680 || (c in 0x2000..0x200a) || c == 0x2028 || c == 0x2029 || c == 0x202f || c == 0x205f || c == 0x3000 || c == 0xfeff

/** Soft hyphens and invisible breaks: not part of the text as read. */
private fun isDropped(c: Int) = c == 0xad || c == 0x200b || c == 0x2060

private fun isMark(c: Char): Boolean {
    val t = Character.getType(c)
    return t == Character.NON_SPACING_MARK.toInt() || t == Character.ENCLOSING_MARK.toInt() || t == Character.COMBINING_SPACING_MARK.toInt()
}

private fun isWord(c: Char): Boolean {
    if (Character.isLetter(c)) return true
    val t = Character.getType(c)
    return t == Character.DECIMAL_DIGIT_NUMBER.toInt() || t == Character.LETTER_NUMBER.toInt() || t == Character.OTHER_NUMBER.toInt()
}

/** A growable int array: a window of a book has a few hundred thousand characters. */
private class IntList(capacity: Int = 256) {
    var a = IntArray(capacity)
    var size = 0
    fun add(v: Int) {
        if (size == a.size) a = a.copyOf(a.size * 2)
        a[size++] = v
    }
    operator fun get(i: Int) = a[i]
    operator fun set(i: Int, v: Int) {
        a[i] = v
    }
    fun last() = a[size - 1]
    fun pop() {
        size--
    }
}

/** Normalised text of some blocks, and where each of its characters came from. */
private class NText(
    val s: String,
    /** Per character of `s`: its block, and the [from, to) range of the block's text it stands for. */
    val blk: IntList,
    val from: IntList,
    val to: IntList,
)

/**
 * The text compared when finding a mark: composed (NFC), without soft
 * hyphens, every run of white space (and each break between blocks) one
 * space, no space at either end. `loose` also folds case, accents and the
 * Turkish i (fold), and keeps only letters and digits. Blocks are added one
 * after another (a window of a book is put together a chunk at a time).
 */
private class Normaliser(private val loose: Boolean) {
    private val out = StringBuilder()
    private val blk = IntList()
    private val from = IntList()
    private val to = IntList()
    private var space = true

    private fun push(ch: Char, b: Int, f: Int, t: Int) {
        out.append(ch)
        blk.add(b)
        from.add(f)
        to.add(t)
    }

    private fun gap(b: Int, f: Int, t: Int) {
        if (loose) return
        if (!space) {
            push(' ', b, f, t)
            space = true
        } else if (out.isNotEmpty() && blk.last() == b) {
            to[to.size - 1] = t
        }
    }

    fun add(b: Int, text: String) {
        gap(b, 0, 0)
        var i = 0
        val n = text.length
        while (i < n) {
            val c = text[i].code
            if (isDropped(c)) {
                i++
                continue
            }
            if (isSpace(c)) {
                var j = i + 1
                while (j < n && (isSpace(text[j].code) || isDropped(text[j].code))) j++
                gap(b, i, j)
                i = j
                continue
            }
            // A character with the combining marks after it, composed.
            var j = i + 1
            if (c in 0xd800..0xdbff && j < n) j++
            while (j < n && text[j].code >= 0x300 && isMark(text[j])) j++
            if (j - i == 1 && c < 0x300 && (!loose || c < 0x80)) {
                // The usual case, without a String made for it.
                val ch = text[i]
                if (loose) {
                    val f = if (ch in 'a'..'z' || ch in '0'..'9') ch else fold(ch.toString())[0]
                    if (isWord(f)) {
                        push(f, b, i, j)
                        space = false
                    }
                } else {
                    push(ch, b, i, j)
                    space = false
                }
                i = j
                continue
            }
            var piece = text.substring(i, j)
            if (loose && c >= 0x80) piece = Normalizer.normalize(piece, Normalizer.Form.NFKC)
            else if (j - i > 1 || c >= 0x300) piece = Normalizer.normalize(piece, Normalizer.Form.NFC)
            for (k in piece.indices) {
                var ch = piece[k]
                if (loose) {
                    ch = fold(ch.toString())[0]
                    if (!isWord(ch)) continue
                }
                push(ch, b, i, j)
                space = false
            }
            i = j
        }
    }

    fun done(): NText {
        if (out.isNotEmpty() && out[out.length - 1] == ' ') {
            out.setLength(out.length - 1)
            blk.pop()
            from.pop()
            to.pop()
        }
        return NText(out.toString(), blk, from, to)
    }
}

/** Text as it is compared (see Normaliser). */
fun comparable(text: String, loose: Boolean = false): String {
    val n = Normaliser(loose)
    n.add(0, text)
    return n.done().s
}

/** What is searched for: the mark's text with what's around it, and where the mark itself is in it: [k, k2). */
private class Pattern(val needle: String, val k: Int, val k2: Int)

private fun pattern(before: String, text: String, after: String, loose: Boolean): Pattern? {
    val norm = Normaliser(loose)
    norm.add(0, before + text + after)
    val n = norm.done()
    var k = -1
    var k2 = -1
    for (i in n.s.indices) {
        if (n.s[i] == ' ') continue
        if (k < 0 && n.from[i] >= before.length) k = i
        if (n.from[i] < before.length + text.length) k2 = i + 1
    }
    return if (k >= 0 && k2 > k) Pattern(n.s, k, k2) else null
}

// ---------- reading a conversion ----------

/** The chunk a block is in. */
private fun chunkOfBlock(conv: Conversion, block: Int): Int {
    var lo = 0
    var hi = conv.chunks.size - 1
    while (lo < hi) {
        val mid = (lo + hi + 1) shr 1
        if (conv.chunks[mid].block <= block) lo = mid else hi = mid - 1
    }
    return maxOf(0, lo)
}

/** The chunk a character offset is in. */
private fun chunkOfChar(conv: Conversion, char: Double): Int {
    var lo = 0
    var hi = conv.chunks.size - 1
    while (lo < hi) {
        val mid = (lo + hi + 1) shr 1
        if (conv.chunks[mid].chars <= char) lo = mid else hi = mid - 1
    }
    return maxOf(0, lo)
}

/** Chunks of a conversion as they're needed, a few kept. */
private class Reader(val conv: Conversion) {
    private val cache = LinkedHashMap<Int, List<Block>?>()

    fun chunk(i: Int): List<Block>? {
        if (i < 0 || i >= conv.chunks.size) return null
        if (cache.containsKey(i)) return cache[i]
        val blocks = try {
            conv.read(i)
        } catch (e: CancelledError) {
            throw e
        } catch (_: Exception) {
            null // a damaged chunk: its marks fall back to estimates
        }
        cache[i] = blocks
        while (cache.size > SPAN + 2 * NEAR + 4) cache.remove(cache.keys.first())
        return blocks
    }

    fun block(b: Int): Block? {
        val c = chunkOfBlock(conv, b)
        return chunk(c)?.getOrNull(b - conv.chunks[c].block)
    }

    /** Characters before a block; null if its chunk can't be read. */
    fun charsBefore(block: Int): Int? {
        val c = chunkOfBlock(conv, block)
        val blocks = chunk(c) ?: return null
        var n = conv.chunks[c].chars
        var k = 0
        while (k < block - conv.chunks[c].block && k < blocks.size) n += blockLength(blocks[k++])
        return n
    }

    /** The text from block `b`, offset `o`, onwards, until there's enough to find it by. */
    fun sample(b: Int, o: Int): String {
        val text = StringBuilder()
        var k = b
        while (k < conv.totalBlocks && comparable(text.toString()).length < PLACE_SAMPLE) {
            val blk = block(k) ?: break
            val t = blockText(blk)
            val from = if (k == b) o else 0
            if (k != b) text.append('\n')
            text.append(jsSlice(t, from, from + 2 * PLACE_SAMPLE))
            if (k - b > 50) break // pictures and empty lines all the way: enough
            k++
        }
        return text.toString()
    }
}

private class Window(val text: NText, val starts: HashMap<Int, Int>)

/**
 * The text of chunks [c0, c1] as compared, and where each block starts in
 * the book, put together a chunk at a time with a pause after each.
 */
private fun windowOf(reader: Reader, c0: Int, c1: Int, loose: Boolean, pause: () -> Unit): Window {
    val conv = reader.conv
    val n = Normaliser(loose)
    val starts = HashMap<Int, Int>()
    for (c in c0..c1) {
        val blocks = reader.chunk(c) ?: continue
        var at = conv.chunks[c].chars
        for ((k, blk) in blocks.withIndex()) {
            val b = conv.chunks[c].block + k
            n.add(b, blockText(blk))
            starts[b] = at
            at += blockLength(blk)
        }
        pause()
    }
    return Window(n.done(), starts)
}

// ---------- marks on the conversion they were made on ----------

/** A mark to anchor: `text` is a highlight's own text [o, end); places and bookmarks have none. */
data class Mark(
    val key: String,
    val b: Int,
    val o: Int,
    val end: Int? = null,
    val text: String? = null,
    /** Text to use when the conversion can't be read (a bookmark's snippet). */
    val fallback: String? = null,
)

/**
 * Anchors for marks on `old`, the conversion they were made on (null when it
 * is gone: then block numbers and saved texts are all there is).
 */
fun anchorsOn(old: Conversion?, marks: List<Mark>, pause: () -> Unit = NO_PAUSE): Map<String, Anchor> {
    val out = LinkedHashMap<String, Anchor>()
    val reader = if (old != null && old.chunks.isNotEmpty() && old.totalChars > 0) Reader(old) else null
    for (m in marks.sortedWith(compareBy({ it.b }, { it.o }))) {
        var anchor = Anchor(b = m.b, o = m.o, text = m.text ?: m.fallback ?: "")
        val before = reader?.charsBefore(m.b)
        val blk = if (reader != null && before != null) reader.block(m.b) else null
        if (reader != null && blk != null && before != null) {
            val t = blockText(blk)
            val end = m.end ?: m.o
            // A highlight's text as it is on that conversion (its saved text should be the same).
            val text = if (m.text != null) (if (end > m.o) jsSlice(t, m.o, end) else "").ifEmpty { m.text } else reader.sample(m.b, m.o)
            anchor = Anchor(
                at = minOf(1.0, (before + m.o).toDouble() / reader.conv.totalChars),
                text = text.ifEmpty { m.fallback ?: "" },
                before = jsSlice(t, maxOf(0, m.o - CONTEXT), m.o),
                after = if (m.text != null) jsSlice(t, end, end + CONTEXT) else null,
            )
        }
        out[m.key] = anchor
        pause()
    }
    return out
}

// ---------- finding marks on another conversion ----------

private class Found(val b: Int, val o: Int, val endB: Int, val endO: Int, val start: Int, val distance: Double)

/** A mark being looked for: its patterns, best first, and the closest match of each so far. */
private class Want(
    val key: String,
    /** Characters before it on this conversion, estimated. */
    val target: Double,
    /** With the text around it, then on its own; `loose` the same, compared loosely. */
    val exact: List<Pattern>,
    val loose: List<Pattern>,
) {
    val found = arrayOfNulls<Found>(exact.size)
    val foundLoose = arrayOfNulls<Found>(loose.size)
}

/** Closest matches of `pats` in a window of text, into `found`. */
private fun search(text: NText, starts: Map<Int, Int>, pats: List<Pattern>, found: Array<Found?>, target: Double) {
    for ((n, p) in pats.withIndex()) {
        var i = text.s.indexOf(p.needle)
        while (i >= 0) {
            val first = i + p.k
            val last = i + p.k2 - 1
            val start = (starts[text.blk[first]] ?: 0) + text.from[first]
            val distance = kotlin.math.abs(start - target)
            val best = found[n]
            if (best == null || distance < best.distance) {
                found[n] = Found(text.blk[first], text.from[first], text.blk[last], text.to[last], start, distance)
            }
            i = text.s.indexOf(p.needle, i + 1)
        }
    }
}

/** Search windows of chunks for `wants`. */
private fun sweep(reader: Reader, wants: List<Want>, windows: List<IntArray>, loose: Boolean, pause: () -> Unit) {
    if (wants.isEmpty()) return
    for (w in windows) {
        val win = windowOf(reader, w[0], w[1], loose, pause)
        for (want in wants) search(win.text, win.starts, if (loose) want.loose else want.exact, if (loose) want.foundLoose else want.found, want.target)
        pause()
    }
}

/** The block and offset at about `target` characters into the book. */
private fun estimate(reader: Reader, target: Double): Position {
    val conv = reader.conv
    if (conv.chunks.isEmpty()) return Position(0, 0)
    val c = chunkOfChar(conv, target)
    val blocks = reader.chunk(c)
    if (blocks.isNullOrEmpty()) return Position(minOf(conv.chunks[c].block, maxOf(0, conv.totalBlocks - 1)), 0)
    var n = conv.chunks[c].chars
    for ((k, blk) in blocks.withIndex()) {
        val len = blockLength(blk)
        if (n + len > target) return Position(conv.chunks[c].block + k, maxOf(0, minOf(blockText(blk).length, kotlin.math.floor(target - n).toInt())))
        n += len
    }
    return Position(conv.chunks[c].block + blocks.size - 1, 0)
}

data class Located(
    /** Block and offset where the mark's text starts. */
    val b: Int,
    val o: Int,
    /** Where its text ends (a highlight's may end in a later block). */
    val endB: Int,
    val endO: Int,
    /** Characters before it on this conversion. */
    val chars: Long,
    /** False: its text wasn't found; this is the best estimate. */
    val found: Boolean,
)

/**
 * Find anchored marks on `conv`: near the estimate first, then (books of a
 * reasonable size) through the whole book, then the same comparing loosely,
 * else the estimate. With the text around a mark before its text alone.
 * `pause` is called between chunks; it throws CancelledError to stop.
 */
fun locate(conv: Conversion, anchors: Map<String, Anchor>, pause: () -> Unit = NO_PAUSE): Map<String, Located> {
    val reader = Reader(conv)
    val wants = ArrayList<Want>()
    for ((key, a) in anchors) {
        val target: Double = if (a.at != null) {
            a.at * conv.totalChars
        } else {
            val b = minOf(maxOf(0, a.b ?: 0), maxOf(0, conv.totalBlocks - 1))
            ((reader.charsBefore(b) ?: 0) + (a.o ?: 0)).toDouble()
        }
        // With all the text around it, then a little of it, then on its own.
        fun pats(loose: Boolean): List<Pattern> {
            val before = a.before ?: ""
            val after = a.after ?: ""
            val list = listOf(
                if (before.isNotEmpty() || after.isNotEmpty()) pattern(before, a.text, after, loose) else null,
                if (before.length > NEAR_CONTEXT || after.length > NEAR_CONTEXT) pattern(before.takeLast(NEAR_CONTEXT), a.text, after.take(NEAR_CONTEXT), loose) else null,
                pattern("", a.text, "", loose),
            )
            return list.withIndex().filter { (i, p) -> p != null && p.needle.isNotEmpty() && list.subList(0, i).none { it?.needle == p.needle } }.map { it.value!! }
        }
        wants.add(Want(key, maxOf(0.0, minOf(conv.totalChars.toDouble(), target)), pats(false), pats(true)))
    }
    val last = conv.chunks.size - 1
    if (last >= 0) {
        val whole = ArrayList<IntArray>()
        var c = 0
        while (c <= last) {
            whole.add(intArrayOf(c, minOf(last, c + SPAN - 1)))
            c += SPAN - 1
        }
        val at = HashMap<Want, Int>()
        for (w in wants) at[w] = chunkOfChar(conv, w.target)
        // Near each estimate: the windows of the book with marks expected in or next to them, each read once.
        fun near(ws: List<Want>, loose: Boolean) {
            for (win in whole) sweep(reader, ws.filter { at[it]!! >= win[0] - NEAR && at[it]!! <= win[1] + NEAR }, listOf(win), loose, pause)
        }
        near(wants.filter { it.exact.isNotEmpty() }, false)
        val everywhere = conv.chunks.size <= WHOLE_BOOK_CHUNKS
        // Not found with the text around it: maybe far from where it was expected.
        val unsure = wants.filter { it.exact.isNotEmpty() && it.found[0] == null }
        if (everywhere && unsure.isNotEmpty()) sweep(reader, unsure, whole, false, pause)
        val lost = wants.filter { w -> w.loose.isNotEmpty() && w.found.all { it == null } }
        if (lost.isNotEmpty()) {
            if (everywhere) sweep(reader, lost, whole, true, pause) else near(lost, true)
        }
    }
    val out = LinkedHashMap<String, Located>()
    for (w in wants) {
        val f = w.found.firstOrNull { it != null } ?: w.foundLoose.firstOrNull { it != null }
        out[w.key] = if (f != null) {
            Located(f.b, f.o, f.endB, f.endO, f.start.toLong(), true)
        } else {
            val p = estimate(reader, w.target)
            Located(p.b, p.o, p.b, p.o, jsRound(w.target), false)
        }
    }
    return out
}

/**
 * A highlight put where its text was found: one piece per block it covers on
 * the new conversion (the first keeps its id and note; the others are
 * `<id>~1`, `<id>~2`..., the same each time it is placed), or, not found,
 * about as long as it was at the estimate.
 */
fun placeHighlight(h: Highlight, at: Located, conv: Conversion): List<Highlight> {
    val reader = Reader(conv)
    fun textOf(b: Int) = reader.block(b)?.let(::blockText) ?: ""
    if (!at.found || at.endB == at.b) {
        val t = textOf(at.b)
        if (at.found) return listOf(h.copy(b = at.b, s = at.o, e = at.endO, text = jsSlice(t, at.o, at.endO)))
        val s = maxOf(0, minOf(at.o, t.length - 1))
        val e = maxOf(s + 1, minOf(t.length, s + maxOf(1, h.text.length)))
        return listOf(h.copy(b = at.b, s = s, e = e, text = jsSlice(t, s, e).ifEmpty { h.text }))
    }
    val parts = ArrayList<Highlight>()
    for (b in at.b..at.endB) {
        val t = textOf(b)
        val piece = jsSlice(t, if (b == at.b) at.o else 0, if (b == at.endB) at.endO else t.length)
        // Without the spaces at its ends, as when a highlight is cut (none if only spaces).
        val kept = jsTrim(piece)
        if (kept.isEmpty()) continue
        val s = (if (b == at.b) at.o else 0) + (piece.length - jsTrimStart(piece).length)
        val first = parts.isEmpty()
        parts.add(h.copy(id = if (first) h.id else "${h.id}~${parts.size}", b = b, s = s, e = s + kept.length, text = kept, note = if (first) h.note else null))
    }
    return parts.ifEmpty { listOf(h.copy(b = at.b, s = at.o, e = maxOf(at.o + 1, at.endO))) }
}

// ---------- a book's marks, moved together ----------

/**
 * The reading place as it was. A backup's: `openedAt` decides whether it
 * replaces the book's own; `hadPlace` is whether the book had a place of its
 * own when the backup was restored.
 */
@Serializable
data class MarkPlace(val position: Position, val percent: Double? = null, val openedAt: Long? = null, val hadPlace: Boolean? = null)

/** The highlights, bookmarks and place of a book, anchored to be put on another conversion of it. */
@Serializable
data class MarkSet(
    /** Names the set while it waits (marks.json). */
    val key: String? = null,
    /** A backup's marks, added to what the book has (true); or the book's own, moved (false). */
    val merge: Boolean,
    val highlights: List<Highlight> = emptyList(),
    val bookmarks: List<Bookmark> = emptyList(),
    /** By mark: `h<id>` highlights, `m<id>` bookmarks, `place`. */
    val anchors: Map<String, Anchor> = emptyMap(),
    val place: MarkPlace? = null,
)

data class MovedPlace(val position: Position, val percent: Double)

/** Marks put on the new conversion. */
data class Moved(
    /** By the id they had: a highlight split by the new conversion's paragraphs is several. */
    val highlights: Map<String, List<Highlight>>,
    val bookmarks: Map<String, Bookmark>,
    val place: MovedPlace?,
    /** Marks whose text wasn't found, left at the best estimate. */
    val unsure: Int,
)

/** The marks to anchor for a book's highlights, bookmarks and place. */
fun marksOf(highlights: List<Highlight>, bookmarks: List<Bookmark>, place: Position?): List<Mark> =
    highlights.map { Mark("h${it.id}", it.b, it.s, end = it.e, text = it.text) } +
        bookmarks.map { Mark("m${it.id}", it.b, it.o, fallback = it.snippet) } +
        listOfNotNull(place?.let { Mark("place", it.b, it.o) })

/** Anchors from block numbers and saved texts alone (the conversion the marks were made on isn't here). */
fun savedAnchors(marks: List<Mark>): Map<String, Anchor> =
    marks.associate { it.key to Anchor(b = it.b, o = it.o, text = it.text ?: it.fallback ?: "") }

/** A book's own marks on `old`, the conversion they were made on (null: gone), to be moved. */
fun ownMarks(old: Conversion?, ann: Annotations, place: Position?, percent: Double? = null, pause: () -> Unit = NO_PAUSE): MarkSet = MarkSet(
    merge = false,
    highlights = ann.highlights,
    bookmarks = ann.bookmarks,
    anchors = anchorsOn(old, marksOf(ann.highlights, ann.bookmarks, place), pause),
    place = place?.let { MarkPlace(it, percent) },
)

/**
 * A bookmark's snippet: its paragraph's text from the start of the word it is
 * at, 140 characters with white space as single spaces (as the reader makes
 * one for a new bookmark).
 */
fun snippetAt(text: String, o: Int): String {
    var s = maxOf(0, minOf(o, text.length))
    while (s > 0 && !isJsSpace(text[s - 1])) s--
    return jsTrim(collapseSpaces(jsSlice(text, s, s + 140)))
}

/** Put a set of marks on `conv`; `toc` is its contents, for the chapter each mark is in now. */
fun moveMarks(set: MarkSet, conv: Conversion, toc: List<TocEntry>? = null, pause: () -> Unit = NO_PAUSE): Moved {
    val at = locate(conv, set.anchors, pause)
    fun chapter(b: Int, had: String?): String? {
        val c = chapterAt(toc, b)
        return if (!c.isNullOrEmpty() || !had.isNullOrEmpty()) c ?: had else had
    }
    var unsure = 0
    val highlights = LinkedHashMap<String, List<Highlight>>()
    for (h in set.highlights) {
        val where = at["h${h.id}"] ?: continue
        if (!where.found) unsure++
        highlights[h.id] = placeHighlight(h, where, conv).map { it.copy(chapter = chapter(it.b, it.chapter)) }
    }
    val reader = Reader(conv)
    val bookmarks = LinkedHashMap<String, Bookmark>()
    for (x in set.bookmarks) {
        val where = at["m${x.id}"] ?: continue
        if (!where.found) unsure++
        // Its snippet from the text it is at now (the old one may be the old conversion's garbled text).
        val blk = reader.block(where.b)
        val moved = x.copy(b = where.b, o = where.o, snippet = if (blk != null) snippetAt(blockText(blk), where.o) else x.snippet)
        bookmarks[x.id] = moved.copy(chapter = chapter(moved.b, moved.chapter))
    }
    val p = at["place"]
    val place = if (p != null && set.place != null) {
        MovedPlace(Position(p.b, p.o), if (conv.totalChars > 0) minOf(1.0, p.chars.toDouble() / conv.totalChars) else 0.0)
    } else {
        null
    }
    return Moved(highlights, bookmarks, place, unsure)
}

/**
 * A book's annotations with moved marks in place of the ones they were:
 * a book's own (`merge` false) replace theirs by id, keeping what was changed
 * meanwhile (a note, a colour) and leaving out marks deleted meanwhile;
 * a backup's are added where the book doesn't have them.
 */
fun withMoved(cur: Annotations, set: MarkSet, moved: Moved): Annotations {
    val hl = cur.highlights.map { it.id }.toSet()
    if (set.merge) {
        val bm = cur.bookmarks.map { it.id }.toSet()
        return Annotations(
            // Placed before (the placing was cut short): not added twice, pieces neither.
            highlights = cur.highlights + moved.highlights.flatMap { (id, parts) -> if (id in hl) emptyList() else parts.filter { it.id !in hl } },
            bookmarks = cur.bookmarks + moved.bookmarks.values.filter { it.id !in bm },
        )
    }
    // Pieces of a split highlight from placing this set before: made again now, so not kept twice.
    val again = moved.highlights.flatMap { (id, parts) -> if (id in hl) parts.drop(1).map { it.id } else emptyList() }.toSet()
    return Annotations(
        highlights = cur.highlights.flatMap { h ->
            val parts = moved.highlights[h.id] ?: return@flatMap if (h.id in again) emptyList() else listOf(h)
            parts.mapIndexed { i, p ->
                h.copy(id = p.id, b = p.b, s = p.s, e = p.e, text = p.text, chapter = p.chapter ?: h.chapter, note = if (i > 0) null else h.note)
            }
        },
        bookmarks = cur.bookmarks.map { x ->
            val m = moved.bookmarks[x.id] ?: return@map x
            x.copy(b = m.b, o = m.o, snippet = m.snippet, chapter = m.chapter ?: x.chapter)
        },
    )
}

/** Below this share of the book, a place a book got since a backup was restored is only where it was opened. */
private const val JUST_OPENED = 0.01

/** A reading place to put on a book's entry. */
data class PlacePatch(val position: Position, val percent: Double, val openedAt: Long? = null)

/**
 * The reading place after moving: a book's own moves along unless it was
 * changed meanwhile (read on in the new conversion); a backup's replaces the
 * book's when it is newer or the book has none, and when the book had no
 * place when the backup was restored and has only been opened since ("Open
 * with" opens a book at once, at its start). Null: keep the book's.
 */
fun movedPlace(entry: BookEntry, set: MarkSet, moved: Moved): PlacePatch? {
    val setPlace = set.place ?: return null
    val to = moved.place ?: return null
    if (!set.merge) return if (entry.position == setPlace.position) PlacePatch(to.position, to.percent) else null
    val onlyOpened = setPlace.hadPlace == false && (entry.percent ?: 0.0) < JUST_OPENED
    if (entry.position != null && !onlyOpened && (setPlace.openedAt ?: 0) <= entry.openedAt) return null
    return PlacePatch(to.position, to.percent, maxOf(entry.openedAt, setPlace.openedAt ?: 0))
}

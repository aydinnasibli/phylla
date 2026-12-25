// The native side of the page's conversation that is pure logic: the keys
// a layout is known by, drawn points to and from book positions, a chunk
// made ready for the page, marks and selections, and the page numbers worked
// out from what the page reports. The screen (WebView, timers, threads) is
// the app's; this is what it would otherwise have to work out itself.
package com.aydinnasibli.phylla.core.reader.web

import com.aydinnasibli.phylla.core.engine.BlockKind
import com.aydinnasibli.phylla.core.engine.Position
import com.aydinnasibli.phylla.core.engine.jsNum
import com.aydinnasibli.phylla.core.engine.jsRound
import com.aydinnasibli.phylla.core.library.ReadMode
import com.aydinnasibli.phylla.core.library.ReaderSettings
import com.aydinnasibli.phylla.core.library.Theme
import com.aydinnasibli.phylla.core.reader.BookData
import com.aydinnasibli.phylla.core.reader.Drawn
import com.aydinnasibli.phylla.core.reader.ImageInfo
import com.aydinnasibli.phylla.core.reader.Mark
import com.aydinnasibli.phylla.core.reader.PageNumbers
import com.aydinnasibli.phylla.core.reader.Sample
import com.aydinnasibli.phylla.core.reader.TextPoint
import com.aydinnasibli.phylla.core.reader.WeightUnit
import com.aydinnasibli.phylla.core.reader.drawn
import com.aydinnasibli.phylla.core.reader.layoutKeyOf
import com.aydinnasibli.phylla.core.reader.loadPageSizes
import com.aydinnasibli.phylla.core.reader.lookOf
import com.aydinnasibli.phylla.core.reader.measure
import com.aydinnasibli.phylla.core.reader.roughMeasure
import com.aydinnasibli.phylla.core.reader.savePageSizes
import com.aydinnasibli.phylla.core.reader.toBlock
import com.aydinnasibli.phylla.core.reader.toDrawn
import com.aydinnasibli.phylla.core.reader.typicalChunks
import com.aydinnasibli.phylla.core.reader.typicalWeight
import java.io.File

// ---------- keys ----------

/** Everything that changes where lines and pages break: the layout part of a key sent to the page. */
fun layoutKey(mode: ReadMode, settings: ReaderSettings, lang: String?, frame: PageFrame): String =
    listOf(mode.code, layoutKeyOf(settings), lang ?: "", jsNum(frame.width), jsNum(frame.height), jsNum(frame.left), jsNum(frame.right), jsNum(frame.top), jsNum(frame.bottom))
        .joinToString("|")

/** What changes only how the page looks or answers: no text moves. */
fun lookKey(theme: Theme, settings: ReaderSettings): String =
    listOf(theme.bg, theme.text, theme.accent, theme.muted, settings.pageTurn.code, settings.tapForward).joinToString("|")

/** What the chunks' HTML depends on besides the book. */
fun htmlKey(settings: ReaderSettings, lang: String?): String = "${settings.indent}|${settings.hyphenate}|${lang ?: ""}"

/** The key sent to the page: the layout (setup) and the content it laid out. */
fun pageKey(layout: String, content: Int): String = "$layout#$content"

/** The layout part of a key sent to the page (`<layout>#<content>`). */
fun layoutOf(key: String): String {
    val at = key.lastIndexOf('#')
    return if (at >= 0) key.substring(0, at) else key.dropLast(1)
}

/**
 * Where a layout's page size is saved: for this build of the page
 * (`pageHash`, e.g. a hash of page.html; one that lays out differently is
 * measured again).
 */
fun sizeKey(unit: WeightUnit, pageHash: String, layout: String): String = "${unit.code}|$pageHash|$layout"

// ---------- drawn points ----------

/** Drawn points to and from book positions, for the book drawn with these settings and language. */
class DrawnMap(private val book: BookData, private val settings: ReaderSettings, private val lang: String?) {
    /** Block `b` as drawn; null when its chunk isn't in memory. */
    fun drawnOf(b: Int): Drawn? {
        val blk = book.block(b) ?: return null
        return drawn(blk, lookOf(blk, settings, lang))
    }

    fun toBook(p: DrawnPoint): Position = Position(p.b, drawnOf(p.b)?.let { toBlock(it, p.i) } ?: 0)

    fun toPage(p: Position): DrawnPoint = DrawnPoint(p.b, drawnOf(p.b)?.let { toDrawn(it, p.o) } ?: 0)

    fun toPoint(p: DrawnPoint): TextPoint = toBook(p).let { TextPoint(it.b, it.o) }

    /** The marks (highlights, search hits) of the blocks in these chunks, in drawn offsets. */
    fun marks(chunks: Iterable<Int>, marksFor: (Int) -> List<Mark>?): List<PageMark> {
        val out = ArrayList<PageMark>()
        for (c in chunks) {
            for (b in book.chunkStart(c) until book.chunkEnd(c)) {
                val ms = marksFor(b)
                if (ms.isNullOrEmpty()) continue
                val d = drawnOf(b) ?: continue
                for (m in ms) out.add(PageMark(b, toDrawn(d, m.s), toDrawn(d, m.e), m.color, m.id, m.line, m.badge))
            }
        }
        return out
    }

    /** The highlight tool's drag as it goes, in drawn offsets. */
    fun stroke(marks: List<StrokeMark>): List<PageMark> = marks.mapNotNull { m ->
        drawnOf(m.b)?.let { d -> PageMark(m.b, toDrawn(d, m.s), toDrawn(d, m.e), m.color) }
    }

    /**
     * Text selected on the page, in book positions: its first and last
     * character (the page's end is exclusive), and its carets in window
     * coordinates (`top`: where the WebView starts in the window), in whole
     * points: the page tells the same selection again and again while its
     * handles show, a fraction of a point apart, which is no change.
     */
    fun selection(m: FromPage.Selection, top: Double): PageSelection {
        val a = toBook(m.start)
        val zEnd = toBook(m.end)
        // The end is exclusive: the last character is the one before it.
        val z = if (zEnd.o > 0 || zEnd.b == a.b) TextPoint(zEnd.b, maxOf(0, zEnd.o - 1)) else TextPoint(zEnd.b - 1, Int.MAX_VALUE)
        fun caret(c: PageCaret) = PageCaret(jsRound(c.x).toDouble(), jsRound(c.y + top).toDouble(), jsRound(c.h).toDouble())
        return PageSelection(TextPoint(a.b, a.o), z, caret(m.startCaret), caret(m.endCaret))
    }
}

/** A piece of the highlight tool's drag: block `b`, characters [s, e), in book offsets. */
data class StrokeMark(val b: Int, val s: Int, val e: Int, val color: String)

/** A selection on the page: its first and last character, and where its ends are on screen (window coordinates). */
data class PageSelection(val a: TextPoint, val z: TextPoint, val start: PageCaret, val end: PageCaret)

// ---------- chunks ----------

/** A chunk made for the page; `missingPictures`: drawn without pictures not there yet (still converting). */
data class PreparedChunk(val chunk: Chunk, val missingPictures: Boolean)

/**
 * Chunk `c` as the page takes it: its blocks as HTML with their pictures
 * (taken out of the book as needed), its characters and whether it joins the
 * one before. Reads files: call it off the main thread. `pause` is called
 * between paragraphs (work in the background can stop there). Throws if the
 * chunk can't be read.
 */
fun prepareChunk(book: BookData, c: Int, settings: ReaderSettings, lang: String?, pause: (() -> Unit)? = null): PreparedChunk {
    val blocks = book.tryLoadChunk(c)
    val images = HashMap<String, ImageInfo?>()
    for (b in blocks) {
        val key = b.s
        if (b.k == BlockKind.IMG && !key.isNullOrEmpty() && key !in images) {
            images[key] = book.imageInfo(key)
            pause?.invoke()
        }
    }
    val missing = !book.complete && images.values.any { it == null }
    val first = book.chunkStart(c)
    val html = if (pause != null) chunkHtmlSliced(blocks, first, settings, lang, images, pause) else chunkHtml(blocks, first, settings, lang, images)
    return PreparedChunk(Chunk(c, html, book.chunkChars(c), book.joins(c)), missing)
}

// ---------- page numbers ----------

/** The page numbers the reader shows. */
data class PageInfo(
    /** The number of the page shown, and of the last one showing (the right-hand page of a two-page spread). */
    val page: Int,
    val last: Int,
    val total: Int,
    /** The total is an estimate: the book is still being converted. */
    val approx: Boolean,
    /** The layout's numbering: the page any place is on, and where any page is. */
    val numbers: PageNumbers,
    /** The layout the numbers are for (a size key). */
    val key: String,
)

/** Chunks like most of the book to lay out out of sight, to measure layout `sizeKey` on, asked of the page set up as `pageKey`. */
data class MeasureRequest(val sizeKey: String, val chunks: List<Int>, val pageKey: String)

/**
 * The page numbers of a book in the layouts it's read in: the page size
 * measured for each (kept with the book, see PageStore.kt), and the numbers
 * for what the page reports. `pageHash`: the build of the page (see sizeKey).
 */
class PageNumbering(private val book: BookData, private val sizesFile: File, private val pageHash: String) {
    private var sizes: LinkedHashMap<String, Double>? = null
    /** Layouts being measured on typical chunks of the book, and the page set-up each was asked of. */
    private val measuring = HashMap<String, String>()
    /** Layouts whose typical chunks can't be read (a damaged chunk): measured on the chunks laid out instead. */
    private val unmeasurable = HashSet<String>()
    private var cached: Pair<String, PageNumbers>? = null

    private fun bookWeight(): Double? = if (book.complete) book.estimatedWeight else null

    private fun sizes(): LinkedHashMap<String, Double> = sizes ?: loadPageSizes(sizesFile, bookWeight()).also { sizes = it }

    /** Kept for good: page N means the same place from now on, in this layout. */
    private fun keepSize(key: String, per: Double) {
        val s = sizes()
        s.remove(key)
        s[key] = per
        savePageSizes(sizesFile, s, bookWeight())
    }

    /**
     * A page set up again: measures asked of another set-up aren't answered
     * (the page drops them) and are asked again. `pageKey`: the new set-up's key.
     */
    fun setUp(pageKey: String) {
        measuring.entries.removeAll { it.value != pageKey }
    }

    /** Pictures that weren't there yet are now (the book is complete): layouts measured without them are measured again. */
    fun picturesArrived() {
        measuring.clear()
    }

    /** The numbers for layout `layout`, with the page size measured for it or `per`. */
    private fun numbers(key: String, per: Double): PageNumbers {
        val id = "$key|$per|${book.chunkCount}|${book.complete}|${jsRound(book.estimatedWeight)}"
        cached?.let { if (it.first == id) return it.second }
        return PageNumbers(book.chunkWeights(), per, book.complete, book.estimatedWeight) { book.joins(it) }.also { cached = id to it }
    }

    data class Update(val info: PageInfo, val measure: MeasureRequest?)

    /**
     * The page numbers for a page shown: `counts` as the page reported them
     * for layout `layout` (layoutOf its key). `steady`: the reading area has
     * stopped changing (not mid-rotation), so a size measured now can be kept.
     * `missingPictures`: chunks drawn without pictures not there yet.
     * `pageKey`: the key of what the page holds now. The answer may ask for
     * chunks to be measured on (send ToPage.Measure for them, made with
     * prepareChunk, unless they're drawn with pictures missing; if they can't
     * be read, call measureFailed).
     */
    fun update(counts: PageCounts, layout: String, steady: Boolean, missingPictures: Set<Int>, pageKey: String): Update {
        val key = sizeKey(book.weightUnit, pageHash, layout)
        var per = sizes()[key]
        var request: MeasureRequest? = null
        if (per == null) {
            // Measured on chunks that start a page of their own (one going on from the one before shares its first page).
            val samples = counts.counts.filter { it.c < book.chunkCount && !book.joins(it.c) }.map { Sample(book.chunkWeight(it.c), it.pages) }
            val measured = measure(samples, typicalWeight(book.chunkWeights()))
            val picks = if (key in unmeasurable) emptyList() else typicalChunks(book.chunkWeights(), List(book.chunkCount) { book.chunkChars(it) })
            // Only kept from chunks drawn with all their pictures, in an area that has stopped changing (not mid-rotation).
            val keepable = steady && counts.counts.none { it.c in missingPictures }
            if (picks.isNotEmpty()) {
                // Measured on chunks like most of the book, wherever it was opened: what the
                // chunks laid out say meanwhile, for the moment it takes (not kept).
                if (steady && measuring[key] != pageKey) {
                    measuring[key] = pageKey
                    request = MeasureRequest(key, picks, pageKey)
                }
                per = measured ?: roughMeasure(samples) ?: 1.0
            } else if (measured != null && keepable) {
                // A book of a few chunks (or one that can't be measured otherwise): the ones laid out are all there is.
                per = measured
                keepSize(key, per)
            } else {
                // Nothing big enough laid out yet (a cover): measured properly later.
                per = measured ?: roughMeasure(samples) ?: 1.0
            }
        }
        val numbers = numbers(key, per)
        val pages = counts.counts.firstOrNull { it.c == counts.chunk }?.pages ?: 1
        val page = numbers.number(counts.chunk, counts.page, pages)
        // In a spread the right-hand page can be the first of the chunk going on from this one.
        val right = if (counts.page + 1 < pages) numbers.number(counts.chunk, counts.page + 1, pages) else numbers.first(counts.chunk + 1)
        val last = if (counts.span == 2) maxOf(page, minOf(right, numbers.total)) else page
        return Update(PageInfo(page, last, numbers.total, !book.complete, numbers, key), request)
    }

    /** The chunks asked for by `request` couldn't be read: the layout is measured on the chunks laid out instead (call update again). */
    fun measureFailed(request: MeasureRequest) {
        measuring.remove(request.sizeKey)
        unmeasurable.add(request.sizeKey)
    }

    /** The page's answer to a Measure: kept for the layout it was measured in, even if another has been set up since (call update again). */
    fun measured(m: FromPage.Measured) {
        val key = sizeKey(book.weightUnit, pageHash, layoutOf(m.key))
        measuring.remove(key)
        val samples = m.counts.map { Sample(book.chunkWeight(it.c), it.pages) }
        // Chunks under two pages each (pictures, poems, a file a page): what they take, as they are.
        val per = measure(samples, typicalWeight(book.chunkWeights())) ?: roughMeasure(samples)
        if (per != null) keepSize(key, per) else unmeasurable.add(key)
    }
}

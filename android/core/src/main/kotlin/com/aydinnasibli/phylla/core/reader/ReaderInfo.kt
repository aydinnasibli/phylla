// What the reader screen says about the place read: time left in the chapter
// and the book, the page the progress slider stands for, pages left in the
// chapter, and the back chip's label. Worked out from the book and the page
// numbers the reader reported; pure.
package com.aydinnasibli.phylla.core.reader

import com.aydinnasibli.phylla.core.engine.Position
import com.aydinnasibli.phylla.core.engine.jsRound
import com.aydinnasibli.phylla.core.reader.web.PageInfo

data class ReaderInfo(
    val prevChapter: Int?,
    val nextChapter: Int?,
    /** The footer's right side: time left in the chapter, or in the book. */
    val footerRight: String,
    /** How far through the book the place read is (0..1). */
    val fraction: Double,
    /** The page the slider at `f` stands for (page mode, once pages are counted). */
    val sliderPage: ((Double) -> Int)?,
    val pageLabel: ((Double) -> String)?,
    /** The page a place `f` of the way through the book is on; `end`: where the text after what's shown starts. */
    val pageOf: ((at: Position, f: Double, end: Position?) -> Int)?,
    /** The menu's line: pages left in the chapter and time left, or how far converting has got. */
    val chromeInfo: String,
    /** While the slider is dragged: the chapter where it would go, and the menu's line there. */
    val dragChapter: (Double) -> String?,
    val dragInfo: (Double) -> String,
    val backLabel: String,
)

/** `speed`: this reader's characters a minute. */
fun readerInfo(book: BookData, pos: Position, pageInfo: PageInfo?, back: Back?, speed: Double): ReaderInfo {
    // Time left, from this reader's measured speed.
    val here = book.charOffset(pos)
    val prevChapter = chapterTarget(book.toc, pos, -1)
    val nextChapter = chapterTarget(book.toc, pos, 1)
    val chapterLeft = nextChapter?.let { (book.charOffset(Position(it, 0)) - here) / speed }
    val bookLeft = (book.estimatedChars - here) / speed
    val footerRight = if (chapterLeft != null && chapterLeft > 0) "${formatMinutes(chapterLeft)} left in chapter" else "${formatMinutes(bookLeft)} left"
    val fraction = book.fraction(pos)
    val numbers = pageInfo?.numbers

    /** The page a place is on, in the layout's numbering (exact at a chunk's start, estimated inside it). */
    fun pageOfPlace(p: Position): Int = numbers!!.at(book.chunkOf(p.b), book.fractionInChunk(p))

    /** Pages from page `n` to the start of the chapter after block `b`. */
    fun pagesLeftFrom(n: Int, b: Int): Int? {
        val next = chapterTarget(book.toc, Position(b, 0), 1)
        return if (numbers != null && next != null) maxOf(0, pageOfPlace(Position(next, 0)) - n) else null
    }

    /** The page the slider at `f` stands for: the one shown where reading is, the first and last at its ends (the last converted so far, while converting). */
    val sliderPage: ((Double) -> Int)? = pageInfo?.let { info -> { f: Double -> minOf(info.numbers.ready, pageAtFraction(f, fraction, info.page, info.total)) } }
    val pageLabel: ((Double) -> String)? =
        if (pageInfo != null && sliderPage != null) { f: Double -> "Page ${sliderPage(f)} of ${if (pageInfo.approx) "~" else ""}${pageInfo.total}" } else null

    val pageOf: ((Position, Double, Position?) -> Int)? = pageInfo?.let { info ->
        { at, f, end ->
            val c = book.chunkOf(at.b)
            val chars = book.chunkChars(c)
            val inChunk = if (chars > 0) (f * book.estimatedChars - (book.chunks.getOrNull(c)?.chars ?: 0)) / chars else 0.0
            pageBeside(info.numbers.at(c, inChunk), at, pos, end, info.page, info.last)
        }
    }

    fun infoAt(pagesLeft: Int?): String = when {
        !book.complete -> "Preparing book ${jsRound(book.progress * 100)}%"
        pagesLeft != null && pagesLeft != 0 -> "$pagesLeft ${if (pagesLeft == 1) "page" else "pages"} left in chapter · ${formatMinutes(bookLeft)} left"
        else -> "${formatMinutes(bookLeft)} left in book"
    }

    val chromeInfo = infoAt(pageInfo?.let { pagesLeftFrom(it.page, pos.b) })
    // While the slider is dragged: the chapter and pages left where it would go.
    val dragChapter = { f: Double -> book.chapterAt(book.blockAtFraction(f))?.t }
    val dragInfo = { f: Double -> infoAt(sliderPage?.let { sp -> pagesLeftFrom(sp(f), book.blockAtFraction(f)) }) }
    val backLabel = when {
        back == null -> ""
        pageInfo != null -> {
            val shown = back.shown
            val page = if (shown != null && shown.key == pageInfo.key) shown.page else pageInfo.numbers.at(book.chunkOf(back.pos.b), back.f ?: book.fractionInChunk(back.pos))
            "Back to page $page"
        }
        else -> "Back to ${jsRound(book.fraction(back.pos) * 100)}%"
    }
    return ReaderInfo(prevChapter, nextChapter, footerRight, fraction, sliderPage, pageLabel, pageOf, chromeInfo, dragChapter, dragInfo, backLabel)
}

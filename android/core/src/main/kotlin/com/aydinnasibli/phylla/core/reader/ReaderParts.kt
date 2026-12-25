// Smaller pieces of the reader screen's logic, free of the UI: the Display
// panel's draft, the highlight tool (a marker pen) and the book's language.
// Driven from the main thread.
package com.aydinnasibli.phylla.core.reader

import com.aydinnasibli.phylla.core.engine.Position
import com.aydinnasibli.phylla.core.engine.blockText
import com.aydinnasibli.phylla.core.engine.isJsSpace
import com.aydinnasibli.phylla.core.engine.jsTrim
import com.aydinnasibli.phylla.core.engine.normaliseLanguage
import com.aydinnasibli.phylla.core.library.AnnotationsStore
import com.aydinnasibli.phylla.core.library.Highlight
import com.aydinnasibli.phylla.core.library.hasNote
import com.aydinnasibli.phylla.core.library.HighlightColor
import com.aydinnasibli.phylla.core.library.ReadMode
import com.aydinnasibli.phylla.core.library.ReaderSettings
import com.aydinnasibli.phylla.core.library.Theme
import com.aydinnasibli.phylla.core.library.highlightColor
import com.aydinnasibli.phylla.core.reader.web.StrokeMark

// ---------- the Display panel's draft ----------

/** The preview is taken off this long after a release at most, laid out or not. */
private const val DRAFT_MS = 4000L

/**
 * The Display panel's sliders: `draft` holds the values being dragged,
 * drawn as a live preview over the page. On release the values are saved
 * and the preview stays until the reader has laid out pages with them (or a
 * few seconds at most).
 */
class DisplayDraft(
    private val scheduler: Scheduler,
    /** Save the settings (library SettingsStore.set). */
    private val save: ((ReaderSettings) -> ReaderSettings) -> Unit,
    private val onChange: () -> Unit = {},
) {
    /** The settings as previewed, while a slider is dragged or its layout is awaited; null: no preview. */
    var draft: ReaderSettings? = null
        private set

    // Layouts the reader has finished, counted; on release we wait for the next one.
    private var readyCount = 0
    private var waitingAfter: Int? = null
    private var timer: Cancellable? = null

    private fun endDraft() {
        waitingAfter = null
        timer?.cancel()
        timer = null
        draft = null
        onChange()
    }

    /** The reader has laid out pages in a layout. */
    fun onLayoutReady() {
        readyCount++
        val w = waitingAfter
        if (w != null && readyCount > w) endDraft()
    }

    /** A slider moved (`done`: released): `patch` applied to the settings. */
    fun onSlide(settings: ReaderSettings, patch: (ReaderSettings) -> ReaderSettings, done: Boolean) {
        if (!done) {
            timer?.cancel()
            timer = null
            waitingAfter = null
            draft = patch(draft ?: settings)
            onChange()
            return
        }
        val changed = patch(settings) != settings
        save(patch)
        // Scroll mode redraws at once; page mode needs its new pages first.
        if (!changed || settings.mode != ReadMode.PAGE) return endDraft()
        waitingAfter = readyCount
        timer?.cancel()
        timer = scheduler.after(DRAFT_MS) { endDraft() }
    }

    fun close() {
        timer?.cancel()
        timer = null
    }
}

// ---------- the highlight tool ----------

/** What the highlight tool changes: a book's highlights (library AnnotationsStore, see `of`). */
interface HighlightEdits {
    fun highlights(): List<Highlight>
    fun add(b: Int, s: Int, e: Int, color: HighlightColor, text: String, chapter: String?): Highlight
    fun clearRange(b: Int, s: Int, e: Int)
    /** Something is written on it: a note, or friends' comments. */
    fun isNoted(h: Highlight): Boolean = hasNote(h)
    /** Those a new one over [s, e) of block b would take over whole (and so lose what's written on them). */
    fun notedTakenOver(b: Int, s: Int, e: Int): List<Highlight>

    companion object {
        fun of(store: AnnotationsStore, bookId: String, commented: (Highlight) -> Boolean = { false }): HighlightEdits = object : HighlightEdits {
            override fun isNoted(h: Highlight) = hasNote(h) || commented(h)
            override fun highlights() = store.get(bookId).highlights
            override fun add(b: Int, s: Int, e: Int, color: HighlightColor, text: String, chapter: String?) = store.addHighlight(bookId, b, s, e, color, text, chapter = chapter)
            override fun clearRange(b: Int, s: Int, e: Int) {
                store.clearHighlightRange(bookId, b, s, e)
            }
            override fun notedTakenOver(b: Int, s: Int, e: Int) = store.notedHighlightsTakenOver(bookId, b, s, e, ::isNoted)
        }
    }
}

/** A question the highlight tool asks before a note would be lost. */
enum class Confirm {
    /** Taking the highlighting away would delete a highlight with a note. */
    DELETE_NOTED_HIGHLIGHT,
    /** A new highlight would take over a highlight with a note, and so lose the note. */
    HIGHLIGHT_OVER_NOTE,
}

/** A drag in progress, drawn as it goes: the text it covers, and whether it takes highlighting away. */
data class MarkStroke(val ranges: List<BlockSpan>, val erase: Boolean)

/**
 * The highlight tool, which works like a marker pen: a tap or a drag
 * highlights the text under the finger, or takes the highlighting away if it
 * starts on a highlight; Note, Copy and Remove act on the highlight just made.
 */
class HighlightTool(
    private val edits: HighlightEdits,
    /** A block's text, or null if it isn't text. */
    private val textOf: TextOf,
    private val chapterOf: (Int) -> String?,
    /** Ask the reader; `yes` runs if they agree. */
    private val confirm: (Confirm, yes: () -> Unit) -> Unit,
    /** A light tap of feedback (haptics) as highlighting changes. */
    private val feedback: () -> Unit = {},
    private val onChange: () -> Unit = {},
) {
    /** The colour the tool uses (the last one picked: settings.highlightColor). */
    var color: HighlightColor = HighlightColor.YELLOW

    var stroke: MarkStroke? = null
        private set
    /** Whether the drag under way erases: decided where it started. */
    private var strokeErases: Boolean? = null
    /** The highlights the tool just made: Note, Copy and Remove act on them. */
    private var madeIds: List<String> = emptyList()

    val made: List<Highlight> get() = edits.highlights().filter { it.id in madeIds }

    private fun setMade(ids: List<String>) {
        madeIds = ids
        onChange()
    }

    private fun highlightAt(p: TextPoint): Highlight? = edits.highlights().firstOrNull { it.b == p.b && it.s <= p.o && p.o < it.e }

    private fun wordAt(p: TextPoint): TextPoint = TextPoint(p.b, nearestWord(textOf(p.b) ?: "", p.o))

    /** Take highlighting off these ranges. A note goes when its whole highlight does: ask first. */
    private fun clearRanges(rs: List<BlockSpan>, then: () -> Unit) {
        val clearAll = {
            for (r in rs) edits.clearRange(r.b, r.s, r.e)
            then()
        }
        val loseNote = edits.highlights().any { h -> edits.isNoted(h) && rs.any { r -> r.b == h.b && r.s <= h.s && h.e <= r.e } }
        if (loseNote) confirm(Confirm.DELETE_NOTED_HIGHLIGHT, clearAll) else clearAll()
    }

    /** Highlight the text of a selection, or take its highlighting away. */
    private fun mark(s: TextSel?, erase: Boolean) {
        if (s == null) return
        val rs = selectionRanges(s, textOf)
        if (rs.isEmpty()) return
        feedback()
        if (erase) return clearRanges(rs) { setMade(emptyList()) }
        val add = { setMade(rs.map { r -> edits.add(r.b, r.s, r.e, color, textOf(r.b)!!.substring(r.s, r.e), chapterOf(r.b)).id }) }
        // A highlight with a note that the new one takes over whole goes, note and all: ask first, as erasing does.
        if (rs.any { r -> edits.notedTakenOver(r.b, r.s, r.e).isNotEmpty() }) confirm(Confirm.HIGHLIGHT_OVER_NOTE, add) else add()
    }

    /** A tap with the highlight tool: the word highlighted, or the highlight tapped taken away, all of it (a drag takes away part). */
    fun markTap(p: TextPoint) {
        val w = wordAt(p)
        val on = highlightAt(w) ?: return mark(selectBetween(w, w, textOf), false)
        feedback()
        clearRanges(listOf(BlockSpan(on.b, on.s, on.e))) { setMade(emptyList()) }
    }

    /** A drag with the highlight tool, from where it started to where the finger is; done when lifted. Nulls: cancelled. */
    fun markDrag(from: TextPoint?, to: TextPoint?, done: Boolean) {
        if (from == null || to == null) {
            strokeErases = null
            stroke = null
            onChange()
            return
        }
        val erase = strokeErases ?: (highlightAt(wordAt(from)) != null).also { strokeErases = it }
        val s = selectBetween(from, to, textOf)
        if (!done) {
            stroke = s?.let { MarkStroke(selectionRanges(it, textOf), erase) }
            onChange()
            return
        }
        strokeErases = null
        stroke = null
        onChange()
        mark(s, erase)
    }

    /** The stroke drawn over the marks: the new highlight, or the page showing through where it erases. */
    fun strokeMarks(theme: Theme): List<StrokeMark>? = stroke?.let { st ->
        val c = if (st.erase) theme.bg else highlightColor(color, theme.dark)
        st.ranges.map { StrokeMark(it.b, it.s, it.e, c) }
    }

    /** The text of the highlights just made, for Copy. */
    fun madeText(): String = made.joinToString("\n") { it.text }

    fun removeMade() = clearRanges(made.map { BlockSpan(it.b, it.s, it.e) }) { setMade(emptyList()) }

    /** The highlight tool is put away. */
    fun endMarking() {
        strokeErases = null
        stroke = null
        madeIds = emptyList()
        onChange()
    }
}

/** What Copy, Share, Look Up and Translate take from a selection. */
data class SelectionTexts(
    val ranges: List<BlockSpan>,
    /** The whole words selected (Look Up, Translate). */
    val words: String,
    /** Exactly the characters selected (Copy, Share). */
    val exact: String,
) {
    /** One word is selected (look up needs that). */
    val oneWord: Boolean get() = ranges.size == 1 && jsTrim(words).none { isJsSpace(it) }
}

/** `continues`: a long paragraph stored in parts is copied as the one paragraph it is. */
fun selectionTexts(sel: TextSel, textOf: TextOf, continues: Continues? = null): SelectionTexts =
    SelectionTexts(selectionRanges(sel, textOf), selectionText(sel, textOf, continues), exactText(sel, textOf, continues))

/** A book's text for selections: the text of loaded text blocks, null for pictures and blocks not in memory. */
fun bookTextOf(book: BookData): TextOf = { b -> book.block(b)?.takeIf { it.r != null }?.let { blockText(it) } }

/** Whether a block of the book goes on with the paragraph before it. */
fun bookContinues(book: BookData): Continues = { b -> book.block(b)?.let { continues(it) } == true }

/** The text shared for a selection: in quotes, with the book's title. */
fun shareText(exact: String, title: String): String = "“${jsTrim(exact)}”\n— $title"

// ---------- the book's language ----------

/**
 * The book's language: set by hand in Book details (`entryLang`), or the
 * book's own (`manifestLang`), as a two-letter code; null when neither says.
 * A book converted before languages were worked out has neither: it's told
 * from the text (BookData.guessLanguage at the place it opens) before
 * anything is drawn, since hyphenation and the page's text depend on it and
 * must not change under the reader.
 */
fun ownLanguage(entryLang: String?, manifestLang: String?): String? = normaliseLanguage(entryLang ?: manifestLang)

/** Where the reader opens: the place asked for (a highlight: `atB`/`atO`), or where reading left off. */
fun startPosition(saved: Position?, atB: String? = null, atO: String? = null): Position {
    if (atB == null) return saved ?: Position(0, 0)
    return Position(routeNumber(atB), atO?.let(::routeNumber) ?: 0)
}

/** `Number(s) || 0`, as the route's text was read. */
private fun routeNumber(s: String): Int = jsNumber(s).let { if (it.isNaN()) 0 else it.toInt() }


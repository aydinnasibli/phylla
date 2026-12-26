// The reader's conversation with its page (the book drawn as HTML in a
// WebView; see shared/reader-page): what it is given (setup, the chunks
// around the place read, marks, jumps, turns) and what it says back (the
// place shown, page numbers, taps, links, the selection, the highlight
// tool's touches). Only the chunks around the place read are ever in the
// page. Driven from the main thread; chunks are made on Dispatchers.IO.
package com.aydinnasibli.phylla.reader

import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import com.aydinnasibli.phylla.core.engine.Position
import com.aydinnasibli.phylla.core.library.CrashKind
import com.aydinnasibli.phylla.core.library.CrashLog
import com.aydinnasibli.phylla.core.library.ReadMode
import com.aydinnasibli.phylla.core.library.ReaderSettings
import com.aydinnasibli.phylla.core.library.Theme
import com.aydinnasibli.phylla.core.reader.BookData
import com.aydinnasibli.phylla.core.reader.Mark
import com.aydinnasibli.phylla.core.reader.TextPoint
import com.aydinnasibli.phylla.core.reader.web.Chunk
import com.aydinnasibli.phylla.core.reader.web.DrawnMap
import com.aydinnasibli.phylla.core.reader.web.DrawnPoint
import com.aydinnasibli.phylla.core.reader.web.Edge
import com.aydinnasibli.phylla.core.reader.web.FromPage
import com.aydinnasibli.phylla.core.reader.web.HEADER
import com.aydinnasibli.phylla.core.reader.web.Insets
import com.aydinnasibli.phylla.core.reader.web.MeasureRequest
import com.aydinnasibli.phylla.core.reader.web.PageCounts
import com.aydinnasibli.phylla.core.reader.web.PageFrame
import com.aydinnasibli.phylla.core.reader.web.PageInfo
import com.aydinnasibli.phylla.core.reader.web.PageJson
import com.aydinnasibli.phylla.core.reader.web.PageNumbering
import com.aydinnasibli.phylla.core.reader.web.PageSelection
import com.aydinnasibli.phylla.core.reader.web.PageSetup
import com.aydinnasibli.phylla.core.reader.web.StrokeMark
import com.aydinnasibli.phylla.core.reader.web.Target
import com.aydinnasibli.phylla.core.reader.web.ToPage
import com.aydinnasibli.phylla.core.reader.web.Type
import com.aydinnasibli.phylla.core.reader.web.WindowSize
import com.aydinnasibli.phylla.core.reader.web.bookCss
import com.aydinnasibli.phylla.core.reader.web.htmlKey
import com.aydinnasibli.phylla.core.reader.web.layoutKey
import com.aydinnasibli.phylla.core.reader.web.layoutOf
import com.aydinnasibli.phylla.core.reader.web.lookKey
import com.aydinnasibli.phylla.core.reader.web.prepareChunk
import com.aydinnasibli.phylla.core.reader.web.webFont
import com.aydinnasibli.phylla.core.reader.web.webFrame
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.CoroutineStart
import kotlinx.coroutines.Deferred
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.async
import kotlinx.coroutines.awaitAll
import kotlinx.coroutines.cancel
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import java.io.File
import java.io.IOException
import kotlin.math.abs

/** A turn asked for from outside (auto page turn); `n` goes up with each request. */
data class Turn(val dir: Int, val n: Int)

/** What the reader screen tells the page, each time it draws. */
data class PageProps(
    val settings: ReaderSettings,
    val theme: Theme,
    /** The book's language: hyphenation and the page's own language rules. */
    val lang: String?,
    /** The window and insets the book is laid out for; nothing is laid out until `settled`, page sizes only measured while `steady`. */
    val area: Area,
    val settled: Boolean,
    val steady: Boolean,
    /** Where to open; a new `startKey` jumps there (to page `startPage` by its number, page mode). */
    val start: Position,
    val startKey: Int,
    val startPage: Int?,
    /** Goes up whenever the book grows (still converting) or finishes. */
    val version: Int,
    /** Highlights and the search hit, by block (the selection is drawn by the page itself). */
    val marks: Map<Int, List<Mark>>,
    /** The highlight tool's drag as it goes, in book offsets. */
    val stroke: List<StrokeMark>?,
    val turn: Turn?,
    /** Scroll mode: auto-scroll speed in points a second; 0 = off. */
    val autoScroll: Double,
    /** The highlight tool is out: touches mark text. */
    val marking: Boolean,
    /** A selection is shown (false ends one the page still has). */
    val selected: Boolean,
)

/** What the page tells the reader screen. */
class PageEvents(
    val onPosition: (pos: Position, end: Position?, turned: Boolean, turnedToLast: Boolean) -> Unit = { _, _, _, _ -> },
    val onTap: () -> Unit = {},
    val onLink: (String) -> Unit = {},
    val onLayoutReady: (String) -> Unit = {},
    val onPageInfo: (PageInfo?) -> Unit = {},
    /** Highlights tapped, by their marks' ids, the one on top first. */
    val onOpenMark: (List<String>) -> Unit = {},
    val onEnd: () -> Unit = {},
    val onAutoInterrupt: () -> Unit = {},
    val onAutoEnd: () -> Unit = {},
    val onReachEnd: () -> Unit = {},
    val onMarkTap: (TextPoint?) -> Unit = {},
    val onMarkDrag: (TextPoint?, TextPoint?, Boolean) -> Unit = { _, _, _ -> },
    val onSelection: (PageSelection?) -> Unit = {},
)

/** The frame the page lays the text out in, for these props. */
fun frameOf(p: PageProps): PageFrame {
    val a = p.area
    val s = p.settings
    return webFrame(
        WindowSize(a.width.toDouble(), a.height.toDouble()),
        Insets(a.top.toDouble(), a.bottom.toDouble(), a.left.toDouble(), a.right.toDouble()),
        s.margin,
        s.mode,
        Type(s.fontSize, s.font, s.letterSpacing),
    )
}

/** The page's look as the text is laid out: the mode and the width (see the cover in WebReader). */
fun geometryOf(p: PageProps): String = "${p.settings.mode.code}|${frameOf(p).width}"

private enum class ChunkUse { SHOW, AHEAD, MEASURE }

private data class Sent(val layout: String, val look: String, val mode: ReadMode)

/** Chunks kept around the one read: the one before and the one after. */
private const val AROUND = 1
/** Chunks' HTML kept ready: what the page holds, and a few it held last. */
private const val HTML_KEPT = 8
/** The page says it's ready within this long, or it's loaded again (then given up on). */
private const val READY_MS = 10_000L
/** The page's process dying again this soon after it was started again: something is wrong with the book's page. */
private const val DIED_AGAIN_MS = 10_000L

class PageController(
    private val book: BookData,
    private val crashLog: CrashLog,
    /** The build of the page (a hash of page.html): a layout's page size is kept for it. */
    pageHash: String,
    sizesFile: File,
    /** Where the WebView loads a font asset from. */
    private val fontUrl: (assetPath: String) -> String,
) {
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.Main.immediate)
    private val numbering = PageNumbering(book, sizesFile, pageHash)

    var events = PageEvents()

    /** Hands a script to the page (the WebView, while there is one). */
    var evaluate: ((String) -> Unit)? = null

    // ---- what the screen draws from ----
    var shownAt by mutableStateOf(Position(0, 0))
        private set
    var pageInfo by mutableStateOf<PageInfo?>(null)
        private set
    /** The page couldn't be shown: what to say. */
    var broken by mutableStateOf<String?>(null)
        private set
    /** A new WebView is made (a new key) when its renderer process dies: the old one can't be used again. */
    var webKey by mutableIntStateOf(0)
        private set
    /** The geometry (geometryOf) the text was last drawn for. */
    var drawnFor by mutableStateOf("")
        private set

    private var props: PageProps? = null
    private var drawnMap: DrawnMap? = null
    private var drawnKey: Pair<ReaderSettings, String?>? = null

    private fun drawn(): DrawnMap {
        val p = props!!
        val k = p.settings to p.lang
        if (drawnKey != k || drawnMap == null) {
            drawnKey = k
            drawnMap = DrawnMap(book, p.settings, p.lang)
        }
        return drawnMap!!
    }

    private fun toPage(p: Position): DrawnPoint = drawn().toPage(p)

    // ---- talking to the page ----
    private var ready = false
    private var loads = 0
    private var startedFor = 0

    private fun send(m: ToPage) {
        if (!ready) return
        evaluate?.invoke(PageJson.script(m))
    }

    /** Bumped whenever what the page holds is replaced (a jump, a new page): chunks made for what it held before aren't sent. */
    private var gen = 0
    /** What the page was given last, as the key it says it with: `<layout>#<content>`. */
    private var pageKey = ""
    private var pageLayout = ""
    private var pageContent = 0

    // ---- chunks ----
    private val htmlCache = LinkedHashMap<String, Deferred<Chunk>>()
    /** Chunks drawn without pictures that weren't there yet (still converting): drawn again when the book is complete. */
    private val missingPictures = HashSet<Int>()
    /** Chunks the page has now. */
    private var shown: Set<Int> = emptySet()
    /** Chunks asked for that aren't converted yet. */
    private val wanted = HashSet<Int>()

    /**
     * The place kept across layout changes: where the reader last arrived (a
     * page turn, a jump, opening the book), not the start of the page shown
     * after a change, which is up to a page earlier.
     */
    private var anchor = Position(0, 0)
    /** The first point on the page shown, as the page gave it, and the layout it's in. */
    private var lastShown: Pair<DrawnPoint, String>? = null
    /** Jumped to a page by number: the place kept is where it lands. */
    private var toPageNumber = false
    private var sent: Sent? = null
    private var pagesMsg: Pair<PageCounts, String>? = null
    private var readyKey = ""
    private var pageSelected = false
    /** The selection last told to the screen. */
    private var lastSelection = ""
    private var readyTimer: Job? = null
    private var retried = false
    private val deaths = ArrayList<Long>()

    private val waitingForPlace: Boolean get() = props?.let { !book.complete && it.start.b >= book.totalBlocks } ?: true

    private val currentLayoutKey: String get() = props!!.let { layoutKey(it.settings.mode, it.settings, it.lang, frameOf(it)) }

    private fun setShown(cs: Collection<Int>) {
        shown = cs.toHashSet()
        book.keep(shown)
    }

    private fun chunkAsync(c: Int, use: ChunkUse): Deferred<Chunk> {
        val p = props!!
        val key = "$c|${htmlKey(p.settings, p.lang)}"
        htmlCache.remove(key)?.let {
            htmlCache[key] = it
            return it
        }
        val settings = p.settings
        val lang = p.lang
        lateinit var d: Deferred<Chunk>
        d = scope.async(start = CoroutineStart.LAZY) {
            try {
                val made = withContext(Dispatchers.IO) {
                    // A chunk only measured on: a damaged one fails quietly instead of stopping the book (onError).
                    if (use != ChunkUse.MEASURE) book.loadChunk(c) ?: throw IOException("Chunk $c can't be read")
                    prepareChunk(book, c, settings, lang)
                }
                if (made.missingPictures) {
                    missingPictures.add(c)
                    if (htmlCache[key] === d) htmlCache.remove(key)
                }
                made.chunk
            } catch (e: Exception) {
                if (htmlCache[key] === d) htmlCache.remove(key)
                throw e
            }
        }
        htmlCache[key] = d
        while (htmlCache.size > HTML_KEPT) htmlCache.remove(htmlCache.keys.first())
        d.start()
        return d
    }

    private fun addChunks(cs: List<Int>, use: ChunkUse) {
        val g = gen
        val fresh = cs.filter { it >= 0 && it !in shown }
        for (c in fresh) if (c >= book.chunkCount) wanted.add(c)
        val have = fresh.filter { it < book.chunkCount }
        if (have.isEmpty()) return
        setShown(shown + have)
        scope.launch {
            val chunks = try {
                have.map { chunkAsync(it, use) }.awaitAll()
            } catch (_: Exception) {
                return@launch
            }
            // The page was given other chunks meanwhile (a jump), or dropped some of these: not added.
            val still = chunks.filter { it.c in shown }
            if (g != gen || still.isEmpty()) return@launch
            send(ToPage.Add(still))
            sendMarks()
        }
    }

    /** Keep the chunks around `c` in the page, and drop the ones far away. */
    private fun around(c: Int) {
        val far = shown.filter { abs(it - c) > AROUND + 1 }
        if (far.isNotEmpty()) {
            setShown(shown - far.toSet())
            send(ToPage.Drop(far))
        }
        // Ahead of the reader, in the background (the page asks for one it reaches first: 'need').
        addChunks((c - AROUND..c + AROUND).filter { it >= 0 }, ChunkUse.AHEAD)
    }

    // ---- marks ----
    private fun sendMarks() {
        val p = props ?: return
        if (!ready) return
        send(ToPage.Marks(drawn().marks(shown) { p.marks[it] }))
    }

    private fun sendStroke() {
        val p = props ?: return
        send(ToPage.Stroke(drawn().stroke(p.stroke ?: emptyList())))
    }

    /** Put the chunks around chunk `c` in the page and show the target (made once they're loaded: drawn offsets need the blocks). */
    private fun showIn(c: Int, target: () -> Target) {
        val g = ++gen
        val cs = (c - AROUND..c + AROUND).filter { it >= 0 && it < book.chunkCount }
        scope.launch {
            val chunks = try {
                cs.map { chunkAsync(it, ChunkUse.SHOW) }.awaitAll()
            } catch (_: Exception) {
                return@launch
            }
            // A later jump, or a new page, took over meanwhile.
            if (g != gen || !ready) return@launch
            setShown(cs)
            pageContent = g
            pageKey = "$pageLayout#$g"
            send(ToPage.Bounds(book.chunkCount, book.complete))
            send(ToPage.Content(chunks, target(), pageKey))
            sendMarks()
        }
    }

    /** Show `at`; `top`: its line marked for a moment (the layout changed). */
    private fun showAt(at: Position, top: Boolean) = showIn(book.chunkOf(at.b)) { Target.At(toPage(at), top) }

    // ---- setup ----
    private fun sendSetup(target: Target) {
        if (!ready) return
        val p = props!!
        val s = p.settings
        val frame = frameOf(p)
        val layout = currentLayoutKey
        pageLayout = layout
        pageKey = "$layout#$pageContent"
        // A measure asked of another set-up isn't answered if this one reached the page first: asked again.
        numbering.setUp(pageKey)
        val font = webFont(s.font) { path, _ -> fontUrl(path) }
        send(
            ToPage.Setup(
                PageSetup(
                    mode = s.mode,
                    frame = frame,
                    css = bookCss(s, p.theme, frame, font, s.mode),
                    turn = s.pageTurn,
                    tapForward = s.tapForward,
                    // No percentage here: the page keeps this text, which would soon be out of date.
                    processing = "Still preparing the rest of this book…",
                    theEnd = "— The End —",
                    lang = p.lang,
                ),
                target,
                pageKey,
            ),
        )
    }

    /**
     * The highlight tool and auto-scroll, told again to a page set up afresh:
     * it has no view to give them to before its setup, and drops them.
     */
    private fun sendState() {
        val p = props ?: return
        send(ToPage.Tool(p.marking))
        if (p.settings.mode == ReadMode.SCROLL) send(ToPage.Auto(p.autoScroll))
    }

    /** First load (and a page loaded again): set up, then the content. Not before the reading area has settled. */
    private fun maybeStart() {
        val p = props ?: return
        if (loads == 0 || startedFor == loads || !p.settled || waitingForPlace) return
        startedFor = loads
        sent = Sent(currentLayoutKey, lookKey(p.theme, p.settings), p.settings.mode)
        sendSetup(Target.At(toPage(anchor), true))
        sendState()
        showAt(anchor, true)
    }

    // ---- page numbers ----
    private fun updatePages() {
        val (counts, layout) = pagesMsg ?: return
        val p = props ?: return
        val u = numbering.update(counts, layout, p.steady, missingPictures, pageKey)
        u.measure?.let(::measureLayout)
        pageInfo = u.info
        events.onPageInfo(u.info)
    }

    /** Lay out chunks like most of the book out of sight, to measure a layout on. */
    private fun measureLayout(req: MeasureRequest) {
        scope.launch {
            val chunks = try {
                req.chunks.map { chunkAsync(it, ChunkUse.MEASURE) }.awaitAll()
            } catch (_: Exception) {
                numbering.measureFailed(req)
                updatePages()
                return@launch
            }
            // Drawn without pictures still to come, they'd take fewer pages than they will: measured once the book is complete.
            if (chunks.any { it.c in missingPictures }) return@launch
            if (pageKey == req.pageKey) send(ToPage.Measure(req.pageKey, chunks))
        }
    }

    // ---- what the screen says ----

    /** The latest props; changes are passed on to the page as the React Native reader's effects did. */
    fun update(next: PageProps) {
        val old = props
        props = next
        if (old == null) {
            anchor = next.start
            shownAt = next.start
            drawnFor = geometryOf(next)
            return
        }
        val looksChanged = old.settings != next.settings || old.lang != next.lang
        if (looksChanged || old.marks !== next.marks) sendMarks()
        if (looksChanged || old.stroke !== next.stroke) sendStroke()

        val oldLayout = layoutKey(old.settings.mode, old.settings, old.lang, frameOf(old))
        val newLayout = currentLayoutKey
        val oldLook = lookKey(old.theme, old.settings)
        val newLook = lookKey(next.theme, next.settings)
        if (oldLayout != newLayout || oldLook != newLook) settingsChanged(newLayout, newLook)

        if (htmlKey(old.settings, old.lang) != htmlKey(next.settings, next.lang)) {
            htmlCache.clear()
            if (ready && sent != null && !waitingForPlace) showAt(anchor, true)
        }
        if (next.steady && !old.steady) updatePages()
        if (next.settings.mode != old.settings.mode && next.settings.mode == ReadMode.SCROLL) {
            pagesMsg = null
            pageInfo = null
            events.onPageInfo(null)
        }
        if (next.startKey != old.startKey) jump()
        if (next.version != old.version) bookChanged()
        if (next.turn != old.turn && next.turn != null) send(ToPage.Turn(next.turn.dir))
        if (next.marking != old.marking) send(ToPage.Tool(next.marking))
        if ((next.autoScroll != old.autoScroll || next.settings.mode != old.settings.mode) && next.settings.mode == ReadMode.SCROLL) {
            send(ToPage.Auto(next.autoScroll))
        }
        if (next.selected != old.selected && !next.selected) {
            lastSelection = ""
            if (pageSelected) {
                pageSelected = false
                send(ToPage.ClearSelection)
            }
        }
        maybeStart()
    }

    /** Settings changed: lay out again at the same place. Colours and the like only restyle the page shown. */
    private fun settingsChanged(layout: String, look: String) {
        val was = sent ?: return
        val p = props!!
        if (!ready || waitingForPlace) return
        sent = Sent(layout, look, p.settings.mode)
        if (layout != was.layout) {
            sendSetup(Target.At(toPage(anchor), true))
            // In the other mode the page starts empty.
            if (p.settings.mode != was.mode) {
                sendState()
                showAt(anchor, true)
            }
        } else if (look != was.look) {
            val at = lastShown?.first
            sendSetup(if (at != null) Target.At(at) else Target.At(toPage(anchor)))
        }
    }

    /** Jumps (contents, search, slider, a page by its number). */
    private fun jump() {
        val p = props!!
        anchor = p.start
        // Not set up yet: it opens there.
        if (!ready || sent == null) return
        val place = if (p.startPage != null && p.settings.mode == ReadMode.PAGE) pageInfo?.numbers?.find(p.startPage) else null
        toPageNumber = place != null
        if (place != null) {
            showIn(place.c) { if (place.last) Target.ChunkEdge(place.c, Edge.LAST) else Target.ChunkPage(place.c, place.index) }
        } else {
            showAt(p.start, false)
        }
    }

    /** Scroll mode: the page slides along to `p`, if its text is there. */
    fun slideTo(p: Position): Boolean {
        if (!ready || sent == null || book.chunkOf(p.b) !in shown) return false
        send(ToPage.Go(Target.At(toPage(p))))
        return true
    }

    /** The book grew (still converting) or finished. */
    private fun bookChanged() {
        send(ToPage.Bounds(book.chunkCount, book.complete))
        val now = wanted.filter { it < book.chunkCount }
        wanted.removeAll(now.toSet())
        // Asked for by the page at its edge: wanted on screen.
        if (now.isNotEmpty()) addChunks(now, ChunkUse.SHOW)
        updatePages()
        // Pictures that weren't there yet while converting: their chunks are drawn again, and layouts measured again.
        if (book.complete && missingPictures.isNotEmpty()) {
            val redraw = missingPictures.any { it in shown }
            missingPictures.clear()
            numbering.picturesArrived()
            if (redraw && ready && sent != null && !waitingForPlace) showAt(anchor, true)
        }
    }

    // ---- what the page says ----

    fun onMessage(text: String) {
        val m = PageJson.decodeFromPage(text) ?: return
        val p = props ?: return
        when (m) {
            FromPage.Ready -> {
                ready = true
                readyTimer?.cancel()
                retried = false
                loads++
                send(ToPage.Tool(p.marking))
                if (p.settings.mode == ReadMode.SCROLL) send(ToPage.Auto(p.autoScroll))
                maybeStart()
            }
            is FromPage.Shown -> shownMessage(m)
            is FromPage.Measured -> {
                numbering.measured(m)
                updatePages()
            }
            is FromPage.Need -> {
                if (shown.isEmpty()) return
                // Only the chunks next to what the page holds (a request about chunks it held before a jump is out of date).
                val lo = shown.min()
                val hi = shown.max()
                val next = m.chunks.filter { it == lo - 1 || it == hi + 1 }
                if (next.isNotEmpty()) addChunks(next, ChunkUse.SHOW)
            }
            FromPage.Tap -> events.onTap()
            is FromPage.Link -> events.onLink(m.target)
            is FromPage.OpenMark -> if (!p.marking) events.onOpenMark(m.ids)
            FromPage.End -> events.onEnd()
            FromPage.ReachEnd -> events.onReachEnd()
            FromPage.AutoInterrupt -> events.onAutoInterrupt()
            FromPage.AutoEnd -> events.onAutoEnd()
            is FromPage.Selection -> {
                pageSelected = true
                val top = if (p.settings.mode == ReadMode.PAGE) p.area.top + HEADER else 0.0
                val sel = drawn().selection(m, top)
                // The page may tell the same selection again and again (while its handles show): no change.
                val said = sel.toString()
                if (said == lastSelection) return
                lastSelection = said
                events.onSelection(sel)
            }
            FromPage.NoSelection -> {
                pageSelected = false
                lastSelection = ""
                events.onSelection(null)
            }
            // The highlight tool put away: the page may not have heard yet, and a touch meanwhile marks nothing.
            is FromPage.MarkTap -> if (p.marking) events.onMarkTap(m.at?.let { drawn().toPoint(it) })
            is FromPage.MarkDrag -> if (!p.marking) {
                events.onMarkDrag(null, null, true)
            } else {
                events.onMarkDrag(m.from?.let { drawn().toPoint(it) }, m.to?.let { drawn().toPoint(it) }, m.done)
            }
            is FromPage.Error -> crashLog.recordCrash(CrashKind.ERROR, Exception("Reader page: ${m.message}"))
        }
    }

    private fun shownMessage(m: FromPage.Shown) {
        // Shown before the page got the latest layout or content (a page turned just before a jump): out of date.
        if (m.key != pageKey) {
            lastShown = null
            return
        }
        val d = drawn()
        val pos = d.toBook(m.first)
        // The text moved: a selection moved with it, so the next report of it is news.
        if (m.turned) lastSelection = ""
        // Arrived here by reading (a turn, scrolling) or at a page by its number: the place kept from now on.
        if (m.turned || toPageNumber) anchor = pos
        toPageNumber = false
        val layout = layoutOf(m.key)
        lastShown = m.first to layout
        shownAt = pos
        events.onPosition(pos, m.next?.let { d.toBook(it) }, m.turned, m.lastPage && m.turned)
        m.pages?.let {
            pagesMsg = it to layout
            updatePages()
        }
        around(m.chunk)
        if (layout == currentLayoutKey) {
            // Drawn for the size it's shown at: nothing to cover any more.
            drawnFor = geometryOf(props!!)
            if (readyKey != layout) {
                readyKey = layout
                events.onLayoutReady(layout)
            }
        }
    }

    // ---- the page's process, and a page that never loads ----

    /** Whatever the page held is gone: it's set up and given its chunks again once it's back. */
    private fun lost() {
        ready = false
        gen++
        pageKey = ""
        pageLayout = ""
        lastShown = null
        setShown(emptyList())
    }

    /** A new WebView started loading the page. */
    fun pageLoading() {
        readyTimer?.cancel()
        readyTimer = scope.launch {
            delay(READY_MS)
            if (ready) return@launch
            crashLog.recordCrash(CrashKind.ERROR, Exception("Reader page: not ready after ${READY_MS / 1000} s"))
            if (!retried) {
                retried = true
                lost()
                webKey++
            } else {
                broken = "The page didn't load."
            }
        }
    }

    /** Android stopped the WebView's renderer: a WebView can't be used again after that, so a new one is made. */
    fun rendererGone(crashed: Boolean) {
        val now = System.currentTimeMillis()
        crashLog.recordCrash(CrashKind.ERROR, Exception("Reader page: the WebView's renderer ${if (crashed) "crashed" else "was stopped by the system"}"))
        val again = deaths.any { now - it < DIED_AGAIN_MS }
        deaths.removeAll { now - it >= 60_000 }
        deaths.add(now)
        lost()
        if (again) broken = "The page stopped working twice in a row." else webKey++
    }

    fun tryAgain() {
        deaths.clear()
        retried = false
        lost()
        broken = null
        webKey++
    }

    fun close() {
        readyTimer?.cancel()
        scope.cancel()
        evaluate = null
    }
}

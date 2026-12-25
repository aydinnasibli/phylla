// Messages between the native reader screen and the page that draws the book
// (shared/assets/reader/page.html, in a WebView), mirroring
// shared/reader-page/src/protocol.ts shape for shape: change them together.
//
// Positions on the page are drawn points: a block (its index in the book) and
// an offset in its drawn text (indent prefix and soft hyphens included; see
// Look.kt drawn()). The screen converts them to and from book positions.
package com.aydinnasibli.phylla.core.reader.web

import com.aydinnasibli.phylla.core.library.PageTurn
import com.aydinnasibli.phylla.core.library.ReadMode
import com.aydinnasibli.phylla.core.reader.jsonNum
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonElement
import kotlinx.serialization.json.JsonNull
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonObjectBuilder
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.booleanOrNull
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.doubleOrNull

data class DrawnPoint(val b: Int, val i: Int)

/** A caret on screen, in points from the top-left of the WebView. */
data class PageCaret(val x: Double, val y: Double, val h: Double)

/** The notch or camera at each side (page mode). */
data class PageInset(val left: Double, val right: Double)

/** Where the text goes on the page. */
data class PageFrame(
    /** The WebView's size. */
    val width: Double,
    val height: Double,
    /** Space before the text on the left (margin and any landscape notch) and after it on the right. */
    val left: Double,
    val right: Double,
    /** Space above and below the text (scroll mode: clear of the status bar and the badge). */
    val top: Double,
    val bottom: Double,
    /** Width of one text column; columns (pages) follow each other `column + gap` apart, two to a screen in a spread. */
    val column: Double,
    val gap: Double,
    val spread: Boolean,
    /**
     * Page mode: the notch or camera at each side. Pages are drawn only
     * between them, so a screen is `width - inset.left - inset.right` wide and
     * the middle of a spread is just the margins.
     */
    val inset: PageInset? = null,
)

data class Chunk(
    val c: Int,
    val html: String,
    /** Characters in the chunk, for page numbers. */
    val chars: Int,
    /**
     * Page mode: the chunk goes on from chunk `c - 1` on that chunk's last page
     * instead of starting a page of its own (the two were cut apart only for
     * size, in the middle of a chapter; see Html.kt joinsBefore). Never two in
     * a row, so a page depends on at most the chunk before it.
     */
    val joins: Boolean? = null,
)

enum class Edge(val code: String) { FIRST("first"), LAST("last") }

/**
 * Where to show: a drawn point, the first or last page of a chunk, or a page
 * of a chunk by its index (page mode; scroll mode shows the chunk's start).
 * A point is shown on the page holding it (pages are always cut the same way:
 * page N always shows the same text); with `top` (the layout changed) its line
 * is also marked for a moment, to find the place read on the page.
 */
sealed interface Target {
    data class At(val at: DrawnPoint, val top: Boolean? = null) : Target
    data class ChunkEdge(val chunk: Int, val edge: Edge) : Target
    data class ChunkPage(val chunk: Int, val page: Int) : Target
}

data class PageSetup(
    val mode: ReadMode,
    val frame: PageFrame,
    /** The book's styles (fonts, sizes, colours), as CSS. */
    val css: String,
    val turn: PageTurn,
    val tapForward: Boolean,
    /** Text shown when there's nothing more yet (still converting), and at the end in scroll mode. */
    val processing: String,
    val theEnd: String,
    /** The book's language ("tr"), for the page's own language rules (Turkish i in ligatures, hyphens). */
    val lang: String? = null,
)

/** A background mark, in drawn offsets of block `b`. */
data class PageMark(
    val b: Int,
    val s: Int,
    val e: Int,
    val color: String,
    /** A tap on it is told (OpenMark) instead of turning the page. */
    val id: String? = null,
    /** A line under it, in this colour: it has something written on it. */
    val line: String? = null,
    /** Drawn in the margin beside its last line. */
    val badge: PageBadge? = null,
)

/** A round badge in the margin: an initial or a number, or (no text) a small note. */
data class PageBadge(val text: String, val color: String, val ink: String)

sealed interface ToPage {
    /** Settings changed (or first time): lay everything out again and show `target`. */
    data class Setup(val setup: PageSetup, val target: Target, val key: String) : ToPage
    /** The chunks to show, replacing whatever was shown, and where. */
    data class Content(val chunks: List<Chunk>, val target: Target, val key: String) : ToPage
    /** More chunks around the ones shown. */
    data class Add(val chunks: List<Chunk>) : ToPage
    /** Chunks far from the place read, no longer needed. */
    data class Drop(val chunks: List<Int>) : ToPage
    /** The book's chunks are [0, count); `complete`: no more will come. */
    data class Bounds(val count: Int, val complete: Boolean) : ToPage
    data class Go(val target: Target) : ToPage
    /** `dir`: 1 forward, -1 back. */
    data class Turn(val dir: Int) : ToPage
    data class Marks(val marks: List<PageMark>) : ToPage
    /** The highlight tool's drag as it goes, drawn over the marks (sent alone: the marks stay as they are). */
    data class Stroke(val marks: List<PageMark>) : ToPage
    /** The highlight tool: touches mark text instead of selecting it or turning pages; edge taps still turn. */
    data class Tool(val marking: Boolean) : ToPage
    data object ClearSelection : ToPage
    /** Scroll mode: auto-scroll speed in points a second, 0 = off. */
    data class Auto(val speed: Double) : ToPage
    /**
     * Page mode: how many pages these chunks take in the layout `key` (the
     * current setup's), each laid out as a chunk starting on a page of its own
     * (not joined), out of sight. Answered with Measured; not at all if `key`
     * isn't the layout the page has.
     */
    data class Measure(val key: String, val chunks: List<Chunk>) : ToPage
}

/** A chunk laid out: its pages (and characters). */
data class ChunkPages(val c: Int, val pages: Int, val chars: Int)

/**
 * Pages per chunk laid out (page mode), for page numbers. A page belongs to
 * the chunk of its first character, so a chunk's pages are the ones that
 * start in it: where a chunk goes on from the one before (Chunk.joins), the
 * page they share is the earlier chunk's last, and a short chunk can have
 * none. `chunk` and `page` are the chunk of the page shown (in a spread, the
 * left-hand one) and its index among that chunk's pages; `span` is how many
 * pages are showing (2 in a spread whose right-hand page has text; null: 1).
 */
data class PageCounts(val counts: List<ChunkPages>, val chunk: Int, val page: Int, val span: Int? = null)

data class ChunkCount(val c: Int, val pages: Int)

sealed interface FromPage {
    data object Ready : FromPage
    /**
     * The page (page mode) or the top of the screen (scroll mode) shows from
     * `first`, in chunk `chunk`; the next page starts at `next`. `turned`: a
     * page turn got here. `key` is the layout it was laid out with. `pages`:
     * the page numbers' counts (page mode), in the same message, so the screen
     * takes in a page turn at once.
     */
    data class Shown(
        val first: DrawnPoint,
        val next: DrawnPoint?,
        val chunk: Int,
        val turned: Boolean,
        val key: String,
        val lastPage: Boolean,
        val pages: PageCounts? = null,
    ) : FromPage
    /** The page needs these chunks (it reached the edge of what it has). */
    data class Need(val chunks: List<Int>) : FromPage
    /** The answer to Measure: pages (columns, as in `pages`) each chunk takes on its own in layout `key`. */
    data class Measured(val key: String, val counts: List<ChunkCount>) : FromPage
    /** A tap in the middle (page mode), or anywhere off a link (scroll mode). */
    data object Tap : FromPage
    data class Link(val target: String) : FromPage
    /** A forward turn on the last page of the book. */
    data object End : FromPage
    /** Scroll mode: the end of the book is in view. */
    data object ReachEnd : FromPage
    data object AutoInterrupt : FromPage
    data object AutoEnd : FromPage
    /** Text selected (whole words not required: its handles move by characters). `end` is exclusive. */
    data class Selection(val start: DrawnPoint, val end: DrawnPoint, val startCaret: PageCaret, val endCaret: PageCaret) : FromPage
    data object NoSelection : FromPage
    /** A tap on marks that have an id: theirs, the one on top first. */
    data class OpenMark(val ids: List<String>) : FromPage
    /** The highlight tool: a tap on text (null: off the text). */
    data class MarkTap(val at: DrawnPoint?) : FromPage
    /** The highlight tool: dragged from `from` to `to`; nulls = cancelled; `done` when lifted. */
    data class MarkDrag(val from: DrawnPoint?, val to: DrawnPoint?, val done: Boolean) : FromPage
    data class Error(val message: String) : FromPage
}

/** The messages as JSON, key for key as the page reads and writes them. */
object PageJson {
    private val json = Json { prettyPrint = false }

    fun encode(m: ToPage): String = json.encodeToString(JsonElement.serializer(), toJson(m))

    fun encode(m: FromPage): String = json.encodeToString(JsonElement.serializer(), toJson(m))

    /** The JavaScript that hands a message to the page (WebView.evaluateJavascript); nothing happens before the page is listening. */
    fun script(m: ToPage): String = "window.__phylla&&window.__phylla(${encode(m)});true;"

    /** A message from the page (its PhyllaHost.postMessage), or null if it isn't one. */
    fun decodeFromPage(text: String): FromPage? = try {
        fromPage(json.parseToJsonElement(text) as JsonObject)
    } catch (_: Exception) {
        null
    }

    fun decodeToPage(text: String): ToPage? = try {
        toPage(json.parseToJsonElement(text) as JsonObject)
    } catch (_: Exception) {
        null
    }

    // ---------- writing ----------

    private fun JsonObjectBuilder.num(key: String, v: Double) = put(key, jsonNum(v))
    private fun JsonObjectBuilder.num(key: String, v: Int) = put(key, JsonPrimitive(v))
    private fun JsonObjectBuilder.bool(key: String, v: Boolean) = put(key, JsonPrimitive(v))
    private fun JsonObjectBuilder.str(key: String, v: String) = put(key, JsonPrimitive(v))

    fun toJson(p: DrawnPoint): JsonObject = buildJsonObject { num("b", p.b); num("i", p.i) }

    fun toJson(c: PageCaret): JsonObject = buildJsonObject { num("x", c.x); num("y", c.y); num("h", c.h) }

    fun toJson(f: PageFrame): JsonObject = buildJsonObject {
        num("width", f.width); num("height", f.height); num("left", f.left); num("right", f.right)
        num("top", f.top); num("bottom", f.bottom); num("column", f.column); num("gap", f.gap); bool("spread", f.spread)
        f.inset?.let { put("inset", buildJsonObject { num("left", it.left); num("right", it.right) }) }
    }

    fun toJson(c: Chunk): JsonObject = buildJsonObject {
        num("c", c.c); str("html", c.html); num("chars", c.chars)
        c.joins?.let { bool("joins", it) }
    }

    fun toJson(t: Target): JsonObject = buildJsonObject {
        when (t) {
            is Target.At -> {
                put("at", toJson(t.at))
                t.top?.let { bool("top", it) }
            }
            is Target.ChunkEdge -> { num("chunk", t.chunk); str("edge", t.edge.code) }
            is Target.ChunkPage -> { num("chunk", t.chunk); num("page", t.page) }
        }
    }

    fun toJson(s: PageSetup): JsonObject = buildJsonObject {
        str("mode", s.mode.code); put("frame", toJson(s.frame)); str("css", s.css); str("turn", s.turn.code)
        bool("tapForward", s.tapForward); str("processing", s.processing); str("theEnd", s.theEnd)
        s.lang?.let { str("lang", it) }
    }

    private fun toJson(m: PageMark): JsonObject = buildJsonObject {
        num("b", m.b); num("s", m.s); num("e", m.e); str("color", m.color)
        m.id?.let { str("id", it) }
        m.line?.let { str("line", it) }
        m.badge?.let { put("badge", buildJsonObject { str("text", it.text); str("color", it.color); str("ink", it.ink) }) }
    }

    private fun chunks(cs: List<Chunk>) = JsonArray(cs.map { toJson(it) })
    private fun ints(xs: List<Int>) = JsonArray(xs.map { JsonPrimitive(it) })
    private fun marks(ms: List<PageMark>) = JsonArray(ms.map { toJson(it) })

    fun toJson(m: ToPage): JsonObject = buildJsonObject {
        when (m) {
            is ToPage.Setup -> { str("t", "setup"); str("key", m.key); put("target", toJson(m.target)); put("setup", toJson(m.setup)) }
            is ToPage.Content -> { str("t", "content"); put("chunks", chunks(m.chunks)); put("target", toJson(m.target)); str("key", m.key) }
            is ToPage.Add -> { str("t", "add"); put("chunks", chunks(m.chunks)) }
            is ToPage.Drop -> { str("t", "drop"); put("chunks", ints(m.chunks)) }
            is ToPage.Bounds -> { str("t", "bounds"); num("count", m.count); bool("complete", m.complete) }
            is ToPage.Go -> { str("t", "go"); put("target", toJson(m.target)) }
            is ToPage.Turn -> { str("t", "turn"); num("dir", m.dir) }
            is ToPage.Marks -> { str("t", "marks"); put("marks", marks(m.marks)) }
            is ToPage.Stroke -> { str("t", "stroke"); put("marks", marks(m.marks)) }
            is ToPage.Tool -> { str("t", "tool"); bool("marking", m.marking) }
            ToPage.ClearSelection -> str("t", "clearSelection")
            is ToPage.Auto -> { str("t", "auto"); num("speed", m.speed) }
            is ToPage.Measure -> { str("t", "measure"); str("key", m.key); put("chunks", chunks(m.chunks)) }
        }
    }

    private fun point(p: DrawnPoint?): JsonElement = p?.let { toJson(it) } ?: JsonNull

    fun toJson(m: FromPage): JsonObject = buildJsonObject {
        when (m) {
            FromPage.Ready -> str("t", "ready")
            is FromPage.Shown -> {
                str("t", "shown"); put("first", toJson(m.first)); put("next", point(m.next)); num("chunk", m.chunk)
                bool("turned", m.turned); str("key", m.key); bool("lastPage", m.lastPage)
                m.pages?.let { p ->
                    put("pages", buildJsonObject {
                        put("counts", JsonArray(p.counts.map { buildJsonObject { num("c", it.c); num("pages", it.pages); num("chars", it.chars) } }))
                        num("chunk", p.chunk); num("page", p.page)
                        p.span?.let { num("span", it) }
                    })
                }
            }
            is FromPage.Need -> { str("t", "need"); put("chunks", ints(m.chunks)) }
            is FromPage.Measured -> {
                str("t", "measured"); str("key", m.key)
                put("counts", JsonArray(m.counts.map { buildJsonObject { num("c", it.c); num("pages", it.pages) } }))
            }
            FromPage.Tap -> str("t", "tap")
            is FromPage.Link -> { str("t", "link"); str("target", m.target) }
            FromPage.End -> str("t", "end")
            FromPage.ReachEnd -> str("t", "reachEnd")
            FromPage.AutoInterrupt -> str("t", "autoInterrupt")
            FromPage.AutoEnd -> str("t", "autoEnd")
            is FromPage.Selection -> {
                str("t", "selection"); put("start", toJson(m.start)); put("end", toJson(m.end))
                put("startCaret", toJson(m.startCaret)); put("endCaret", toJson(m.endCaret))
            }
            FromPage.NoSelection -> str("t", "noSelection")
            is FromPage.OpenMark -> { str("t", "openMark"); put("ids", JsonArray(m.ids.map { JsonPrimitive(it) })) }
            is FromPage.MarkTap -> { str("t", "markTap"); put("at", point(m.at)) }
            is FromPage.MarkDrag -> { str("t", "markDrag"); put("from", point(m.from)); put("to", point(m.to)); bool("done", m.done) }
            is FromPage.Error -> { str("t", "error"); str("message", m.message) }
        }
    }

    // ---------- reading ----------

    private fun JsonObject.obj(k: String): JsonObject? = this[k] as? JsonObject
    private fun JsonObject.arr(k: String): JsonArray? = this[k] as? JsonArray
    private fun JsonObject.string(k: String): String? = (this[k] as? JsonPrimitive)?.takeIf { it.isString }?.content
    private fun JsonObject.double(k: String): Double? = (this[k] as? JsonPrimitive)?.takeIf { !it.isString }?.doubleOrNull
    private fun JsonObject.int(k: String): Int? = double(k)?.toInt()
    private fun JsonObject.flag(k: String): Boolean? = (this[k] as? JsonPrimitive)?.takeIf { !it.isString }?.booleanOrNull
    private fun JsonObject.need(k: String): Int = int(k) ?: error("no $k")
    private fun JsonObject.needString(k: String): String = string(k) ?: error("no $k")
    private fun JsonObject.needFlag(k: String): Boolean = flag(k) ?: error("no $k")
    private fun JsonObject.needDouble(k: String): Double = double(k) ?: error("no $k")

    private fun point(o: JsonObject?): DrawnPoint? = o?.let { DrawnPoint(it.need("b"), it.need("i")) }
    private fun caret(o: JsonObject?): PageCaret = o?.let { PageCaret(it.needDouble("x"), it.needDouble("y"), it.needDouble("h")) } ?: error("no caret")
    private fun intList(a: JsonArray?): List<Int> = a?.map { (it as JsonPrimitive).doubleOrNull?.toInt() ?: error("not a number") } ?: error("no list")

    fun frame(o: JsonObject): PageFrame = PageFrame(
        o.needDouble("width"), o.needDouble("height"), o.needDouble("left"), o.needDouble("right"),
        o.needDouble("top"), o.needDouble("bottom"), o.needDouble("column"), o.needDouble("gap"), o.needFlag("spread"),
        o.obj("inset")?.let { PageInset(it.needDouble("left"), it.needDouble("right")) },
    )

    private fun chunk(o: JsonObject) = Chunk(o.need("c"), o.needString("html"), o.need("chars"), o.flag("joins"))
    private fun chunkList(a: JsonArray?): List<Chunk> = a?.map { chunk(it as JsonObject) } ?: error("no chunks")

    fun target(o: JsonObject): Target {
        o.obj("at")?.let { return Target.At(point(it)!!, o.flag("top")) }
        val chunk = o.need("chunk")
        o.string("edge")?.let { e -> return Target.ChunkEdge(chunk, Edge.entries.first { it.code == e }) }
        return Target.ChunkPage(chunk, o.need("page"))
    }

    private fun setup(o: JsonObject) = PageSetup(
        mode = ReadMode.entries.first { it.code == o.string("mode") },
        frame = frame(o.obj("frame") ?: error("no frame")),
        css = o.needString("css"),
        turn = PageTurn.entries.first { it.code == o.string("turn") },
        tapForward = o.needFlag("tapForward"),
        processing = o.needString("processing"),
        theEnd = o.needString("theEnd"),
        lang = o.string("lang"),
    )

    private fun markList(a: JsonArray?): List<PageMark> =
        a?.map {
            val m = it as JsonObject
            PageMark(
                m.need("b"), m.need("s"), m.need("e"), m.needString("color"), m.string("id"), m.string("line"),
                m.obj("badge")?.let { b -> PageBadge(b.needString("text"), b.needString("color"), b.needString("ink")) },
            )
        } ?: error("no marks")

    private fun toPage(o: JsonObject): ToPage? = when (o.string("t")) {
        "setup" -> ToPage.Setup(setup(o.obj("setup") ?: error("no setup")), target(o.obj("target") ?: error("no target")), o.needString("key"))
        "content" -> ToPage.Content(chunkList(o.arr("chunks")), target(o.obj("target") ?: error("no target")), o.needString("key"))
        "add" -> ToPage.Add(chunkList(o.arr("chunks")))
        "drop" -> ToPage.Drop(intList(o.arr("chunks")))
        "bounds" -> ToPage.Bounds(o.need("count"), o.needFlag("complete"))
        "go" -> ToPage.Go(target(o.obj("target") ?: error("no target")))
        "turn" -> ToPage.Turn(o.need("dir"))
        "marks" -> ToPage.Marks(markList(o.arr("marks")))
        "stroke" -> ToPage.Stroke(markList(o.arr("marks")))
        "tool" -> ToPage.Tool(o.needFlag("marking"))
        "clearSelection" -> ToPage.ClearSelection
        "auto" -> ToPage.Auto(o.needDouble("speed"))
        "measure" -> ToPage.Measure(o.needString("key"), chunkList(o.arr("chunks")))
        else -> null
    }

    private fun fromPage(o: JsonObject): FromPage? = when (o.string("t")) {
        "ready" -> FromPage.Ready
        "shown" -> FromPage.Shown(
            first = point(o.obj("first")) ?: error("no first"),
            next = point(o.obj("next")),
            chunk = o.need("chunk"),
            turned = o.needFlag("turned"),
            key = o.needString("key"),
            lastPage = o.flag("lastPage") ?: false,
            pages = o.obj("pages")?.let { p ->
                PageCounts(
                    counts = p.arr("counts")?.map { (it as JsonObject).let { c -> ChunkPages(c.need("c"), c.need("pages"), c.int("chars") ?: 0) } } ?: error("no counts"),
                    chunk = p.need("chunk"),
                    page = p.need("page"),
                    span = p.int("span"),
                )
            },
        )
        "need" -> FromPage.Need(intList(o.arr("chunks")))
        "measured" -> FromPage.Measured(
            o.needString("key"),
            o.arr("counts")?.map { (it as JsonObject).let { c -> ChunkCount(c.need("c"), c.need("pages")) } } ?: error("no counts"),
        )
        "tap" -> FromPage.Tap
        "link" -> FromPage.Link(o.needString("target"))
        "end" -> FromPage.End
        "reachEnd" -> FromPage.ReachEnd
        "autoInterrupt" -> FromPage.AutoInterrupt
        "autoEnd" -> FromPage.AutoEnd
        "selection" -> FromPage.Selection(
            point(o.obj("start")) ?: error("no start"),
            point(o.obj("end")) ?: error("no end"),
            caret(o.obj("startCaret")),
            caret(o.obj("endCaret")),
        )
        "noSelection" -> FromPage.NoSelection
        "openMark" -> FromPage.OpenMark(o.arr("ids")?.map { (it as JsonPrimitive).content } ?: error("no ids"))
        "markTap" -> FromPage.MarkTap(point(o.obj("at")))
        "markDrag" -> FromPage.MarkDrag(point(o.obj("from")), point(o.obj("to")), o.needFlag("done"))
        "error" -> FromPage.Error(o.string("message") ?: "")
        else -> null
    }
}

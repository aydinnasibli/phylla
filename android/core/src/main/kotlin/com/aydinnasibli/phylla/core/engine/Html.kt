// Turns (X)HTML from EPUB chapters into blocks. Of the book's own CSS only
// the basics are kept (Css.kt: italic, bold, small capitals, centred or
// right-aligned text, hidden text): the reader applies its own typography,
// which is what makes rendering fast and predictable however the book was
// produced.
//
// Tables can't be laid out as grids in reflowable text, so each row becomes
// one paragraph with its cells joined by a middle dot ("Name · Born · Died"),
// header cells in bold. Paragraphs and lists inside a cell stay in the row.
//
// Sloppy HTML is closed the way browsers close it: a new paragraph, list item
// or heading ends an open one, and an end tag for an element that isn't open
// is ignored at once instead of searched for.
package com.aydinnasibli.phylla.core.engine

private val SKIP = setOf("head", "script", "style", "title", "noscript", "template", "desc", "metadata", "annotation", "annotation-xml")
private val VOID = setOf("img", "br", "hr", "meta", "link", "input", "col", "area", "base", "wbr", "source", "image", "embed", "param", "track")
private val BLOCK = setOf(
    "p", "div", "section", "article", "aside", "header", "footer", "main", "nav", "figure", "figcaption",
    "blockquote", "pre", "h1", "h2", "h3", "h4", "h5", "h6", "ul", "ol", "li", "dl", "dt", "dd",
    "table", "thead", "tbody", "tfoot", "tr", "td", "th", "caption", "address", "center", "body", "html",
    "hgroup", "details", "summary", "fieldset", "legend", "form", "svg",
)
/** Table structure: never folded into a row (a nested table gets rows of its own). */
private val TABLE_PARTS = setOf("table", "thead", "tbody", "tfoot", "tr", "td", "th")
/** Start tags that end an open paragraph (HTML's rule). */
private val CLOSES_P = setOf(
    "address", "article", "aside", "blockquote", "center", "details", "dialog", "dir", "div", "dl", "fieldset", "figcaption",
    "figure", "footer", "header", "hgroup", "main", "menu", "nav", "ol", "p", "section", "summary", "ul", "h1", "h2", "h3",
    "h4", "h5", "h6", "pre", "listing", "form", "li", "dd", "dt", "table", "hr", "xmp",
)
/** Elements an implied end never reaches past (a paragraph outside a table cell stays open inside it). */
private val SCOPE = setOf("table", "td", "th", "caption", "button", "object", "marquee", "applet", "template", "html")
private const val CELL_GAP = " · "
private val INLINE_STYLE = mapOf(
    "b" to BOLD, "strong" to BOLD, "i" to ITALIC, "em" to ITALIC, "cite" to ITALIC, "var" to ITALIC, "dfn" to ITALIC,
    "code" to MONO, "tt" to MONO, "kbd" to MONO, "samp" to MONO, "sup" to SUP, "sub" to SUB,
)
// Text that already numbers its list item ("1. Wash", "(a)", "iv)") or bullets it.
private val OWN_NUMBER = Regex("^$JS_SPACE_CLASS*\\(?(\\d{1,4}|[a-zA-Z]|[ivxlcdmIVXLCDM]{1,6})[.)]$JS_SPACE_CLASS")
private val OWN_BULLET = Regex("^$JS_SPACE_CLASS*[•·●▪◦‣∙*–—-]$JS_SPACE_CLASS")

private val NOTE_CLASS = Regex("${JS_B}(foot|end)?notes?${JS_B}|${JS_B}fn${JS_B}", RegexOption.IGNORE_CASE)
// Printed page numbers kept in the text (ebookmaker's, and the usual class names).
private val PAGE_CLASS = Regex("${JS_B}(x-ebookmaker-pageno|pageno|pagenum|page-?number|page-?break)${JS_B}", RegexOption.IGNORE_CASE)
private val NOTE_TYPE = Regex("${JS_B}(foot|end|rear)?notes?${JS_B}")
private val NOTE_ROLE = Regex("^doc-(foot|end)?note")
private val STYLESHEET_REL = Regex("${JS_B}stylesheet${JS_B}", RegexOption.IGNORE_CASE)
/** The element as style sheets see it when there are none. */
private val UNSTYLED = StyledElement("")

private fun isHeading(n: String) = n.length == 2 && n[0] == 'h' && n[1] in '1'..'6'

private class LinkRef(val key: String, val text: StringBuilder, var mark: Boolean)

private class El(
    val name: String,
    val prevStyle: Int,
    val prevLink: String?,
    val prevAlign: String?,
    val block: Boolean,
    /** An id someone links to; its end block is reported on close. */
    val trackedId: String?,
    /** Table structure, or "soft" for a block element folded into a table cell. */
    val role: String?,
) {
    /** A link: where to, and what it says (to tell a note's mark from a reference to a chapter). */
    var ref: LinkRef? = null
    /** A printed page number: its text isn't the book's. */
    var quiet = false
}

/** An open table. HTML lets rows and cells go unclosed, so they're closed implicitly. */
private class Table(var row: Boolean = false, var cell: String? = null, var fresh: Boolean = false)

private class HtmlList(
    val ordered: Boolean,
    /** The next item's number. */
    var n: Int,
    /** Counting down (<ol reversed>). */
    val step: Int,
    /** list-style-type: "none", "decimal", "lower-alpha"... */
    val type: String,
)

private class Marker(val text: String, val ordered: Boolean)

private class Hidden(val name: String, var depth: Int)

enum class IdKind { NOTE, PLACE }

open class HtmlOptions(
    /** Map an image src to an image key, or null to drop it. */
    val image: (String) -> String?,
    /** The page space (lines) the picture with this key takes, if known. */
    val imageLines: ((String) -> Double?)? = null,
    /**
     * Every element id, with the block it's in (or starts) and, when it isn't
     * at the block's start, its exact place (BookWriter.mark).
     */
    val onId: ((id: String, blockIndex: Int, place: MarkedPlace?) -> Unit)? = null,
    /** Resolve an <a href> to a link target key, or null for external links. */
    val link: ((String) -> String?)? = null,
    /**
     * An element with an id starts; return true to get onIdEnd for it (a note
     * someone links to). `kind`: NOTE when the element says it's one (an
     * aside, a footnote by its type, role or class), PLACE when it's a
     * heading or in one (a chapter's start, never a note).
     */
    val onIdStart: ((id: String, blockIndex: Int, kind: IdKind?) -> Boolean)? = null,
    /** A link ended; `mark`: it reads like a note's mark ("12", "[3]", "*", raised, or typed noteref). */
    val onLinkEnd: ((key: String, mark: Boolean) -> Unit)? = null,
    val onIdEnd: ((id: String, blockIndex: Int) -> Unit)? = null,
    /** The style sheet a <link rel="stylesheet"> names, or null. */
    val stylesheet: ((String) -> StyleSheet?)? = null,
    /** Make a style sheet of a <style> element's text. */
    val parseStyle: ((String) -> StyleSheet)? = null,
)

private val ROMAN = listOf(
    1000 to "m", 900 to "cm", 500 to "d", 400 to "cd", 100 to "c", 90 to "xc", 50 to "l", 40 to "xl", 10 to "x", 9 to "ix",
    5 to "v", 4 to "iv", 1 to "i",
)

private fun marker(n: Int, type: String): String = when (type) {
    "lower-alpha", "lower-latin", "upper-alpha", "upper-latin" -> {
        val sb = StringBuilder()
        var k = maxOf(1, n)
        while (k > 0) {
            sb.insert(0, (97 + ((k - 1) % 26)).toChar())
            k = (k - 1) / 26
        }
        if (type.startsWith("upper")) sb.toString().uppercase() else sb.toString()
    }
    "lower-roman", "upper-roman" -> if (n < 1 || n > 3999) {
        n.toString()
    } else {
        val sb = StringBuilder()
        var k = n
        for ((v, r) in ROMAN) while (k >= v) {
            sb.append(r)
            k -= v
        }
        if (type == "upper-roman") sb.toString().uppercase() else sb.toString()
    }
    else -> n.toString()
}

private val TYPE_ATTR = mapOf("1" to "decimal", "a" to "lower-alpha", "A" to "upper-alpha", "i" to "lower-roman", "I" to "upper-roman")

/** parseInt(s, 10): leading spaces and sign, then digits; null when there are none. */
private fun parseIntJs(s: String?): Int? {
    if (s == null) return null
    val t = jsTrimStart(s)
    var i = 0
    if (i < t.length && (t[i] == '+' || t[i] == '-')) i++
    val start = i
    while (i < t.length && t[i] in '0'..'9') i++
    if (i == start) return null
    return t.substring(0, i).toLongOrNull()?.coerceIn(Int.MIN_VALUE.toLong(), Int.MAX_VALUE.toLong())?.toInt()
}

class HtmlToBlocks(private val w: BookWriter, private val opts: HtmlOptions) : MarkupHandler {
    private var stack = ArrayList<El>()
    /** The open elements as the style sheets see them, parallel to `stack`, and what they have. */
    private var path = ArrayList<StyledElement>()
    private var pathIndex = PathIndex()
    /** How many of each element are open: an end tag for one that isn't is dropped at once. */
    private val openCount = HashMap<String, Int>()
    /** Stack positions of open paragraphs, list items, dt/dd, headings, lists and scope boundaries. */
    private var ps = ArrayList<Int>()
    private var lis = ArrayList<Int>()
    private var dds = ArrayList<Int>()
    private var hs = ArrayList<Int>()
    private var listEls = ArrayList<Int>()
    private var scopes = ArrayList<Int>()
    private var skip = 0
    /** Inside an element hidden by the book's styles: its name and how deep in same-named ones. */
    private var hidden: Hidden? = null
    /** Inside printed page numbers: their text is dropped, their ids are places to link to. */
    private var quiet = 0
    private var style = 0
    private var link: String? = null
    private var align: String? = null
    private var headings = ArrayList<Int>()
    private var pre = 0
    private var quote = 0
    private var lists = ArrayList<HtmlList>()
    private var tables = ArrayList<Table>()
    /** A list item's number or bullet, written before its first text unless the text has its own. */
    private var marker: Marker? = null
    /** The chapter's style sheets, in the order they apply. */
    private val sheets = ArrayList<StyleSheet>()
    /** Text of the <style> element being read. */
    private var styleText: StringBuilder? = null
    /** The link being read, if any. */
    private var ref: LinkRef? = null

    override fun open(name: String, attrs: Map<String, String>, selfClosing: Boolean) {
        hidden?.let { hd ->
            // (A self-closed one gets its close() call too.)
            if (name == hd.name && (selfClosing || name !in VOID)) hd.depth++
            return
        }
        // Style sheets live in the <head>, which is otherwise skipped.
        if (name == "style") {
            styleText = StringBuilder()
        } else if (name == "link" && STYLESHEET_REL.containsMatchIn(attrs["rel"] ?: "") && !attrs["href"].isNullOrEmpty()) {
            val sheet = opts.stylesheet?.invoke(attrs["href"]!!)
            if (sheet != null && !sheet.empty) sheets.add(sheet)
        }
        // The body ends a head left open, as browsers end it: otherwise the whole chapter would be skipped with it.
        if (name == "body") skip = 0
        if (skip != 0) {
            if (name in SKIP) skip++
            return
        }
        if (name in SKIP) {
            skip++
            return
        }
        var table = tables.lastOrNull()
        // Inside a table cell, block elements (other than a nested table) are folded into the row.
        val soft = table?.cell != null && name in BLOCK && name !in TABLE_PARTS
        impliedEnds(name)
        table = tables.lastOrNull()

        // (Only books with style sheets pay for matching them.)
        var styled = UNSTYLED
        if (sheets.isNotEmpty()) {
            val cls = attrs["class"]
            val classes = when {
                cls.isNullOrEmpty() -> emptyList()
                cls.indexOf(' ') < 0 -> listOf(cls)
                else -> cls.split(Regex(JS_SPACE_CLASS + "+")).filter { it.isNotEmpty() }
            }
            styled = StyledElement(name, attrs["id"], classes)
        }
        val decl = if (sheets.isNotEmpty() || attrs["style"] != null) styleOf(sheets, styled, path, attrs["style"], pathIndex) else EMPTY_DECLARATIONS

        // Printed page numbers (EPUB 3 page breaks, ebookmaker's page numbers):
        // places to link to, never text or notes.
        val epubType = attrs["epub:type"] ?: ""
        val pageMark = epubType.contains("pagebreak") || attrs["role"] == "doc-pagebreak" || (!attrs["class"].isNullOrEmpty() && PAGE_CLASS.containsMatchIn(attrs["class"]!!))
        val id = attrs["id"] ?: attrs["name"]
        // A block element starts a new block: close any loose text first, so an
        // anchor on it points at this block, not the text before it.
        if (!id.isNullOrEmpty() && name in BLOCK && !soft && !(table != null && (name == "td" || name == "th"))) w.endBlock()
        val noteType = NOTE_TYPE.containsMatchIn(epubType) || NOTE_ROLE.containsMatchIn(attrs["role"] ?: "")
        if (!id.isNullOrEmpty()) opts.onId?.invoke(id, w.blockIndex, w.mark())
        val kind = if (noteType || name == "aside" || NOTE_CLASS.containsMatchIn(attrs["class"] ?: "")) IdKind.NOTE
        else if (isHeading(name) || headings.isNotEmpty()) IdKind.PLACE else null
        val tracked = if (!id.isNullOrEmpty() && !pageMark && quiet == 0 && opts.onIdStart?.invoke(id, w.blockIndex, kind) == true) id else null

        // Hidden by the book's styles. A hidden note is kept: it's how some books
        // keep notes out of the text for pop-ups.
        if ((decl.hidden == true || attrs.containsKey("hidden")) && tracked == null && !noteType) {
            // (A self-closed one too: its close() follows and must close it, not an open one of the same name.)
            if (selfClosing || name !in VOID) hidden = Hidden(name, 1)
            return
        }

        if (name == "pagebreak") {
            // Mobipocket's <mbp:pagebreak/> separates chapters.
            w.chapterBreak()
            return
        }
        if (name == "img" || name == "image") {
            val src = attrs["src"] ?: attrs["xlink:href"] ?: attrs["href"] ?: attrs["recindex"]?.takeIf { it.isNotEmpty() }?.let { "recindex:$it" }
            val key = if (!src.isNullOrEmpty()) opts.image(src) else null
            if (!key.isNullOrEmpty()) w.image(key, opts.imageLines?.invoke(key))
            return
        }
        if (name == "br" || name == "hr") {
            if (table?.cell != null) w.text(" ")
            else if (name == "br") w.lineBreak()
            else w.separator()
            return
        }
        if (name in VOID) {
            if (tracked != null) opts.onIdEnd?.invoke(tracked, w.blockIndex)
            return
        }

        if (table != null && (name == "td" || name == "th")) {
            table.cell?.let { close(it) }
            push(quieted(El(name, style, link, align, false, tracked, "cell"), pageMark), styled)
            table.cell = name
            table.fresh = true
            if (name == "th") style = style or BOLD
            style = (style and decl.clear.inv()) or decl.set
            return
        }
        if (table != null && (name == "tr" || name == "thead" || name == "tbody" || name == "tfoot")) {
            table.cell?.let { close(it) }
            if (table.row) close("tr")
        }
        if (soft) {
            push(quieted(El(name, style, link, align, false, tracked, "soft"), pageMark), styled)
            if (isHeading(name)) style = style or BOLD
            style = (style and decl.clear.inv()) or decl.set
            w.text(" ")
            return
        }

        val block = name in BLOCK
        val role = if (name == "table") "table" else if (name == "tr" && table != null) "row" else null
        val el = quieted(El(name, style, link, align, block, tracked, role), pageMark)
        push(el, styled)
        if (role == "table") tables.add(Table()) else if (role == "row") table!!.row = true
        if (name == "a" && !attrs["href"].isNullOrEmpty()) {
            val key = opts.link?.invoke(attrs["href"]!!)
            if (!key.isNullOrEmpty()) {
                link = key
                val r = LinkRef(key, StringBuilder(), (style and SUP) != 0 || epubType.contains("noteref") || attrs["role"] == "doc-noteref")
                el.ref = r
                ref = r
            }
        }
        style = ((style or (INLINE_STYLE[name] ?: 0)) and decl.clear.inv()) or decl.set
        if (block) {
            // Alignment is inherited by the blocks inside; left or justified undoes a centre.
            val own = if (name == "center") "c" else decl.align ?: alignAttr(attrs["align"])
            if (own != null) align = if (own == "l") null else own
            w.endBlock()
            if (isHeading(name)) headings.add(name[1] - '0')
            else if (name == "pre") pre++
            else if (name == "blockquote") quote++
            else if (name == "ul" || name == "ol") lists.add(newList(name, attrs, decl))
            applyKind()
            if (name == "li") startItem(attrs, decl)
        }
    }

    override fun close(name: String) {
        hidden?.let { hd ->
            if (name == hd.name && --hd.depth == 0) hidden = null
            return
        }
        if (name == "style") styleText?.let { st ->
            val css = st.toString()
            if (hasNonSpace(css) && opts.parseStyle != null) {
                val sheet = opts.parseStyle.invoke(css)
                if (!sheet.empty) sheets.add(sheet)
            }
            styleText = null
        }
        if (skip != 0) {
            if (name in SKIP) skip--
            return
        }
        if (name in VOID) return
        // Any heading's end tag ends the open heading (<h2>…</h1>).
        if (isHeading(name) && (openCount[name] ?: 0) == 0) {
            val h = hs.lastOrNull()
            if (h != null && h > top(scopes)) popTo(h)
            return
        }
        // Tolerate unbalanced markup: close up to the nearest matching element, if any is open.
        if ((openCount[name] ?: 0) == 0) {
            // A </p> with no paragraph open still ends one (HTML makes it an empty paragraph).
            if (name == "p") w.endBlock()
            return
        }
        var i = stack.size - 1
        while (i >= 0 && stack[i].name != name) i--
        if (i >= 0) popTo(i)
    }

    override fun text(text: String) {
        if (skip != 0 || hidden != null || quiet != 0) return
        val table = tables.lastOrNull()
        if (table != null && table.fresh && table.cell != null && hasNonSpace(text)) {
            table.fresh = false
            if (w.inBlock) w.text(CELL_GAP)
        }
        val m = marker
        if (m != null && hasNonSpace(text)) {
            marker = null
            if (!(if (m.ordered) OWN_NUMBER else OWN_BULLET).containsMatchIn(text)) w.text(m.text)
        }
        val r = ref
        if (r != null) {
            if (r.text.length < 16) r.text.append(text)
            if ((style and SUP) != 0 && hasNonSpace(text)) r.mark = true
        }
        w.text(text, style, link)
    }

    override fun raw(text: String) {
        val st = styleText ?: return
        if (st.length < 512 * 1024) st.append(text)
    }

    /** Close everything at the end of a chapter. */
    fun finish() {
        w.endBlock()
        stack = ArrayList()
        path = ArrayList()
        pathIndex = PathIndex()
        openCount.clear()
        ps = ArrayList()
        lis = ArrayList()
        dds = ArrayList()
        hs = ArrayList()
        listEls = ArrayList()
        scopes = ArrayList()
        style = 0
        link = null
        align = null
        headings = ArrayList()
        pre = 0
        quote = 0
        lists = ArrayList()
        tables = ArrayList()
        skip = 0
        hidden = null
        quiet = 0
        marker = null
        styleText = null
        ref = null
        w.setKind(BlockKind.P)
        w.setAlign(null)
    }

    private fun top(list: List<Int>) = list.lastOrNull() ?: -1

    /** HTML's implied end tags for a start tag `name`. */
    private fun impliedEnds(name: String) {
        val scope = top(scopes)
        if (name == "li") {
            val li = top(lis)
            if (li > scope && li > top(listEls)) popTo(li)
        } else if (name == "dt" || name == "dd") {
            val dd = top(dds)
            if (dd > scope) popTo(dd)
        }
        if (name in CLOSES_P) {
            val p = top(ps)
            if (p > top(scopes)) popTo(p)
        }
        // A heading can't hold another: <h2><h3> ends the h2.
        if (isHeading(name) && stack.isNotEmpty() && isHeading(stack[stack.size - 1].name)) popTo(stack.size - 1)
    }

    /** `el`, marked as printed page numbers if it is. */
    private fun quieted(el: El, pageMark: Boolean): El {
        if (pageMark) {
            el.quiet = true
            quiet++
        }
        return el
    }

    private fun push(el: El, styled: StyledElement) {
        val at = stack.size
        stack.add(el)
        path.add(styled)
        if (styled !== UNSTYLED) pathIndex.add(styled, 1)
        val n = el.name
        openCount[n] = (openCount[n] ?: 0) + 1
        if (n == "p") ps.add(at)
        else if (n == "li") lis.add(at)
        else if (n == "dt" || n == "dd") dds.add(at)
        else if (isHeading(n)) hs.add(at)
        else if (n == "ul" || n == "ol") listEls.add(at)
        if (n in SCOPE) scopes.add(at)
    }

    /** Close the element at stack position `i` and everything opened inside it. */
    private fun popTo(i: Int) {
        while (stack.size > i) {
            val el = stack.removeAt(stack.size - 1)
            val styled = path.removeAt(path.size - 1)
            if (styled !== UNSTYLED) pathIndex.add(styled, -1)
            val n = el.name
            openCount[n] = (openCount[n] ?: 1) - 1
            val at = stack.size
            if (n == "p") dropTop(ps, at)
            else if (n == "li") dropTop(lis, at)
            else if (n == "dt" || n == "dd") dropTop(dds, at)
            else if (isHeading(n)) dropTop(hs, at)
            else if (n == "ul" || n == "ol") dropTop(listEls, at)
            if (n in SCOPE) dropTop(scopes, at)
            style = el.prevStyle
            link = el.prevLink
            align = el.prevAlign
            if (el.role != null) {
                // Inner tables are popped first, so the top table is the one this element belongs to.
                val table = tables.lastOrNull()
                if (el.role == "table") {
                    if (tables.isNotEmpty()) tables.removeAt(tables.size - 1)
                } else if (el.role == "soft") {
                    w.text(" ")
                } else if (table != null && el.role == "cell") {
                    table.cell = null
                } else if (table != null && el.role == "row") {
                    table.row = false
                }
            }
            if (el.block) {
                w.endBlock()
                if (isHeading(n)) headings.removeLastOrNull()
                else if (n == "pre") pre--
                else if (n == "blockquote") quote--
                else if (n == "ul" || n == "ol") lists.removeLastOrNull()
                else if (n == "li") marker = null
                applyKind()
            }
            if (el.trackedId != null) opts.onIdEnd?.invoke(el.trackedId, w.blockIndex)
            if (el.quiet) quiet--
            val r = el.ref
            if (r != null) {
                val t = jsTrim(r.text.toString())
                opts.onLinkEnd?.invoke(r.key, r.mark || (t.isNotEmpty() && t.length <= 5))
                ref = null
            }
        }
    }

    private fun newList(name: String, attrs: Map<String, String>, decl: Declarations): HtmlList {
        val reversed = attrs.containsKey("reversed")
        val start = parseIntJs(attrs["start"])
        val type = decl.list ?: if (name == "ol") TYPE_ATTR[attrs["type"] ?: ""] ?: "decimal" else "disc"
        return HtmlList(name == "ol", start ?: 1, if (reversed && start != null) -1 else 1, type)
    }

    private fun startItem(attrs: Map<String, String>, decl: Declarations) {
        val list = lists.lastOrNull() ?: return
        parseIntJs(attrs["value"])?.let { list.n = it }
        val type = decl.list ?: list.type
        val ordered = list.ordered && type != "disc" && type != "circle" && type != "square"
        if (type != "none") marker = Marker(if (ordered) "${marker(list.n, type)}. " else "• ", ordered)
        if (list.ordered) list.n += list.step
    }

    private fun applyKind() {
        var kind = BlockKind.P
        var level = 0
        if (pre != 0) {
            kind = BlockKind.PRE
        } else if (headings.isNotEmpty()) {
            kind = BlockKind.H
            level = headings[headings.size - 1]
        } else if (quote != 0) {
            kind = BlockKind.Q
        }
        w.setKind(kind, level)
        w.setAlign(align)
    }
}

private fun dropTop(list: ArrayList<Int>, at: Int) {
    if (list.isNotEmpty() && list[list.size - 1] == at) list.removeAt(list.size - 1)
}

/** The old align="center" attribute. */
private fun alignAttr(a: String?): String? {
    val v = a?.let { jsTrim(it).lowercase() }
    return when (v) {
        "center", "middle" -> "c"
        "right" -> "r"
        "left", "justify" -> "l"
        else -> null
    }
}

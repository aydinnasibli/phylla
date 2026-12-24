// FictionBook 2: one big XML file, often in windows-1251, with images embedded
// as base64 at the end. Parsed as a stream; images are written straight to
// files as they are reached.
package com.aydinnasibli.phylla.core.engine

private val INLINE = mapOf("strong" to BOLD, "emphasis" to ITALIC, "code" to MONO, "sup" to SUP, "sub" to SUB)
private val QUOTE = setOf("epigraph", "cite", "annotation", "text-author")
/** FB2 has no elements of raw text: its <style name="…"> holds text in a style of the book's own. */
private val NO_RAW_TEXT: Set<String> = emptySet()
/** Longest picture file name, before its extension. */
private const val MAX_NAME = 100
private val UNSAFE_NAME = Regex("[^A-Za-z0-9._-]")

private fun isBase64(c: Char) = (c in 'A'..'Z') || (c in 'a'..'z') || (c in '0'..'9') || c == '+' || c == '/' || c == '='

private fun hrefAttr(attrs: Map<String, String>): String {
    for ((k, v) in attrs) if (k == "href" || k.endsWith(":href")) return v
    return ""
}

private class StyleState(val style: Int, val link: String?)

private class Binary(val id: String, val type: String, val data: StringBuilder = StringBuilder())

private class Fb2Handler(
    private val w: BookWriter,
    private val sink: BookSink,
    private val onDescription: (() -> Unit)?,
) : MarkupHandler {
    var title = ""
    val authors = ArrayList<String>()
    var lang = ""
    var coverId = ""
    val toc = ArrayList<TocEntry>()
    val images = LinkedHashMap<String, ImageRef>()

    private val path = ArrayList<String>()
    private var inDescription = false
    private var capture = ""
    private var author = ArrayList<String>()
    private var bodyDepth = 0
    private var sawBody = false
    /** The root element was closed: the file doesn't stop partway. */
    private var closedRoot = false
    /** Inside <body name="notes"> (footnotes): no chapter per note, no TOC entry per note. */
    private var notesBody = false
    private var section = 0
    private var titleDepth = 0
    private val titleText = StringBuilder()
    private var titleBlock = 0
    private var subtitle = 0
    private var quote = 0
    private var poem = 0
    private val styles = ArrayList<StyleState>()
    private var style = 0
    private var link: String? = null
    /** Footnotes: link targets seen so far, and where linked ids (and everything in the notes body) start/end. */
    val linkKeys = LinkedHashSet<String>()
    val notes = LinkedHashMap<String, IntArray>()
    /** Where each id is, for links to places before them. */
    val targets = LinkTargets()
    /** Path depth -> id being tracked there. */
    private val tracked = LinkedHashMap<Int, String>()
    /** A picture being read: its base64 text, cleaned of line breaks a piece at a time as it arrives. */
    private var binary: Binary? = null
    /** Each picture's file name by its id, and the names given: no two pictures share a file. */
    private val files = HashMap<String, String>()
    private val fileNames = HashSet<String>()
    private val capturedText = StringBuilder()

    override fun open(name: String, attrs: Map<String, String>, selfClosing: Boolean) {
        path.add(name)
        if (name == "description") inDescription = true
        if (inDescription) {
            val parent = if (path.size >= 2) path[path.size - 2] else null
            val inTitleInfo = "title-info" in path
            if (inTitleInfo && name == "book-title") startCapture("title")
            else if (inTitleInfo && name == "lang") startCapture("lang")
            else if (inTitleInfo && parent == "author" && (name == "first-name" || name == "middle-name" || name == "last-name")) startCapture("author")
            else if (inTitleInfo && name == "author") author = ArrayList()
            else if (inTitleInfo && name == "image" && "coverpage" in path && coverId.isEmpty()) coverId = hrefAttr(attrs).removePrefix("#")
            return
        }
        if (name == "binary") {
            binary = Binary(attrs["id"] ?: "", attrs["content-type"] ?: "")
            return
        }
        if (name == "body") {
            bodyDepth++
            sawBody = true
            notesBody = attrs["name"] == "notes" || attrs["name"] == "comments"
            w.chapterBreak()
            return
        }
        if (bodyDepth == 0) return
        val id = attrs["id"]
        when (name) {
            "section" -> {
                section++
                if (section == 1 && !notesBody) w.chapterBreak() else w.endBlock()
            }
            "title" -> {
                w.endBlock()
                titleDepth++
                if (titleDepth == 1) {
                    titleText.setLength(0)
                    titleBlock = w.blockIndex
                }
                applyKind()
            }
            "subtitle" -> {
                subtitle++
                applyKind()
            }
            "poem", "stanza" -> {
                if (name == "poem") poem++
                w.endBlock()
                applyKind()
            }
            "p", "v", "td", "th" -> w.endBlock()
            "empty-line" -> w.emptyLine()
            "image" -> {
                val img = hrefAttr(attrs).removePrefix("#")
                if (img.isNotEmpty()) w.image(img)
            }
            "a" -> {
                val href = hrefAttr(attrs)
                var l: String? = null
                if (href.startsWith("#")) {
                    l = href
                    linkKeys.add(href)
                }
                pushStyle(if (attrs["type"] == "note") SUP else 0, l)
            }
            else -> if (name in QUOTE) {
                w.endBlock()
                quote++
                applyKind()
            } else {
                INLINE[name]?.let { pushStyle(it) }
            }
        }
        // Ids are opened after the element's own block handling, so they point at its first block.
        if (!id.isNullOrEmpty()) {
            val key = "#$id"
            if (!targets.has(key)) targets.see(key, w.blockIndex, w.mark())
            // A note: linked to already, or in the notes body (linked to from before it or after).
            if ((key in linkKeys || notesBody) && notes[key] == null) {
                notes[key] = intArrayOf(w.blockIndex, w.blockIndex)
                tracked[path.size] = key
            }
        }
    }

    /** The file stops partway through the text, or before it: a download cut short (pictures after the text may go missing alone). */
    val cutShort: Boolean get() = !closedRoot && (bodyDepth > 0 || !sawBody)

    override fun close(name: String) {
        if (name == "fictionbook") closedRoot = true
        // Pop to the matching element. FB2 is XML, but some books are made by
        // hand: elements left open inside it end with it, innermost first, so an
        // <emphasis> or a note's <a> left open doesn't run on through the book.
        val i = path.lastIndexOf(name)
        if (i < 0) return
        while (path.size > i) {
            val n = path.removeAt(path.size - 1)
            end(n, path.size)
        }
    }

    /** The element `name`, at index `i` in the path, ends. */
    private fun end(name: String, i: Int) {
        if (name == "description") {
            inDescription = false
            onDescription?.invoke()
            return
        }
        if (inDescription) {
            if (name == "author" && author.isNotEmpty()) authors.add(author.joinToString(" "))
            if (capture.isNotEmpty() && (name == "book-title" || name == "lang" || name.endsWith("-name"))) endCapture()
            return
        }
        if (name == "binary") {
            finishBinary()
            return
        }
        if (name == "body") {
            bodyDepth--
            notesBody = false
            w.endBlock()
            return
        }
        if (bodyDepth == 0) return
        when (name) {
            "section" -> {
                w.endBlock()
                section--
            }
            "title" -> {
                w.endBlock()
                titleDepth--
                if (titleDepth == 0) {
                    val t = cleanText(jsTrim(collapseSpaces(titleText.toString())))
                    // In the notes body only its own title goes in the TOC, not every note's number.
                    val listed = if (notesBody) section == 0 else section > 0
                    if (t.isNotEmpty() && listed) toc.add(TocEntry(if (t.length > 120) t.substring(0, 117) + "…" else t, maxOf(0, section - 1), titleBlock))
                }
                applyKind()
            }
            "subtitle" -> {
                w.endBlock()
                subtitle--
                applyKind()
            }
            "poem", "stanza" -> {
                w.endBlock()
                if (name == "poem") poem-- else w.emptyLine()
                applyKind()
            }
            "p", "v", "td", "th" -> w.endBlock()
            "a" -> popStyle()
            else -> if (name in QUOTE) {
                w.endBlock()
                quote--
                applyKind()
            } else if (name in INLINE) {
                popStyle()
            }
        }
        // End every tracked id at or below the closed element (index i => depth i + 1).
        val it = tracked.entries.iterator()
        while (it.hasNext()) {
            val (depth, key) = it.next()
            if (depth > i) {
                notes[key]?.let { n -> n[1] = maxOf(n[1], w.blockIndex) }
                it.remove()
            }
        }
    }

    override fun text(text: String) {
        val b = binary
        if (b != null) {
            for (c in text) if (isBase64(c)) b.data.append(c)
            return
        }
        if (inDescription) {
            if (capture.isNotEmpty()) capturedText.append(text)
            return
        }
        if (bodyDepth == 0) return
        if (titleDepth != 0) titleText.append(' ').append(text)
        w.text(text, style, link)
    }

    private fun startCapture(what: String) {
        capture = what
        capturedText.setLength(0)
    }

    private fun endCapture() {
        val v = cleanText(jsTrim(collapseSpaces(capturedText.toString())))
        if (v.isNotEmpty()) {
            if (capture == "title" && title.isEmpty()) title = v
            else if (capture == "lang" && lang.isEmpty()) lang = v
            else if (capture == "author") author.add(v)
        }
        capture = ""
    }

    private fun pushStyle(s: Int, l: String? = null) {
        styles.add(StyleState(style, link))
        style = style or s
        if (l != null) link = l
    }

    private fun popStyle() {
        val prev = styles.removeLastOrNull()
        style = prev?.style ?: 0
        link = prev?.link
    }

    private fun applyKind() {
        var kind = BlockKind.P
        var level = 0
        if (titleDepth != 0) {
            kind = BlockKind.H
            level = minOf(maxOf(section, 1), 6)
        } else if (subtitle != 0) {
            kind = BlockKind.H
            level = 5
        } else if (poem != 0) {
            kind = BlockKind.V
        } else if (quote != 0) {
            kind = BlockKind.Q
        }
        w.setKind(kind, level)
    }

    /**
     * The file for picture `id`: "b_" and the id with what a file name can't
     * hold made '_', and a number when another picture already has that name
     * ("обложка.jpg" and "рисунок.jpg" are both "b________.jpg" otherwise).
     */
    private fun fileFor(id: String, ext: String): String {
        files[id]?.let { return it }
        val base = "b_" + UNSAFE_NAME.replace(id, "_").take(MAX_NAME)
        var file = "$base.$ext"
        var n = 2
        while (file in fileNames) file = "$base-${n++}.$ext"
        files[id] = file
        fileNames.add(file)
        return file
    }

    private fun finishBinary() {
        val b = binary
        binary = null
        if (b == null || b.id.isEmpty()) return
        if (b.data.isEmpty()) return
        val ext = if ("png" in b.type) "png" else if ("gif" in b.type) "gif" else "jpg"
        val file = fileFor(b.id, ext)
        try {
            sink.writeImageBase64(file, b.data.toString())
            images[b.id] = ImageRef.File(file)
        } catch (_: Exception) {
            // skip unreadable images
        }
    }
}

/** Stream either a plain .fb2 file or an .fb2 entry inside a zip. */
fun ingestFb2(ctx: IngestContext, zip: ZipArchive? = null, entry: ZipEntry? = null): Manifest {
    val w = BookWriter(ctx.sink)
    lateinit var h: Fb2Handler
    h = Fb2Handler(w, ctx.sink) {
        ctx.meta(BookMeta(h.title.ifEmpty { null }, h.authors.joinToString(", ").ifEmpty { null }))
    }
    val tok = MarkupTokenizer(h, NO_RAW_TEXT)
    // The encoding: a BOM, the XML declaration (checked against the bytes) or a guess.
    val decoder = MarkupDecoder()
    val feed: (ByteArray) -> Unit = { bytes -> tok.feed(decoder.decode(bytes)) }

    if (zip != null && entry != null) {
        zip.stream(entry, feed) { f ->
            ctx.progress(f)
            ctx.pause()
        }
    } else {
        val src = ctx.src
        var pos = 0L
        while (pos < src.size) {
            val n = minOf(READ_SLICE.toLong(), src.size - pos).toInt()
            feed(src.read(pos, n))
            pos += n
            ctx.progress(pos.toDouble() / src.size)
            ctx.pause()
        }
    }
    tok.feed(decoder.end())
    tok.end()
    if (h.cutShort) throw BookError(CUT_SHORT)
    w.finish()
    ctx.pause()

    val images = h.images
    val cover = if (h.coverId.isNotEmpty() && images[h.coverId] != null) h.coverId else null
    // Notes that are linked to; other links (back to where a note was referenced) go to their place.
    val notes = LinkedHashMap<String, BlockRange>()
    for (key in h.linkKeys) {
        val n = h.notes[key]
        if (n != null) notes[key] = BlockRange(n[0], n[1]) else h.targets.anchorAtId(key, w.totalBlocks)
    }

    return Manifest(
        v = ENGINE_VERSION,
        format = BookFormat.FB2,
        title = h.title.ifEmpty { ctx.fallbackTitle },
        author = h.authors.joinToString(", "),
        lang = bookLanguage(h.lang, w.textSample()),
        totalBlocks = w.totalBlocks,
        totalChars = w.totalChars,
        chunks = w.chunks.toList(),
        weights = w.weights.toList(),
        opens = w.opens.toList(),
        toc = if (h.toc.isNotEmpty()) h.toc.toList() else w.headings.toList(),
        images = images,
        cover = cover,
        notes = notes,
        anchors = h.targets.anchors,
        anchorOffsets = h.targets.anchorOffsets,
    )
}

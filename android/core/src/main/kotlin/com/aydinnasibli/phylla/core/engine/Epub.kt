// EPUB: a ZIP of XHTML chapters plus an OPF package file. Chapters are
// decompressed, decoded and parsed as streams; images stay inside the ZIP
// and are extracted only when the reader actually shows them.
package com.aydinnasibli.phylla.core.engine

private class ManifestItem(
    val id: String,
    /** Full path inside the zip. */
    val href: String,
    val type: String,
    val props: String,
)

private class Package {
    var title = ""
    var authors: List<String> = emptyList()
    var lang = ""
    val items = LinkedHashMap<String, ManifestItem>()
    val spine = ArrayList<String>()
    var tocId = ""
    var coverId = ""
    /** The guide's cover page or picture (EPUB 2), full path. */
    var guideCover = ""
}

private class RawToc(var t: String, val l: Int, var href: String)

private fun hexDigit(c: Char): Int = when (c) {
    in '0'..'9' -> c - '0'
    in 'a'..'f' -> c - 'a' + 10
    in 'A'..'F' -> c - 'A' + 10
    else -> -1
}

/**
 * decodeURIComponent: %XX sequences as UTF-8. Throws, as JavaScript does,
 * on a broken escape or bytes that aren't UTF-8.
 */
fun decodeUriComponent(s: String): String {
    if (s.indexOf('%') < 0) return s
    val sb = StringBuilder(s.length)
    var i = 0
    while (i < s.length) {
        if (s[i] != '%') {
            sb.append(s[i++])
            continue
        }
        val bytes = java.io.ByteArrayOutputStream()
        while (i < s.length && s[i] == '%') {
            if (i + 2 >= s.length) throw IllegalArgumentException("URI malformed")
            val hi = hexDigit(s[i + 1])
            val lo = hexDigit(s[i + 2])
            if (hi < 0 || lo < 0) throw IllegalArgumentException("URI malformed")
            bytes.write(hi * 16 + lo)
            i += 3
        }
        val strict = Charsets.UTF_8.newDecoder()
            .onMalformedInput(java.nio.charset.CodingErrorAction.REPORT)
            .onUnmappableCharacter(java.nio.charset.CodingErrorAction.REPORT)
        try {
            sb.append(strict.decode(java.nio.ByteBuffer.wrap(bytes.toByteArray())))
        } catch (_: java.nio.charset.CharacterCodingException) {
            throw IllegalArgumentException("URI malformed")
        }
    }
    return sb.toString()
}

fun resolvePath(baseFile: String, href: String): String {
    val clean = href.substringBefore('#')
    var decoded = try {
        decodeUriComponent(clean)
    } catch (_: IllegalArgumentException) {
        clean
    }
    if (decoded.startsWith("/")) decoded = decoded.substring(1)
    val parts = ArrayList(baseFile.split('/'))
    parts.removeAt(parts.size - 1)
    for (seg in decoded.split('/')) {
        if (seg == "..") parts.removeLastOrNull()
        else if (seg != "." && seg != "") parts.add(seg)
    }
    // Composed, as the ZIP's names are (macOS tools write either form).
    return cleanText(parts.joinToString("/"))
}

/** The #fragment of a link, percent-decoded (ids are matched as written in the HTML). */
private fun fragmentOf(href: String): String {
    val i = href.indexOf('#')
    if (i < 0) return ""
    return try {
        decodeUriComponent(href.substring(i + 1))
    } catch (_: IllegalArgumentException) {
        href.substring(i + 1)
    }
}

private fun parseXml(bytes: ByteArray, handler: MarkupHandler) {
    val t = MarkupTokenizer(handler)
    t.feed(decodeMarkup(bytes))
    t.end()
}

/** A handler of only some events. */
private open class XmlHandler : MarkupHandler {
    override fun open(name: String, attrs: Map<String, String>, selfClosing: Boolean) {}
    override fun close(name: String) {}
    override fun text(text: String) {}
}

private const val NO_PACKAGE = "This EPUB is damaged: the list of its chapters is missing."

private fun readContainer(zip: ZipArchive): String {
    val c = zip.find("META-INF/container.xml")
    if (c != null) {
        var path = ""
        parseXml(zip.read(c), object : XmlHandler() {
            override fun open(name: String, attrs: Map<String, String>, selfClosing: Boolean) {
                val fp = attrs["full-path"]
                if (name == "rootfile" && path.isEmpty() && !fp.isNullOrEmpty()) path = fp
            }
        })
        if (path.isNotEmpty()) return path
    }
    for (name in zip.entries.keys) if (name.lowercase().endsWith(".opf")) return name
    throw BookError(NO_PACKAGE)
}

/** A creator's roles, as MARC relator codes ("aut", "trl", "ill"...). */
private class Creator(val name: String, val id: String, val roles: MutableList<String>)

/** The role an element gives itself: EPUB 2's opf:role (under any prefix). */
private fun roleAttr(attrs: Map<String, String>): String {
    for ((k, v) in attrs) if (k == "role" || k.endsWith(":role")) return jsTrim(v).lowercase()
    return ""
}

/**
 * The book's authors. Translators, illustrators and editors are creators
 * too: when any creator is named an author ("aut"), only authors and
 * creators given no role are; otherwise all of them are.
 */
private fun authorsOf(creators: List<Creator>, refined: Map<String, List<String>>): List<String> {
    for (c in creators) if (c.id.isNotEmpty()) c.roles.addAll(refined[c.id] ?: emptyList())
    if (creators.none { "aut" in it.roles }) return creators.map { it.name }
    return creators.filter { it.roles.isEmpty() || "aut" in it.roles }.map { it.name }
}

private fun readPackage(zip: ZipArchive, opfPath: String): Package {
    val entry = zip.find(opfPath) ?: throw BookError(NO_PACKAGE)
    val pkg = Package()
    // The element whose text is being read: a title, creator or language, or
    // an EPUB 3 <meta> giving the role of the creator with the id `refines`.
    var capture: String? = null
    val buf = StringBuilder()
    var inMetadata = false
    val creators = ArrayList<Creator>()
    var creator: Creator? = null
    var refines = ""
    val refined = LinkedHashMap<String, MutableList<String>>()
    parseXml(zip.read(entry), object : MarkupHandler {
        override fun open(name: String, attrs: Map<String, String>, selfClosing: Boolean) {
            if (name == "metadata") {
                inMetadata = true
            } else if (inMetadata && (name == "title" || name == "creator" || name == "language")) {
                capture = name
                buf.setLength(0)
                if (name == "creator") {
                    val role = roleAttr(attrs)
                    creator = Creator("", attrs["id"] ?: "", if (role.isNotEmpty()) mutableListOf(role) else mutableListOf())
                }
            } else if (name == "meta" && attrs["name"] == "cover" && !attrs["content"].isNullOrEmpty()) {
                pkg.coverId = attrs["content"]!!
            } else if (inMetadata && name == "meta" && attrs["property"] == "role" && !attrs["refines"].isNullOrEmpty()) {
                capture = "meta"
                buf.setLength(0)
                refines = jsTrim(attrs["refines"]!!).removePrefix("#")
            } else if (name == "item" && !attrs["id"].isNullOrEmpty() && !attrs["href"].isNullOrEmpty()) {
                pkg.items[attrs["id"]!!] = ManifestItem(
                    attrs["id"]!!,
                    resolvePath(opfPath, attrs["href"]!!),
                    jsTrim(attrs["media-type"] ?: "").lowercase(),
                    attrs["properties"] ?: "",
                )
            } else if (name == "spine") {
                pkg.tocId = attrs["toc"] ?: ""
            } else if (name == "itemref" && !attrs["idref"].isNullOrEmpty()) {
                pkg.spine.add(attrs["idref"]!!)
            } else if (name == "reference" && !attrs["href"].isNullOrEmpty() && (attrs["type"] ?: "").equals("cover", ignoreCase = true) && pkg.guideCover.isEmpty()) {
                pkg.guideCover = resolvePath(opfPath, attrs["href"]!!)
            }
        }

        override fun close(name: String) {
            if (name == "metadata") inMetadata = false
            val cap = capture
            if (cap != null && name == cap) {
                val v = cleanText(jsTrim(collapseSpaces(buf.toString())))
                if (v.isNotEmpty()) {
                    if (cap == "title" && pkg.title.isEmpty()) pkg.title = v
                    else if (cap == "creator" && creator != null) creators.add(Creator(v, creator!!.id, creator!!.roles.toMutableList()))
                    else if (cap == "language" && pkg.lang.isEmpty()) pkg.lang = v
                    else if (cap == "meta") refined.getOrPut(refines) { ArrayList() }.add(v.lowercase())
                }
                capture = null
            }
        }

        override fun text(text: String) {
            if (capture != null) buf.append(text)
        }
    })
    pkg.authors = authorsOf(creators, refined)
    return pkg
}

// Font obfuscation (IDPF and Adobe): only embedded fonts are scrambled, the text is readable.
private val FONT_OBFUSCATION = setOf("http://www.idpf.org/2008/embedding", "http://ns.adobe.com/pdf/enc#RC")
// Files the common kinds of DRM add. They only tell which kind it is: many
// stores leave them in books whose text isn't encrypted at all.
private val DRM_KINDS = listOf(
    "META-INF/rights.xml" to "Adobe DRM",
    "META-INF/sinf.xml" to "Apple FairPlay",
    "META-INF/license.lcpl" to "Readium LCP",
)
private val CONTENT_FILE = Regex("\\.(x?html?|xml|opf|ncx)$", RegexOption.IGNORE_CASE)

/** Files META-INF/encryption.xml lists as really encrypted (not just obfuscated fonts). */
private fun encryptedFiles(zip: ZipArchive): List<String> {
    val e = zip.find("META-INF/encryption.xml") ?: return emptyList()
    val out = ArrayList<String>()
    var inData = false
    var keyDepth = 0 // inside <KeyInfo>/<EncryptedKey>, whose methods are about the key
    var algorithm = ""
    var uri = ""
    parseXml(zip.read(e), object : XmlHandler() {
        override fun open(name: String, attrs: Map<String, String>, selfClosing: Boolean) {
            if (name == "encrypteddata") {
                inData = true
                algorithm = ""
                uri = ""
            } else if (!inData) {
                return
            } else if (name == "keyinfo" || name == "encryptedkey") {
                keyDepth++
            } else if (name == "encryptionmethod" && keyDepth == 0 && algorithm.isEmpty()) {
                algorithm = jsTrim(attrs["algorithm"] ?: "")
            } else if (name == "cipherreference" && keyDepth == 0 && !attrs["uri"].isNullOrEmpty()) {
                uri = attrs["uri"]!!
            }
        }

        override fun close(name: String) {
            if (!inData) return
            if (name == "keyinfo" || name == "encryptedkey") {
                keyDepth = maxOf(0, keyDepth - 1)
            } else if (name == "encrypteddata") {
                // Paths in encryption.xml are relative to the root of the container.
                if (uri.isNotEmpty() && algorithm !in FONT_OBFUSCATION) out.add(resolvePath("", uri))
                inData = false
                keyDepth = 0
            }
        }
    })
    return out
}

/**
 * Refuse copy-protected books up front with a clear message, instead of
 * producing pages of scrambled bytes: books whose text is encrypted (Adobe
 * ADEPT, Apple FairPlay, Readium LCP or any other kind). Books whose only
 * "encryption" is font obfuscation are fine.
 */
private fun checkDrm(zip: ZipArchive, encrypted: List<String>, pkg: Package? = null) {
    if (encrypted.isEmpty()) return
    val content = HashSet<String>()
    if (pkg != null) for (id in pkg.spine) pkg.items[id]?.let { content.add(it.href.lowercase()) }
    if (encrypted.none { CONTENT_FILE.containsMatchIn(it) || it.lowercase() in content }) return
    val kind = DRM_KINDS.firstOrNull { zip.find(it.first) != null }?.second
    throw BookError(if (kind != null) "$DRM_MESSAGE It uses $kind." else DRM_MESSAGE)
}

private val TOC_WORD = Regex("${JS_B}(doc-)?toc${JS_B}")

/** The table of contents nav: epub:type="toc" (any namespace prefix), or role="doc-toc". */
private fun isTocNav(attrs: Map<String, String>): Boolean {
    for ((k, v) in attrs) if ((k == "type" || k.endsWith(":type") || k == "role") && TOC_WORD.containsMatchIn(v)) return true
    return false
}

private fun readNav(zip: ZipArchive, item: ManifestItem): List<RawToc> {
    val e = zip.find(item.href) ?: return emptyList()
    val out = ArrayList<RawToc>()
    var inToc = 0 // depth of <nav> elements while inside the toc nav
    var olDepth = 0
    var link: RawToc? = null
    parseXml(zip.read(e), object : MarkupHandler {
        override fun open(name: String, attrs: Map<String, String>, selfClosing: Boolean) {
            if (name == "nav") {
                if (inToc != 0) inToc++ else if (isTocNav(attrs)) inToc = 1
            } else if (inToc == 0) {
                return
            } else if (name == "ol") {
                olDepth++
            } else if (name == "a" && !attrs["href"].isNullOrEmpty()) {
                link = RawToc("", maxOf(0, olDepth - 1), attrs["href"]!!)
            }
        }

        override fun close(name: String) {
            if (inToc == 0) return
            val l = link
            if (name == "nav") {
                inToc--
            } else if (name == "ol") {
                olDepth--
            } else if (name == "a" && l != null) {
                val f = fragmentOf(l.href)
                l.href = resolvePath(item.href, l.href) + (if (f.isNotEmpty()) "#$f" else "")
                l.t = cleanText(jsTrim(collapseSpaces(l.t)))
                if (l.t.isNotEmpty()) out.add(l)
                link = null
            }
        }

        override fun text(text: String) {
            link?.let { it.t += text }
        }
    })
    return out
}

private fun readNcx(zip: ZipArchive, item: ManifestItem): List<RawToc> {
    val e = zip.find(item.href) ?: return emptyList()
    val out = ArrayList<RawToc>()
    var depth = 0
    var inLabel = false
    val label = StringBuilder()
    parseXml(zip.read(e), object : MarkupHandler {
        override fun open(name: String, attrs: Map<String, String>, selfClosing: Boolean) {
            if (name == "navpoint") {
                depth++
                label.setLength(0)
            } else if (name == "navlabel") {
                inLabel = true
            } else if (name == "content" && !attrs["src"].isNullOrEmpty() && depth > 0) {
                val t = cleanText(jsTrim(collapseSpaces(label.toString())))
                val src = attrs["src"]!!
                val f = fragmentOf(src)
                if (t.isNotEmpty()) out.add(RawToc(t, depth - 1, resolvePath(item.href, src) + (if (f.isNotEmpty()) "#$f" else "")))
                label.setLength(0)
            }
        }

        override fun close(name: String) {
            if (name == "navpoint") depth-- else if (name == "navlabel") inLabel = false
        }

        override fun text(text: String) {
            if (inLabel) label.append(text)
        }
    })
    return out
}

private val EXT = Regex("\\.([a-z0-9]{2,5})$", RegexOption.IGNORE_CASE)

private fun extOf(path: String, type: String = ""): String {
    EXT.find(path)?.let { return it.groupValues[1].lowercase() }
    if ("png" in type) return "png"
    if ("gif" in type) return "gif"
    if ("svg" in type) return "svg"
    if ("webp" in type) return "webp"
    return "jpg"
}

private val PICTURE = Regex("\\.(jpe?g|png|gif|webp|bmp|svg)$", RegexOption.IGNORE_CASE)
private val PAGE_TYPES = setOf("application/xhtml+xml", "text/html", "image/svg+xml", "application/x-dtbook+xml", "text/x-oeb1-document")
private val NOT_PAGE_TYPE = Regex("css|font|javascript|ncx|audio|video")
private val PAGE_NAME = Regex("\\.(x?html?|xml|svg)$", RegexOption.IGNORE_CASE)
private val EXTERNAL = Regex("^(https?:|data:)", RegexOption.IGNORE_CASE)
private val SCHEME = Regex("^[a-z][a-z0-9+.-]*:", RegexOption.IGNORE_CASE)
private val COVER_WORD = Regex("cover", RegexOption.IGNORE_CASE)
private val COVER_IMAGE_PROP = Regex("${JS_B}cover-image${JS_B}")
private val NAV_PROP = Regex("${JS_B}nav${JS_B}")

private enum class SpineKind { HTML, PICTURE }

/**
 * How a spine item is read: as a page of (X)HTML or SVG, as a picture, or
 * not at all (a stylesheet, a font: read as text they'd be pages of code or
 * binary). A missing or odd media type goes by the file name.
 */
private fun spineKind(item: ManifestItem): SpineKind? {
    val t = item.type
    if (t in PAGE_TYPES) return SpineKind.HTML
    if (t.startsWith("image/")) return SpineKind.PICTURE
    if (t.startsWith("font/") || NOT_PAGE_TYPE.containsMatchIn(t)) return null
    if (PAGE_NAME.containsMatchIn(item.href)) return SpineKind.HTML
    return if (PICTURE.containsMatchIn(item.href)) SpineKind.PICTURE else null
}

/**
 * The first picture an (X)HTML page shows, as a full path. `cover`: only
 * from a page that's little more than the picture (not a chapter with one).
 */
private fun firstPicture(zip: ZipArchive, page: String, cover: Boolean = false): String? {
    val e = zip.find(page)
    if (e == null || e.size > 256 * 1024) return null
    var src: String? = null
    var text = 0
    var body = false
    fun count(n: Int) {
        text += n
    }
    try {
        parseXml(zip.read(e), object : XmlHandler() {
            override fun open(name: String, attrs: Map<String, String>, selfClosing: Boolean) {
                if (name == "body") body = true
                if (src == null && (name == "img" || name == "image")) src = attrs["src"] ?: attrs["xlink:href"] ?: attrs["href"]
            }

            override fun text(text: String) {
                if (body) count(jsTrim(text).length)
            }
        })
    } catch (_: Exception) {
        return null
    }
    if (cover && text > 300) return null
    val s = src
    return if (!s.isNullOrEmpty() && !EXTERNAL.containsMatchIn(s)) resolvePath(page, s) else null
}

private class Cover(val path: String, val type: String)

/**
 * The cover picture: the one the metadata names (by id, or by path as some
 * tools write it), the EPUB 3 cover-image, the guide's cover, a picture
 * called "cover", or else the picture on the first page.
 */
private fun findCover(zip: ZipArchive, pkg: Package, opfPath: String): Cover? {
    val items = pkg.items.values.toList()
    val byPath by lazy { items.associateBy { it.href.lowercase() } }
    fun itemAt(path: String): ManifestItem = byPath[path.lowercase()] ?: ManifestItem("", path, "", "")
    fun picture(i: ManifestItem?) = i != null && (i.type.startsWith("image/") || PICTURE.containsMatchIn(i.href)) && zip.find(i.href) != null
    fun pictureOn(page: String, cover: Boolean = false): ManifestItem? = firstPicture(zip, page, cover)?.let { itemAt(it) }
    // Tried in turn, each only if the ones before found nothing.
    val tries: List<() -> ManifestItem?> = listOf(
        { if (pkg.coverId.isNotEmpty()) pkg.items[pkg.coverId] ?: itemAt(resolvePath(opfPath, pkg.coverId)) else null },
        { items.firstOrNull { COVER_IMAGE_PROP.containsMatchIn(it.props) } },
        {
            if (pkg.guideCover.isEmpty()) {
                null
            } else {
                val g = itemAt(pkg.guideCover)
                if (picture(g)) g else pictureOn(pkg.guideCover)
            }
        },
        // A cover page named as the metadata's cover (the id of an XHTML page).
        {
            val named = pkg.items[pkg.coverId]
            if (named != null && !picture(named)) pictureOn(named.href) else null
        },
        { items.firstOrNull { picture(it) && COVER_WORD.containsMatchIn(it.id + " " + it.href) } },
        {
            val first = pkg.spine.firstOrNull()?.let { pkg.items[it] }
            when (first?.let { spineKind(it) }) {
                SpineKind.PICTURE -> first
                SpineKind.HTML -> pictureOn(first.href, true)
                null -> null
            }
        },
    )
    for (t in tries) {
        val c = t()
        if (c != null && picture(c)) return Cover(c.href, c.type)
    }
    return null
}

/** A note is shorter than this, in blocks; a link to more is to a chapter or section. */
private const val NOTE_MAX_BLOCKS = 20

/** A link to a whole file this small is a note (some books keep one note a file); a bigger one is a chapter. */
private const val NOTE_FILE_BLOCKS = 6

fun ingestEpub(ctx: IngestContext, zip: ZipArchive): Manifest {
    // Checked before the package too: an encrypted package can't be parsed.
    val encrypted = encryptedFiles(zip)
    checkDrm(zip, encrypted)
    val opfPath = readContainer(zip)
    val pkg = readPackage(zip, opfPath)
    checkDrm(zip, encrypted, pkg)
    ctx.pause()

    // Files by lower-case path, so links and contents that get the case wrong still land.
    val canonical = HashMap<String, String>()
    for (it in pkg.items.values) canonical.putIfAbsent(it.href.lowercase(), it.href)
    fun canon(path: String) = canonical[path.lowercase()] ?: path

    var rawToc: List<RawToc> = emptyList()
    val navItem = pkg.items.values.firstOrNull { NAV_PROP.containsMatchIn(it.props) }
    if (navItem != null) rawToc = readNav(zip, navItem)
    if (rawToc.isEmpty()) {
        val ncx = pkg.items[pkg.tocId] ?: pkg.items.values.firstOrNull { it.type == "application/x-dtbncx+xml" }
        if (ncx != null) rawToc = readNcx(zip, ncx)
    }
    ctx.pause()

    val w = BookWriter(ctx.sink)
    val images = LinkedHashMap<String, ImageRef>()

    var cover: String? = null
    var coverFile: String? = null
    val coverItem = findCover(zip, pkg, opfPath)
    if (coverItem != null) {
        val ce = zip.find(coverItem.path)
        if (ce != null) {
            val name = "cover." + extOf(coverItem.path, coverItem.type)
            try {
                ctx.sink.writeImage(name, zip.read(ce))
                images["__cover"] = ImageRef.File(name)
                cover = "__cover"
                coverFile = name
            } catch (_: Exception) {
                // A broken cover shouldn't fail the whole book.
            }
        }
    }

    ctx.meta(BookMeta(pkg.title.ifEmpty { null }, pkg.authors.joinToString(", ").ifEmpty { null }, coverFile))
    ctx.pause()

    val fileStart = HashMap<String, Int>()
    val fileEnd = HashMap<String, Int>()
    // Where each element id is, for the contents and for links back.
    val targets = LinkTargets()
    // Footnotes: every internal link seen so far, and where linked ids start/end.
    val linkKeys = LinkedHashSet<String>()
    val notes = LinkedHashMap<String, IntArray>()
    // What tells a note from a place to go to: a link reading like a note's
    // mark, or a target saying it's a note; and a target that's a heading.
    val markedLinks = HashSet<String>()
    val noteTargets = HashSet<String>()
    val placeTargets = HashSet<String>()

    // Each picture's page space, from the size its file's first bytes give.
    val imageSpace = HashMap<String, Double?>()
    val probe = PictureProbe()
    fun imageKey(path: String): String? {
        if (images[path] == null) {
            val ie = zip.find(path) ?: return null
            images[path] = ImageRef.Zip(ie.offset, ie.compressedSize, ie.size, ie.method, extOf(path))
            var lines: Double? = null
            if (probe.open) {
                lines = try {
                    probe.lines(zip.head(ie, 4 * 1024), ie.size) { n -> zip.head(ie, n) }
                } catch (_: Exception) {
                    // damaged: counted as an average picture
                    null
                }
            }
            imageSpace[path] = lines
        }
        return path
    }
    val imageLines: (String) -> Double? = { key -> imageSpace[key] }

    // Style sheets, read once each however many chapters use them.
    val sheets = HashMap<String, StyleSheet>()
    val parseStyle: (String) -> StyleSheet = { css -> StyleSheet().also { it.add(css) } }

    val spine = pkg.spine.mapNotNull { pkg.items[it] }.mapNotNull { item -> spineKind(item)?.let { item to it } }
    val entries = spine.map { zip.find(it.first.href) }
    val totalBytes = entries.sumOf { it?.compressedSize ?: 0L }.let { if (it == 0L) 1L else it }
    var doneBytes = 0L

    for (si in spine.indices) {
        val (item, kind) = spine[si]
        val entry = entries[si] ?: continue
        w.chapterBreak()
        fileStart.putIfAbsent(item.href, w.blockIndex)
        probe.reset()
        if (kind == SpineKind.PICTURE) {
            // A page that is only a picture (comics, plates, some covers).
            val key = imageKey(item.href)
            if (key != null) w.image(key, imageLines(key))
            fileEnd[item.href] = w.blockIndex
            doneBytes += entry.compressedSize
            continue
        }
        val html = HtmlToBlocks(w, HtmlOptions(
            link = { href ->
                if (SCHEME.containsMatchIn(href)) {
                    null // http:, mailto:, ...
                } else {
                    val frag = fragmentOf(href)
                    val path = if (href.startsWith("#")) item.href else canon(resolvePath(item.href, href))
                    val key = if (frag.isNotEmpty()) "$path#$frag" else path
                    linkKeys.add(key)
                    key
                }
            },
            onId = { id, b, place -> targets.see("${item.href}#$id", b, place) },
            onIdStart = { id, b, k ->
                val key = "${item.href}#$id"
                if (k == IdKind.NOTE) noteTargets.add(key) else if (k == IdKind.PLACE) placeTargets.add(key)
                if (key !in linkKeys || notes[key] != null) {
                    false
                } else {
                    notes[key] = intArrayOf(b, b)
                    true
                }
            },
            onLinkEnd = { key, mark -> if (mark) markedLinks.add(key) },
            onIdEnd = { id, b -> notes["${item.href}#$id"]?.let { it[1] = maxOf(it[1], b) } },
            image = { src -> if (EXTERNAL.containsMatchIn(src)) null else imageKey(resolvePath(item.href, src)) },
            imageLines = imageLines,
            stylesheet = { href ->
                if (SCHEME.containsMatchIn(href)) {
                    null
                } else {
                    val path = canon(resolvePath(item.href, href))
                    sheets.getOrPut(path) {
                        val sheet = StyleSheet()
                        val e = zip.find(path)
                        try {
                            if (e != null && e.size < 1024 * 1024) sheet.add(decodeMarkup(zip.read(e)))
                        } catch (_: Exception) {
                            // An unreadable style sheet only loses the book's styling.
                        }
                        sheet
                    }
                }
            },
            parseStyle = parseStyle,
        ))
        val tok = MarkupTokenizer(html)
        // The encoding: a BOM, the XML declaration or <meta charset> (checked against the bytes) or a guess.
        val decoder = MarkupDecoder()
        zip.stream(entry, { bytes -> tok.feed(decoder.decode(bytes)) }) { f ->
            ctx.progress((doneBytes + f * entry.compressedSize) / totalBytes)
            ctx.pause()
            probe.reset()
        }
        tok.feed(decoder.end())
        tok.end()
        html.finish()
        fileEnd[item.href] = w.blockIndex
        doneBytes += entry.compressedSize
    }
    w.finish()
    ctx.pause()

    // Links to whole files: a short one marked like a note is a note, a chapter is a place to go to.
    // And a link that neither reads like a note's mark nor points at a note
    // (a contents page, "see chapter 3"), or that points at a heading or at
    // something longer than a note, is a place to go to too.
    for (key in linkKeys) {
        val n = notes[key]
        if (n != null && key !in placeTargets && n[1] - n[0] <= NOTE_MAX_BLOCKS && (key in markedLinks || key in noteTargets)) continue
        if (n != null) {
            notes.remove(key)
            targets.anchor(key, targets.blockOf(key) ?: n[0])
            continue
        }
        if (!key.contains('#')) {
            val b = fileStart[key] ?: continue
            val end = fileEnd[key] ?: (b + 1)
            if (end - b <= NOTE_FILE_BLOCKS && key in markedLinks) notes[key] = intArrayOf(b, maxOf(end, b + 1))
            else targets.anchor(key, b)
            continue
        }
        // A link to something seen before it: typically a note's way back to where it was referenced.
        targets.anchorAtId(key, w.totalBlocks)
    }

    var toc: List<TocEntry> = rawToc.mapNotNull { t ->
        val hash = t.href.indexOf('#')
        val path = canon(if (hash >= 0) t.href.substring(0, hash) else t.href)
        val b = if (hash >= 0) targets.blockOf("$path#${fragmentOf(t.href)}") ?: fileStart[path] else fileStart[path]
        if (b != null && b < w.totalBlocks) TocEntry(t.t, t.l, b) else null
    }
    if (toc.isEmpty()) toc = w.headings.toList()

    return Manifest(
        v = ENGINE_VERSION,
        format = BookFormat.EPUB,
        title = pkg.title.ifEmpty { ctx.fallbackTitle },
        author = pkg.authors.joinToString(", "),
        lang = bookLanguage(pkg.lang, w.textSample()),
        totalBlocks = w.totalBlocks,
        totalChars = w.totalChars,
        chunks = w.chunks.toList(),
        weights = w.weights.toList(),
        opens = w.opens.toList(),
        toc = toc,
        images = images,
        cover = cover,
        notes = notes.mapValues { BlockRange(it.value[0], it.value[1]) },
        anchors = targets.anchors,
        anchorOffsets = targets.anchorOffsets,
    )
}

import Foundation

// EPUB: a ZIP of XHTML chapters plus an OPF package file. Chapters are
// decompressed, decoded and parsed as streams; images stay inside the ZIP
// and are extracted only when the reader actually shows them.

private struct ManifestItem {
    var id: String
    /// Full path inside the zip.
    var href: String
    var type: String
    var props: String
}

private struct Package {
    var title = ""
    var authors: [String] = []
    var lang = ""
    var items = [String: ManifestItem]()
    var itemOrder: [String] = []
    var spine: [String] = []
    var tocId = ""
    var coverId = ""
    /// The guide's cover page or picture (EPUB 2), full path.
    var guideCover = ""

    var orderedItems: [ManifestItem] { itemOrder.compactMap { items[$0] } }
}

private struct RawToc {
    var t: String
    var l: Int
    /// Full path + optional #fragment.
    var href: String
}

/// A markup handler made of closures, for the small XML files of a package.
final class ClosureHandler: MarkupHandler {
    var onOpen: (String, [String: String]) -> Void
    var onClose: (String) -> Void
    var onText: (String) -> Void
    init(open: @escaping (String, [String: String]) -> Void = { _, _ in }, close: @escaping (String) -> Void = { _ in }, text: @escaping (String) -> Void = { _ in }) {
        onOpen = open
        onClose = close
        onText = text
    }
    func open(_ name: String, _ attrs: [String: String], _ selfClosing: Bool) { onOpen(name, attrs) }
    func close(_ name: String) { onClose(name) }
    func text(_ text: String) { onText(text) }
}

/// `decodeURIComponent`, or nil where it would throw.
func decodeURIComponent(_ s: String) -> String? {
    s.contains("%") ? s.removingPercentEncoding : s
}

public func resolvePath(_ baseFile: String, _ href: String) -> String {
    let clean = String(href.split(separator: "#", maxSplits: 1, omittingEmptySubsequences: false).first ?? "")
    var decoded = decodeURIComponent(clean) ?? clean
    if decoded.hasPrefix("/") { decoded.removeFirst() }
    var parts = baseFile.split(separator: "/", omittingEmptySubsequences: false).map(String.init)
    parts.removeLast()
    for seg in decoded.split(separator: "/", omittingEmptySubsequences: false) {
        if seg == ".." {
            if !parts.isEmpty { parts.removeLast() }
        } else if seg != "." && !seg.isEmpty {
            parts.append(String(seg))
        }
    }
    // Composed, as the ZIP's names are (macOS tools write either form).
    return cleanText(parts.joined(separator: "/"))
}

/// The #fragment of a link, percent-decoded (ids are matched as written in the HTML).
func fragmentOf(_ href: String) -> String {
    guard let i = href.firstIndex(of: "#") else { return "" }
    let f = String(href[href.index(after: i)...])
    return decodeURIComponent(f) ?? f
}

func parseXml(_ bytes: [UInt8], _ handler: MarkupHandler) {
    let t = MarkupTokenizer(handler)
    t.feed(decodeMarkup(bytes))
    t.end()
}

private let CHAPTERS_MISSING = "This EPUB is damaged: the list of its chapters is missing."

private func readContainer(_ zip: ZipArchive) throws -> String {
    if let c = zip.find("META-INF/container.xml") {
        var path = ""
        parseXml(
            try zip.read(c),
            ClosureHandler(open: { name, attrs in
                if name == "rootfile" && path.isEmpty, let p = attrs["full-path"], !p.isEmpty { path = p }
            }))
        if !path.isEmpty { return path }
    }
    for name in zip.names where name.lowercased().hasSuffix(".opf") { return name }
    throw BookError(CHAPTERS_MISSING)
}

/// A creator's roles, as MARC relator codes ('aut', 'trl', 'ill'...).
private struct Creator {
    var name: String
    var id: String
    var roles: [String]
}

/// The role an element gives itself: EPUB 2's opf:role (under any prefix).
private func roleAttr(_ attrs: [String: String]) -> String {
    if let r = attrs["role"] { return r.jsTrimmed.lowercased() }
    for (k, v) in attrs where k.hasSuffix(":role") { return v.jsTrimmed.lowercased() }
    return ""
}

/// The book's authors. Translators, illustrators and editors are creators
/// too: when any creator is named an author ('aut'), only authors and
/// creators given no role are; otherwise all of them are.
private func authorsOf(_ input: [Creator], _ refined: [String: [String]]) -> [String] {
    var creators = input
    for i in creators.indices where !creators[i].id.isEmpty { creators[i].roles += refined[creators[i].id] ?? [] }
    if !creators.contains(where: { $0.roles.contains("aut") }) { return creators.map(\.name) }
    return creators.filter { $0.roles.isEmpty || $0.roles.contains("aut") }.map(\.name)
}

private func readPackage(_ zip: ZipArchive, _ opfPath: String) throws -> Package {
    guard let entry = zip.find(opfPath) else { throw BookError(CHAPTERS_MISSING) }
    var pkg = Package()
    // The element whose text is being read: a title, creator or language, or
    // an EPUB 3 <meta> giving the role of the creator with the id `refines`.
    var capture: String?
    var buf = ""
    var inMetadata = false
    var creators = [Creator]()
    var creator: Creator?
    var refines = ""
    var refined = [String: [String]]()
    let h = ClosureHandler(
        open: { name, attrs in
            if name == "metadata" {
                inMetadata = true
            } else if inMetadata && (name == "title" || name == "creator" || name == "language") {
                capture = name
                buf = ""
                if name == "creator" {
                    let role = roleAttr(attrs)
                    creator = Creator(name: "", id: attrs["id"] ?? "", roles: role.isEmpty ? [] : [role])
                }
            } else if name == "meta" && attrs["name"] == "cover", let content = attrs["content"], !content.isEmpty {
                pkg.coverId = content
            } else if inMetadata && name == "meta" && attrs["property"] == "role", let r = attrs["refines"], !r.isEmpty {
                capture = "meta"
                buf = ""
                var t = r.jsTrimmed
                if t.hasPrefix("#") { t.removeFirst() }
                refines = t
            } else if name == "item", let id = attrs["id"], !id.isEmpty, let href = attrs["href"], !href.isEmpty {
                if pkg.items[id] == nil { pkg.itemOrder.append(id) }
                pkg.items[id] = ManifestItem(
                    id: id, href: resolvePath(opfPath, href), type: (attrs["media-type"] ?? "").jsTrimmed.lowercased(), props: attrs["properties"] ?? "")
            } else if name == "spine" {
                pkg.tocId = attrs["toc"] ?? ""
            } else if name == "itemref", let idref = attrs["idref"], !idref.isEmpty {
                pkg.spine.append(idref)
            } else if name == "reference", let href = attrs["href"], !href.isEmpty, (attrs["type"] ?? "").lowercased() == "cover", pkg.guideCover.isEmpty {
                pkg.guideCover = resolvePath(opfPath, href)
            }
        },
        close: { name in
            if name == "metadata" { inMetadata = false }
            if let c = capture, name == c {
                let v = cleanText(buf.jsSquashed)
                if !v.isEmpty {
                    if c == "title" && pkg.title.isEmpty {
                        pkg.title = v
                    } else if c == "creator", var cr = creator {
                        cr.name = v
                        creators.append(cr)
                    } else if c == "language" && pkg.lang.isEmpty {
                        pkg.lang = v
                    } else if c == "meta" {
                        refined[refines, default: []].append(v.lowercased())
                    }
                }
                capture = nil
            }
        },
        text: { t in
            if capture != nil { buf += t }
        })
    parseXml(try zip.read(entry), h)
    pkg.authors = authorsOf(creators, refined)
    return pkg
}

// Font obfuscation (IDPF and Adobe): only embedded fonts are scrambled, the text is readable.
private let FONT_OBFUSCATION: Set<String> = ["http://www.idpf.org/2008/embedding", "http://ns.adobe.com/pdf/enc#RC"]
// Files the common kinds of DRM add. They only tell which kind it is: many
// stores leave them in books whose text isn't encrypted at all.
private let DRM_KINDS: [(String, String)] = [
    ("META-INF/rights.xml", "Adobe DRM"),
    ("META-INF/sinf.xml", "Apple FairPlay"),
    ("META-INF/license.lcpl", "Readium LCP"),
]

private func isContentFile(_ p: String) -> Bool {
    let l = p.lowercased()
    for ext in [".xhtml", ".xhtm", ".html", ".htm", ".xml", ".opf", ".ncx"] where l.hasSuffix(ext) { return true }
    return false
}

/// Files META-INF/encryption.xml lists as really encrypted (not just obfuscated fonts).
private func encryptedFiles(_ zip: ZipArchive) throws -> [String] {
    guard let e = zip.find("META-INF/encryption.xml") else { return [] }
    var out = [String]()
    var inData = false
    // Inside <KeyInfo>/<EncryptedKey>, whose methods are about the key.
    var keyDepth = 0
    var algorithm = ""
    var uri = ""
    let h = ClosureHandler(
        open: { name, attrs in
            if name == "encrypteddata" {
                inData = true
                algorithm = ""
                uri = ""
            } else if !inData {
                return
            } else if name == "keyinfo" || name == "encryptedkey" {
                keyDepth += 1
            } else if name == "encryptionmethod" && keyDepth == 0 && algorithm.isEmpty {
                algorithm = (attrs["algorithm"] ?? "").jsTrimmed
            } else if name == "cipherreference" && keyDepth == 0, let u = attrs["uri"], !u.isEmpty {
                uri = u
            }
        },
        close: { name in
            if !inData { return }
            if name == "keyinfo" || name == "encryptedkey" {
                keyDepth = max(0, keyDepth - 1)
            } else if name == "encrypteddata" {
                // Paths in encryption.xml are relative to the root of the container.
                if !uri.isEmpty && !FONT_OBFUSCATION.contains(algorithm) { out.append(resolvePath("", uri)) }
                inData = false
                keyDepth = 0
            }
        })
    parseXml(try zip.read(e), h)
    return out
}

/// Refuse copy-protected books up front with a clear message, instead of
/// producing pages of scrambled bytes: books whose text is encrypted (Adobe
/// ADEPT, Apple FairPlay, Readium LCP or any other kind). Books whose only
/// "encryption" is font obfuscation are fine.
private func checkDrm(_ zip: ZipArchive, _ encrypted: [String], _ pkg: Package? = nil) throws {
    if encrypted.isEmpty { return }
    var content = Set<String>()
    if let pkg {
        for id in pkg.spine {
            if let it = pkg.items[id] { content.insert(it.href.lowercased()) }
        }
    }
    if !encrypted.contains(where: { isContentFile($0) || content.contains($0.lowercased()) }) { return }
    if let kind = DRM_KINDS.first(where: { zip.find($0.0) != nil })?.1 { throw BookError("\(DRM_MESSAGE) It uses \(kind).") }
    throw BookError(DRM_MESSAGE)
}

/// The table of contents nav: epub:type="toc" (any namespace prefix), or role="doc-toc".
private func isTocNav(_ attrs: [String: String]) -> Bool {
    for (k, v) in attrs where k == "type" || k.hasSuffix(":type") || k == "role" {
        // \b(doc-)?toc\b: the word "toc" ("doc-toc" holds it too).
        if asciiWords(v).contains("toc") { return true }
    }
    return false
}

private func readNav(_ zip: ZipArchive, _ item: ManifestItem) throws -> [RawToc] {
    guard let e = zip.find(item.href) else { return [] }
    var out = [RawToc]()
    // Depth of <nav> elements while inside the toc nav.
    var inToc = 0
    var olDepth = 0
    var link: RawToc?
    let h = ClosureHandler(
        open: { name, attrs in
            if name == "nav" {
                if inToc > 0 {
                    inToc += 1
                } else if isTocNav(attrs) {
                    inToc = 1
                }
            } else if inToc == 0 {
                return
            } else if name == "ol" {
                olDepth += 1
            } else if name == "a", let href = attrs["href"], !href.isEmpty {
                link = RawToc(t: "", l: max(0, olDepth - 1), href: href)
            }
        },
        close: { name in
            if inToc == 0 { return }
            if name == "nav" {
                inToc -= 1
            } else if name == "ol" {
                olDepth -= 1
            } else if name == "a", var l = link {
                let f = fragmentOf(l.href)
                l.href = resolvePath(item.href, l.href) + (f.isEmpty ? "" : "#" + f)
                l.t = cleanText(l.t.jsSquashed)
                if !l.t.isEmpty { out.append(l) }
                link = nil
            }
        },
        text: { t in
            if link != nil { link!.t += t }
        })
    parseXml(try zip.read(e), h)
    return out
}

private func readNcx(_ zip: ZipArchive, _ item: ManifestItem) throws -> [RawToc] {
    guard let e = zip.find(item.href) else { return [] }
    var out = [RawToc]()
    var depth = 0
    var inLabel = false
    var label = ""
    let h = ClosureHandler(
        open: { name, attrs in
            if name == "navpoint" {
                depth += 1
                label = ""
            } else if name == "navlabel" {
                inLabel = true
            } else if name == "content", let src = attrs["src"], !src.isEmpty, depth > 0 {
                let t = cleanText(label.jsSquashed)
                let f = fragmentOf(src)
                if !t.isEmpty { out.append(RawToc(t: t, l: depth - 1, href: resolvePath(item.href, src) + (f.isEmpty ? "" : "#" + f))) }
                label = ""
            }
        },
        close: { name in
            if name == "navpoint" {
                depth -= 1
            } else if name == "navlabel" {
                inLabel = false
            }
        },
        text: { t in
            if inLabel { label += t }
        })
    parseXml(try zip.read(e), h)
    return out
}

/// A path's extension (2 to 5 letters or digits) in lower case, or what its media type says.
func extOf(_ path: String, _ type: String = "") -> String {
    if let dot = path.lastIndex(of: ".") {
        let ext = path[path.index(after: dot)...]
        if ext.count >= 2 && ext.count <= 5 && ext.unicodeScalars.allSatisfy({ ($0 >= "a" && $0 <= "z") || ($0 >= "A" && $0 <= "Z") || ($0 >= "0" && $0 <= "9") }) {
            return ext.lowercased()
        }
    }
    if type.contains("png") { return "png" }
    if type.contains("gif") { return "gif" }
    if type.contains("svg") { return "svg" }
    if type.contains("webp") { return "webp" }
    return "jpg"
}

/// `/\.(jpe?g|png|gif|webp|bmp|svg)$/i`
private func isPicturePath(_ p: String) -> Bool {
    let l = p.lowercased()
    for ext in [".jpg", ".jpeg", ".png", ".gif", ".webp", ".bmp", ".svg"] where l.hasSuffix(ext) { return true }
    return false
}

private let PAGE_TYPES: Set<String> = ["application/xhtml+xml", "text/html", "image/svg+xml", "application/x-dtbook+xml", "text/x-oeb1-document"]

private enum SpineKind { case html, picture }

/// How a spine item is read: as a page of (X)HTML or SVG, as a picture, or
/// not at all (a stylesheet, a font: read as text they'd be pages of code or
/// binary). A missing or odd media type goes by the file name.
private func spineKind(_ item: ManifestItem) -> SpineKind? {
    let t = item.type
    if PAGE_TYPES.contains(t) { return .html }
    if t.hasPrefix("image/") { return .picture }
    if t.hasPrefix("font/") || ["css", "font", "javascript", "ncx", "audio", "video"].contains(where: { t.contains($0) }) { return nil }
    let l = item.href.lowercased()
    for ext in [".html", ".htm", ".xhtml", ".xhtm", ".xml", ".svg"] where l.hasSuffix(ext) { return .html }
    return isPicturePath(item.href) ? .picture : nil
}

/// `/^[a-z][a-z0-9+.-]*:/i`: a link with a scheme (http:, mailto:...).
func hasScheme(_ href: String) -> Bool {
    var first = true
    for c in href.unicodeScalars {
        let letter = (c >= "a" && c <= "z") || (c >= "A" && c <= "Z")
        if first {
            if !letter { return false }
            first = false
            continue
        }
        if c == ":" { return true }
        if !(letter || (c >= "0" && c <= "9") || c == "+" || c == "." || c == "-") { return false }
    }
    return false
}

/// `/^(https?:|data:)/i`
private func isRemote(_ src: String) -> Bool {
    let l = src.prefix(6).lowercased()
    return l.hasPrefix("http:") || l.hasPrefix("https:") || l.hasPrefix("data:")
}

/// The first picture an (X)HTML page shows, as a full path. `cover`: only
/// from a page that's little more than the picture (not a chapter with one).
private func firstPicture(_ zip: ZipArchive, _ page: String, cover: Bool = false) -> String? {
    guard let e = zip.find(page), e.size <= 256 * 1024 else { return nil }
    var src: String?
    var text = 0
    var body = false
    guard let bytes = try? zip.read(e) else { return nil }
    parseXml(
        bytes,
        ClosureHandler(
            open: { name, attrs in
                if name == "body" { body = true }
                if src == nil && (name == "img" || name == "image") { src = attrs["src"] ?? attrs["xlink:href"] ?? attrs["href"] }
            },
            text: { t in
                if body { text += t.jsTrimmed.utf16.count }
            }))
    if cover && text > 300 { return nil }
    guard let src, !src.isEmpty, !isRemote(src) else { return nil }
    return resolvePath(page, src)
}

/// The cover picture: the one the metadata names (by id, or by path as some
/// tools write it), the EPUB 3 cover-image, the guide's cover, a picture
/// called "cover", or else the picture on the first page.
private func findCover(_ zip: ZipArchive, _ pkg: Package, _ opfPath: String) -> (path: String, type: String)? {
    let items = pkg.orderedItems
    var byPath: [String: ManifestItem]?
    func itemAt(_ path: String) -> ManifestItem {
        if byPath == nil {
            var m = [String: ManifestItem]()
            for i in items { m[i.href.lowercased()] = i }
            byPath = m
        }
        return byPath![path.lowercased()] ?? ManifestItem(id: "", href: path, type: "", props: "")
    }
    func picture(_ i: ManifestItem?) -> Bool {
        guard let i else { return false }
        return (i.type.hasPrefix("image/") || isPicturePath(i.href)) && zip.find(i.href) != nil
    }
    func pictureOn(_ page: String, cover: Bool = false) -> ManifestItem? {
        firstPicture(zip, page, cover: cover).map { itemAt($0) }
    }
    // Tried in turn, each only if the ones before found nothing.
    let tries: [() -> ManifestItem?] = [
        { pkg.coverId.isEmpty ? nil : (pkg.items[pkg.coverId] ?? itemAt(resolvePath(opfPath, pkg.coverId))) },
        { items.first { hasWord($0.props, "cover-image") } },
        {
            if pkg.guideCover.isEmpty { return nil }
            let g = itemAt(pkg.guideCover)
            return picture(g) ? g : pictureOn(pkg.guideCover)
        },
        // A cover page named as the metadata's cover (the id of an XHTML page).
        {
            guard let named = pkg.items[pkg.coverId], !picture(named) else { return nil }
            return pictureOn(named.href)
        },
        { items.first { picture($0) && ($0.id + " " + $0.href).lowercased().contains("cover") } },
        {
            guard let firstId = pkg.spine.first, let first = pkg.items[firstId] else { return nil }
            switch spineKind(first) {
            case .picture: return first
            case .html: return pictureOn(first.href, cover: true)
            case nil: return nil
            }
        },
    ]
    for t in tries {
        if let c = t(), picture(c) { return (c.href, c.type) }
    }
    return nil
}

/// A note is shorter than this, in blocks; a link to more is to a chapter or section.
private let NOTE_MAX_BLOCKS = 20

/// A link to a whole file this small is a note (some books keep one note a file); a bigger one is a chapter.
private let NOTE_FILE_BLOCKS = 6

func ingestEpub(_ ctx: IngestContext, _ zip: ZipArchive) throws -> Manifest {
    // Checked before the package too: an encrypted package can't be parsed.
    let encrypted = try encryptedFiles(zip)
    try checkDrm(zip, encrypted)
    let opfPath = try readContainer(zip)
    let pkg = try readPackage(zip, opfPath)
    try checkDrm(zip, encrypted, pkg)
    try ctx.checkpoint()

    // Files by lower-case path, so links and contents that get the case wrong still land.
    var canonical = [String: String]()
    for it in pkg.orderedItems where canonical[it.href.lowercased()] == nil { canonical[it.href.lowercased()] = it.href }
    func canon(_ path: String) -> String { canonical[path.lowercased()] ?? path }

    var rawToc = [RawToc]()
    if let navItem = pkg.orderedItems.first(where: { asciiWords($0.props).contains("nav") }) { rawToc = try readNav(zip, navItem) }
    if rawToc.isEmpty {
        if let ncx = pkg.items[pkg.tocId] ?? pkg.orderedItems.first(where: { $0.type == "application/x-dtbncx+xml" }) { rawToc = try readNcx(zip, ncx) }
    }
    try ctx.checkpoint()

    let w = BookWriter(ctx.sink)
    var images = [String: ImageRef]()

    var cover: String?
    var coverFile: String?
    if let coverItem = findCover(zip, pkg, opfPath), let ce = zip.find(coverItem.path) {
        let name = "cover." + extOf(coverItem.path, coverItem.type)
        // A broken cover shouldn't fail the whole book.
        if let data = try? zip.read(ce), (try? ctx.sink.writeImage(name, data: Data(data))) != nil {
            images["__cover"] = .file(name)
            cover = "__cover"
            coverFile = name
        }
    }

    ctx.meta?(BookMeta(title: pkg.title.isEmpty ? nil : pkg.title, author: pkg.authors.isEmpty ? nil : pkg.authors.joined(separator: ", "), coverFile: coverFile))
    try ctx.checkpoint()

    var fileStart = [String: Int]()
    var fileEnd = [String: Int]()
    // Where each element id is, for the contents and for links back.
    let targets = LinkTargets()
    // Footnotes: every internal link seen so far, and where linked ids start/end.
    var linkKeys = [String]()
    var linkKeySet = Set<String>()
    var notes = [String: [Int]]()
    // What tells a note from a place to go to: a link reading like a note's
    // mark, or a target saying it's a note; and a target that's a heading.
    var markedLinks = Set<String>()
    var noteTargets = Set<String>()
    var placeTargets = Set<String>()

    // Each picture's page space, from the size its file's first bytes give.
    var imageSpace = [String: Double]()
    let probe = PictureProbe()
    func imageKey(_ path: String) -> String? {
        if images[path] == nil {
            guard let ie = zip.find(path) else { return nil }
            images[path] = .zip(offset: ie.offset, compressedSize: ie.compressedSize, size: ie.size, method: ie.method, ext: extOf(path))
            if probe.open {
                // Damaged: counted as an average picture.
                if let head = try? zip.head(ie, 4 * 1024) {
                    imageSpace[path] = probe.lines(head, ie.size) { n in (try? zip.head(ie, n)) ?? [] }
                }
            }
        }
        return path
    }
    let imageLines: (String) -> Double? = { imageSpace[$0] }

    // Style sheets, read once each however many chapters use them.
    var sheets = [String: StyleSheet]()
    let parseStyle: (String) -> StyleSheet = { css in
        let s = StyleSheet()
        s.add(css)
        return s
    }

    let spine: [(item: ManifestItem, kind: SpineKind)] = pkg.spine.compactMap { id in
        guard let item = pkg.items[id], let kind = spineKind(item) else { return nil }
        return (item, kind)
    }
    let entries = spine.map { zip.find($0.item.href) }
    let totalBytes = max(1, entries.reduce(0) { $0 + ($1?.compressedSize ?? 0) })
    var doneBytes = 0

    for (si, s) in spine.enumerated() {
        let item = s.item
        guard let entry = entries[si] else { continue }
        w.chapterBreak()
        if fileStart[item.href] == nil { fileStart[item.href] = w.blockIndex }
        probe.reset()
        if s.kind == .picture {
            // A page that is only a picture (comics, plates, some covers).
            if let key = imageKey(item.href) { w.image(key, lines: imageLines(key)) }
            fileEnd[item.href] = w.blockIndex
            doneBytes += entry.compressedSize
            continue
        }
        let opts = HtmlOptions(
            image: { src in
                if isRemote(src) { return nil }
                return imageKey(resolvePath(item.href, src))
            },
            imageLines: imageLines,
            onId: { id, b, place in targets.see("\(item.href)#\(id)", b, place) },
            link: { href in
                // http:, mailto:, ...
                if hasScheme(href) { return nil }
                let frag = fragmentOf(href)
                let path = href.hasPrefix("#") ? item.href : canon(resolvePath(item.href, href))
                let key = frag.isEmpty ? path : "\(path)#\(frag)"
                if linkKeySet.insert(key).inserted { linkKeys.append(key) }
                return key
            },
            onIdStart: { id, b, kind in
                let key = "\(item.href)#\(id)"
                if kind == .note {
                    noteTargets.insert(key)
                } else if kind == .place {
                    placeTargets.insert(key)
                }
                if !linkKeySet.contains(key) || notes[key] != nil { return false }
                notes[key] = [b, b]
                return true
            },
            onLinkEnd: { key, mark in
                if mark { markedLinks.insert(key) }
            },
            onIdEnd: { id, b in
                let key = "\(item.href)#\(id)"
                if let n = notes[key] { notes[key] = [n[0], max(n[1], b)] }
            },
            stylesheet: { href in
                if hasScheme(href) { return nil }
                let path = canon(resolvePath(item.href, href))
                if let sheet = sheets[path] { return sheet }
                let sheet = StyleSheet()
                // An unreadable style sheet only loses the book's styling.
                if let e = zip.find(path), e.size < 1024 * 1024, let bytes = try? zip.read(e) { sheet.add(decodeMarkup(bytes)) }
                sheets[path] = sheet
                return sheet
            },
            parseStyle: parseStyle
        )
        let html = HtmlToBlocks(w, opts)
        let tok = MarkupTokenizer(html)
        // The encoding: a BOM, the XML declaration or <meta charset> (checked against the bytes) or a guess.
        let decoder = MarkupDecoder()
        try zip.stream(
            entry, { bytes in tok.feed(decoder.decode(bytes)) },
            between: { f in
                ctx.progress((Double(doneBytes) + f * Double(entry.compressedSize)) / Double(totalBytes))
                try ctx.checkpoint()
                try w.check()
                probe.reset()
            })
        tok.feed(decoder.end())
        tok.end()
        html.finish()
        fileEnd[item.href] = w.blockIndex
        doneBytes += entry.compressedSize
    }
    try w.finish()
    try ctx.checkpoint()

    // Links to whole files: a short one marked like a note is a note, a chapter is a place to go to.
    // And a link that neither reads like a note's mark nor points at a note
    // (a contents page, "see chapter 3"), or that points at a heading or at
    // something longer than a note, is a place to go to too.
    for key in linkKeys {
        if let n = notes[key] {
            if !placeTargets.contains(key) && n[1] - n[0] <= NOTE_MAX_BLOCKS && (markedLinks.contains(key) || noteTargets.contains(key)) { continue }
            notes[key] = nil
            targets.anchor(key, targets.blockOf(key) ?? n[0])
            continue
        }
        if !key.contains("#") {
            guard let b = fileStart[key] else { continue }
            let end = fileEnd[key] ?? b + 1
            if end - b <= NOTE_FILE_BLOCKS && markedLinks.contains(key) {
                notes[key] = [b, max(end, b + 1)]
            } else {
                targets.anchor(key, b)
            }
            continue
        }
        // A link to something seen before it: typically a note's way back to where it was referenced.
        targets.anchorAtId(key, w.totalBlocks)
    }

    var toc = [TocEntry]()
    for t in rawToc {
        let hash = t.href.firstIndex(of: "#")
        let path = canon(hash.map { String(t.href[..<$0]) } ?? t.href)
        let b = hash != nil ? (targets.blockOf("\(path)#\(fragmentOf(t.href))") ?? fileStart[path]) : fileStart[path]
        if let b, b < w.totalBlocks { toc.append(TocEntry(t: t.t, l: t.l, b: b)) }
    }
    if toc.isEmpty { toc = w.headings }

    return Manifest(
        v: ENGINE_VERSION, format: .epub, title: pkg.title.isEmpty ? ctx.fallbackTitle : pkg.title, author: pkg.authors.joined(separator: ", "),
        lang: bookLanguage(pkg.lang, w.textSample()), totalBlocks: w.totalBlocks, totalChars: w.totalChars, chunks: w.chunks, weights: w.weights,
        opens: w.opens, anchors: targets.anchors, anchorOffsets: targets.anchorOffsets, toc: toc, images: images, cover: cover, notes: notes)
}

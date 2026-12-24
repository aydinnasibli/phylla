import Foundation

// FictionBook 2: one big XML file, often in windows-1251, with images embedded
// as base64 at the end. Parsed as a stream; images are written straight to
// files as they are reached.

private let INLINE: [String: Int] = ["strong": Style.bold, "emphasis": Style.italic, "code": Style.mono, "sup": Style.sup, "sub": Style.sub]
private let QUOTE: Set<String> = ["epigraph", "cite", "annotation", "text-author"]
/// Longest picture file name, before its extension.
private let MAX_NAME = 100

@inline(__always) private func isBase64Byte(_ c: UInt8) -> Bool {
    (c >= 0x41 && c <= 0x5A) || (c >= 0x61 && c <= 0x7A) || (c >= 0x30 && c <= 0x39) || c == 0x2B || c == 0x2F || c == 0x3D
}

private func hrefAttr(_ attrs: [String: String]) -> String {
    if let h = attrs["href"] { return h }
    for (k, v) in attrs where k.hasSuffix(":href") { return v }
    return ""
}

private func dropHash(_ s: String) -> String {
    s.hasPrefix("#") ? String(s.dropFirst()) : s
}

private final class Fb2Handler: MarkupHandler {
    var title = ""
    var authors: [String] = []
    var lang = ""
    var coverId = ""
    var toc: [TocEntry] = []
    var images = [String: ImageRef]()

    private var path: [String] = []
    private var inDescription = false
    private var capture = ""
    private var capturedText = ""
    private var author: [String] = []
    private var bodyDepth = 0
    private var sawBody = false
    /// The root element was closed: the file doesn't stop partway.
    private var closedRoot = false
    /// Inside <body name="notes"> (footnotes): no chapter per note, no TOC entry per note.
    private var notesBody = false
    private var section = 0
    private var titleDepth = 0
    private var titleText = ""
    private var titleBlock = 0
    private var subtitle = 0
    private var quote = 0
    private var poem = 0
    private var styles: [(style: Int, link: String?)] = []
    private var style = 0
    private var link: String?
    /// Footnotes: link targets seen so far, and where linked ids (and everything in the notes body) start/end.
    var linkKeys: [String] = []
    private var linkKeySet = Set<String>()
    var notes = [String: [Int]]()
    /// Where each id is, for links to places before them.
    let targets = LinkTargets()
    /// Path depth -> id being tracked there.
    private var tracked = [Int: String]()
    /// A picture being read: its base64 text, cleaned of line breaks a piece at a time as it arrives.
    private var binary: (id: String, type: String, data: [UInt8])?
    /// Each picture's file name by its id, and the names given: no two pictures share a file.
    private var files = [String: String]()
    private var fileNames = Set<String>()

    private let w: BookWriter
    private let sink: BookSink
    private let onDescription: (() -> Void)?

    init(_ w: BookWriter, _ sink: BookSink, _ onDescription: (() -> Void)?) {
        self.w = w
        self.sink = sink
        self.onDescription = onDescription
    }

    func open(_ name: String, _ attrs: [String: String], _ selfClosing: Bool) {
        path.append(name)
        if name == "description" { inDescription = true }
        if inDescription {
            let parent = path.count >= 2 ? path[path.count - 2] : nil
            let inTitleInfo = path.contains("title-info")
            if inTitleInfo && name == "book-title" {
                startCapture("title")
            } else if inTitleInfo && name == "lang" {
                startCapture("lang")
            } else if inTitleInfo && parent == "author" && (name == "first-name" || name == "middle-name" || name == "last-name") {
                startCapture("author")
            } else if inTitleInfo && name == "author" {
                author = []
            } else if inTitleInfo && name == "image" && path.contains("coverpage") && coverId.isEmpty {
                coverId = dropHash(hrefAttr(attrs))
            }
            return
        }
        if name == "binary" {
            binary = (attrs["id"] ?? "", attrs["content-type"] ?? "", [])
            return
        }
        if name == "body" {
            bodyDepth += 1
            sawBody = true
            notesBody = attrs["name"] == "notes" || attrs["name"] == "comments"
            w.chapterBreak()
            return
        }
        if bodyDepth == 0 { return }
        switch name {
        case "section":
            section += 1
            if section == 1 && !notesBody { w.chapterBreak() } else { w.endBlock() }
        case "title":
            w.endBlock()
            titleDepth += 1
            if titleDepth == 1 {
                titleText = ""
                titleBlock = w.blockIndex
            }
            applyKind()
        case "subtitle":
            subtitle += 1
            applyKind()
        case "poem", "stanza":
            if name == "poem" { poem += 1 }
            w.endBlock()
            applyKind()
        case "p", "v", "td", "th":
            w.endBlock()
        case "empty-line":
            w.emptyLine()
        case "image":
            let id = dropHash(hrefAttr(attrs))
            if !id.isEmpty { w.image(id) }
        case "a":
            let href = hrefAttr(attrs)
            var l: String?
            if href.hasPrefix("#") {
                l = href
                if linkKeySet.insert(href).inserted { linkKeys.append(href) }
            }
            pushStyle(attrs["type"] == "note" ? Style.sup : 0, l)
        default:
            if QUOTE.contains(name) {
                w.endBlock()
                quote += 1
                applyKind()
            } else if let s = INLINE[name] {
                pushStyle(s)
            }
        }
        // Ids are opened after the element's own block handling, so they point at its first block.
        if let id = attrs["id"], !id.isEmpty {
            let key = "#" + id
            if !targets.has(key) { targets.see(key, w.blockIndex, w.mark()) }
            // A note: linked to already, or in the notes body (linked to from before it or after).
            if (linkKeySet.contains(key) || notesBody) && notes[key] == nil {
                notes[key] = [w.blockIndex, w.blockIndex]
                tracked[path.count] = key
            }
        }
    }

    /// The file stops partway through the text, or before it: a download cut short (pictures after the text may go missing alone).
    var cutShort: Bool { !closedRoot && (bodyDepth > 0 || !sawBody) }

    func close(_ name: String) {
        if name == "fictionbook" { closedRoot = true }
        // Pop to the matching element. FB2 is XML, but some books are made by
        // hand: elements left open inside it end with it, innermost first, so an
        // <emphasis> or a note's <a> left open doesn't run on through the book.
        guard let i = path.lastIndex(of: name) else { return }
        while path.count > i {
            let n = path.removeLast()
            end(n, path.count)
        }
    }

    /// The element `name`, at index `i` in the path, ends.
    private func end(_ name: String, _ i: Int) {
        if name == "description" {
            inDescription = false
            onDescription?()
            return
        }
        if inDescription {
            if name == "author" && !author.isEmpty { authors.append(author.joined(separator: " ")) }
            if !capture.isEmpty && (name == "book-title" || name == "lang" || name.hasSuffix("-name")) { endCapture() }
            return
        }
        if name == "binary" {
            finishBinary()
            return
        }
        if name == "body" {
            bodyDepth -= 1
            notesBody = false
            w.endBlock()
            return
        }
        if bodyDepth == 0 { return }
        switch name {
        case "section":
            w.endBlock()
            section -= 1
        case "title":
            w.endBlock()
            titleDepth -= 1
            if titleDepth == 0 {
                let t = cleanText(titleText.jsSquashed)
                // In the notes body only its own title goes in the TOC, not every note's number.
                let listed = notesBody ? section == 0 : section > 0
                if !t.isEmpty && listed {
                    toc.append(TocEntry(t: t.utf16.count > 120 ? t.jsSlice(0, 117) + "…" : t, l: max(0, section - 1), b: titleBlock))
                }
            }
            applyKind()
        case "subtitle":
            w.endBlock()
            subtitle -= 1
            applyKind()
        case "poem", "stanza":
            w.endBlock()
            if name == "poem" { poem -= 1 } else { w.emptyLine() }
            applyKind()
        case "p", "v", "td", "th":
            w.endBlock()
        case "a":
            popStyle()
        default:
            if QUOTE.contains(name) {
                w.endBlock()
                quote -= 1
                applyKind()
            } else if INLINE[name] != nil {
                popStyle()
            }
        }
        // End every tracked id at or below the closed element (index i => depth i + 1).
        if !tracked.isEmpty {
            for depth in tracked.keys.sorted() where depth > i {
                if let key = tracked[depth], let n = notes[key] { notes[key] = [n[0], max(n[1], w.blockIndex)] }
                tracked[depth] = nil
            }
        }
    }

    func text(_ t: String) {
        if binary != nil {
            for c in t.utf8 where isBase64Byte(c) { binary!.data.append(c) }
            return
        }
        if inDescription {
            if !capture.isEmpty { capturedText += t }
            return
        }
        if bodyDepth == 0 { return }
        if titleDepth > 0 { titleText += " " + t }
        w.text(t, style, link)
    }

    private func startCapture(_ what: String) {
        capture = what
        capturedText = ""
    }

    private func endCapture() {
        let v = cleanText(capturedText.jsSquashed)
        if !v.isEmpty {
            if capture == "title" && title.isEmpty {
                title = v
            } else if capture == "lang" && lang.isEmpty {
                lang = v
            } else if capture == "author" {
                author.append(v)
            }
        }
        capture = ""
    }

    private func pushStyle(_ s: Int, _ l: String? = nil) {
        styles.append((style, link))
        style |= s
        if let l, !l.isEmpty { link = l }
    }

    private func popStyle() {
        let prev = styles.popLast()
        style = prev?.style ?? 0
        link = prev?.link
    }

    private func applyKind() {
        var kind: BlockKind = .p
        var level = 0
        if titleDepth > 0 {
            kind = .h
            level = min(max(section, 1), 6)
        } else if subtitle > 0 {
            kind = .h
            level = 5
        } else if poem > 0 {
            kind = .v
        } else if quote > 0 {
            kind = .q
        }
        w.setKind(kind, level)
    }

    /// The file for picture `id`: 'b_' and the id with what a file name can't
    /// hold made '_', and a number when another picture already has that name
    /// ("обложка.jpg" and "рисунок.jpg" are both "b________.jpg" otherwise).
    private func fileFor(_ id: String, _ ext: String) -> String {
        if let file = files[id] { return file }
        var safe = [UInt16]()
        for c in id.utf16 {
            let ok = (c >= 0x30 && c <= 0x39) || (c >= 0x41 && c <= 0x5A) || (c >= 0x61 && c <= 0x7A) || c == 0x2E || c == 0x5F || c == 0x2D
            safe.append(ok ? c : 0x5F)
            if safe.count == MAX_NAME { break }
        }
        let base = "b_" + String(decoding: safe, as: UTF16.self)
        var file = "\(base).\(ext)"
        var n = 2
        while fileNames.contains(file) {
            file = "\(base)-\(n).\(ext)"
            n += 1
        }
        files[id] = file
        fileNames.insert(file)
        return file
    }

    private func finishBinary() {
        guard let b = binary else { return }
        binary = nil
        if b.id.isEmpty || b.data.isEmpty { return }
        let ext = b.type.contains("png") ? "png" : b.type.contains("gif") ? "gif" : "jpg"
        let file = fileFor(b.id, ext)
        // Unreadable images are skipped.
        if (try? sink.writeImageBase64(file, base64: String(decoding: b.data, as: UTF8.self))) != nil { images[b.id] = .file(file) }
    }
}

/// Stream either a plain .fb2 file or an .fb2 entry inside a zip.
func ingestFb2(_ ctx: IngestContext, _ zip: ZipArchive? = nil, _ entry: ZipEntry? = nil) throws -> Manifest {
    let w = BookWriter(ctx.sink)
    var handler: Fb2Handler?
    let h = Fb2Handler(w, ctx.sink) {
        guard let h = handler else { return }
        ctx.meta?(BookMeta(title: h.title.isEmpty ? nil : h.title, author: h.authors.isEmpty ? nil : h.authors.joined(separator: ", ")))
    }
    handler = h
    defer { handler = nil }
    // FB2 has no elements of raw text: its <style name="…"> holds text in a style of the book's own.
    let tok = MarkupTokenizer(h, rawText: [])
    // The encoding: a BOM, the XML declaration (checked against the bytes) or a guess.
    let decoder = MarkupDecoder()
    let feed: ([UInt8]) -> Void = { tok.feed(decoder.decode($0)) }

    if let zip, let entry {
        try zip.stream(
            entry, { feed($0) },
            between: { f in
                ctx.progress(f)
                try ctx.checkpoint()
                try w.check()
            })
    } else {
        let src = ctx.src
        var pos = 0
        while pos < src.size {
            let n = min(READ_SLICE, src.size - pos)
            feed(src.read(pos, n))
            pos += n
            ctx.progress(Double(pos) / Double(src.size))
            try ctx.checkpoint()
            try w.check()
        }
    }
    tok.feed(decoder.end())
    tok.end()
    if h.cutShort { throw BookError(CUT_SHORT) }
    try w.finish()
    try ctx.checkpoint()

    let images = h.images
    var cover: String?
    if !h.coverId.isEmpty && images[h.coverId] != nil { cover = h.coverId }
    // Notes that are linked to; other links (back to where a note was referenced) go to their place.
    var notes = [String: [Int]]()
    for key in h.linkKeys {
        if let n = h.notes[key] { notes[key] = n } else { h.targets.anchorAtId(key, w.totalBlocks) }
    }

    return Manifest(
        v: ENGINE_VERSION, format: .fb2, title: h.title.isEmpty ? ctx.fallbackTitle : h.title, author: h.authors.joined(separator: ", "),
        lang: bookLanguage(h.lang, w.textSample()), totalBlocks: w.totalBlocks, totalChars: w.totalChars, chunks: w.chunks, weights: w.weights,
        opens: w.opens, anchors: h.targets.anchors, anchorOffsets: h.targets.anchorOffsets, toc: h.toc.isEmpty ? w.headings : h.toc,
        images: images, cover: cover, notes: notes)
}

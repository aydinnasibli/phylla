import Foundation

// A chunk's blocks as HTML for the page. Each block element carries data-b
// and holds exactly the block's drawn text (drawn(): the indent and soft
// hyphens included), so offsets on the page are drawn offsets.
//
// A long paragraph is stored as several blocks (the first, then continuation
// blocks, `c`): they're drawn as one paragraph, a wrapper (data-w) holding
// each block as an inline part, so its lines run on where the blocks meet.

/// A picture ready to show: its file URL and pixel size.
public struct ImageInfo: Sendable, Equatable {
    public var uri: String
    public var width: Double
    public var height: Double

    public init(uri: String, width: Double, height: Double) {
        self.uri = uri
        self.width = width
        self.height = height
    }
}

/// Text as HTML, every character still one character in the page, so offsets
/// after it stay put: a NUL (which the HTML parser drops) becomes U+FFFD, a
/// carriage return (which it merges into a line feed after it) a space.
public func escapeHtml(_ s: String) -> String {
    var needs = false
    for c in s.utf8 where c == 0 || c == 0x26 || c == 0x3C || c == 0x3E || c == 0x22 || c == 0x0D {
        needs = true
        break
    }
    if !needs { return s }
    var out = ""
    out.reserveCapacity(s.utf8.count + 16)
    for ch in s.unicodeScalars {
        switch ch {
        case "\0": out += "\u{FFFD}"
        case "&": out += "&amp;"
        case "<": out += "&lt;"
        case ">": out += "&gt;"
        case "\"": out += "&quot;"
        case "\r": out += " "
        default: out.unicodeScalars.append(ch)
        }
    }
    return out
}

private func runHtml(_ r: Run) -> String {
    let text = escapeHtml(r.text)
    let bits = r.style
    let link = r.link
    var cls: [String] = []
    if bits & Style.bold != 0 { cls.append("b") }
    if bits & Style.italic != 0 { cls.append("i") }
    if bits & Style.mono != 0 { cls.append("mono") }
    if bits & Style.sup != 0 { cls.append("sup") }
    if bits & Style.sub != 0 { cls.append("sub") }
    if bits & Style.smallCaps != 0 { cls.append("sc") }
    if let link, !link.isEmpty { cls.append("a") }
    if cls.isEmpty { return text }
    let data = link.map { $0.isEmpty ? "" : " data-link=\"\(escapeHtml($0))\"" } ?? ""
    return "<span class=\"\(cls.joined(separator: " "))\"\(data)>\(text)</span>"
}

/// The class a block's look is styled by (see bookCss).
public func blockClass(_ b: Block) -> String {
    if b.k == .h { return "h\(min(6, max(1, b.l ?? 1)))" }
    return b.k.rawValue
}

/// Its classes: its look, and the alignment the book gives it.
private func classes(_ b: Block, _ continued: Bool) -> String {
    blockClass(b) + (continued ? " c" : "") + (b.a == .center ? " ac" : b.a == .right ? " ar" : "")
}

/// A footnote mark ("¹", "[12]", "*"): a superscript or a link, short and without spaces.
private func isNoteMark(_ r: Run) -> Bool {
    let t = r.text
    let n = t.utf16.count
    return (r.style & Style.sup != 0 || !(r.link ?? "").isEmpty) && n > 0 && n <= 8 && !t.utf16.contains(where: isJSSpace)
}

/// The last letter (or mark) of a text, with any accents on it: /[^\s\u00ad]\p{M}*$/u. Its UTF-16 start, or nil.
private func lastLetterStart(_ u: [UInt16]) -> Int? {
    var q = u.count
    while q > 0 && unitClass[Int(u[q - 1])] == 1 { q -= 1 }
    if q > 0 && !isJSSpace(u[q - 1]) && u[q - 1] != 0xAD {
        var p = q - 1
        if u[p] >= 0xDC00 && u[p] <= 0xDFFF && p > 0 && u[p - 1] >= 0xD800 && u[p - 1] <= 0xDBFF { p -= 1 }
        return p
    }
    return q < u.count ? q : nil
}

/// A block's drawn runs as HTML. A footnote mark never starts a line: the
/// space before it is drawn as one that doesn't break (U+00A0: one character
/// for one, so offsets stay as they are), and one straight after a word
/// ("word.[1]") is kept on the line with the word's last letter.
private func runsHtml(_ blk: Block, _ settings: ReaderSettings, _ lang: String?, _ hyphenation: Hyphenation?) -> String {
    let runs = drawn(blk, lookOf(blk, settings, lang), hyphenation).runs
    var out = ""
    var k = 0
    while k < runs.count {
        defer { k += 1 }
        let r = runs[k]
        let next = k + 1 < runs.count ? runs[k + 1] : nil
        let t = r.text
        guard let next, isNoteMark(next), !isNoteMark(r) else {
            out += runHtml(r)
            continue
        }
        if t.hasSuffix(" ") {
            out += runHtml(Run.make(t.jsSlice(0, -1) + "\u{00A0}", r.style, r.link))
            continue
        }
        let u = Array(t.utf16)
        guard let p = lastLetterStart(u) else {
            out += runHtml(r)
            continue
        }
        let head = String(decoding: u[0..<p], as: UTF16.self)
        let last = String(decoding: u[p...], as: UTF16.self)
        out += (head.isEmpty ? "" : runHtml(Run.make(head, r.style, r.link)))
            + "<span class=\"nw\">\(runHtml(Run.make(last, r.style, r.link)))\(runHtml(next))</span>"
        k += 1
    }
    return out
}

/// `+x.toFixed(digits)`: rounded, trailing zeros gone.
private func fixedNumber(_ x: Double, _ digits: Int) -> String {
    let s = String(format: "%.\(digits)f", x)
    return jsNumberString(Double(s) ?? x)
}

/// One block as HTML. `image`: its picture, for an image block (nil: none to show).
public func blockHtml(_ blk: Block, _ b: Int, _ settings: ReaderSettings, _ lang: String?, image: ImageInfo? = nil, hyphenation: Hyphenation?) -> String {
    switch blk.k {
    case .sp: return "<div data-b=\"\(b)\" class=\"sp\"></div>"
    case .hr: return "<div data-b=\"\(b)\" class=\"hr\"><i></i></div>"
    case .img:
        guard let image else { return "<div data-b=\"\(b)\" class=\"img\"></div>" }
        // Its own shape, never over twice its size, as wide as the column at most and as high as a page (--page-h).
        let shape = image.height > 0 ? image.width / image.height : 1
        let w = jsNumberString(image.width)
        let h = jsNumberString(image.height)
        return "<div data-b=\"\(b)\" class=\"img\"><img src=\"\(escapeHtml(image.uri))\" width=\"\(w)\" height=\"\(h)\" style=\"width:min(100%,\(jsNumberString(image.width * 2))px,calc(var(--page-h) * \(fixedNumber(shape, 5))));height:auto\" alt=\"\"></div>"
    default:
        let cls = classes(blk, blk.isContinuation)
        let tag = blk.k == .h ? String(cls.prefix(2)) : "p"
        return "<\(tag) data-b=\"\(b)\" class=\"\(cls)\">\(runsHtml(blk, settings, lang, hyphenation))</\(tag)>"
    }
}

/// A paragraph's blocks (the first, or a continuation going on from the chunk before, then continuations) as one paragraph.
private func paragraphHtml(_ blocks: ArraySlice<Block>, _ first: Int, _ settings: ReaderSettings, _ lang: String?, _ hyphenation: Hyphenation?) -> String {
    var parts = ""
    for (k, blk) in blocks.enumerated() { parts += "<p data-b=\"\(first + k)\">\(runsHtml(blk, settings, lang, hyphenation))</p>" }
    return "<div data-w class=\"\(classes(blocks.first!, blocks.first!.isContinuation))\">\(parts)</div>"
}

private func isText(_ b: Block) -> Bool { b.k == .p || b.k == .q || b.k == .v || b.k == .pre || b.k == .h }

/// A chunk's blocks (the first one is block `first`), with the pictures of its image blocks,
/// a paragraph (or a paragraph in parts) at a time. `piece` is called after each, for a caller
/// that gives way between them (and may throw to stop).
public func chunkHtml(
    _ blocks: [Block], _ first: Int, _ settings: ReaderSettings, _ lang: String?, images: [String: ImageInfo], hyphenation: Hyphenation?,
    between: (() throws -> Void)? = nil
) rethrows -> String {
    var out = ""
    var k = 0
    while k < blocks.count {
        let blk = blocks[k]
        var end = k + 1
        if isText(blk) { while end < blocks.count && blocks[end].isContinuation && blocks[end].k == blk.k { end += 1 } }
        // A paragraph in parts, or the rest of one from the chunk before (which the page may join to it).
        if end - k > 1 || (k == 0 && blk.isContinuation && isText(blk)) {
            out += paragraphHtml(blocks[k..<end], first + k, settings, lang, hyphenation)
        } else {
            out += blockHtml(blk, first + k, settings, lang, image: blk.s.flatMap { images[$0] }, hyphenation: hyphenation)
        }
        k = end
        try between?()
    }
    return out
}

/// Whether chunk `x` was cut where it was only for its size (chapters always start a chunk of their own).
private func cutForSize(_ chars: Int, _ blocks: Int) -> Bool {
    chars >= CHUNK_CHARS || blocks >= CHUNK_BLOCKS
}

/// Whether chunk `c` goes on from the chunk before on its last page rather
/// than starting a page of its own: where a chapter was cut into chunks only
/// for size, the chunks of each pair (its first and second, third and
/// fourth...) are laid out as one. `opens`: the chunks that start a chapter
/// (Manifest.opens); a book converted before the converter told them has its
/// chapters' starts told from size. `chars(x)` and `blocks(x)`: chunk x's size.
public func joinsBefore(_ c: Int, chars: (Int) -> Int, blocks: (Int) -> Int, opens: [Int]?) -> Bool {
    let chapters = opens.map(Set.init)
    func opensAt(_ x: Int) -> Bool { chapters.map { $0.contains(x) } ?? !cutForSize(chars(x - 1), blocks(x - 1)) }
    if c <= 0 || opensAt(c) { return false }
    // Where this run of chunks cut for size starts: the chapter's first chunk.
    var start = c - 1
    while start > 0 && !opensAt(start) { start -= 1 }
    return (c - start) % 2 == 1
}

import Foundation

// Turns (X)HTML from EPUB chapters into blocks. Of the book's own CSS only
// the basics are kept (Css.swift: italic, bold, small capitals, centred or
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

private let SKIP: Set<String> = ["head", "script", "style", "title", "noscript", "template", "desc", "metadata", "annotation", "annotation-xml"]
private let VOID: Set<String> = ["img", "br", "hr", "meta", "link", "input", "col", "area", "base", "wbr", "source", "image", "embed", "param", "track"]
private let BLOCK: Set<String> = [
    "p", "div", "section", "article", "aside", "header", "footer", "main", "nav", "figure", "figcaption",
    "blockquote", "pre", "h1", "h2", "h3", "h4", "h5", "h6", "ul", "ol", "li", "dl", "dt", "dd",
    "table", "thead", "tbody", "tfoot", "tr", "td", "th", "caption", "address", "center", "body", "html",
    "hgroup", "details", "summary", "fieldset", "legend", "form", "svg",
]
/// Table structure: never folded into a row (a nested table gets rows of its own).
private let TABLE_PARTS: Set<String> = ["table", "thead", "tbody", "tfoot", "tr", "td", "th"]
/// Start tags that end an open paragraph (HTML's rule).
private let CLOSES_P: Set<String> = [
    "address", "article", "aside", "blockquote", "center", "details", "dialog", "dir", "div", "dl", "fieldset", "figcaption",
    "figure", "footer", "header", "hgroup", "main", "menu", "nav", "ol", "p", "section", "summary", "ul", "h1", "h2", "h3",
    "h4", "h5", "h6", "pre", "listing", "form", "li", "dd", "dt", "table", "hr", "xmp",
]
/// Elements an implied end never reaches past (a paragraph outside a table cell stays open inside it).
private let SCOPE: Set<String> = ["table", "td", "th", "caption", "button", "object", "marquee", "applet", "template", "html"]
private let CELL_GAP = " · "
private let INLINE_STYLE: [String: Int] = [
    "b": Style.bold, "strong": Style.bold, "i": Style.italic, "em": Style.italic, "cite": Style.italic, "var": Style.italic, "dfn": Style.italic,
    "code": Style.mono, "tt": Style.mono, "kbd": Style.mono, "samp": Style.mono, "sup": Style.sup, "sub": Style.sub,
]

/// The element as style sheets see it when there are none.
private let UNSTYLED = StyledElement(name: "")

@inline(__always) func isHeadingName(_ n: String) -> Bool {
    let u = n.utf8
    guard u.count == 2 else { return false }
    let a = u.first!
    let b = u[u.index(after: u.startIndex)]
    return a == 0x68 && b >= 0x31 && b <= 0x36
}

private func headingLevel(_ n: String) -> Int { Int(n.utf8.last! - 0x30) }

/// `/\b(foot|end)?notes?\b|\bfn\b/i`: a class that says the element is a note.
func isNoteClass(_ s: String?) -> Bool {
    guard let s, !s.isEmpty else { return false }
    for w in asciiWords(s) {
        switch w.lowercased() {
        case "note", "notes", "footnote", "footnotes", "endnote", "endnotes", "fn": return true
        default: continue
        }
    }
    return false
}

/// Printed page numbers kept in the text (ebookmaker's, and the usual class names):
/// `/\b(x-ebookmaker-pageno|pageno|pagenum|page-?number|page-?break)\b/i`.
private func isPageClass(_ s: String) -> Bool {
    let lower = s.lowercased()
    let words = asciiWords(lower)
    for (i, w) in words.enumerated() {
        if w == "pageno" || w == "pagenum" || w == "pagenumber" || w == "pagebreak" { return true }
        if w == "page", i + 1 < words.count {
            let next = words[i + 1]
            // Joined by exactly one hyphen.
            if (next == "number" || next == "break") && lower.utf8.distance(from: w.endIndex, to: next.startIndex) == 1 && lower[w.endIndex] == "-" {
                return true
            }
        }
    }
    return false
}

/// `/\b(foot|end|rear)?notes?\b/` on an epub:type.
private func isNoteType(_ s: String) -> Bool {
    for w in asciiWords(s) {
        switch w {
        case "note", "notes", "footnote", "footnotes", "endnote", "endnotes", "rearnote", "rearnotes": return true
        default: continue
        }
    }
    return false
}

private let NUMBER_ROMAN: Set<UInt16> = Set("ivxlcdmIVXLCDM".utf16)

/// Text that already numbers its list item ("1. Wash", "(a)", "iv)"):
/// `/^\s*\(?(\d{1,4}|[a-zA-Z]|[ivxlcdmIVXLCDM]{1,6})[.)]\s/`.
private func ownNumber(_ t: String) -> Bool {
    let u = Array(t.utf16.prefix(64))
    var i = 0
    while i < u.count && isJSSpace(u[i]) { i += 1 }
    if i < u.count && u[i] == 0x28 { i += 1 }
    func endsAt(_ j: Int) -> Bool {
        j + 1 < u.count && (u[j] == 0x2E || u[j] == 0x29) && isJSSpace(u[j + 1])
    }
    var d = i
    while d < u.count && u[d] >= 0x30 && u[d] <= 0x39 { d += 1 }
    if d > i && d - i <= 4 && endsAt(d) { return true }
    if i < u.count && ((u[i] | 32) >= 0x61 && (u[i] | 32) <= 0x7A) && endsAt(i + 1) { return true }
    var r = i
    while r < u.count && NUMBER_ROMAN.contains(u[r]) { r += 1 }
    return r > i && r - i <= 6 && endsAt(r)
}

private let BULLETS: Set<UInt16> = Set("•·●▪◦‣∙*–—-".utf16)

/// Text that bullets its list item: `/^\s*[•·●▪◦‣∙*–—-]\s/`.
private func ownBullet(_ t: String) -> Bool {
    let u = Array(t.utf16.prefix(64))
    var i = 0
    while i < u.count && isJSSpace(u[i]) { i += 1 }
    return i + 1 < u.count && BULLETS.contains(u[i]) && isJSSpace(u[i + 1])
}

private final class LinkRef {
    let key: String
    var text = ""
    var mark: Bool
    init(key: String, mark: Bool) {
        self.key = key
        self.mark = mark
    }
}

private enum ElRole { case table, row, cell, soft }

private final class El {
    let name: String
    let prevStyle: Int
    let prevLink: String?
    let prevAlign: BlockAlign?
    let block: Bool
    /// An id someone links to; its end block is reported on close.
    let trackedId: String?
    /// Table structure, or soft for a block element folded into a table cell.
    let role: ElRole?
    /// A link: where to, and what it says (to tell a note's mark from a reference to a chapter).
    var ref: LinkRef?
    /// A printed page number: its text isn't the book's.
    var quiet = false

    init(name: String, prevStyle: Int, prevLink: String?, prevAlign: BlockAlign?, block: Bool, trackedId: String?, role: ElRole?) {
        self.name = name
        self.prevStyle = prevStyle
        self.prevLink = prevLink
        self.prevAlign = prevAlign
        self.block = block
        self.trackedId = trackedId
        self.role = role
    }
}

/// An open table. HTML lets rows and cells go unclosed, so they're closed implicitly.
private final class OpenTable {
    var row = false
    /// The open cell's element name (td or th).
    var cell: String?
    /// The cell has no text yet: a separator goes before its first text if the row has some.
    var fresh = false
}

private final class OpenList {
    let ordered: Bool
    /// The next item's number.
    var n: Int
    /// Counting down (<ol reversed>).
    let step: Int
    /// list-style-type: 'none', 'decimal', 'lower-alpha'...
    let type: String
    init(ordered: Bool, n: Int, step: Int, type: String) {
        self.ordered = ordered
        self.n = n
        self.step = step
        self.type = type
    }
}

public enum IdKind: Sendable {
    /// The element says it's a note (an aside, a footnote by its type, role or class).
    case note
    /// A heading or in one (a chapter's start, never a note).
    case place
}

public struct HtmlOptions {
    /// Map an image src to an image key, or nil to drop it.
    var image: (String) -> String?
    /// The page space (lines) the picture with this key takes, if known.
    var imageLines: ((String) -> Double?)?
    /// Every element id, with the block it's in (or starts) and, when it isn't
    /// at the block's start, its exact place (BookWriter.mark).
    var onId: ((String, Int, MarkedPlace?) -> Void)?
    /// Resolve an <a href> to a link target key, or nil for external links.
    var link: ((String) -> String?)?
    /// An element with an id starts; return true to get onIdEnd for it (a note someone links to).
    var onIdStart: ((String, Int, IdKind?) -> Bool)?
    /// A link ended; `mark`: it reads like a note's mark ("12", "[3]", "*", raised, or typed noteref).
    var onLinkEnd: ((String, Bool) -> Void)?
    var onIdEnd: ((String, Int) -> Void)?
    /// The style sheet a <link rel="stylesheet"> names, or nil.
    var stylesheet: ((String) -> StyleSheet?)?
    /// Make a style sheet of a <style> element's text.
    var parseStyle: ((String) -> StyleSheet)?

    init(
        image: @escaping (String) -> String?, imageLines: ((String) -> Double?)? = nil, onId: ((String, Int, MarkedPlace?) -> Void)? = nil,
        link: ((String) -> String?)? = nil, onIdStart: ((String, Int, IdKind?) -> Bool)? = nil, onLinkEnd: ((String, Bool) -> Void)? = nil,
        onIdEnd: ((String, Int) -> Void)? = nil, stylesheet: ((String) -> StyleSheet?)? = nil, parseStyle: ((String) -> StyleSheet)? = nil
    ) {
        self.image = image
        self.imageLines = imageLines
        self.onId = onId
        self.link = link
        self.onIdStart = onIdStart
        self.onLinkEnd = onLinkEnd
        self.onIdEnd = onIdEnd
        self.stylesheet = stylesheet
        self.parseStyle = parseStyle
    }

    /// Options that keep pictures under their src and nothing else (tests, simple uses).
    public static func plain() -> HtmlOptions { HtmlOptions(image: { $0 }) }
}

private func listMarker(_ n: Int, _ type: String) -> String {
    switch type {
    case "lower-alpha", "lower-latin", "upper-alpha", "upper-latin":
        var s = ""
        var k = max(1, n)
        while k > 0 {
            s = String(Character(Unicode.Scalar(UInt8(97 + ((k - 1) % 26))))) + s
            k = (k - 1) / 26
        }
        return type.hasPrefix("upper") ? s.uppercased() : s
    case "lower-roman", "upper-roman":
        if n < 1 || n > 3999 { return String(n) }
        var s = ""
        var k = n
        let table: [(Int, String)] = [(1000, "m"), (900, "cm"), (500, "d"), (400, "cd"), (100, "c"), (90, "xc"), (50, "l"), (40, "xl"), (10, "x"), (9, "ix"), (5, "v"), (4, "iv"), (1, "i")]
        for (v, r) in table {
            while k >= v {
                s += r
                k -= v
            }
        }
        return type == "upper-roman" ? s.uppercased() : s
    default:
        return String(n)
    }
}

private let TYPE_ATTR: [String: String] = ["1": "decimal", "a": "lower-alpha", "A": "upper-alpha", "i": "lower-roman", "I": "upper-roman"]

/// The old align="center" attribute.
private func alignAttr(_ a: String?) -> TextAlign? {
    guard let v = a?.jsTrimmed.lowercased() else { return nil }
    return v == "center" || v == "middle" ? .center : v == "right" ? .right : v == "left" || v == "justify" ? .left : nil
}

public final class HtmlToBlocks: MarkupHandler {
    private var stack: [El] = []
    /// The open elements as the style sheets see them, parallel to `stack`, and what they have.
    private var path: [StyledElement] = []
    private var styledFlags: [Bool] = []
    private var pathIndex = PathIndex()
    /// How many of each element are open: an end tag for one that isn't is dropped at once.
    private var openCount = [String: Int]()
    /// Stack positions of open paragraphs, list items, dt/dd, headings, lists and scope boundaries.
    private var ps: [Int] = []
    private var lis: [Int] = []
    private var dds: [Int] = []
    private var hs: [Int] = []
    private var listEls: [Int] = []
    private var scopes: [Int] = []
    private var skip = 0
    /// Inside an element hidden by the book's styles: its name and how deep in same-named ones.
    private var hidden: (name: String, depth: Int)?
    /// Inside printed page numbers: their text is dropped, their ids are places to link to.
    private var quiet = 0
    private var style = 0
    private var link: String?
    private var align: BlockAlign?
    private var headings: [Int] = []
    private var pre = 0
    private var quote = 0
    private var lists: [OpenList] = []
    private var tables: [OpenTable] = []
    /// A list item's number or bullet, written before its first text unless the text has its own.
    private var marker: (text: String, ordered: Bool)?
    /// The chapter's style sheets, in the order they apply.
    private var sheets: [StyleSheet] = []
    /// Text of the <style> element being read.
    private var styleText: String?
    private var styleTextLen = 0
    /// The link being read, if any.
    private var ref: LinkRef?

    private let w: BookWriter
    private let opts: HtmlOptions

    public init(_ w: BookWriter, _ opts: HtmlOptions) {
        self.w = w
        self.opts = opts
    }

    public func open(_ name: String, _ attrs: [String: String], _ selfClosing: Bool) {
        if let h = hidden {
            // (A self-closed one gets its close() call too.)
            if name == h.name && (selfClosing || !VOID.contains(name)) { hidden!.depth += 1 }
            return
        }
        // Style sheets live in the <head>, which is otherwise skipped.
        if name == "style" {
            styleText = ""
            styleTextLen = 0
        } else if name == "link", let href = attrs["href"], !href.isEmpty, asciiWords((attrs["rel"] ?? "").lowercased()).contains("stylesheet") {
            if let sheet = opts.stylesheet?(href), !sheet.isEmpty { sheets.append(sheet) }
        }
        // The body ends a head left open, as browsers end it: otherwise the whole chapter would be skipped with it.
        if name == "body" { skip = 0 }
        if skip > 0 {
            if SKIP.contains(name) { skip += 1 }
            return
        }
        if SKIP.contains(name) {
            skip += 1
            return
        }
        var table = tables.last
        // Inside a table cell, block elements (other than a nested table) are folded into the row.
        let soft = table?.cell != nil && BLOCK.contains(name) && !TABLE_PARTS.contains(name)
        impliedEnds(name)
        table = tables.last

        // (Only books with style sheets pay for matching them.)
        var styled = UNSTYLED
        var isStyled = false
        if !sheets.isEmpty {
            let cls = attrs["class"]
            let classes: [String] =
                cls == nil || cls!.isEmpty ? [] : !cls!.contains(" ") ? [cls!] : splitSpaces(cls!)
            styled = StyledElement(name: name, id: attrs["id"], classes: classes)
            isStyled = true
        }
        let inlineStyle = attrs["style"]
        let decl = !sheets.isEmpty || (inlineStyle?.isEmpty == false) ? styleOf(sheets, styled, path, inlineStyle, pathIndex) : Declarations.empty

        // Printed page numbers (EPUB 3 page breaks, ebookmaker's page numbers):
        // places to link to, never text or notes.
        let epubType = attrs["epub:type"] ?? ""
        let cls = attrs["class"] ?? ""
        let pageMark = epubType.contains("pagebreak") || attrs["role"] == "doc-pagebreak" || (!cls.isEmpty && isPageClass(cls))
        let idAttr = attrs["id"] ?? attrs["name"]
        let id = idAttr?.isEmpty == false ? idAttr : nil
        // A block element starts a new block: close any loose text first, so an
        // anchor on it points at this block, not the text before it.
        if id != nil && BLOCK.contains(name) && !soft && !(table != nil && (name == "td" || name == "th")) { w.endBlock() }
        let role = attrs["role"] ?? ""
        let noteType = isNoteType(epubType) || role.hasPrefix("doc-note") || role.hasPrefix("doc-footnote") || role.hasPrefix("doc-endnote")
        if let id { opts.onId?(id, w.blockIndex, w.mark()) }
        let kind: IdKind? = noteType || name == "aside" || isNoteClass(cls) ? .note : isHeadingName(name) || !headings.isEmpty ? .place : nil
        var tracked: String?
        if let id, !pageMark, quiet == 0, opts.onIdStart?(id, w.blockIndex, kind) == true { tracked = id }

        // Hidden by the book's styles. A hidden note is kept: it's how some books
        // keep notes out of the text for pop-ups.
        if (decl.hidden == true || attrs["hidden"] != nil) && tracked == nil && !noteType {
            // (A self-closed one too: its close() follows and must close it, not an open one of the same name.)
            if selfClosing || !VOID.contains(name) { hidden = (name, 1) }
            return
        }

        if name == "pagebreak" {
            // Mobipocket's <mbp:pagebreak/> separates chapters.
            w.chapterBreak()
            return
        }
        if name == "img" || name == "image" {
            let src = attrs["src"] ?? attrs["xlink:href"] ?? attrs["href"] ?? attrs["recindex"].map { "recindex:\($0)" }
            if let src, !src.isEmpty, let key = opts.image(src), !key.isEmpty { w.image(key, lines: opts.imageLines?(key)) }
            return
        }
        if name == "br" || name == "hr" {
            if table?.cell != nil {
                w.text(" ")
            } else if name == "br" {
                w.lineBreak()
            } else {
                w.separator()
            }
            return
        }
        if VOID.contains(name) {
            if let tracked { opts.onIdEnd?(tracked, w.blockIndex) }
            return
        }

        if let table, name == "td" || name == "th" {
            if let cell = table.cell { close(cell) }
            push(quieted(El(name: name, prevStyle: style, prevLink: link, prevAlign: align, block: false, trackedId: tracked, role: .cell), pageMark), styled, isStyled)
            table.cell = name
            table.fresh = true
            if name == "th" { style |= Style.bold }
            style = (style & ~decl.clearBits) | decl.setBits
            return
        }
        if let table, name == "tr" || name == "thead" || name == "tbody" || name == "tfoot" {
            if let cell = table.cell { close(cell) }
            if table.row { close("tr") }
        }
        if soft {
            push(quieted(El(name: name, prevStyle: style, prevLink: link, prevAlign: align, block: false, trackedId: tracked, role: .soft), pageMark), styled, isStyled)
            if isHeadingName(name) { style |= Style.bold }
            style = (style & ~decl.clearBits) | decl.setBits
            w.text(" ")
            return
        }

        let block = BLOCK.contains(name)
        let elRole: ElRole? = name == "table" ? .table : name == "tr" && table != nil ? .row : nil
        let el = quieted(El(name: name, prevStyle: style, prevLink: link, prevAlign: align, block: block, trackedId: tracked, role: elRole), pageMark)
        push(el, styled, isStyled)
        if elRole == .table {
            tables.append(OpenTable())
        } else if elRole == .row {
            table!.row = true
        }
        if name == "a", let href = attrs["href"], !href.isEmpty, let key = opts.link?(href), !key.isEmpty {
            link = key
            let r = LinkRef(key: key, mark: style & Style.sup != 0 || epubType.contains("noteref") || role == "doc-noteref")
            el.ref = r
            ref = r
        }
        style = ((style | (INLINE_STYLE[name] ?? 0)) & ~decl.clearBits) | decl.setBits
        if block {
            // Alignment is inherited by the blocks inside; left or justified undoes a centre.
            let own: TextAlign? = name == "center" ? .center : decl.align ?? alignAttr(attrs["align"])
            if let own { align = own == .left ? nil : own == .center ? .center : .right }
            w.endBlock()
            if isHeadingName(name) {
                headings.append(headingLevel(name))
            } else if name == "pre" {
                pre += 1
            } else if name == "blockquote" {
                quote += 1
            } else if name == "ul" || name == "ol" {
                lists.append(newList(name, attrs, decl))
            }
            applyKind()
            if name == "li" { startItem(attrs, decl) }
        }
    }

    public func close(_ name: String) {
        if let h = hidden {
            if name == h.name {
                hidden!.depth -= 1
                if hidden!.depth == 0 { hidden = nil }
            }
            return
        }
        if name == "style", let text = styleText {
            if text.hasNonSpace, let parse = opts.parseStyle {
                let sheet = parse(text)
                if !sheet.isEmpty { sheets.append(sheet) }
            }
            styleText = nil
        }
        if skip > 0 {
            if SKIP.contains(name) { skip -= 1 }
            return
        }
        if VOID.contains(name) { return }
        // Any heading's end tag ends the open heading (<h2>…</h1>).
        if isHeadingName(name) && (openCount[name] ?? 0) == 0 {
            if let h = hs.last, h > top(scopes) { popTo(h) }
            return
        }
        // Tolerate unbalanced markup: close up to the nearest matching element, if any is open.
        if (openCount[name] ?? 0) == 0 {
            // A </p> with no paragraph open still ends one (HTML makes it an empty paragraph).
            if name == "p" { w.endBlock() }
            return
        }
        var i = stack.count - 1
        while i >= 0 && stack[i].name != name { i -= 1 }
        if i >= 0 { popTo(i) }
    }

    public func text(_ t: String) {
        if skip > 0 || hidden != nil || quiet > 0 { return }
        let table = tables.last
        var nonSpace: Bool?
        func hasText() -> Bool {
            if nonSpace == nil { nonSpace = t.hasNonSpace }
            return nonSpace!
        }
        if let table, table.fresh, table.cell != nil, hasText() {
            table.fresh = false
            if w.inBlock { w.text(CELL_GAP) }
        }
        if let m = marker, hasText() {
            marker = nil
            if !(m.ordered ? ownNumber(t) : ownBullet(t)) { w.text(m.text) }
        }
        if let ref {
            if ref.text.utf16.count < 16 { ref.text += t }
            if style & Style.sup != 0 && hasText() { ref.mark = true }
        }
        w.text(t, style, link)
    }

    public func raw(_ t: String) {
        if styleText != nil && styleTextLen < 512 * 1024 {
            styleText! += t
            styleTextLen += t.utf16.count
        }
    }

    /// Close everything at the end of a chapter.
    public func finish() {
        w.endBlock()
        stack = []
        path = []
        styledFlags = []
        pathIndex = PathIndex()
        openCount = [:]
        ps = []
        lis = []
        dds = []
        hs = []
        listEls = []
        scopes = []
        style = 0
        link = nil
        align = nil
        headings = []
        pre = 0
        quote = 0
        lists = []
        tables = []
        skip = 0
        hidden = nil
        quiet = 0
        marker = nil
        styleText = nil
        ref = nil
        w.setKind(.p)
        w.setAlign(nil)
    }

    private func top(_ list: [Int]) -> Int { list.last ?? -1 }

    /// HTML's implied end tags for a start tag `name`.
    private func impliedEnds(_ name: String) {
        let scope = top(scopes)
        if name == "li" {
            let li = top(lis)
            if li > scope && li > top(listEls) { popTo(li) }
        } else if name == "dt" || name == "dd" {
            let dd = top(dds)
            if dd > scope { popTo(dd) }
        }
        if CLOSES_P.contains(name) {
            let p = top(ps)
            if p > top(scopes) { popTo(p) }
        }
        // A heading can't hold another: <h2><h3> ends the h2.
        if isHeadingName(name), let last = stack.last, isHeadingName(last.name) { popTo(stack.count - 1) }
    }

    /// `el`, marked as printed page numbers if it is.
    private func quieted(_ el: El, _ pageMark: Bool) -> El {
        if pageMark {
            el.quiet = true
            quiet += 1
        }
        return el
    }

    private func push(_ el: El, _ styled: StyledElement, _ isStyled: Bool) {
        let at = stack.count
        stack.append(el)
        path.append(styled)
        styledFlags.append(isStyled)
        if isStyled { pathIndex.add(styled, 1) }
        let n = el.name
        openCount[n, default: 0] += 1
        if n == "p" {
            ps.append(at)
        } else if n == "li" {
            lis.append(at)
        } else if n == "dt" || n == "dd" {
            dds.append(at)
        } else if isHeadingName(n) {
            hs.append(at)
        } else if n == "ul" || n == "ol" {
            listEls.append(at)
        }
        if SCOPE.contains(n) { scopes.append(at) }
    }

    /// Close the element at stack position `i` and everything opened inside it.
    private func popTo(_ i: Int) {
        while stack.count > i {
            let el = stack.removeLast()
            let styled = path.removeLast()
            if styledFlags.removeLast() { pathIndex.add(styled, -1) }
            let n = el.name
            openCount[n] = (openCount[n] ?? 1) - 1
            let at = stack.count
            if n == "p" {
                dropTop(&ps, at)
            } else if n == "li" {
                dropTop(&lis, at)
            } else if n == "dt" || n == "dd" {
                dropTop(&dds, at)
            } else if isHeadingName(n) {
                dropTop(&hs, at)
            } else if n == "ul" || n == "ol" {
                dropTop(&listEls, at)
            }
            if SCOPE.contains(n) { dropTop(&scopes, at) }
            style = el.prevStyle
            link = el.prevLink
            align = el.prevAlign
            if let role = el.role {
                // Inner tables are popped first, so the top table is the one this element belongs to.
                let table = tables.last
                if role == .table {
                    tables.removeLast()
                } else if role == .soft {
                    w.text(" ")
                } else if let table, role == .cell {
                    table.cell = nil
                } else if let table, role == .row {
                    table.row = false
                }
            }
            if el.block {
                w.endBlock()
                if isHeadingName(n) {
                    headings.removeLast()
                } else if n == "pre" {
                    pre -= 1
                } else if n == "blockquote" {
                    quote -= 1
                } else if n == "ul" || n == "ol" {
                    lists.removeLast()
                } else if n == "li" {
                    marker = nil
                }
                applyKind()
            }
            if let tracked = el.trackedId { opts.onIdEnd?(tracked, w.blockIndex) }
            if el.quiet { quiet -= 1 }
            if let r = el.ref {
                let t = r.text.jsTrimmed
                let len = t.utf16.count
                opts.onLinkEnd?(r.key, r.mark || (len > 0 && len <= 5))
                ref = nil
            }
        }
    }

    private func dropTop(_ list: inout [Int], _ at: Int) {
        if list.last == at { list.removeLast() }
    }

    private func newList(_ name: String, _ attrs: [String: String], _ decl: Declarations) -> OpenList {
        let reversed = attrs["reversed"] != nil
        let start = jsParseInt(attrs["start"])
        let type = decl.list ?? (name == "ol" ? (TYPE_ATTR[attrs["type"] ?? ""] ?? "decimal") : "disc")
        return OpenList(ordered: name == "ol", n: start ?? 1, step: reversed && start != nil ? -1 : 1, type: type)
    }

    private func startItem(_ attrs: [String: String], _ decl: Declarations) {
        guard let list = lists.last else { return }
        if let value = jsParseInt(attrs["value"]) { list.n = value }
        let type = decl.list ?? list.type
        let ordered = list.ordered && type != "disc" && type != "circle" && type != "square"
        if type != "none" { marker = (ordered ? "\(listMarker(list.n, type)). " : "• ", ordered) }
        if list.ordered { list.n += list.step }
    }

    private func applyKind() {
        var kind: BlockKind = .p
        var level = 0
        if pre > 0 {
            kind = .pre
        } else if let h = headings.last {
            kind = .h
            level = h
        } else if quote > 0 {
            kind = .q
        }
        w.setKind(kind, level)
        w.setAlign(align)
    }
}

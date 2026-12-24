import Foundation

// How each kind of block looks. Measuring and drawing use exactly these
// values (the page's CSS is made from them), so a measured page is the page
// you see.

public enum LookAlign: String, Sendable, Equatable {
    case left, right, center, justify
}

public struct Look: Sendable, Equatable {
    public var fontSize: Double
    public var lineHeight: Double
    /// Font id and weight.
    public var font: String
    public var weight: Weight
    public var bold: Bool
    public var letterSpacing: Double
    public var textAlign: LookAlign
    public var marginTop: Double
    public var marginBottom: Double
    public var paddingLeft: Double
    /// Text prepended to the block (first-line indent).
    public var prefix: String
    /// Hyphenate: the book's language code, or "" to guess from the text. nil = off.
    public var hyph: String?

    public init(
        fontSize: Double, lineHeight: Double, font: String, weight: Weight, bold: Bool, letterSpacing: Double, textAlign: LookAlign,
        marginTop: Double, marginBottom: Double, paddingLeft: Double, prefix: String, hyph: String?
    ) {
        self.fontSize = fontSize
        self.lineHeight = lineHeight
        self.font = font
        self.weight = weight
        self.bold = bold
        self.letterSpacing = letterSpacing
        self.textAlign = textAlign
        self.marginTop = marginTop
        self.marginBottom = marginBottom
        self.paddingLeft = paddingLeft
        self.prefix = prefix
        self.hyph = hyph
    }
}

public let MONO_FONT = "Menlo"
/// An em space and an en space, as the other apps draw it.
private let INDENT = "\u{2003}\u{2002}"

public func lineHeightOf(_ s: ReaderSettings) -> Double {
    jsRound(s.fontSize * s.lineSpacing)
}

/// Everything that changes where lines break; part of the page cache key.
public func layoutKeyOf(_ s: ReaderSettings) -> String {
    [
        jsNumberString(s.fontSize), jsNumberString(s.lineSpacing), jsNumberString(s.letterSpacing), jsNumberString(s.paraSpacing), s.font,
        s.weight.rawValue, s.align.rawValue, String(s.indent), String(s.hyphenate),
    ].joined(separator: "|")
}

/// `lang` is the book's language (from its metadata), used for hyphenation.
/// A block the book centres or sets right is drawn so, without an indent.
public func lookOf(_ b: Block, _ s: ReaderSettings, _ lang: String? = nil) -> Look {
    var look = kindLook(b, s, lang)
    guard let a = b.a else { return look }
    look.textAlign = a == .center ? .center : .right
    look.prefix = ""
    return look
}

private func kindLook(_ b: Block, _ s: ReaderSettings, _ lang: String?) -> Look {
    let fs = s.fontSize
    let lh = lineHeightOf(s)
    let gap = jsRound(lh * s.paraSpacing)
    let cont = b.isContinuation
    var body = Look(
        fontSize: fs, lineHeight: lh, font: s.font, weight: s.weight, bold: false, letterSpacing: s.letterSpacing,
        textAlign: s.align == .justify ? .justify : .left, marginTop: cont ? 0 : gap, marginBottom: 0, paddingLeft: 0,
        prefix: s.indent && !cont ? INDENT : "",
        hyph: s.hyphenate && (b.k == .p || b.k == .q || b.k == .v) ? (lang ?? "") : nil)
    switch b.k {
    case .h:
        let level = b.l ?? 1
        let scale = level == 1 ? 1.45 : level == 2 ? 1.3 : level == 3 ? 1.15 : 1.05
        let size = jsRound(fs * scale)
        body.fontSize = size
        body.lineHeight = jsRound(size * 1.3)
        body.bold = true
        body.textAlign = .center
        body.marginTop = cont ? 0 : jsRound(lh * (level <= 2 ? 1.5 : 1))
        body.marginBottom = jsRound(lh * 0.6)
        body.prefix = ""
    case .q:
        body.fontSize = jsRound(fs * 0.94)
        body.paddingLeft = jsRound(fs * 1.5)
        body.marginTop = cont ? 0 : max(gap, jsRound(lh * 0.3))
        body.prefix = ""
    case .v:
        body.textAlign = .left
        body.paddingLeft = jsRound(fs * 1.5)
        body.marginTop = 0
        body.prefix = ""
    case .pre:
        let size = jsRound(fs * 0.82)
        body.fontSize = size
        body.lineHeight = jsRound(size * 1.35)
        body.textAlign = .left
        body.letterSpacing = 0
        body.prefix = ""
    default:
        break
    }
    return body
}

/// A block as drawn: indent prefix first, then the text with soft hyphens
/// inserted when hyphenating. Positions in the book (block text offsets) and
/// on screen (drawn offsets) are converted with toDrawn()/toBlock(). All
/// offsets are UTF-16 code units.
public struct Drawn: Sendable, Equatable {
    public var runs: [Run]
    public var text: String
    public var prefix: Int
    /// Block offsets with a soft hyphen inserted before them, ascending.
    public var hyphens: [Int]
}

/// `hyphenation`: the patterns (nil: never hyphenate).
public func drawn(_ b: Block, _ look: Look, _ hyphenation: Hyphenation?) -> Drawn {
    var runs = b.r ?? []
    var hyphens: [Int] = []
    if let hyph = look.hyph, !runs.isEmpty, let hyphenation {
        let text = runs.map(\.text).joined()
        if let lang = pickLanguage(hyph.isEmpty ? nil : hyph, text) { hyphens = hyphenation.points(text, lang) }
        if !hyphens.isEmpty { runs = insertSoftHyphens(runs, hyphens) }
    }
    if !look.prefix.isEmpty { runs.insert(Run(look.prefix), at: 0) }
    let text = runs.map(\.text).joined()
    return Drawn(runs: runs, text: text, prefix: look.prefix.utf16.count, hyphens: hyphens)
}

private func insertSoftHyphens(_ runs: [Run], _ points: [Int]) -> [Run] {
    var out: [Run] = []
    var pos = 0
    var k = 0
    for r in runs {
        let t = Array(r.text.utf16)
        var piece = [UInt16]()
        piece.reserveCapacity(t.count + 4)
        var from = 0
        while k < points.count && points[k] < pos + t.count {
            let at = points[k] - pos
            if at > from { piece.append(contentsOf: t[from..<at]) }
            piece.append(0xAD)
            from = max(from, at)
            k += 1
        }
        if from < t.count { piece.append(contentsOf: t[from...]) }
        out.append(Run.make(String(decoding: piece, as: UTF16.self), r.style, r.link))
        pos += t.count
    }
    return out
}

/// Book offset -> drawn offset.
public func toDrawn(_ d: Drawn, _ o: Int) -> Int {
    // Hyphens before or at `o`: the first index whose point is past it.
    var lo = 0
    var hi = d.hyphens.count
    while lo < hi {
        let mid = (lo + hi) / 2
        if d.hyphens[mid] <= o { lo = mid + 1 } else { hi = mid }
    }
    return d.prefix + o + lo
}

/// Drawn offset -> book offset.
public func toBlock(_ d: Drawn, _ i: Int) -> Int {
    let k = i - d.prefix
    if k <= 0 { return 0 }
    // Hyphen n sits at drawn (unprefixed) offset hyphens[n] + n.
    var n = 0
    while n < d.hyphens.count && d.hyphens[n] + n < k { n += 1 }
    return k - n
}

public func drawnRuns(_ b: Block, _ look: Look, _ hyphenation: Hyphenation?) -> [Run] { drawn(b, look, hyphenation).runs }

public func drawnText(_ b: Block, _ look: Look, _ hyphenation: Hyphenation?) -> String { drawn(b, look, hyphenation).text }

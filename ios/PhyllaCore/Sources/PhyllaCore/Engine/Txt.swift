import Foundation

// Plain text: detect the encoding and how paragraphs are laid out, then stream
// the file line by line. Lines of any length are fine; a 100 MB file with no
// line breaks at all is fed to the writer in slices, never as one string.
//
// Layouts met in the wild: one paragraph per line; paragraphs separated by
// blank lines; paragraphs starting with an indented line; and any of these
// hard-wrapped at a fixed width (Project Gutenberg wraps at about 70), where a
// paragraph ends at a blank line, an indented line, or a short line ending a
// sentence. Verse keeps its line breaks.
//
// The TypeScript matched lines with regular expressions; these are the same
// patterns written out by hand, since a book has millions of lines. Each
// keeps the pattern it stands for in its comment.

private let HEADING_WORDS: [String] = [
    "chapter", "part", "book", "volume", "letter", "prologue", "epilogue", "introduction", "preface", "foreword", "afterword", "appendix",
    "contents", "глава", "часть", "книга", "пролог", "эпилог", "предисловие", "послесловие", "введение", "fəsil", "hissə", "bolum", "kisim",
    "kitap", "onsoz", "giris", "sonsoz", "icindekiler", "kapitel", "teil", "chapitre", "partie", "capitulo", "parte", "capitolo", "rozdział",
    "розділ", "частина",
].map { $0 }
private let HEADING_UNITS: [[UInt16]] = HEADING_WORDS.map { Array($0.utf16) }
private let TR_TENS: [[UInt16]] = ["on", "yirmi", "otuz", "kirk", "elli", "altmis", "yetmis", "seksen", "doksan", "yuz"].map { Array($0.utf16) }
private let TR_ORDINALS: [[UInt16]] = [
    "birinci", "ikinci", "ucuncu", "dorduncu", "besinci", "altinci", "yedinci", "sekizinci", "dokuzuncu", "onuncu", "yirminci", "otuzuncu",
    "kirkinci", "ellinci", "altmisinci", "yetmisinci", "sekseninci", "doksaninci", "yuzuncu", "son",
].map { Array($0.utf16) }
private let TR_KINDS: [String] = ["bolum", "kisim", "kitap", "perde"]
private let TR_KIND_UNITS: [[UInt16]] = TR_KINDS.map { Array($0.utf16) }
private let LONG_LINE = 64 * 1024

private let U_SPACE: UInt16 = 32
private let ELLIPSIS: UInt16 = 0x2026
private let EM_DASH: UInt16 = 0x2014
private let EN_DASH: UInt16 = 0x2013

@inline(__always) private func isDigitU(_ c: UInt16) -> Bool { c >= 0x30 && c <= 0x39 }
@inline(__always) private func isLowerRoman(_ c: UInt16) -> Bool {
    c == 0x69 || c == 0x76 || c == 0x78 || c == 0x6C || c == 0x63 || c == 0x64 || c == 0x6D
}
@inline(__always) private func isUpperRoman(_ c: UInt16) -> Bool {
    c == 0x49 || c == 0x56 || c == 0x58 || c == 0x4C || c == 0x43 || c == 0x44 || c == 0x4D
}

private func startsIndented(_ s: [UInt16]) -> Bool {
    guard let c = s.first else { return false }
    return c == 32 || c == 9 || c == 0x3000
}

@inline(__always) private func startsWith(_ s: [UInt16], _ p: [UInt16], at i: Int) -> Bool {
    if i + p.count > s.count { return false }
    for k in 0..<p.count where s[i + k] != p[k] { return false }
    return true
}

/// `(?=$|[\s.:,!?…-])`, with digits too when `digits`.
private func headingWordEnds(_ s: [UInt16], _ i: Int, digits: Bool) -> Bool {
    if i >= s.count { return true }
    let c = s[i]
    return isJSSpace(c) || c == 0x2E || c == 0x3A || c == 0x2C || c == 0x21 || c == 0x3F || c == ELLIPSIS || c == 0x2D || (digits && isDigitU(c))
}

/// `^(\d{1,3}|[ivxlcdm]{1,7})\.?\s*(bolum|kisim|kitap|perde)(?=$|[\s.:,!?…-])`
private func trNumbered(_ f: [UInt16]) -> (length: Int, kind: String)? {
    var i = 0
    if i < f.count && isDigitU(f[i]) {
        while i < f.count && isDigitU(f[i]) { i += 1 }
        if i > 3 { return nil }
    } else {
        while i < f.count && isLowerRoman(f[i]) { i += 1 }
        if i == 0 || i > 7 { return nil }
    }
    if i < f.count && f[i] == 0x2E { i += 1 }
    while i < f.count && isJSSpace(f[i]) { i += 1 }
    for (k, kind) in TR_KIND_UNITS.enumerated() where startsWith(f, kind, at: i) && headingWordEnds(f, i + kind.count, digits: false) {
        return (i + kind.count, TR_KINDS[k])
    }
    return nil
}

/// `^((on|yirmi|…|yuz)\s+)?(birinci|…|son)\s+(bolum|kisim|kitap|perde)(?=$|[\s.:,!?…-])`
private func trOrdinal(_ f: [UInt16]) -> (length: Int, kind: String)? {
    func from(_ start: Int) -> (Int, String)? {
        for o in TR_ORDINALS where startsWith(f, o, at: start) {
            var i = start + o.count
            let s0 = i
            while i < f.count && isJSSpace(f[i]) { i += 1 }
            if i == s0 { continue }
            for (k, kind) in TR_KIND_UNITS.enumerated() where startsWith(f, kind, at: i) && headingWordEnds(f, i + kind.count, digits: false) {
                return (i + kind.count, TR_KINDS[k])
            }
        }
        return nil
    }
    for t in TR_TENS where startsWith(f, t, at: 0) {
        var i = t.count
        while i < f.count && isJSSpace(f[i]) { i += 1 }
        if i > t.count, let m = from(i) { return m }
    }
    return from(0)
}

/// The heading word or ordinal a line starts with ("Chapter", "Birinci Bölüm",
/// "6. BÖLÜM"), matched folded: capitals, accents and the Turkish dotted and
/// dotless i make no difference. Its length in the line (folding keeps the
/// length, and the longest heading word or ordinal fits in the first 32
/// characters) and its kind ('chapter', 'part', 'bolum'...); nil if none.
private func headingStart(_ t: [UInt16]) -> (length: Int, kind: String)? {
    let start = Array(t.prefix(32))
    var f: [UInt16]
    if start.allSatisfy({ $0 < 0x80 }) {
        f = start
        for i in f.indices where f[i] >= 65 && f[i] <= 90 { f[i] += 32 }
    } else {
        f = foldUnits(start)
    }
    if let tr = trOrdinal(f) { return tr }
    if let n = trNumbered(f) { return n }
    for (k, w) in HEADING_UNITS.enumerated() where startsWith(f, w, at: 0) && headingWordEnds(f, w.count, digits: true) {
        return (w.count, HEADING_WORDS[k])
    }
    return nil
}

/// `^[IVXLCDM]{1,8}\.?$`
private func isRomanLine(_ t: [UInt16]) -> Bool {
    var i = 0
    while i < t.count && isUpperRoman(t[i]) { i += 1 }
    if i == 0 || i > 8 { return false }
    if i < t.count && t[i] == 0x2E { i += 1 }
    return i == t.count
}

@inline(__always) private func isDashOrStop(_ c: UInt16) -> Bool {
    c == 0x2E || c == 0x3A || c == EM_DASH || c == EN_DASH || c == 0x2D
}

/// `^[\s.:—–-]*(\d+|[IVXLCDM]+)(?=$|[\s.:,—–-])` (any case)
private func numberedRest(_ r: [UInt16]) -> Bool {
    var i = 0
    while i < r.count && (isJSSpace(r[i]) || isDashOrStop(r[i])) { i += 1 }
    let s = i
    if i < r.count && isDigitU(r[i]) {
        while i < r.count && isDigitU(r[i]) { i += 1 }
    } else {
        while i < r.count && (isUpperRoman(r[i]) || isLowerRoman(r[i])) { i += 1 }
    }
    if i == s { return false }
    if i == r.count { return true }
    let c = r[i]
    return isJSSpace(c) || isDashOrStop(c) || c == 0x2C
}

@inline(__always) private func isTitleLetter(_ c: UInt16) -> Bool {
    (c >= 65 && c <= 90) || (c >= 97 && c <= 122) || (c >= 0xC0 && c <= 0x24F) || (c >= 0x400 && c <= 0x4FF)
}

/// `^\s*[A-Za-zÀ-ɏЀ-ӿ]{1,12}\s*[—–:.]\s*\S`
private func ordinalTitle(_ r: [UInt16]) -> Bool {
    var i = 0
    while i < r.count && isJSSpace(r[i]) { i += 1 }
    let s = i
    while i < r.count && isTitleLetter(r[i]) { i += 1 }
    if i == s || i - s > 12 { return false }
    while i < r.count && isJSSpace(r[i]) { i += 1 }
    guard i < r.count, r[i] == EM_DASH || r[i] == EN_DASH || r[i] == 0x3A || r[i] == 0x2E else { return false }
    i += 1
    while i < r.count && isJSSpace(r[i]) { i += 1 }
    return i < r.count
}

/// `t.split(/\s+/).length`
private func splitCount(_ t: [UInt16]) -> Int {
    var n = 1
    var i = 0
    while i < t.count {
        if isJSSpace(t[i]) {
            n += 1
            while i < t.count && isJSSpace(t[i]) { i += 1 }
        } else {
            i += 1
        }
    }
    return n
}

/// A chapter heading: "Prologue", "Chapter 12", "Part II: The Return",
/// "Глава первая", "Birinci Bölüm", "6. BÖLÜM", "ÖNSÖZ". Not a sentence that
/// happens to start with such a word ("Part of me wanted to stay.").
public func isHeadingLine(_ line: String) -> Bool {
    isHeadingUnits(Array(line.utf16))
}

private func isHeadingUnits(_ t: [UInt16]) -> Bool {
    // (Most lines are rejected at once: too long, or starting in lower case.)
    guard let c = t.first else { return false }
    if t.count > 80 || (c >= 97 && c <= 122) { return false }
    if isRomanLine(t) { return true }
    // The end of something in brackets ("Chapter I.]" closing a caption).
    let last = t[t.count - 1]
    if (last == 0x5D || last == 0x29) && !t.contains(where: { $0 == 0x5B || $0 == 0x28 }) { return false }
    guard let m = headingStart(t) else { return false }
    let rest = Array(t[min(m.length, t.count)...])
    if rest.allSatisfy({ isJSSpace($0) || isDashOrStop($0) || $0 == ELLIPSIS }) { return true }
    if numberedRest(rest) { return true }
    // A word naming which one, then its title: "BOOK FOURTH—SUCCOR FROM BELOW…", "Chapter One: The Start".
    if ordinalTitle(rest) { return true }
    return splitCount(t) <= 5 && !(last == 0x2E || last == 0x21 || last == 0x3F || last == 0x2C || last == 0x3B || last == 0x3A)
}

/// What a heading line is a heading of, folded ('chapter', 'part', 'bolum'...; 'roman' for "XII").
private func headingKind(_ t: [UInt16]) -> String {
    if isRomanLine(t) { return "roman" }
    return headingStart(t)?.kind ?? ""
}

private let TR_LOWER: Set<UInt16> = Set("abcdefghijklmnopqrstuvwxyzçğıöşü".utf16)

@inline(__always) private func isWordUnit(_ c: UInt16) -> Bool {
    (c >= 0x30 && c <= 0x39) || (c >= 65 && c <= 90) || (c >= 97 && c <= 122) || c == 0x5F
}

/// `/\b[a-zçğıöşü]{3,}/`
private func hasLowerWord(_ s: ArraySlice<UInt16>) -> Bool {
    let a = Array(s)
    var i = 0
    while i < a.count {
        let boundary = (i > 0 && isWordUnit(a[i - 1])) != isWordUnit(a[i])
        if boundary && i + 2 < a.count && TR_LOWER.contains(a[i]) && TR_LOWER.contains(a[i + 1]) && TR_LOWER.contains(a[i + 2]) { return true }
        i += 1
    }
    return false
}

/// A heading line wrapped onto a second: "CHAPTER 56. Of the Less Erroneous
/// Pictures of Whales, and the True" + "Pictures of Whaling Scenes." Its
/// number or keyword is soon followed by punctuation, with no lower-case word
/// before it (not "Part 2 of the agreement says…").
private func wrapsAsHeading(_ first: [UInt16], _ second: [UInt16]) -> Bool {
    let t = first + [U_SPACE] + second
    if t.count > 160 { return false }
    guard let m = headingStart(t) else { return false }
    let rest = t[m.length...]
    guard let pi = rest.firstIndex(where: { $0 == 0x2E || $0 == 0x3A || $0 == EM_DASH || $0 == EN_DASH || $0 == 0x2D }) else { return false }
    let p = pi - rest.startIndex
    return p <= 12 && !hasLowerWord(rest[rest.startIndex..<pi])
}

/// How paragraphs are laid out in a file.
public struct TxtLayout: Equatable, Sendable {
    /// The width lines are hard-wrapped at; 0 if they aren't (a line is a paragraph, or verse).
    public var wrap = 0
    /// Blank lines separate the paragraphs.
    public var blank = false
    /// A paragraph starts with an indented line.
    public var indent = false
    /// Lines grouped between blank lines are verse: their breaks stay.
    public var verse = false

    public init(wrap: Int = 0, blank: Bool = false, indent: Bool = false, verse: Bool = false) {
        self.wrap = wrap
        self.blank = blank
        self.indent = indent
        self.verse = verse
    }
}

@inline(__always) private func isSpaceU(_ c: UInt16) -> Bool {
    c == 32 || c == 9 || c == 0xA0 || c == 0x3000 || (c >= 10 && c <= 13)
}

private func firstWord(_ t: [UInt16]) -> Int {
    var i = 0
    while i < t.count && !isSpaceU(t[i]) { i += 1 }
    return i
}

private let CLOSERS: Set<UInt16> = Set("\"'”’»)]_*".utf16)
private let ENDERS: Set<UInt16> = Set(".!?…:".utf16)

/// Ends a sentence: . ! ? … or : (before a list), maybe inside closing quotes or brackets.
private func endsSentence(_ t: [UInt16]) -> Bool {
    var i = t.count - 1
    if i < 0 { return false }
    while i > 0 && CLOSERS.contains(t[i]) { i -= 1 }
    return ENDERS.contains(t[i])
}

/// The line's first letter is a capital.
private func upperStart(_ t: [UInt16]) -> Bool {
    for c in t.prefix(4) {
        guard let s = Unicode.Scalar(UInt32(c)) else { continue }
        let ch = String(s)
        let lower = ch.lowercased()
        if lower != ch.uppercased() { return ch != lower }
    }
    return false
}

/// A line's length as laid out in the file: its indentation counts, trailing spaces don't.
private func visualLength(_ raw: [UInt16]) -> Int {
    var n = raw.count
    while n > 0 && isSpaceU(raw[n - 1]) { n -= 1 }
    return n
}

/// JavaScript `trim()` on units.
private func trimUnits(_ u: [UInt16]) -> [UInt16] {
    var a = 0
    var b = u.count
    while a < b && isJSSpace(u[a]) { a += 1 }
    while b > a && isJSSpace(u[b - 1]) { b -= 1 }
    return a == 0 && b == u.count ? u : Array(u[a..<b])
}

private struct LinePair {
    var len: Int
    var fw: Int
    var end: Bool
}

/// The layout of a file, from samples of its lines (each array is a run of
/// consecutive lines). Hard wrapping shows as most lines being nearly as long
/// as the longest, with the next line's first word never fitting on a line
/// (verse lines can be just as even, but the next word often would fit).
public func detectLayout(_ samples: [[String]]) -> TxtLayout {
    var blank = 0
    var indented = 0
    var lens = [Int]()
    // Consecutive non-empty lines: the first one's length and the second one's first word.
    var pairs = [LinePair]()
    // Lines after the first in groups between blank lines: starting with a capital, ending a sentence.
    var follow = 0
    var followUpper = 0
    var groupEnds = 0
    for lines in samples {
        var prev: [UInt16]?
        var prevLen = 0
        for line in lines {
            let raw = Array(line.utf16)
            let t = trimUnits(raw)
            if t.isEmpty {
                blank += 1
                prev = nil
                continue
            }
            let len = visualLength(raw)
            lens.append(len)
            if startsIndented(raw) { indented += 1 }
            if let p = prev {
                let end = endsSentence(p)
                pairs.append(LinePair(len: prevLen, fw: firstWord(t), end: end))
                follow += 1
                if upperStart(t) { followUpper += 1 }
                if end { groupEnds += 1 }
            }
            prev = t
            prevLen = len
        }
    }
    let n = lens.count
    var layout = TxtLayout()
    if n == 0 { return layout }
    layout.wrap = wrapWidth(lens, pairs)
    if layout.wrap > 0 {
        // Paragraphs ending at blank lines, or at short lines ending a sentence?
        var ends = 0
        for p in pairs where p.end && p.len + 1 + p.fw <= layout.wrap { ends += 1 }
        layout.blank = blank > 0 && blank >= ends
        layout.indent = !layout.blank && Double(indented) >= Double(n) * 0.03 && Double(indented) < Double(n) * 0.9
    } else {
        let dn = Double(n)
        layout.blank = Double(blank) / dn > 0.15
        layout.indent = Double(indented) / dn > 0.2 && Double(indented) / dn < 0.9
        // Verse: lines in a group start with capitals and run on past their ends (prose has a sentence a line, if any).
        layout.verse = layout.blank && follow >= 4 && Double(followUpper) >= Double(follow) * 0.6 && Double(groupEnds) < Double(follow) * 0.6
    }
    return layout
}

/// The width lines are wrapped at (see detectLayout), or 0. Lines ending a
/// sentence don't count: a paragraph may end on a long line in prose too.
private func wrapWidth(_ lens: [Int], _ pairs: [LinePair]) -> Int {
    if lens.count < 20 || pairs.count < 10 { return 0 }
    let sorted = lens.sorted()
    let top = min(200, sorted[Int(Double(sorted.count) * 0.99)])
    let low = max(40, sorted[Int(Double(sorted.count) * 0.5)])
    // The widest width at which the text reads as wrapped: wider sections (a
    // licence wrapped at 76 before a book wrapped at 70) mustn't set it.
    var w = top
    while w >= low {
        let dw = Double(w)
        var full = 0
        var fits = 0
        for p in pairs {
            if p.end || p.len > w || Double(p.len) < dw * 0.75 { continue }
            full += 1
            if p.len + 1 + p.fw <= w { fits += 1 }
        }
        if full >= 10 && Double(fits) <= Double(full) * 0.05 {
            var near = 0
            for l in lens where l <= w && Double(l) >= dw * 0.75 { near += 1 }
            if Double(near) >= Double(lens.count) * 0.4 { return w }
        }
        w -= 1
    }
    return 0
}

/// Windows of the file to sample past its start, spread evenly (all of the rest, if that's less).
private func sampleWindows(_ src: ByteSource, _ from: Int, _ count: Int, _ size: Int) -> [[UInt8]] {
    let rest = src.size - from
    if rest <= 0 { return [] }
    if rest <= count * size { return [src.read(from, rest)] }
    var out = [[UInt8]]()
    let room = rest - size
    for i in 1...count {
        // Even offsets keep UTF-16 text aligned.
        let at = (from + (room * i) / count) & ~1
        out.append(src.read(at, size))
    }
    return out
}

/// `text.split(/\r\n|\n|\r/)`, on UTF-8 bytes.
func splitLines(_ text: String) -> [String] {
    var out = [String]()
    var s = text
    s.withUTF8 { buf in
        var start = 0
        var i = 0
        let n = buf.count
        while i < n {
            let c = buf[i]
            if c == 10 || c == 13 {
                out.append(String(decoding: UnsafeBufferPointer(rebasing: buf[start..<i]), as: UTF8.self))
                if c == 13 && i + 1 < n && buf[i + 1] == 10 { i += 1 }
                start = i + 1
            }
            i += 1
        }
        out.append(String(decoding: UnsafeBufferPointer(rebasing: buf[start..<n]), as: UTF8.self))
    }
    return out
}

/// The whole lines of a sample cut from the file (`mid`: from the middle, so its first line is partial too).
private func linesOf(_ bytes: [UInt8], _ enc: TextEncoding, _ mid: Bool) -> [String] {
    var lines = splitLines(createDecoder(enc).decode(bytes))
    lines.removeLast()
    if mid && !lines.isEmpty { lines.removeFirst() }
    return lines
}

private let HEAD = 64 * 1024
private let WINDOWS = 8
private let WINDOW = 16 * 1024

/// How a line joins the one before it: the rest of a wrapped line, a line break kept, or a new paragraph.
private enum Break { case wrap, line, para }

/// `^(\*\s*){3,}$|^(-\s*){3,}$|^#$`
private func isSceneBreak(_ t: [UInt16]) -> Bool {
    if t == [0x23] { return true }
    guard let c = t.first, c == 0x2A || c == 0x2D else { return false }
    var marks = 0
    for u in t {
        if u == c {
            marks += 1
        } else if !isJSSpace(u) {
            return false
        }
    }
    return marks >= 3
}

/// Lines of one block, each joined to the one before as `how` says; a kept break only where `keepBreaks`.
private func writeLines(_ w: BookWriter, _ lines: [[UInt16]], _ how: [Break], _ keepBreaks: Bool) {
    for (i, t) in lines.enumerated() {
        if i > 0 && how[i - 1] == .line && keepBreaks {
            w.lineBreak()
        } else if i > 0 {
            w.text(" ")
        }
        w.text(utf16String(t))
    }
}

/// A heading as folded words ("chapter i").
private func keyOf(_ lines: [[UInt16]]) -> String {
    var joined = [UInt16]()
    for (i, l) in lines.enumerated() {
        if i > 0 { joined.append(32) }
        joined.append(contentsOf: l)
    }
    let f = foldUnits(joined)
    // replace(/[^a-z0-9À-῿]+/g, ' ').trim()
    var out = [UInt16]()
    var gap = false
    for c in f {
        let keep = (c >= 97 && c <= 122) || (c >= 0x30 && c <= 0x39) || (c >= 0xC0 && c <= 0x1FFF)
        if keep {
            if gap && !out.isEmpty { out.append(32) }
            gap = false
            out.append(c)
        } else {
            gap = true
        }
    }
    return utf16String(out)
}

/// Whether two headings are the same one (one may go on longer).
private func sameHeading(_ a: String?, _ b: String) -> Bool {
    guard let a, !a.isEmpty, !b.isEmpty else { return false }
    return a == b || a.hasPrefix(b + " ") || b.hasPrefix(a + " ")
}

/// Headings not written yet. A run of them with no text between is a list
/// of contents when one kind comes twice ("Chapter I.", "Chapter II.") or
/// there are many: not chapters each starting a new page (the last of them
/// is a chapter's start if it repeats one listed). "PART I", "Book I",
/// "Chapter I." in a row are headings.
private final class HeadingQueue {
    private var queue: [(lines: [[UInt16]], how: [Break], kind: String)] = []
    private var run = 0
    /// The kinds of heading in the run ('chapter', 'part'…), and whether one came twice.
    private var runKinds = Set<String>()
    private var repeated = false
    /// The first heading of each kind written so far, as folded words ("chapter
    /// i"): a list of contents ending in "BOOK ONE", "CHAPTER I" again ends with
    /// the text's own headings.
    private var firstOfKind = [String: String]()
    private let w: BookWriter
    private let keepBreaks: Bool

    init(_ w: BookWriter, _ keepBreaks: Bool) {
        self.w = w
        self.keepBreaks = keepBreaks
    }

    /// A heading of one line, or two (`how` joins them).
    func add(_ lines: [[UInt16]], _ how: [Break]) {
        let kind = headingKind(lines[0])
        queue.append((lines, how, kind))
        run += 1
        if runKinds.contains(kind) { repeated = true }
        runKinds.insert(kind)
        if queue.count >= 64 { flush(true) }
    }

    /// Write the queued headings. `more`: the run goes on (the queue is long);
    /// its last few stay queued, as the text's own headings may be among them.
    func flush(_ more: Bool) {
        let list = run >= 3 && (repeated || run >= 6)
        // At the end of a list of contents, the headings that repeat the first
        // listed of their kind ("BOOK ONE", "CHAPTER I" again) start the text.
        var starts = queue.count
        if list && !more {
            var firsts = firstOfKind
            let keys = queue.map { keyOf($0.lines) }
            // The first of its kind (written before, or else the first in the list) is the list's own, not a repeat.
            var own = [Bool]()
            for (i, q) in queue.enumerated() {
                if firsts[q.kind] != nil {
                    own.append(false)
                } else {
                    firsts[q.kind] = keys[i]
                    own.append(true)
                }
            }
            while starts > 0 && !own[starts - 1] && sameHeading(firsts[queue[starts - 1].kind], keys[starts - 1]) { starts -= 1 }
        }
        let keep = more ? 8 : 0
        var i = 0
        while queue.count > keep {
            let (lines, how, kind) = queue.removeFirst()
            if firstOfKind[kind] == nil { firstOfKind[kind] = keyOf(lines) }
            // (A list's own title, "Contents", is a heading.)
            if list && i < starts && kind != "contents" && kind != "icindekiler" {
                writeLines(w, lines, how, keepBreaks)
                w.endBlock()
                i += 1
                continue
            }
            w.chapterBreak()
            w.setKind(.h, 2)
            // Two heading lines keep their break; one wrapped onto the next runs on.
            for (k, t) in lines.enumerated() {
                if k > 0 && how[k - 1] == .line {
                    w.lineBreak()
                } else if k > 0 {
                    w.text(" ")
                }
                w.text(utf16String(t))
            }
            w.endBlock()
            w.setKind(.p)
            i += 1
        }
        if !more && run > 0 {
            run = 0
            runKinds = []
            repeated = false
        }
    }
}

/// A TXT file's text as blocks, from its lines one at a time: which lines make
/// a paragraph, which are headings, scene breaks or verse, as `layout` says.
private final class TxtParagraphs {
    /// The book's first words: its title when the file came without a name.
    var opening: String?
    /// A very long line is being written in fragments, and some has been.
    var inLine = false

    /// Inside a paragraph, a line break kept on purpose shows in wrapped text and verse; otherwise lines run on.
    private let keepBreaks: Bool
    private let headings: HeadingQueue
    // The paragraph being built. Its first lines are held back while they could
    // still be a heading (one or two heading lines) or a scene break; after
    // that it streams.
    private var held: [[UInt16]] = []
    /// How each held line after the first joins the one before it.
    private var joins: [Break] = []
    private var streaming = false
    /// The last line of the open paragraph (nil: none open), and its length in the file.
    private var last: [UInt16]?
    private var lastLen = 0
    /// A blank line after verse: a gap between stanzas.
    private var gap = false
    private let w: BookWriter
    private let layout: TxtLayout

    init(_ w: BookWriter, _ layout: TxtLayout) {
        self.w = w
        self.layout = layout
        keepBreaks = layout.wrap > 0 || layout.verse
        headings = HeadingQueue(w, keepBreaks)
    }

    /// A whole line, or the end of a very long one whose start came as fragments.
    func line(_ rest: String) {
        if inLine {
            w.text(rest)
            inLine = false
            // Too long to be anything but a paragraph of its own.
            endPara()
        } else {
            addLine(Array(rest.utf16))
        }
    }

    /// A piece of a very long line, cut at a space.
    func fragment(_ frag: String) {
        if opening == nil {
            let t = frag.jsTrimmed
            opening = t.isEmpty ? nil : t
        }
        if !inLine {
            let raw = Array(frag.utf16)
            if last != nil && breakBefore(trimUnits(raw), raw, false) == .para { endPara() }
            if !streaming { releaseHeld() }
            // (A space only between this and text before it in the paragraph.)
            w.text(" ")
            last = []
            inLine = true
        }
        w.text(frag)
    }

    /// The end of the file.
    func finish() {
        endPara()
        headings.flush(false)
    }

    /// The held lines turn out to be text.
    private func releaseHeld() {
        beginText()
        writeLines(w, held, joins, keepBreaks)
        held = []
        joins = []
        streaming = true
    }

    /// Before a paragraph's first text: what comes before it, and its kind.
    private func beginText() {
        headings.flush(false)
        if gap {
            w.emptyLine()
            gap = false
        }
        if layout.verse { w.setKind(.v) }
    }

    private func endPara() {
        if !streaming && !held.isEmpty {
            if held.count == 1 && isSceneBreak(held[0]) {
                headings.flush(false)
                w.separator()
            } else {
                headings.add(held, joins)
                gap = false
            }
        }
        held = []
        joins = []
        w.endBlock()
        w.setKind(.p)
        streaming = false
        last = nil
    }

    private func breakBefore(_ t: [UInt16], _ raw: [UInt16], _ heading: Bool) -> Break {
        if layout.indent && startsIndented(raw) { return .para }
        if layout.wrap > 0 {
            // A line the next word would have fitted on was broken on purpose;
            // a heading line after it, or after the end of a sentence, starts afresh.
            if lastLen + 1 + firstWord(t) > layout.wrap { return heading && endsSentence(last ?? []) ? .para : .wrap }
            if heading { return .para }
            return !layout.blank && endsSentence(last ?? []) ? .para : .line
        }
        // (A heading starts afresh even unindented, among paragraphs that start with an indent.)
        if layout.indent { return heading ? .para : .wrap }
        return layout.blank ? .line : .para
    }

    private func addLine(_ raw: [UInt16]) {
        let t = trimUnits(raw)
        if t.isEmpty {
            if last != nil {
                let verse = streaming && layout.verse
                endPara()
                if verse { gap = true }
            }
            return
        }
        if opening == nil { opening = utf16String(t) }
        let heading = isHeadingUnits(t)
        var how: Break? = last == nil ? nil : breakBefore(t, raw, heading)
        if let h = how, h != .para, !streaming {
            // Held back so far: a heading line or two (or one wrapped onto a second line), or a scene break.
            let scene = held.count == 1 && isSceneBreak(held[0])
            let headings = !scene && joins.allSatisfy { $0 == .line } && held.allSatisfy { isHeadingUnits($0) }
            if h == .line && headings && held.count < 2 && heading {
                held.append(t)
                joins.append(h)
            } else if h == .wrap && layout.wrap > 0 && headings && held.count == 1 && wrapsAsHeading(held[0], t) {
                held.append(t)
                joins.append(h)
            } else if scene
                // A heading followed straight by text (or, in text that isn't wrapped, by a line running on) stands on its own.
                || (headings && (h == .wrap ? layout.wrap == 0 : !heading)) || (!headings && h == .line && !heading)
            {
                how = .para
            } else {
                // Not a heading after all (a list of them, or a paragraph starting like one).
                releaseHeld()
            }
        }
        if how == .para || how == nil {
            if how != nil { endPara() }
            if heading || isSceneBreak(t) {
                held = [t]
                joins = []
            } else {
                beginText()
                w.text(utf16String(t))
                streaming = true
            }
        } else if streaming {
            if how == .line && keepBreaks {
                w.lineBreak()
            } else {
                w.text(" ")
            }
            w.text(utf16String(t))
        }
        last = t
        lastLen = visualLength(raw)
    }
}

func ingestTxt(_ ctx: IngestContext) throws -> Manifest {
    let src = ctx.src
    let head = src.read(0, min(src.size, HEAD))
    let bom = detectBom(head)
    // Samples from further in too: a file can open with pages of plain ASCII
    // (a licence, a preface) or with a layout of its own.
    let windows = sampleWindows(src, head.count, WINDOWS, WINDOW)
    let enc = sniffEncoding(head, windows)
    try ctx.checkpoint()
    let layout = detectLayout([linesOf(Array(head[(bom?.skip ?? 0)...]), enc, false)] + windows.map { linesOf($0, enc, true) })
    try ctx.checkpoint()

    // Text from a one-byte encoding has no combining marks to compose.
    let w = BookWriter(ctx.sink, composed: enc != .utf8 && enc != .utf16le && enc != .utf16be)
    let paras = TxtParagraphs(w, layout)
    let decoder = createDecoder(enc)
    var carry = ""
    var skipLF = false
    var pos = bom?.skip ?? 0
    while pos < src.size {
        let n = min(READ_SLICE, src.size - pos)
        var text = carry + decoder.decode(src.read(pos, n))
        pos += n
        if skipLF && text.utf8.first == 10 { text.removeFirst() }
        // A trailing '\r' may be the first half of a '\r\n' split across slices.
        skipLF = text.utf8.last == 13
        var lines = splitLines(text)
        carry = lines.removeLast()
        for line in lines { paras.line(line) }
        if carry.utf8.count > LONG_LINE, carry.utf16.count > LONG_LINE {
            // Very long lines are written in fragments, cut at a space so words stay whole.
            let units = Array(carry.utf16)
            var cut = utf16LastIndexOf(units, [32], from: units.count)
            if cut < units.count / 2 { cut = units.count }
            paras.fragment(utf16String(units[..<cut]))
            carry = utf16String(units[cut...])
        }
        ctx.progress(Double(pos) / Double(src.size))
        try ctx.checkpoint()
        try w.check()
    }
    carry += decoder.end()
    if !carry.isEmpty || paras.inLine { paras.line(carry) }
    paras.finish()
    try w.finish()
    try ctx.checkpoint()

    let title = ctx.fallbackTitle == UNTITLED && paras.opening != nil ? shortTitle(cleanText(paras.opening!)) : ctx.fallbackTitle
    return Manifest(
        v: ENGINE_VERSION, format: .txt, title: title, author: "", lang: guessLanguage(w.textSample()), totalBlocks: w.totalBlocks,
        totalChars: w.totalChars, chunks: w.chunks, weights: w.weights, opens: w.opens, toc: w.headings, images: [:])
}

/// A line of text as a title: at most about 60 characters, cut between words.
public func shortTitle(_ line: String) -> String {
    let u = Array(line.utf16)
    if u.count <= 60 { return line }
    let cut = utf16LastIndexOf(u, [32], from: 60)
    var piece = Array(cut > 20 ? u[..<cut] : u[..<60])
    // replace(/[\s,;:–—-]+$/, '')
    while let c = piece.last, isJSSpace(c) || c == 0x2C || c == 0x3B || c == 0x3A || c == EN_DASH || c == EM_DASH || c == 0x2D { piece.removeLast() }
    return utf16String(piece) + "…"
}

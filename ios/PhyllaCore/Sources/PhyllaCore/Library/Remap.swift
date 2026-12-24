import Foundation

// Moving highlights, bookmarks and the reading place onto another conversion
// of the same book. Marks are saved as block numbers, which change when a
// book is converted differently (a newer converter, "Try again", a backup
// made from another conversion), so each mark is found again by its text,
// with a little of the text around it when that is known: first near where
// it was (the same share of the book), then anywhere in the book, then
// ignoring case, accents and punctuation. One whose text can't be found stays
// at the best estimate: a mark is never dropped.

/// Read access to a converted book: its chunk table and its chunks.
public struct Conversion: Sendable {
    /// Per chunk: [first block, characters before it].
    public var chunks: [[Int]]
    public var totalBlocks: Int
    public var totalChars: Int
    public var read: @Sendable (Int) throws -> [Block]

    public init(chunks: [[Int]], totalBlocks: Int, totalChars: Int, read: @escaping @Sendable (Int) throws -> [Block]) {
        self.chunks = chunks
        self.totalBlocks = totalBlocks
        self.totalChars = totalChars
        self.read = read
    }

    func first(_ c: Int) -> Int { chunks[c].first ?? 0 }
    func chars(_ c: Int) -> Int { chunks[c].count > 1 ? chunks[c][1] : 0 }
}

/// Where a mark was, to find it again.
public struct Anchor: Codable, Sendable, Equatable {
    /// Characters before it in the conversion it was made on, as a share of that book (0..1).
    public var at: Double?
    /// Otherwise (that conversion couldn't be read) its block and offset there.
    public var b: Int?
    public var o: Int?
    /// Text at the mark: a highlight's own text, or the text from a place onwards.
    public var text: String
    /// Text just before and after it in its paragraph, to tell apart the same words in other places.
    public var before: String?
    public var after: String?

    public init(at: Double? = nil, b: Int? = nil, o: Int? = nil, text: String, before: String? = nil, after: String? = nil) {
        self.at = at
        self.b = b
        self.o = o
        self.text = text
        self.before = before
        self.after = after
    }
}

/// Characters taken from a place onwards to find it again.
public let SAMPLE_CHARS = 80
/// Characters of the text around a mark kept with it (on each side).
private let CONTEXT = 48
/// Of those, how many are tried when all of it isn't found.
private let NEAR_CONTEXT = 16
/// Books with more chunks than this are searched near each mark only, not through and through.
private let WHOLE_BOOK_CHUNKS = 600
/// Chunks on either side of the estimate searched first.
private let NEAR = 2
/// Chunks read together when going through the whole book.
private let SPAN = 4

public typealias Pause = @Sendable () async throws -> Void

// MARK: - text as compared

@inline(__always) private func isSpaceUnit(_ c: UInt16) -> Bool {
    c <= 32 || c == 0x85 || c == 0xA0 || c == 0x1680 || (c >= 0x2000 && c <= 0x200A) || c == 0x2028 || c == 0x2029 || c == 0x202F || c == 0x205F
        || c == 0x3000 || c == 0xFEFF
}

/// Soft hyphens and invisible breaks: not part of the text as read.
@inline(__always) private func isDropped(_ c: UInt16) -> Bool { c == 0xAD || c == 0x200B || c == 0x2060 }

/// Per UTF-16 unit: 1 a combining mark (\p{M}), 2 a letter or digit ([\p{L}\p{N}]); surrogates neither.
let unitClass: [UInt8] = {
    var t = [UInt8](repeating: 0, count: 65536)
    for u in 0..<65536 {
        guard let s = Unicode.Scalar(UInt32(u)) else { continue }
        switch s.properties.generalCategory {
        case .nonspacingMark, .spacingMark, .enclosingMark: t[u] = 1
        case .uppercaseLetter, .lowercaseLetter, .titlecaseLetter, .modifierLetter, .otherLetter, .decimalNumber, .letterNumber, .otherNumber: t[u] = 2
        default: break
        }
    }
    return t
}()

/// Normalised text of some blocks, and where each of its characters came from.
struct NText {
    var s: [UInt16]
    /// Per character of `s`: its block, and the [from, to) range of the block's text it stands for.
    var blk: [Int]
    var from: [Int]
    var to: [Int]
}

/// The text compared when finding a mark: composed (NFC), without soft
/// hyphens, every run of white space (and each break between blocks) one
/// space, no space at either end. `loose` also folds case, accents and the
/// Turkish i, and keeps only letters and digits.
private struct Normaliser {
    var t = NText(s: [], blk: [], from: [], to: [])
    var space = true
    let loose: Bool

    init(loose: Bool) { self.loose = loose }

    private mutating func gap(_ b: Int, _ f: Int, _ to: Int) {
        if loose { return }
        if !space {
            t.s.append(32)
            t.blk.append(b)
            t.from.append(f)
            t.to.append(to)
            space = true
        } else if !t.s.isEmpty && t.blk[t.blk.count - 1] == b {
            t.to[t.to.count - 1] = to
        }
    }

    mutating func add(_ b: Int, _ text: String) {
        gap(b, 0, 0)
        let u = Array(text.utf16)
        var i = 0
        while i < u.count {
            let c = u[i]
            if isDropped(c) {
                i += 1
                continue
            }
            if isSpaceUnit(c) {
                var j = i + 1
                while j < u.count && (isSpaceUnit(u[j]) || isDropped(u[j])) { j += 1 }
                gap(b, i, j)
                i = j
                continue
            }
            // A character with the combining marks after it, composed.
            var j = i + 1
            if c >= 0xD800 && c <= 0xDBFF && j < u.count { j += 1 }
            while j < u.count && u[j] >= 0x300 && unitClass[Int(u[j])] == 1 { j += 1 }
            var piece = Array(u[i..<j])
            if loose && c >= 0x80 {
                piece = Array(String(decoding: piece, as: UTF16.self).precomposedStringWithCompatibilityMapping.utf16)
            } else if j - i > 1 || c >= 0x300 {
                piece = Array(String(decoding: piece, as: UTF16.self).precomposedStringWithCanonicalMapping.utf16)
            }
            for var ch in piece {
                if loose {
                    ch = foldUnit(ch)
                    if unitClass[Int(ch)] != 2 { continue }
                }
                t.s.append(ch)
                t.blk.append(b)
                t.from.append(i)
                t.to.append(j)
                space = false
            }
            i = j
        }
    }

    mutating func done() -> NText {
        if t.s.last == 32 {
            t.s.removeLast()
            t.blk.removeLast()
            t.from.removeLast()
            t.to.removeLast()
        }
        return t
    }
}

private func normalise(_ text: String, _ loose: Bool) -> NText {
    var n = Normaliser(loose: loose)
    n.add(0, text)
    return n.done()
}

/// Text as it is compared (see Normaliser).
public func comparable(_ text: String, loose: Bool = false) -> String {
    String(decoding: normalise(text, loose).s, as: UTF16.self)
}

/// What is searched for: the mark's text with what's around it, and where the mark itself is in it.
private struct Pattern {
    var needle: [UInt16]
    /// The mark's own characters in `needle`: [k, k2).
    var k: Int
    var k2: Int
}

private func pattern(_ before: String, _ text: String, _ after: String, _ loose: Bool) -> Pattern? {
    let n = normalise(before + text + after, loose)
    let bl = before.utf16.count
    let tl = text.utf16.count
    var k = -1
    var k2 = -1
    for i in 0..<n.s.count {
        if n.s[i] == 32 { continue }
        if k < 0 && n.from[i] >= bl { k = i }
        if n.from[i] < bl + tl { k2 = i + 1 }
    }
    return k >= 0 && k2 > k ? Pattern(needle: n.s, k: k, k2: k2) : nil
}

// MARK: - reading a conversion

private func chunkOfBlock(_ conv: Conversion, _ block: Int) -> Int {
    var lo = 0
    var hi = conv.chunks.count - 1
    while lo < hi {
        let mid = (lo + hi + 1) >> 1
        if conv.first(mid) <= block { lo = mid } else { hi = mid - 1 }
    }
    return max(0, lo)
}

private func chunkOfChar(_ conv: Conversion, _ char: Double) -> Int {
    var lo = 0
    var hi = conv.chunks.count - 1
    while lo < hi {
        let mid = (lo + hi + 1) >> 1
        if Double(conv.chars(mid)) <= char { lo = mid } else { hi = mid - 1 }
    }
    return max(0, lo)
}

/// Chunks of a conversion as they're needed, a few kept.
private final class ChunkReader {
    let conv: Conversion
    private var cache: [Int: [Block]?] = [:]
    private var order: [Int] = []

    init(_ conv: Conversion) { self.conv = conv }

    func chunk(_ i: Int) -> [Block]? {
        if i < 0 || i >= conv.chunks.count { return nil }
        if let hit = cache[i] { return hit }
        // A damaged chunk: its marks fall back to estimates.
        let blocks = try? conv.read(i)
        cache[i] = .some(blocks)
        order.append(i)
        while order.count > SPAN + 2 * NEAR + 4 { cache[order.removeFirst()] = nil }
        return blocks
    }

    func block(_ b: Int) -> Block? {
        guard !conv.chunks.isEmpty else { return nil }
        let c = chunkOfBlock(conv, b)
        guard let blocks = chunk(c) else { return nil }
        let k = b - conv.first(c)
        return k >= 0 && k < blocks.count ? blocks[k] : nil
    }

    /// Characters before a block; nil if its chunk can't be read.
    func charsBefore(_ block: Int) -> Int? {
        guard !conv.chunks.isEmpty else { return nil }
        let c = chunkOfBlock(conv, block)
        guard let blocks = chunk(c) else { return nil }
        var n = conv.chars(c)
        var k = 0
        while k < block - conv.first(c) && k < blocks.count {
            n += blocks[k].length
            k += 1
        }
        return n
    }

    /// The text from block `b`, offset `o`, onwards, until there's enough to find it by.
    func sample(_ b: Int, _ o: Int) -> String {
        var text = ""
        var k = b
        while k < conv.totalBlocks && comparable(text).utf16.count < SAMPLE_CHARS {
            guard let blk = block(k) else { break }
            let t = blk.text
            let from = k == b ? o : 0
            text += (k == b ? "" : "\n") + t.jsSlice(from, from + 2 * SAMPLE_CHARS)
            // Pictures and empty lines all the way: enough.
            if k - b > 50 { break }
            k += 1
        }
        return text
    }
}

/// The text of chunks [c0, c1] as compared, and where each block starts in the book.
private func windowOf(_ reader: ChunkReader, _ c0: Int, _ c1: Int, _ loose: Bool, _ pause: Pause) async throws -> (NText, [Int: Int]) {
    let conv = reader.conv
    var n = Normaliser(loose: loose)
    var starts: [Int: Int] = [:]
    for c in c0...c1 {
        guard let blocks = reader.chunk(c) else { continue }
        var at = conv.chars(c)
        for (k, blk) in blocks.enumerated() {
            let b = conv.first(c) + k
            n.add(b, blk.text)
            starts[b] = at
            at += blk.length
        }
        try await pause()
    }
    return (n.done(), starts)
}

// MARK: - marks on the conversion they were made on

/// A mark to anchor: `text` is a highlight's own text [o, end); places and bookmarks have none.
public struct RemapMark: Sendable {
    public var key: String
    public var b: Int
    public var o: Int
    public var end: Int?
    public var text: String?
    /// Text to use when the conversion can't be read (a bookmark's snippet).
    public var fallback: String?

    public init(key: String, b: Int, o: Int, end: Int? = nil, text: String? = nil, fallback: String? = nil) {
        self.key = key
        self.b = b
        self.o = o
        self.end = end
        self.text = text
        self.fallback = fallback
    }
}

/// Anchors for marks on `old`, the conversion they were made on (nil when it
/// is gone: then block numbers and saved texts are all there is).
public func anchorsOn(_ old: Conversion?, _ marks: [RemapMark], _ pause: Pause = {}) async throws -> [String: Anchor] {
    var out: [String: Anchor] = [:]
    let reader = old.flatMap { !$0.chunks.isEmpty && $0.totalChars > 0 ? ChunkReader($0) : nil }
    for m in marks.sorted(by: { $0.b != $1.b ? $0.b < $1.b : $0.o < $1.o }) {
        var anchor = Anchor(b: m.b, o: m.o, text: m.text ?? m.fallback ?? "")
        if let reader, let before = reader.charsBefore(m.b), let blk = reader.block(m.b) {
            let t = blk.text
            let end = m.end ?? m.o
            // A highlight's text as it is on that conversion (its saved text should be the same).
            var text: String
            if let mt = m.text {
                let own = end > m.o ? t.jsSlice(m.o, end) : ""
                text = own.isEmpty ? mt : own
            } else {
                text = reader.sample(m.b, m.o)
            }
            if text.isEmpty { text = m.fallback ?? "" }
            anchor = Anchor(
                at: min(1, Double(before + m.o) / Double(reader.conv.totalChars)), text: text, before: t.jsSlice(max(0, m.o - CONTEXT), m.o),
                after: m.text != nil ? t.jsSlice(end, end + CONTEXT) : nil)
        }
        out[m.key] = anchor
        try await pause()
    }
    return out
}

// MARK: - finding marks on another conversion

private struct Found {
    var b: Int
    var o: Int
    var endB: Int
    var endO: Int
    var start: Int
    var distance: Double
}

/// A mark being looked for: its patterns, best first, and the closest match of each so far.
private final class Want {
    let key: String
    /// Characters before it on this conversion, estimated.
    let target: Double
    /// With the text around it, then on its own; `loose` the same, compared loosely.
    let exact: [Pattern]
    let loose: [Pattern]
    var found: [Found?]
    var foundLoose: [Found?]

    init(key: String, target: Double, exact: [Pattern], loose: [Pattern]) {
        self.key = key
        self.target = target
        self.exact = exact
        self.loose = loose
        found = Array(repeating: nil, count: exact.count)
        foundLoose = Array(repeating: nil, count: loose.count)
    }
}

/// Closest matches of `pats` in a window of text, into `found`.
private func search(_ text: NText, _ starts: [Int: Int], _ pats: [Pattern], _ found: inout [Found?], _ target: Double) {
    for (n, p) in pats.enumerated() {
        var i = utf16IndexOf(text.s, p.needle)
        while i >= 0 {
            let first = i + p.k
            let last = i + p.k2 - 1
            let start = (starts[text.blk[first]] ?? 0) + text.from[first]
            let distance = abs(Double(start) - target)
            if found[n] == nil || distance < found[n]!.distance {
                found[n] = Found(b: text.blk[first], o: text.from[first], endB: text.blk[last], endO: text.to[last], start: start, distance: distance)
            }
            i = utf16IndexOf(text.s, p.needle, from: i + 1)
        }
    }
}

/// Search windows of chunks for `wants`.
private func sweep(_ reader: ChunkReader, _ wants: [Want], _ windows: [(Int, Int)], _ loose: Bool, _ pause: Pause) async throws {
    if wants.isEmpty { return }
    for (c0, c1) in windows {
        let (text, starts) = try await windowOf(reader, c0, c1, loose, pause)
        for w in wants {
            if loose { search(text, starts, w.loose, &w.foundLoose, w.target) } else { search(text, starts, w.exact, &w.found, w.target) }
        }
        try await pause()
    }
}

/// The block and offset at about `target` characters into the book.
private func estimate(_ reader: ChunkReader, _ target: Double) -> Position {
    let conv = reader.conv
    if conv.chunks.isEmpty { return Position(b: 0, o: 0) }
    let c = chunkOfChar(conv, target)
    guard let blocks = reader.chunk(c), !blocks.isEmpty else {
        return Position(b: min(conv.first(c), max(0, conv.totalBlocks - 1)), o: 0)
    }
    var n = Double(conv.chars(c))
    for (k, blk) in blocks.enumerated() {
        let len = Double(blk.length)
        if n + len > target {
            return Position(b: conv.first(c) + k, o: max(0, min(blk.text.utf16.count, Int((target - n).rounded(.down)))))
        }
        n += len
    }
    return Position(b: conv.first(c) + blocks.count - 1, o: 0)
}

public struct Located: Sendable, Equatable {
    /// Block and offset where the mark's text starts.
    public var b: Int
    public var o: Int
    /// Where its text ends (a highlight's may end in a later block).
    public var endB: Int
    public var endO: Int
    /// Characters before it on this conversion.
    public var chars: Int
    /// False: its text wasn't found; this is the best estimate.
    public var found: Bool
}

/// Find anchored marks on `conv`: near the estimate first, then (books of a
/// reasonable size) through the whole book, then the same comparing loosely,
/// else the estimate. With the text around a mark before its text alone.
public func locate(_ conv: Conversion, _ anchors: [String: Anchor], _ pause: Pause = {}) async throws -> [String: Located] {
    let reader = ChunkReader(conv)
    var wants: [Want] = []
    // (In key order: the JS goes by insertion order, which no Swift dictionary keeps.)
    for key in anchors.keys.sorted() {
        let a = anchors[key]!
        var target: Double
        if let at = a.at {
            target = at * Double(conv.totalChars)
        } else {
            let b = min(max(0, a.b ?? 0), max(0, conv.totalBlocks - 1))
            target = Double((reader.charsBefore(b) ?? 0) + (a.o ?? 0))
        }
        // With all the text around it, then a little of it, then on its own.
        func pats(_ loose: Bool) -> [Pattern] {
            let before = a.before ?? ""
            let after = a.after ?? ""
            let list: [Pattern?] = [
                !before.isEmpty || !after.isEmpty ? pattern(before, a.text, after, loose) : nil,
                before.utf16.count > NEAR_CONTEXT || after.utf16.count > NEAR_CONTEXT
                    ? pattern(before.jsSlice(-NEAR_CONTEXT), a.text, after.jsSlice(0, NEAR_CONTEXT), loose) : nil,
                pattern("", a.text, "", loose),
            ]
            var out: [Pattern] = []
            for (i, p) in list.enumerated() {
                guard let p, !p.needle.isEmpty else { continue }
                if list[0..<i].contains(where: { $0?.needle == p.needle }) { continue }
                out.append(p)
            }
            return out
        }
        wants.append(Want(key: key, target: max(0, min(Double(conv.totalChars), target)), exact: pats(false), loose: pats(true)))
    }
    let last = conv.chunks.count - 1
    if last >= 0 {
        var whole: [(Int, Int)] = []
        var c = 0
        while c <= last {
            whole.append((c, min(last, c + SPAN - 1)))
            c += SPAN - 1
        }
        let at = Dictionary(uniqueKeysWithValues: wants.map { (ObjectIdentifier($0), chunkOfChar(conv, $0.target)) })
        // Near each estimate: the windows of the book with marks expected in or next to them, each read once.
        func near(_ ws: [Want], _ loose: Bool) async throws {
            for (c0, c1) in whole {
                let here = ws.filter { at[ObjectIdentifier($0)]! >= c0 - NEAR && at[ObjectIdentifier($0)]! <= c1 + NEAR }
                try await sweep(reader, here, [(c0, c1)], loose, pause)
            }
        }
        try await near(wants.filter { !$0.exact.isEmpty }, false)
        let everywhere = conv.chunks.count <= WHOLE_BOOK_CHUNKS
        // Not found with the text around it: maybe far from where it was expected.
        let unsure = wants.filter { !$0.exact.isEmpty && $0.found[0] == nil }
        if everywhere && !unsure.isEmpty { try await sweep(reader, unsure, whole, false, pause) }
        let lost = wants.filter { !$0.loose.isEmpty && !$0.found.contains { $0 != nil } }
        if !lost.isEmpty {
            if everywhere { try await sweep(reader, lost, whole, true, pause) } else { try await near(lost, true) }
        }
    }
    var out: [String: Located] = [:]
    for w in wants {
        if let f = (w.found.first { $0 != nil } ?? w.foundLoose.first { $0 != nil }) ?? nil {
            out[w.key] = Located(b: f.b, o: f.o, endB: f.endB, endO: f.endO, chars: f.start, found: true)
        } else {
            let p = estimate(reader, w.target)
            out[w.key] = Located(b: p.b, o: p.o, endB: p.b, endO: p.o, chars: Int(jsRound(w.target)), found: false)
        }
    }
    return out
}

/// A highlight put where its text was found: one piece per block it covers on
/// the new conversion (the first keeps its id and note; the others are
/// `<id>~1`, `<id>~2`…), or, not found, about as long as it was at the estimate.
public func placeHighlight<T: Ranged>(_ h: T, _ at: Located, _ conv: Conversion) -> [T] {
    let reader = ChunkReader(conv)
    func textOf(_ b: Int) -> String { reader.block(b)?.text ?? "" }
    if !at.found || at.endB == at.b {
        let t = textOf(at.b)
        var p = h
        if at.found {
            p.s = at.o
            p.e = at.endO
            p.text = t.jsSlice(at.o, at.endO)
            return [withBlock(p, at.b)]
        }
        let n = t.utf16.count
        let s = max(0, min(at.o, n - 1))
        let e = max(s + 1, min(n, s + max(1, h.text.utf16.count)))
        p.s = s
        p.e = e
        let slice = t.jsSlice(s, e)
        p.text = slice.isEmpty ? h.text : slice
        return [withBlock(p, at.b)]
    }
    var parts: [T] = []
    for b in at.b...at.endB {
        let t = textOf(b)
        let piece = t.jsSlice(b == at.b ? at.o : 0, b == at.endB ? at.endO : t.utf16.count)
        // Without the spaces at its ends, as when a highlight is cut (none if only spaces).
        let kept = piece.jsTrimmed
        if kept.isEmpty { continue }
        let s = (b == at.b ? at.o : 0) + (piece.utf16.count - piece.jsTrimmedStart.utf16.count)
        let first = parts.isEmpty
        var part = withBlock(h, b)
        part.id = first ? h.id : "\(h.id)~\(parts.count)"
        part.s = s
        part.e = s + kept.utf16.count
        part.text = kept
        if !first { part.note = nil }
        parts.append(part)
    }
    if !parts.isEmpty { return parts }
    var p = withBlock(h, at.b)
    p.s = at.o
    p.e = max(at.o + 1, at.endO)
    return [p]
}

private func withBlock<T: Ranged>(_ h: T, _ b: Int) -> T {
    var x = h
    x.b = b
    return x
}

// MARK: - a book's marks, moved together

/// The highlights, bookmarks and place of a book, anchored to be put on another conversion of it.
public struct MarkSet: Codable, Sendable, Equatable {
    public struct Place: Codable, Sendable, Equatable {
        public var position: Position
        public var percent: Double?
        public var openedAt: Double?
        public var hadPlace: Bool?

        public init(position: Position, percent: Double? = nil, openedAt: Double? = nil, hadPlace: Bool? = nil) {
            self.position = position
            self.percent = percent
            self.openedAt = openedAt
            self.hadPlace = hadPlace
        }
    }

    /// Names the set while it waits (marks.json).
    public var key: String?
    /// A backup's marks, added to what the book has (true); or the book's own, moved (false).
    public var merge: Bool
    public var highlights: [Highlight]
    public var bookmarks: [Bookmark]
    /// By mark: `h<id>` highlights, `m<id>` bookmarks, `place`.
    public var anchors: [String: Anchor]
    /// The reading place as it was. A backup's: `openedAt` decides whether it
    /// replaces the book's own; `hadPlace` is whether the book had a place of
    /// its own when the backup was restored.
    public var place: Place?

    public init(key: String? = nil, merge: Bool, highlights: [Highlight], bookmarks: [Bookmark], anchors: [String: Anchor], place: Place? = nil) {
        self.key = key
        self.merge = merge
        self.highlights = highlights
        self.bookmarks = bookmarks
        self.anchors = anchors
        self.place = place
    }

    public init(from decoder: Decoder) throws {
        let c = try decoder.container(keyedBy: CodingKeys.self)
        key = try? c.decodeIfPresent(String.self, forKey: .key)
        merge = (try? c.decodeIfPresent(Bool.self, forKey: .merge)) ?? false
        highlights = (try? c.decode(Lossy<Highlight>.self, forKey: .highlights).items) ?? []
        bookmarks = (try? c.decode(Lossy<Bookmark>.self, forKey: .bookmarks).items) ?? []
        anchors = (try? c.decode([String: Anchor].self, forKey: .anchors)) ?? [:]
        place = try? c.decodeIfPresent(Place.self, forKey: .place)
    }
}

/// Marks put on the new conversion.
public struct Moved: Sendable, Equatable {
    /// By the id they had: a highlight split by the new conversion's paragraphs is several.
    public var highlights: [String: [Highlight]] = [:]
    public var bookmarks: [String: Bookmark] = [:]
    public var place: (position: Position, percent: Double)?
    /// Marks whose text wasn't found, left at the best estimate.
    public var unsure = 0

    public static func == (a: Moved, b: Moved) -> Bool {
        a.highlights == b.highlights && a.bookmarks == b.bookmarks && a.unsure == b.unsure && a.place?.position == b.place?.position
            && a.place?.percent == b.place?.percent
    }
}

/// The marks to anchor for a book's highlights, bookmarks and place.
public func marksOf(_ highlights: [Highlight], _ bookmarks: [Bookmark], _ place: Position?) -> [RemapMark] {
    highlights.map { RemapMark(key: "h\($0.id)", b: $0.b, o: $0.s, end: $0.e, text: $0.text) }
        + bookmarks.map { RemapMark(key: "m\($0.id)", b: $0.b, o: $0.o, fallback: $0.snippet) }
        + (place.map { [RemapMark(key: "place", b: $0.b, o: $0.o)] } ?? [])
}

/// Anchors from block numbers and saved texts alone (the conversion the marks were made on isn't here).
public func savedAnchors(_ marks: [RemapMark]) -> [String: Anchor] {
    var out: [String: Anchor] = [:]
    for m in marks { out[m.key] = Anchor(b: m.b, o: m.o, text: m.text ?? m.fallback ?? "") }
    return out
}

/// A book's own marks on `old`, the conversion they were made on (nil: gone), to be moved.
public func ownMarks(_ old: Conversion?, _ ann: Annotations, _ place: Position?, _ percent: Double? = nil, _ pause: Pause = {}) async throws -> MarkSet {
    MarkSet(
        merge: false, highlights: ann.highlights, bookmarks: ann.bookmarks,
        anchors: try await anchorsOn(old, marksOf(ann.highlights, ann.bookmarks, place), pause),
        place: place.map { MarkSet.Place(position: $0, percent: percent) })
}

/// A bookmark's snippet: its paragraph's text from the start of the word it is
/// at, 140 characters with white space as single spaces.
public func snippetAt(_ text: String, _ o: Int) -> String {
    let u = Array(text.utf16)
    var s = max(0, min(o, u.count))
    while s > 0 && !isJSSpace(u[s - 1]) { s -= 1 }
    return String(decoding: u[s..<min(u.count, s + 140)], as: UTF16.self).jsCollapsedSpaces.jsTrimmed
}

/// Put a set of marks on `conv`; `toc` is its contents, for the chapter each mark is in now.
public func moveMarks(_ set: MarkSet, _ conv: Conversion, toc: [TocEntry]? = nil, pause: Pause = {}) async throws -> Moved {
    let at = try await locate(conv, set.anchors, pause)
    func chapter(_ b: Int, _ old: String?) -> String? {
        let c = chapterAt(toc, b)
        return c != nil || old != nil ? (c ?? old) : nil
    }
    var out = Moved()
    for h in set.highlights {
        guard let where_ = at["h\(h.id)"] else { continue }
        if !where_.found { out.unsure += 1 }
        out.highlights[h.id] = placeHighlight(h, where_, conv).map {
            var p = $0
            p.chapter = chapter(p.b, p.chapter)
            return p
        }
    }
    let reader = ChunkReader(conv)
    for x in set.bookmarks {
        guard let where_ = at["m\(x.id)"] else { continue }
        if !where_.found { out.unsure += 1 }
        // Its snippet from the text it is at now (the old one may be the old conversion's garbled text).
        var m = x
        m.b = where_.b
        m.o = where_.o
        if let blk = reader.block(where_.b) { m.snippet = snippetAt(blk.text, where_.o) }
        m.chapter = chapter(m.b, m.chapter)
        out.bookmarks[x.id] = m
    }
    if let p = at["place"], set.place != nil {
        out.place = (Position(b: p.b, o: p.o), conv.totalChars > 0 ? min(1, Double(p.chars) / Double(conv.totalChars)) : 0)
    }
    return out
}

/// A book's annotations with moved marks in place of the ones they were:
/// a book's own (`merge` false) replace theirs by id, keeping what was changed
/// meanwhile (a note, a colour) and leaving out marks deleted meanwhile;
/// a backup's are added where the book doesn't have them.
public func withMoved(_ cur: Annotations, _ set: MarkSet, _ moved: Moved) -> Annotations {
    let hl = Set(cur.highlights.map(\.id))
    // (Moved highlights in the set's order: the JS goes by insertion order.)
    let movedOrder = set.highlights.map(\.id).filter { moved.highlights[$0] != nil }
    if set.merge {
        let bm = Set(cur.bookmarks.map(\.id))
        // Placed before (the placing was cut short): not added twice, pieces neither.
        let added = movedOrder.flatMap { id in hl.contains(id) ? [] : moved.highlights[id]!.filter { !hl.contains($0.id) } }
        let marks = set.bookmarks.compactMap { moved.bookmarks[$0.id] }.filter { !bm.contains($0.id) }
        return Annotations(bookmarks: cur.bookmarks + marks, highlights: cur.highlights + added)
    }
    // Pieces of a split highlight from placing this set before: made again now, so not kept twice.
    let again = Set(movedOrder.flatMap { id in hl.contains(id) ? moved.highlights[id]!.dropFirst().map(\.id) : [] })
    let highlights = cur.highlights.flatMap { h -> [Highlight] in
        guard let parts = moved.highlights[h.id] else { return again.contains(h.id) ? [] : [h] }
        return parts.enumerated().map { i, p in
            var part = h
            part.b = p.b
            part.s = p.s
            part.e = p.e
            part.text = p.text
            if let c = p.chapter { part.chapter = c }
            part.id = p.id
            if i > 0 { part.note = nil }
            return part
        }
    }
    let bookmarks = cur.bookmarks.map { x -> Bookmark in
        guard let m = moved.bookmarks[x.id] else { return x }
        var out = x
        out.b = m.b
        out.o = m.o
        out.snippet = m.snippet
        if let c = m.chapter { out.chapter = c }
        return out
    }
    return Annotations(bookmarks: bookmarks, highlights: highlights)
}

/// Below this share of the book, a place a book got since a backup was restored is only where it was opened.
private let JUST_OPENED = 0.01

public struct MovedPlace: Sendable, Equatable {
    public var position: Position
    public var percent: Double
    public var openedAt: Double?
}

/// The reading place after moving: a book's own moves along unless it was
/// changed meanwhile; a backup's replaces the book's when it is newer or the
/// book has none, and when the book had no place when the backup was restored
/// and has only been opened since. nil: keep the book's.
public func movedPlace(position: Position?, percent: Double?, openedAt: Double, _ set: MarkSet, _ moved: Moved) -> MovedPlace? {
    guard let sp = set.place, let mp = moved.place else { return nil }
    if !set.merge { return position == sp.position ? MovedPlace(position: mp.position, percent: mp.percent, openedAt: nil) : nil }
    let onlyOpened = sp.hadPlace == false && (percent ?? 0) < JUST_OPENED
    if position != nil && !onlyOpened && (sp.openedAt ?? 0) <= openedAt { return nil }
    return MovedPlace(position: mp.position, percent: mp.percent, openedAt: max(openedAt, sp.openedAt ?? 0))
}

import Foundation

// Page numbers for books far too big to paginate whole. Every chunk has a
// weight: how much page space it takes, worked out by the converter (its
// characters, for books converted before weights existed). One measurement
// per layout, the weight a page holds, taken from the first chunks laid out
// and then kept for good, fixes how many pages every chunk is given: page N
// always means the same place, whatever is laid out at the moment. Inside a
// chunk pages count up one by one; a chunk that turns out to have more pages
// than it was given repeats its last number, one with fewer skips the rest.

/// A chunk laid out: its weight and the pages it took.
public struct Sample: Sendable, Equatable {
    public var weight: Double
    public var pages: Int

    public init(weight: Double, pages: Int) {
        self.weight = weight
        self.pages = pages
    }
}

/// The weight a full page holds in a layout, from chunks laid out in it: the
/// median over those with enough in them to tell (not a cover, a title page
/// or a stub of a chapter), or nil when none has. `typical` is the weight of
/// a typical chunk of the book.
///
/// Every chunk starts on a page of its own, so its last page is part empty:
/// half, on average. A chunk of `pages` pages holds about `pages - 0.5` pages
/// of text.
public func measure(_ samples: [Sample], _ typical: Double) -> Double? {
    let per = samples.filter { $0.pages >= 2 && $0.weight > 0 && $0.weight >= typical / 2 }.map { $0.weight / (Double($0.pages) - 0.5) }.sorted()
    if per.isEmpty { return nil }
    let mid = Double(per.count - 1) / 2
    return (per[Int(mid.rounded(.down))] + per[Int(mid.rounded(.up))]) / 2
}

/// The weight a page holds when no chunk is big enough to measure: whatever the chunks laid out say.
public func roughMeasure(_ samples: [Sample]) -> Double? {
    var weight = 0.0
    var pages = 0
    for s in samples where s.pages > 0 && s.weight > 0 {
        weight += s.weight
        pages += s.pages
    }
    return pages > 0 ? weight / Double(pages) : nil
}

/// The median of the chunk weights: what a typical chunk weighs (the last, usually short, left out).
public func typicalWeight(_ weights: [Double]) -> Double {
    let w = (weights.count > 2 ? Array(weights.dropLast()) : weights).sorted()
    return w.isEmpty ? 0 : w[w.count / 2]
}

/// Chunks to measure a layout on, out of sight: chunks like most of the book
/// (not its first or last, not much smaller than a typical chunk, and with as
/// much weight per character as most, so not mostly a contents list or
/// pictures), spread through it. Empty for a book too small to have any.
public func typicalChunks(_ weights: [Double], _ chars: [Double], max: Int = 3) -> [Int] {
    let n = weights.count
    if n < 4 { return [] }
    let typical = typicalWeight(weights)
    func density(_ c: Int) -> Double { weights[c] / chars[c] }
    var middle: [Int] = []
    for c in 1..<(n - 1) where chars[c] > 0 && weights[c] >= typical * 0.75 { middle.append(c) }
    if middle.isEmpty { return [] }
    let sorted = middle.map(density).sorted()
    let usual = sorted[sorted.count / 2]
    let like = middle.filter { abs(density($0) / usual - 1) <= 0.15 }
    // The ones nearest a quarter, half and three quarters of the way through.
    var picks: [Int] = []
    for k in 1...max {
        let want = Double(n * k) / Double(max + 1)
        var best = -1
        for c in like where !picks.contains(c) && (best < 0 || abs(Double(c) - want) < abs(Double(best) - want)) { best = c }
        if best >= 0 { picks.append(best) }
    }
    return picks.sorted()
}

/// Where a page is: its chunk, and its index among the chunk's pages; `last`: the book's last page.
public struct PagePlace: Sendable, Equatable {
    public var c: Int
    public var index: Int
    public var last: Bool

    public init(c: Int, index: Int, last: Bool = false) {
        self.c = c
        self.index = index
        self.last = last
    }
}

/// Rounding up, forgiving the last bit of a sum of fractions (3.0000000001 pages are 3).
@inline(__always) private func up(_ x: Double) -> Int { Int((x - 1e-9).rounded(.up)) }

public struct PageNumbers: Sendable {
    /// Where each chunk starts and ends, in pages from the start of the book (fractions: inside a page).
    private var starts: [Double] = []
    private var ends: [Double] = []
    /// The last page number there is, or an estimate while the book is still being converted.
    public let total: Int
    /// The last page number that exists now (the end of what's converted).
    public let ready: Int
    public let perPage: Double
    public let complete: Bool

    /// `weights`: one per chunk converted so far. `perPage`: the weight a page
    /// holds (see measure). `estimatedWeight`: the whole book's weight, an
    /// estimate while it's still being converted. `joins(c)`: chunk c goes on
    /// from the one before on its last page instead of starting a page of its own.
    public init(_ weights: [Double], perPage: Double, complete: Bool, estimatedWeight: Double = 0, joins: (Int) -> Bool = { _ in false }) {
        self.perPage = perPage
        self.complete = complete
        var end = 0.0
        var known = 0.0
        for (c, w) in weights.enumerated() {
            let start = c > 0 && joins(c) ? end : Double(up(end))
            end = start + w / perPage
            starts.append(start)
            ends.append(end)
            known += w
        }
        ready = Swift.max(1, up(end))
        total = complete || known <= 0 || estimatedWeight <= known ? ready : Swift.max(ready, Int(jsRound((Double(ready) * estimatedWeight) / known)))
    }

    public var chunks: Int { starts.count }

    /// Number of the first page that starts in chunk `c` (a page belongs to the chunk of its first character).
    public func first(_ c: Int) -> Int {
        c < chunks ? up(starts[c]) + 1 : ready + 1
    }

    /// How many pages start in chunk `c` (none, for a short chunk that goes on from the one before on its last page).
    public func share(_ c: Int) -> Int {
        c < chunks ? Swift.max(0, up(ends[c]) - up(starts[c])) : 0
    }

    /// The number of page `index` of chunk `c` (counted among the pages starting in it), laid out to `pages` pages.
    public func number(_ c: Int, _ index: Int, _ pages: Int) -> Int {
        // The book's last page has the last number, whatever the pages before it got.
        if complete && c == chunks - 1 && index >= pages - 1 { return total }
        return first(c) + Swift.max(0, Swift.min(index, share(c) - 1))
    }

    /// Where page `n` is; nil if that part of the book isn't converted yet.
    public func find(_ n: Int) -> PagePlace? {
        if chunks == 0 { return nil }
        let last = chunks - 1
        if n > ready { return complete ? PagePlace(c: last, index: Swift.max(0, share(last) - 1), last: true) : nil }
        if complete && n == total { return PagePlace(c: last, index: Swift.max(0, n - first(last)), last: true) }
        // The last chunk starting at or before page n that has pages of its own.
        var lo = 0
        var hi = last
        while lo < hi {
            let mid = (lo + hi + 1) >> 1
            if first(mid) <= n { lo = mid } else { hi = mid - 1 }
        }
        while lo > 0 && share(lo) == 0 { lo -= 1 }
        return PagePlace(c: lo, index: Swift.max(0, n - first(lo)))
    }

    /// The page a place `f` (0..1) of the way through chunk `c` is on, as near
    /// as can be told without laying the chunk out.
    public func at(_ c: Int, _ f: Double) -> Int {
        if c >= chunks { return total }
        let pos = starts[c] + Swift.max(0, Swift.min(1, f)) * (ends[c] - starts[c])
        let n = Int((pos + 1e-9).rounded(.down)) + 1
        return Swift.max(1, Swift.min(n, share(c) > 0 ? first(c) + share(c) - 1 : n, total))
    }
}

/// The page a place is on, told from its estimate `n` (PageNumbers.at) and
/// from the pages shown, `page` to `last`, which hold `pos` up to `end` (nil:
/// to the end of the book). What's on them is on them, whatever the estimate.
public func pageBeside(_ n: Int, at: Position, _ pos: Position, _ end: Position?, _ page: Int, _ last: Int) -> Int {
    func before(_ p: Position, _ q: Position) -> Bool { (p.b, p.o) < (q.b, q.o) }
    if before(at, pos) { return min(n, page) }
    if end.map({ before(at, $0) }) ?? true { return max(page, min(n, last)) }
    return max(n, last)
}

/// The page at `f` (0..1) along the book, for the slider: the page shown at
/// `here`, the first and last at the ends, pages spread evenly in between.
public func pageAtFraction(_ f: Double, _ here: Double, _ page: Int, _ total: Int) -> Int {
    let p = Double(page)
    let t = Double(total)
    let n = f <= here ? (here > 0 ? 1 + ((p - 1) * f) / here : 1) : here < 1 ? p + ((t - p) * (f - here)) / (1 - here) : t
    return Int(min(t, max(1, jsRound(n))))
}

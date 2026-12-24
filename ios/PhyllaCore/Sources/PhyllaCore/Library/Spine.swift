import Foundation

// How a book looks standing on a shelf: as wide as it is long, in its cover's
// colour, and always as tall as last time. The same numbers on both phones.

/// The app's ink: text, and the dark half of what can be read on a colour.
public let INK = 0x14233D

/// A long novel (about 1.2 million characters) is as wide as a spine gets.
private let CHARS_PER_POINT = 14_300.0
public let SPINE_WIDTH = SettingRange(min: 28, max: 84)
/// A spine whose title takes two lines is at least this wide.
public let SPINE_TWO_LINES = 40.0
/// A book whose length isn't known yet.
private let SPINE_UNKNOWN = 40.0
/// Titles longer than this take two lines on a spine.
private let LONG_TITLE = 18

/// The same number for the same text on both phones.
public func stableHash(_ s: String) -> Int {
    var h: Int32 = 0
    for u in s.utf16 { h = h &* 31 &+ Int32(u) }
    return abs(Int(h))
}

/// Whether a title is written on two lines.
public func spineTwoLines(_ title: String) -> Bool { title.utf16.count > LONG_TITLE && title.contains(" ") }

/// How wide a book of `chars` characters stands (nil: not known yet).
public func spineWidth(_ chars: Int?, _ title: String) -> Double {
    let w = chars.map { min(SPINE_WIDTH.max, max(SPINE_WIDTH.min, (Double($0) / CHARS_PER_POINT).rounded())) } ?? SPINE_UNKNOWN
    return spineTwoLines(title) ? max(w, SPINE_TWO_LINES) : w
}

/// How tall a book stands, from 134 to 168.
public func spineHeight(_ key: String) -> Double { 134 + Double(stableHash(key) % 35) }

/// The size of a spine's title: larger on a wide one.
public func spineTextSize(_ width: Double, _ title: String) -> Double {
    if spineTwoLines(title) { return width >= 56 ? 16 : 14 }
    return width >= 48 ? 19 : width >= 36 ? 17 : 15
}

private func light(_ rgb: Int) -> Double {
    func c(_ v: Int) -> Double {
        let x = Double(v) / 255
        return x <= 0.04045 ? x / 12.92 : pow((x + 0.055) / 1.055, 2.4)
    }
    return 0.2126 * c((rgb >> 16) & 255) + 0.7152 * c((rgb >> 8) & 255) + 0.0722 * c(rgb & 255)
}

/// Contrast of two colours, 1 to 21.
public func contrast(_ a: Int, _ b: Int) -> Double {
    let (x, y) = (light(a), light(b))
    return (max(x, y) + 0.05) / (min(x, y) + 0.05)
}

private func blend(_ a: Int, _ b: Int, _ t: Double) -> Int {
    func c(_ shift: Int) -> Int {
        let (x, y) = ((a >> shift) & 255, (b >> shift) & 255)
        return Int((Double(x) + Double(y - x) * t).rounded()) << shift
    }
    return c(16) | c(8) | c(0)
}

/// What to write on a colour with: white or ink, whichever reads better.
public func textOn(_ rgb: Int) -> Int { contrast(rgb, 0xFFFFFF) >= contrast(rgb, INK) ? 0xFFFFFF : INK }

/// The bands near a spine's ends: a darker shade, or a lighter one on a nearly black spine.
public func bandOn(_ rgb: Int) -> Int { light(rgb) < 0.03 ? blend(rgb, 0xFFFFFF, 0.2) : blend(rgb, 0, 0.35) }

/// The spine's colour from a cover's pixels (0xRRGGBB): the colour most of it
/// has, the livelier the better, made darker when neither white nor ink reads on it.
public func spineColor(_ pixels: [Int]) -> Int? {
    var groups: [Int: (weight: Double, n: Int, r: Int, g: Int, b: Int)] = [:]
    for p in pixels {
        let (r, g, b) = ((p >> 16) & 255, (p >> 8) & 255, p & 255)
        let key = (r >> 6) << 4 | (g >> 6) << 2 | b >> 6
        var x = groups[key] ?? (0, 0, 0, 0, 0)
        x.weight += 0.25 + Double(max(r, g, b) - min(r, g, b)) / 255
        x.n += 1
        x.r += r
        x.g += g
        x.b += b
        groups[key] = x
    }
    guard let best = groups.max(by: { ($0.value.weight, $1.key) < ($1.value.weight, $0.key) })?.value else { return nil }
    var c = (best.r / best.n) << 16 | (best.g / best.n) << 8 | best.b / best.n
    while contrast(c, textOn(c)) < 4.5 { c = blend(c, 0, 0.08) }
    return c
}

/// The library as shelves: what's being read, then the rest.
public struct ShelfGroups: Sendable, Equatable {
    /// Started and not finished, the last one opened first.
    public var reading: [BookEntry]
    public var unread: [BookEntry]
    public var finished: [BookEntry]
}

public func shelfGroups(_ books: [BookEntry], _ sort: SortKey) -> ShelfGroups {
    let sorted = sortBooks(books, sort)
    return ShelfGroups(
        reading: sortBooks(books.filter { matches($0, .reading) }, .recent), unread: sorted.filter { matches($0, .unread) },
        finished: sorted.filter { matches($0, .finished) })
}

/// The title of the contents entry a block falls under.
public func chapterAt(_ toc: [TocEntry]?, _ b: Int) -> String? {
    var found: String?
    for t in toc ?? [] {
        if t.b <= b { found = t.t } else { break }
    }
    return found
}

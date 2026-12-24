import Foundation

// Moving around a book from the menu: chapter by chapter, or to a page or
// percentage typed in.

/// Block to go to for the previous (-1) or next (1) chapter from `pos`, or
/// nil if there is none. "Previous" first goes back to the start of the
/// current chapter, like turning to its first page.
public func chapterTarget(_ toc: [TocEntry], _ pos: Position, _ dir: Int) -> Int? {
    let b = pos.b
    // Contents entries can be nested or share a block (a part and its first chapter): starts only.
    let starts = Set(toc.map(\.b)).sorted()
    if dir == 1 { return starts.first { $0 > b } }
    let before = starts.filter { $0 <= b }
    guard let current = before.last else { return nil }
    if current < b || pos.o > 0 { return current }
    return before.count >= 2 ? before[before.count - 2] : nil
}

/// Fraction of the book (0..1) for what was typed: a page number ("45", when
/// pages are counted) or a percentage ("45%", or "45" without pages). nil if
/// it isn't one. A page is aimed at its middle.
public func parseGoTo(_ input: String, _ totalPages: Int?) -> Double? {
    // /^\s*(\d+(?:[.,]\d+)?)\s*(%?)\s*$/
    var s = input.jsTrimmed
    var percent = false
    if s.hasSuffix("%") {
        percent = true
        s = String(s.dropLast()).jsTrimmedEnd
    }
    let u = Array(s.utf8)
    guard !u.isEmpty else { return nil }
    var i = 0
    while i < u.count && u[i] >= 0x30 && u[i] <= 0x39 { i += 1 }
    if i == 0 { return nil }
    if i < u.count {
        guard u[i] == 0x2E || u[i] == 0x2C else { return nil }
        let j = i + 1
        var k = j
        while k < u.count && u[k] >= 0x30 && u[k] <= 0x39 { k += 1 }
        if k == j || k != u.count { return nil }
    }
    guard let n = Double(s.replacingOccurrences(of: ",", with: ".")) else { return nil }
    if percent || totalPages == nil { return n >= 0 && n <= 100 ? n / 100 : nil }
    guard n == n.rounded(), n >= 1, n <= Double(totalPages!) else { return nil }
    return (n - 0.5) / Double(totalPages!)
}

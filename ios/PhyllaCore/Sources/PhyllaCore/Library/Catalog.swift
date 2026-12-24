import Foundation

// The free books people can add from inside the app: Project Gutenberg's
// catalog, carried in the app (shared/assets/catalog/gutenberg.bin, made by
// shared/catalog/build_catalog.py) and searched on the phone. Only a book
// someone picks, and the covers shown, come from the network.

public struct CatalogBook: Sendable, Equatable, Hashable, Identifiable {
    public var id: Int
    public var title: String
    public var author: String
    public var lang: String

    /// The book's name on the shelf's side: how a book added from here is known again.
    public var fileName: String { "pg\(id).epub" }
    public var epubURL: URL { URL(string: "https://www.gutenberg.org/ebooks/\(id).epub3.images")! }
    public var coverURL: URL { URL(string: "https://www.gutenberg.org/cache/epub/\(id)/pg\(id).cover.medium.jpg")! }
}

public struct CatalogShelf: Sendable, Equatable, Identifiable {
    public var name: String
    public var books: [CatalogBook]
    public var id: String { name }
}

private let NEWLINE: UInt16 = 0x0A
private let TAB: UInt16 = 0x09
private let SPACE: UInt16 = 0x20

public final class Catalog: Sendable {
    private let text: [UInt16]
    /// `text` folded, unit for unit (see fold).
    private let folded: [UInt16]
    /// Where each book's line starts, best known books first; then the end of the text.
    private let lines: [Int]
    public let shelves: [CatalogShelf]

    public var count: Int { lines.count - 1 }

    /// `packed`: the catalog file (raw deflate). nil if it can't be read.
    public convenience init?(packed: Data) {
        guard let data = try? (packed as NSData).decompressed(using: .zlib) as Data else { return nil }
        self.init(text: String(decoding: data, as: UTF8.self))
    }

    public init(text source: String) {
        let text = Array(source.utf16)
        var starts: [Int] = []
        var heads: [(String, [Int])] = []
        var at = 0
        while at < text.count {
            let end = text[at...].firstIndex(of: NEWLINE) ?? text.count
            if text[at] == 0x23 {  // "#": a shelf
                let parts = String(decoding: text[(at + 1)..<end], as: UTF16.self).split(separator: "\t")
                if parts.count == 2 { heads.append((String(parts[0]), parts[1].split(separator: ",").compactMap { Int($0) })) }
            } else if end > at {
                starts.append(at)
            }
            at = end + 1
        }
        starts.append(text.count + 1)
        self.text = text
        folded = foldUnits(text)
        lines = starts

        // Books on shelves come first in the file, so they're soon found.
        let wanted = Set(heads.flatMap(\.1))
        var found: [Int: CatalogBook] = [:]
        for i in 0..<(starts.count - 1) where found.count < wanted.count {
            if let b = Self.parse(text, starts[i], starts[i + 1] - 1), wanted.contains(b.id) { found[b.id] = b }
        }
        shelves = heads.map { name, ids in CatalogShelf(name: name, books: ids.compactMap { found[$0] }) }.filter { !$0.books.isEmpty }
    }

    private static func parse(_ text: [UInt16], _ start: Int, _ end: Int) -> CatalogBook? {
        let f = String(decoding: text[start..<end], as: UTF16.self).split(separator: "\t", omittingEmptySubsequences: false)
        guard f.count == 4, let id = Int(f[0]) else { return nil }
        return CatalogBook(id: id, title: String(f[1]), author: String(f[2]), lang: String(f[3]))
    }

    /// The part of a line people search: title and author.
    private func searchable(_ line: Int) -> Range<Int> {
        let end = lines[line + 1] - 1
        var a = lines[line]
        while a < end && text[a] != TAB { a += 1 }
        var z = end
        while z > a && text[z - 1] != TAB { z -= 1 }
        return min(a + 1, z)..<max(a + 1, z - 1)
    }

    private func find(_ word: [UInt16], from: Int, to: Int) -> Int? {
        let n = word.count
        if n == 0 || to - from < n { return nil }
        return folded.withUnsafeBufferPointer { t in
            word.withUnsafeBufferPointer { w in
                let first = w[0]
                var i = from
                let last = to - n
                while i <= last {
                    if t[i] == first {
                        var k = 1
                        while k < n && t[i + k] == w[k] { k += 1 }
                        if k == n { return i }
                    }
                    i += 1
                }
                return nil
            }
        }
    }

    private func line(at i: Int) -> Int {
        var a = 0
        var z = lines.count - 1
        while z - a > 1 {
            let m = (a + z) / 2
            if lines[m] <= i { a = m } else { z = m }
        }
        return a
    }

    /// Books whose title and author hold every word of `query`: titles starting
    /// with it first, then the best known; ones holding it as whole words come
    /// before ones where it's a part of others ("poe": Poe before "Poems").
    public func search(_ query: String, limit: Int = 60) -> [CatalogBook] {
        let words = fold(query.nfc).split(whereSeparator: \.isWhitespace).map { Array($0.utf16) }
        // The longest word is in the fewest books.
        guard let rare = words.max(by: { $0.count < $1.count }), !lines.isEmpty else { return [] }
        let whole = Array(words.joined(separator: [SPACE]))
        var ranks: [[Int]] = [[], [], [], []]
        var from = lines[0]
        while ranks[0].count < limit, let hit = find(rare, from: from, to: folded.count) {
            let l = line(at: hit)
            from = lines[l + 1]
            let part = searchable(l)
            guard words.allSatisfy({ find($0, from: part.lowerBound, to: part.upperBound) != nil }) else { continue }
            let starts = part.count >= whole.count && folded[part.lowerBound..<(part.lowerBound + whole.count)].elementsEqual(whole)
            let rank = if starts && !inWord(part.lowerBound + whole.count, part) { 0 }
                else if words.allSatisfy({ holdsWord($0, part) }) { 1 }
                else if starts { 2 }
                else { 3 }
            if ranks[rank].count < limit { ranks[rank].append(l) }
        }
        return ranks.joined().prefix(limit).compactMap { Self.parse(text, lines[$0], lines[$0 + 1] - 1) }
    }

    private func inWord(_ i: Int, _ part: Range<Int>) -> Bool {
        guard part.contains(i) else { return false }
        // Half of a pair is a rare letter: counted as one.
        guard let u = Unicode.Scalar(folded[i]) else { return true }
        return u.properties.isAlphabetic || u.properties.numericType != nil
    }

    private func holdsWord(_ word: [UInt16], _ part: Range<Int>) -> Bool {
        var from = part.lowerBound
        while let i = find(word, from: from, to: part.upperBound) {
            if !inWord(i - 1, part) && !inWord(i + word.count, part) { return true }
            from = i + 1
        }
        return false
    }
}

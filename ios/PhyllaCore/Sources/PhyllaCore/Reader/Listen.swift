import Foundation

// Reading aloud: a book's text cut into pieces for the phone's voices, each
// with its place in the book, so the page can follow what is being said.

/// Characters [s, e) of block `b`, as said.
public struct SpokenPiece: Sendable, Equatable {
    public var b: Int
    public var s: Int
    public var e: Int
    public var text: String

    public init(b: Int, s: Int, e: Int, text: String) {
        self.b = b
        self.s = s
        self.e = e
        self.text = text
    }
}

/// Longer sentences are cut: voices take only so much at once.
private let MAX_PIECE = 600

/// Ends of a piece that aren't the end of a sentence ("Mr. Bennet", "J. Austen").
nonisolated(unsafe) private let ABBREVIATION = /(?:^|[\s(“"‘'])(?:Mr|Mrs|Ms|Dr|St|Prof|Sr|Jr|Mme|Mlle|vs|No|Nr|\p{Lu})\.\s*$/

/// A block's text as it's said: note marks are left out, with blanks in their place so offsets stay the book's.
public func spokenText(_ block: Block) -> String {
    guard let r = block.r else { return "" }
    return r.map { $0.style & Style.sup != 0 && $0.style & Style.link != 0 ? String(repeating: " ", count: $0.text.utf16.count) : $0.text }.joined()
}

/// The sentences of a paragraph, as UTF-16 ranges without the space around them.
public func spokenRanges(_ text: String) -> [Range<Int>] {
    let ns = text as NSString
    var sentences: [NSRange] = []
    ns.enumerateSubstrings(in: NSRange(location: 0, length: ns.length), options: [.bySentences, .substringNotRequired]) { _, r, _, _ in
        if let last = sentences.last, ns.substring(with: last).firstMatch(of: ABBREVIATION) != nil {
            sentences[sentences.count - 1] = NSUnionRange(last, r)
        } else {
            sentences.append(r)
        }
    }
    let u = Array(text.utf16)
    var out: [Range<Int>] = []
    for r in sentences {
        var s = r.location
        let end = r.location + r.length
        while s < end {
            var e = end
            if e - s > MAX_PIECE {
                let cut = s + MAX_PIECE
                e = (s + MAX_PIECE / 2..<cut).last { u[$0] == 0x2C || u[$0] == 0x3B || u[$0] == 0x3A }.map { $0 + 1 } ?? (s + 1..<cut).last { u[$0] == 0x20 } ?? cut
            }
            var a = s
            var z = e
            while a < z && isBlank(u[a]) { a += 1 }
            while z > a && isBlank(u[z - 1]) { z -= 1 }
            // Only rows of stars or dashes are left out.
            if a < z, ns.substring(with: NSRange(location: a, length: z - a)).unicodeScalars.contains(where: { CharacterSet.alphanumerics.contains($0) }) { out.append(a..<z) }
            s = e
        }
    }
    return out
}

private func isBlank(_ c: UInt16) -> Bool { c <= 0x20 || c == 0xA0 || (c >= 0x2000 && c <= 0x200B) || c == 0x3000 }

/// The pieces of a book one after another. `block`: a block of the book (its chunk read if needed), nil when it can't be read; `count`: blocks so far.
public struct ListenScript {
    private let block: (Int) -> Block?
    private let count: () -> Int

    public init(block: @escaping (Int) -> Block?, count: @escaping () -> Int) {
        self.block = block
        self.count = count
    }

    private func pieces(_ b: Int) -> [SpokenPiece] {
        guard let blk = block(b) else { return [] }
        let text = spokenText(blk)
        return spokenRanges(text).map { SpokenPiece(b: b, s: $0.lowerBound, e: $0.upperBound, text: (text as NSString).substring(with: NSRange($0))) }
    }

    /// The first piece to say from `p` on; one that starts before `p` is said from there.
    public func from(_ p: Position) -> SpokenPiece? {
        for b in p.b..<max(p.b, count()) {
            for piece in pieces(b) {
                if b > p.b || piece.s >= p.o { return piece }
                if piece.e > p.o { return SpokenPiece(b: b, s: p.o, e: piece.e, text: (piece.text as NSString).substring(from: p.o - piece.s)) }
            }
        }
        return nil
    }

    public func after(_ p: SpokenPiece) -> SpokenPiece? { from(Position(b: p.b, o: p.e)) }

    /// The piece before `p`; `p`'s own beginning when it's the first of the book.
    public func before(_ p: SpokenPiece) -> SpokenPiece? {
        for b in stride(from: p.b, through: 0, by: -1) {
            if let found = pieces(b).last(where: { b < p.b || $0.e <= p.s }) { return found }
        }
        return from(Position(b: 0, o: 0))
    }
}

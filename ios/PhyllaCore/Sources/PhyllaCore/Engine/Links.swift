import Foundation

// Links inside a book, for the EPUB and FB2 converters: where each element
// id is, and where the links that aren't notes go (Manifest.anchors and
// Manifest.anchorOffsets). Which links are notes each format decides itself.

/// A place marked inside the block being built, filled in when the block is written.
final class MarkedPlace {
    var b: Int
    var o: Int
    init(b: Int, o: Int) {
        self.b = b
        self.o = o
    }
}

final class LinkTargets {
    /// Where each id is (the first time it's seen): its block, and its exact place when it's inside the text (a note's mark).
    private var block = [String: Int]()
    private var place = [String: MarkedPlace]()
    var anchors = [String: Int]()
    var anchorOffsets = [String: Int]()

    func has(_ key: String) -> Bool { block[key] != nil }

    /// The id `key` is in block `b`, at `place` (BookWriter.mark) when that isn't the block's start. Only the first time counts.
    func see(_ key: String, _ b: Int, _ place: MarkedPlace?) {
        if block[key] != nil { return }
        block[key] = b
        if let place { self.place[key] = place }
    }

    /// The block the id is in, if it has been seen.
    func blockOf(_ key: String) -> Int? {
        place[key]?.b ?? block[key]
    }

    /// Link `key` goes to block `b`: to the id's own place there when it's inside that block's text.
    func anchor(_ key: String, _ b: Int) {
        anchors[key] = b
        if let p = place[key], p.b == b, p.o > 0 { anchorOffsets[key] = p.o }
    }

    /// Link `key` goes to where its id is, if the id is in the book's `total` blocks.
    func anchorAtId(_ key: String, _ total: Int) {
        if let b = blockOf(key), b < total { anchor(key, b) }
    }
}

import Foundation

// Text selected on the page, and the highlight tool's strokes, in book
// positions. Offsets are UTF-16 code units.

/// A point in the book: block and character offset in its text.
public struct TextPoint: Sendable, Equatable, Codable, Hashable {
    public var b: Int
    public var o: Int

    public init(b: Int, o: Int) {
        self.b = b
        self.o = o
    }
}

/// A range [s, e) in block `b`'s text.
public struct BlockRange: Sendable, Equatable, Codable, Hashable {
    public var b: Int
    public var s: Int
    public var e: Int

    public init(b: Int, s: Int, e: Int) {
        self.b = b
        self.s = s
        self.e = e
    }
}

public typealias TextOf = (Int) -> String?

/// The highlight ranges for a finger dragged from `a` to `z` (either order,
/// possibly across paragraphs), widened to whole words at both ends. `textOf`
/// gives a block's text, or nil for blocks that aren't text (images).
public func dragRanges(_ a: TextPoint, _ z: TextPoint, _ textOf: TextOf) -> [BlockRange] {
    let (from, to) = a.b < z.b || (a.b == z.b && a.o <= z.o) ? (a, z) : (z, a)
    var out: [BlockRange] = []
    var b = from.b
    while b <= to.b {
        defer { b += 1 }
        guard let str = textOf(b), !str.isEmpty else { continue }
        let text = Array(str.utf16)
        func isSpace(_ i: Int) -> Bool { i < 0 || i >= text.count || isJSSpace(text[i]) }
        var s = b == from.b ? min(from.o, text.count) : 0
        // `to.o` is the character under the finger, so the range ends after it.
        var e = b == to.b ? min(to.o + 1, text.count) : text.count
        // Ends inside a word take the whole word; ends on a space don't reach out.
        if b == from.b && !isSpace(s) { while s > 0 && !isSpace(s - 1) { s -= 1 } }
        if b == to.b && !isSpace(e - 1) { while e < text.count && !isSpace(e) { e += 1 } }
        // Don't start or end on spaces.
        while s < e && isSpace(s) { s += 1 }
        while e > s && isSpace(e - 1) { e -= 1 }
        if e > s { out.append(BlockRange(b: b, s: s, e: e)) }
    }
    return out
}

/// Text selected on the page: its first and last character (inclusive), in
/// reading order, possibly in different paragraphs; not necessarily whole words.
public struct TextSel: Sendable, Equatable, Codable {
    public var a: TextPoint
    public var z: TextPoint

    public init(a: TextPoint, z: TextPoint) {
        self.a = a
        self.z = z
    }
}

/// The selection between two points (either order), widened to whole words; nil if only spaces.
public func selectBetween(_ p: TextPoint, _ q: TextPoint, _ textOf: TextOf) -> TextSel? {
    let r = dragRanges(p, q, textOf)
    guard let first = r.first, let last = r.last else { return nil }
    return TextSel(a: TextPoint(b: first.b, o: first.s), z: TextPoint(b: last.b, o: last.e - 1))
}

/// The ranges a selection covers, one per paragraph.
public func selectionRanges(_ sel: TextSel, _ textOf: TextOf) -> [BlockRange] {
    dragRanges(sel.a, sel.z, textOf)
}

/// The selected text widened to whole words, paragraphs on separate lines.
/// `continues(b)`: block `b` goes on with the paragraph before it.
public func selectionText(_ sel: TextSel, _ textOf: TextOf, _ continues: ((Int) -> Bool)? = nil) -> String {
    guard let whole = selectBetween(sel.a, sel.z, textOf) else { return "" }
    return exactText(whole, textOf, continues)
}

/// Exactly the characters selected, from `a` to `z` (either order),
/// paragraphs on separate lines; the parts of a long paragraph run on.
public func exactText(_ sel: TextSel, _ textOf: TextOf, _ continues: ((Int) -> Bool)? = nil) -> String {
    let (from, to) = sel.a.b < sel.z.b || (sel.a.b == sel.z.b && sel.a.o <= sel.z.o) ? (sel.a, sel.z) : (sel.z, sel.a)
    var out = ""
    var any = false
    var b = from.b
    while b <= to.b {
        defer { b += 1 }
        guard let text = textOf(b), !text.isEmpty else { continue }
        let n = text.utf16.count
        let s = b == from.b ? min(from.o, n) : 0
        // `z` is the last character selected.
        let e = b == to.b ? min(to.o + 1, n) : n
        if e <= s { continue }
        if any && !(continues?(b) ?? false) { out += "\n" }
        out += text.jsSlice(s, e)
        any = true
    }
    return out
}

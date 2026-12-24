import Foundation

// Range arithmetic for highlights inside one block.

public protocol Ranged {
    var id: String { get set }
    var b: Int { get set }
    var s: Int { get set }
    var e: Int { get set }
    /// The highlighted text: the block text from s to e.
    var text: String { get set }
    var note: String? { get set }
}

/// Remove [s, e) of block `b` from every highlight. Highlights inside the range
/// disappear; ones overlapping an edge are trimmed (and lose the spaces left at
/// their cut ends); one spanning the whole range is split in two: the right
/// part gets `newId()`, and the note stays with the left one.
public func cutRange<T: Ranged>(_ list: [T], _ b: Int, _ s: Int, _ e: Int, _ newId: () -> String) -> [T] {
    var out: [T] = []
    for h in list {
        if h.b != b || h.e <= s || e <= h.s {
            out.append(h)
            continue
        }
        // What's left of a highlight, without the spaces at its ends (none if only spaces).
        func part(_ from: Int, _ to: Int, _ id: String) -> T? {
            let t = h.text.jsSlice(from - h.s, to - h.s)
            let lead = t.utf16.count - t.jsTrimmedStart.utf16.count
            let kept = t.jsTrimmed
            guard !kept.isEmpty else { return nil }
            var p = h
            p.id = id
            p.s = from + lead
            p.e = from + lead + kept.utf16.count
            p.text = kept
            return p
        }
        let left = h.s < s ? part(h.s, s, h.id) : nil
        let right = e < h.e ? part(e, h.e, left != nil ? newId() : h.id) : nil
        if let left { out.append(left) }
        if var right {
            if left != nil { right.note = nil }
            out.append(right)
        }
    }
    return out
}

import Foundation

// Notes and bookmarks on the progress slider: where they are, and the one a
// drag stops at. Pure.

/// A note, in its highlight's colour, or (nil) a bookmark.
public struct SliderStop: Sendable, Equatable {
    public var f: Double
    public var pos: Position
    public var color: HighlightColor?

    public init(f: Double, pos: Position, color: HighlightColor?) {
        self.f = f
        self.pos = pos
        self.color = color
    }
}

public func sliderStops(_ kept: [Kept], _ fractions: [String: Double]) -> [SliderStop] {
    kept.compactMap { k in
        guard let f = fractions[k.id] else { return nil }
        switch k {
        case .page: return SliderStop(f: f, pos: k.pos, color: nil)
        case .passage(let h): return hasNote(h) ? SliderStop(f: f, pos: k.pos, color: h.color) : nil
        }
    }
}

/// The stop nearest `f`, if it's `within` of it.
public func stopAt(_ stops: [SliderStop], _ f: Double, within: Double) -> SliderStop? {
    stops.min { abs($0.f - f) < abs($1.f - f) }.flatMap { abs($0.f - f) <= within ? $0 : nil }
}

/// About how far into a book block `b` is, from its manifest alone.
public func roughFraction(_ m: Manifest, _ b: Int) -> Double {
    guard let i = m.chunks.lastIndex(where: { ($0.first ?? 0) <= b }), m.totalChars > 0, m.chunks[i].count > 1 else { return 0 }
    let first = m.chunks[i][0]
    let chars = Double(m.chunks[i][1])
    let next = i + 1 < m.chunks.count && m.chunks[i + 1].count > 1 ? m.chunks[i + 1] : [m.totalBlocks, m.totalChars]
    let inside = Double(b - first) / Double(max(1, next[0] - first))
    return min(1, max(0, (chars + inside * (Double(next[1]) - chars)) / Double(m.totalChars)))
}

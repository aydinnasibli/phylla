import Foundation

// Full-text search over a converted book, chunk by chunk in the background.
// Results stream in as they're found, so the first hits in a 100 MB book show
// up immediately while the rest is still being searched. Capitals, accents
// and the Turkish dotted and dotless i make no difference ("ilik" finds
// "ILIK" and "ılık"), and offsets in the folded text are offsets in the book's.

public struct Hit: Sendable, Equatable {
    public var b: Int
    /// Offset of the match in the block's text (UTF-16).
    public var o: Int
    public var len: Int
    public var before: String
    public var match: String
    public var after: String
}

public let MAX_HITS = 1000
private let CONTEXT = 40

/// A query as it's matched: trimmed, composed (NFC, as the book's text is) and folded.
public func foldQuery(_ query: String) -> String {
    fold(query.jsTrimmed.nfc)
}

/// All matches of an already-folded query in one block.
public func findInBlock(_ block: Block, _ b: Int, _ q: String, _ out: inout [Hit], _ limit: Int) {
    guard block.r != nil else { return }
    let text = block.text
    let units = Array(text.utf16)
    let hay = foldUnits(units)
    let needle = Array(q.utf16)
    guard !needle.isEmpty else { return }
    var i = utf16IndexOf(hay, needle)
    while i >= 0 && out.count < limit {
        let from = max(0, i - CONTEXT)
        let to = min(units.count, i + needle.count + CONTEXT)
        func s(_ a: Int, _ z: Int) -> String { utf16String(units[a..<z]) }
        out.append(
            Hit(
                b: b, o: i, len: needle.count,
                before: (from > 0 ? "…" : "") + s(from, i).jsCollapsedSpaces,
                match: s(i, i + needle.count),
                after: s(i + needle.count, to).jsCollapsedSpaces + (to < units.count ? "…" : "")))
        i = utf16IndexOf(hay, needle, from: i + needle.count)
    }
}

public struct SearchProgress: Sendable {
    public var hits: [Hit]
    /// Fraction of chunks searched.
    public var done: Double
    public var finished: Bool
}

/// Search the book's chunks in order, calling `onUpdate` as hits come in (at
/// most every 150 ms) and once at the end. Stops when the task is cancelled.
/// `load(i)`: chunk i's blocks; a missing or damaged chunk (it throws) is skipped.
/// `load` and `chunkStart` are called from several threads at once.
public func searchChunks(
    count: Int, chunkStart: @escaping @Sendable (Int) -> Int, load: @escaping @Sendable (Int) throws -> [Block], query: String,
    onUpdate: (SearchProgress) -> Void
) async {
    let q = foldQuery(query)
    if q.utf16.count < 2 {
        onUpdate(SearchProgress(hits: [], done: 1, finished: true))
        return
    }
    var hits: [Hit] = []
    var lastPublish = Date.distantPast
    var i = 0
    while i < count && !Task.isCancelled && hits.count < MAX_HITS {
        // A window of chunks is searched on several cores at once (reading, parsing and folding a
        // chunk cost about the same, so no one step is worth speeding up alone); hits keep book order.
        let end = min(count, i + SEARCH_WINDOW)
        var found = [[Hit]](repeating: [], count: end - i)
        await withTaskGroup(of: (Int, [Hit]).self) { group in
            for c in i..<end {
                group.addTask {
                    if Task.isCancelled { return (c, []) }
                    // Every chunk is parsed: matching the raw JSON would miss words split
                    // across style runs, like a bold first letter.
                    guard let blocks = try? load(c) else { return (c, []) }
                    var out: [Hit] = []
                    let first = chunkStart(c)
                    for (k, blk) in blocks.enumerated() where out.count < MAX_HITS { findInBlock(blk, first + k, q, &out, MAX_HITS) }
                    return (c, out)
                }
            }
            for await (c, out) in group { found[c - i] = out }
        }
        if Task.isCancelled { return }
        for f in found where hits.count < MAX_HITS { hits.append(contentsOf: f.prefix(MAX_HITS - hits.count)) }
        i = end
        let now = Date()
        if now.timeIntervalSince(lastPublish) > 0.15 {
            lastPublish = now
            onUpdate(SearchProgress(hits: hits, done: Double(i) / Double(count), finished: false))
        }
    }
    if !Task.isCancelled { onUpdate(SearchProgress(hits: hits, done: 1, finished: true)) }
}

private let SEARCH_WINDOW = 32

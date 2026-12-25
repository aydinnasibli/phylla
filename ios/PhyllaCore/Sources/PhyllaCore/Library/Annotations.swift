import Foundation

// Bookmarks and highlights (with optional notes), stored per book in
// books/<id>/annotations.json. Positions use block index + character offset
// (UTF-16) within the block, so they survive font and layout changes.

public struct Bookmark: Codable, Sendable, Equatable, Hashable {
    public var id: String
    public var b: Int
    public var o: Int
    public var snippet: String
    public var chapter: String?
    public var createdAt: Double
    /// What the reader calls it.
    public var name: String?

    public init(id: String, b: Int, o: Int, snippet: String, chapter: String? = nil, createdAt: Double, name: String? = nil) {
        self.id = id
        self.b = b
        self.o = o
        self.snippet = snippet
        self.chapter = chapter
        self.createdAt = createdAt
        self.name = name
    }
}

public struct Highlight: Codable, Sendable, Equatable, Hashable, Ranged {
    public var id: String
    /// Block index and [s, e) character range inside it.
    public var b: Int
    public var s: Int
    public var e: Int
    public var color: HighlightColor
    public var text: String
    public var note: String?
    public var chapter: String?
    public var createdAt: Double

    public init(id: String, b: Int, s: Int, e: Int, color: HighlightColor, text: String, note: String? = nil, chapter: String? = nil, createdAt: Double) {
        self.id = id
        self.b = b
        self.s = s
        self.e = e
        self.color = color
        self.text = text
        self.note = note
        self.chapter = chapter
        self.createdAt = createdAt
    }

    public init(from decoder: Decoder) throws {
        let c = try decoder.container(keyedBy: CodingKeys.self)
        id = try c.decode(String.self, forKey: .id)
        b = try c.decode(Int.self, forKey: .b)
        s = try c.decode(Int.self, forKey: .s)
        e = try c.decode(Int.self, forKey: .e)
        // A colour from another version is drawn in the first one rather than lost.
        color = (try? c.decode(HighlightColor.self, forKey: .color)) ?? .yellow
        text = (try? c.decode(String.self, forKey: .text)) ?? ""
        note = try? c.decodeIfPresent(String.self, forKey: .note)
        chapter = try? c.decodeIfPresent(String.self, forKey: .chapter)
        createdAt = (try? c.decode(Double.self, forKey: .createdAt)) ?? 0
    }
}

/// Elements that decode; damaged ones are left out rather than losing the rest.
struct Lossy<T: Decodable>: Decodable {
    var items: [T]

    init(from decoder: Decoder) throws {
        var c = try decoder.unkeyedContainer()
        var out: [T] = []
        while !c.isAtEnd {
            if let v = try? c.decode(T.self) {
                out.append(v)
            } else {
                _ = try? c.decode(JSONValue.self)
            }
        }
        items = out
    }
}

public struct Annotations: Codable, Sendable, Equatable {
    public var bookmarks: [Bookmark]
    public var highlights: [Highlight]

    public init(bookmarks: [Bookmark] = [], highlights: [Highlight] = []) {
        self.bookmarks = bookmarks
        self.highlights = highlights
    }

    public init(from decoder: Decoder) throws {
        let c = try decoder.container(keyedBy: CodingKeys.self)
        bookmarks = try c.decode(Lossy<Bookmark>.self, forKey: .bookmarks).items
        highlights = try c.decode(Lossy<Highlight>.self, forKey: .highlights).items
    }

    public static let empty = Annotations()
}

private func byPosition(_ ab: Int, _ ao: Int, _ bb: Int, _ bo: Int) -> Bool {
    ab != bb ? ab < bb : ao < bo
}

func sortedHighlights(_ h: [Highlight]) -> [Highlight] {
    // (A stable sort, as Array.prototype.sort is.)
    h.enumerated().sorted { x, y in
        if x.element.b != y.element.b || x.element.s != y.element.s { return byPosition(x.element.b, x.element.s, y.element.b, y.element.s) }
        return x.offset < y.offset
    }.map(\.element)
}

func sortedBookmarks(_ m: [Bookmark]) -> [Bookmark] {
    m.enumerated().sorted { x, y in
        if x.element.b != y.element.b || x.element.o != y.element.o { return byPosition(x.element.b, x.element.o, y.element.b, y.element.o) }
        return x.offset < y.offset
    }.map(\.element)
}

public func nowMs() -> Double { (Date().timeIntervalSince1970 * 1000).rounded(.down) }

/// Every book's annotations, read on first use and kept. The app wraps this in its own observable model.
@MainActor public final class AnnotationStore {
    public let storage: Storage
    private var cache: [String: Annotations] = [:]
    private var byBlock: [String: [Int: [Highlight]]] = [:]
    /// Books whose latest annotations aren't on disk yet (a save failed: storage full, file locked).
    private var unsaved: Set<String> = []
    /// Told the person that saving fails; not again until a save works.
    private var warned = false
    /// Bumped on every change, for screens that show several books' annotations.
    public private(set) var version = 0
    /// Called after every change, with the book's id.
    public var onChange: ((String) -> Void)?

    public init(storage: Storage) {
        self.storage = storage
    }

    private func file(_ id: String) -> URL { storage.bookDir(id).appendingPathComponent("annotations.json") }

    public func annotations(_ bookId: String) -> Annotations {
        if let a = cache[bookId] { return a }
        let a = readJson(file(bookId), as: Annotations.self) ?? .empty
        cache[bookId] = a
        return a
    }

    private func write(_ bookId: String) -> Bool {
        guard let a = cache[bookId] else { return true }
        do {
            try writeJson(file(bookId), encoding: a)
            unsaved.remove(bookId)
            return true
        } catch {
            // The book was deleted meanwhile: nothing to keep.
            if !fileExists(storage.bookDir(bookId)) {
                unsaved.remove(bookId)
                return true
            }
            unsaved.insert(bookId)
            return false
        }
    }

    /// Write annotations whose earlier save failed. Called before every save and
    /// when the app goes to the background. Returns whether everything is saved.
    @discardableResult
    public func flush() -> Bool {
        for id in unsaved { _ = write(id) }
        if unsaved.isEmpty { warned = false }
        return unsaved.isEmpty
    }

    private func save(_ bookId: String, _ a: Annotations) {
        cache[bookId] = a
        byBlock[bookId] = nil
        // The change stays in memory (and on screen) and is written again later:
        // a highlight must not vanish when the app is next closed.
        flush()
        if !write(bookId) && !warned {
            warned = true
            notice(
                "Couldn’t save",
                "Your highlights and bookmarks couldn’t be saved, probably because the phone is out of space. They’re kept while the app is open and saved as soon as there’s room."
            )
        } else if unsaved.isEmpty {
            warned = false
        }
        version += 1
        onChange?(bookId)
    }

    /// Highlights grouped by block, for drawing. Stable until annotations change.
    public func highlightsByBlock(_ bookId: String) -> [Int: [Highlight]] {
        if let m = byBlock[bookId] { return m }
        var m: [Int: [Highlight]] = [:]
        for h in annotations(bookId).highlights { m[h.b, default: []].append(h) }
        byBlock[bookId] = m
        return m
    }

    @discardableResult
    public func addBookmark(_ bookId: String, b: Int, o: Int, snippet: String, chapter: String? = nil) -> Bookmark {
        var a = annotations(bookId)
        let bm = Bookmark(id: newId(), b: b, o: o, snippet: snippet, chapter: chapter, createdAt: nowMs())
        a.bookmarks = sortedBookmarks(a.bookmarks + [bm])
        save(bookId, a)
        return bm
    }

    /// Name a bookmark; "" takes the name off.
    public func nameBookmark(_ bookId: String, _ id: String, _ name: String) {
        var a = annotations(bookId)
        guard let i = a.bookmarks.firstIndex(where: { $0.id == id }) else { return }
        let said = name.trimmingCharacters(in: .whitespacesAndNewlines)
        a.bookmarks[i].name = said.isEmpty ? nil : said
        save(bookId, a)
    }

    public func removeBookmark(_ bookId: String, _ id: String) {
        var a = annotations(bookId)
        a.bookmarks.removeAll { $0.id == id }
        save(bookId, a)
    }

    @discardableResult
    public func addHighlight(_ bookId: String, b: Int, s: Int, e: Int, color: HighlightColor, text: String, note: String? = nil, chapter: String? = nil)
        -> Highlight
    {
        var a = annotations(bookId)
        let full = Highlight(id: newId(), b: b, s: s, e: e, color: color, text: text, note: note, chapter: chapter, createdAt: nowMs())
        // The new highlight takes over its range; older ones keep the parts outside it.
        let rest = cutRange(a.highlights, b, s, e, { newId() })
        a.highlights = sortedHighlights(rest + [full])
        save(bookId, a)
        return full
    }

    /// The highlights with a note (or comments: `isNoted`) that highlighting
    /// [s, e) of block `b` would take over whole (addHighlight), losing them: to ask first.
    public func notedHighlightsTakenOver(_ bookId: String, _ b: Int, _ s: Int, _ e: Int, isNoted: (Highlight) -> Bool = hasNote) -> [Highlight] {
        let noted = annotations(bookId).highlights.filter { $0.b == b && isNoted($0) }
        if noted.isEmpty { return [] }
        // A part left over keeps the highlight's id (and note); a right-hand part split off gets another.
        let kept = Set(cutRange(noted, b, s, e, { "" }).map(\.id))
        return noted.filter { !kept.contains($0.id) }
    }

    /// Remove highlighting from [s, e) of a block, trimming or splitting highlights.
    public func clearHighlightRange(_ bookId: String, _ b: Int, _ s: Int, _ e: Int) {
        var a = annotations(bookId)
        a.highlights = sortedHighlights(cutRange(a.highlights, b, s, e, { newId() }))
        save(bookId, a)
    }

    /// Change a highlight's colour and/or note (a note of nil leaves it; "" keeps an empty note, as the JS does).
    public func updateHighlight(_ bookId: String, _ id: String, color: HighlightColor? = nil, note: String? = nil) {
        var a = annotations(bookId)
        a.highlights = a.highlights.map {
            guard $0.id == id else { return $0 }
            var h = $0
            if let color { h.color = color }
            if let note { h.note = note }
            return h
        }
        save(bookId, a)
    }

    public func removeHighlight(_ bookId: String, _ id: String) {
        var a = annotations(bookId)
        a.highlights.removeAll { $0.id == id }
        save(bookId, a)
    }

    /// Add annotations from a backup: ones already here (same id) stay as they
    /// are, the others are added. Returns how many were added.
    @discardableResult
    public func merge(_ bookId: String, _ incoming: Annotations) -> Int {
        let a = annotations(bookId)
        let hl = Set(a.highlights.map(\.id))
        let bm = Set(a.bookmarks.map(\.id))
        let highlights = incoming.highlights.filter { !hl.contains($0.id) }
        let bookmarks = incoming.bookmarks.filter { !bm.contains($0.id) }
        if highlights.isEmpty && bookmarks.isEmpty { return 0 }
        save(bookId, Annotations(bookmarks: sortedBookmarks(a.bookmarks + bookmarks), highlights: sortedHighlights(a.highlights + highlights)))
        return highlights.count + bookmarks.count
    }

    /// Put annotations in place of a book's own: its marks moved onto a new
    /// conversion of it. Unlike an edit, saved at once or not at all: a failed
    /// write throws and changes nothing.
    public func replace(_ bookId: String, _ a: Annotations) throws {
        let sorted = Annotations(bookmarks: sortedBookmarks(a.bookmarks), highlights: sortedHighlights(a.highlights))
        try writeJson(file(bookId), encoding: sorted)
        unsaved.remove(bookId)
        cache[bookId] = sorted
        byBlock[bookId] = nil
        version += 1
        onChange?(bookId)
    }

    public func forget(_ bookId: String) {
        unsaved.remove(bookId)
        cache[bookId] = nil
        byBlock[bookId] = nil
    }
}

import Foundation

// What was kept in a book, as one list in the book's order: its highlights,
// notes and bookmarks. Pure.

/// The highlight has a note worth keeping.
public func hasNote(_ h: Highlight) -> Bool { !(h.note?.jsTrimmed.isEmpty ?? true) }

extension Bookmark {
    /// The bookmark's name, if it was given one.
    public var title: String? { (name?.jsTrimmed.isEmpty ?? true) ? nil : name }
}

public enum Kept: Sendable, Equatable, Identifiable {
    case passage(Highlight)
    case page(Bookmark)

    public var id: String {
        switch self {
        case .passage(let h): h.id
        case .page(let bm): bm.id
        }
    }

    public var pos: Position {
        switch self {
        case .passage(let h): Position(b: h.b, o: h.s)
        case .page(let bm): Position(b: bm.b, o: bm.o)
        }
    }

    public var chapter: String? {
        switch self {
        case .passage(let h): h.chapter
        case .page(let bm): bm.chapter
        }
    }

    public var createdAt: Double {
        switch self {
        case .passage(let h): h.createdAt
        case .page(let bm): bm.createdAt
        }
    }
}

public enum KeptFilter: String, CaseIterable, Sendable, Hashable {
    case all = "All"
    case notes = "Notes"
    case bookmarks = "Bookmarks"
}

public struct KeptCount: Sendable, Equatable {
    public var notes: Int
    /// The ones without a note.
    public var highlights: Int
    public var bookmarks: Int

    public init(notes: Int, highlights: Int, bookmarks: Int) {
        self.notes = notes
        self.highlights = highlights
        self.bookmarks = bookmarks
    }

    public init(_ a: Annotations) {
        notes = a.highlights.filter(hasNote).count
        highlights = a.highlights.count - notes
        bookmarks = a.bookmarks.count
    }

    public var all: Int { notes + highlights + bookmarks }

    public func of(_ f: KeptFilter) -> Int {
        switch f {
        case .all: all
        case .notes: notes
        case .bookmarks: bookmarks
        }
    }

    /// "3 notes, 1 highlight, 1 bookmark".
    public var line: String {
        [(notes, "note"), (highlights, "highlight"), (bookmarks, "bookmark")].filter { $0.0 > 0 }.map { "\($0.0) \($0.1)\($0.0 == 1 ? "" : "s")" }
            .joined(separator: ", ")
    }
}

public func keptIn(_ a: Annotations, _ filter: KeptFilter = .all) -> [Kept] {
    let passages: [Highlight] =
        switch filter {
        case .all: a.highlights
        case .notes: a.highlights.filter(hasNote)
        case .bookmarks: []
        }
    let list = (filter == .notes ? [] : a.bookmarks.map(Kept.page)) + passages.map(Kept.passage)
    return list.enumerated().sorted { x, y in
        let (p, q) = (x.element.pos, y.element.pos)
        return (p.b, p.o, x.offset) < (q.b, q.o, y.offset)
    }.map(\.element)
}

/// How many of `list` come before `pos`: "You are here" goes after them.
public func keptBefore(_ list: [Kept], _ pos: Position) -> Int {
    list.filter { ($0.pos.b, $0.pos.o) < (pos.b, pos.o) }.count
}

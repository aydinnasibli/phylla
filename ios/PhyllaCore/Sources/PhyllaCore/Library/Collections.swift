import Foundation

// User-made collections (shelves) and the library's view preferences, in shelves.json.

public struct Collection: Codable, Sendable, Equatable, Hashable, Identifiable {
    public var id: String
    public var name: String

    public init(id: String, name: String) {
        self.id = id
        self.name = name
    }
}

public enum SortKey: String, Codable, Sendable, CaseIterable {
    case recent, added, title, author, progress

    public var label: String {
        switch self {
        case .recent: "Recently read"
        case .added: "Recently added"
        case .title: "Title"
        case .author: "Author"
        case .progress: "Progress"
        }
    }
}

public enum ViewMode: String, Codable, Sendable { case grid, list }

public struct Shelves: Codable, Sendable, Equatable {
    public var collections: [Collection] = []
    public var sort: SortKey = .recent
    public var view: ViewMode = .grid

    public init() {}

    /// shelves.json checked field by field: a sort or view this version doesn't
    /// have would leave the library screen with nothing to draw.
    public init(from decoder: Decoder) throws {
        let raw = (try? JSONValue(from: decoder))?.objectValue ?? [:]
        collections = (raw["collections"]?.arrayValue ?? []).compactMap {
            guard let o = $0.objectValue, let id = o["id"]?.stringValue, let name = o["name"]?.stringValue else { return nil }
            return Collection(id: id, name: name)
        }
        sort = raw["sort"]?.stringValue.flatMap(SortKey.init(rawValue:)) ?? .recent
        view = raw["view"]?.stringValue == "list" ? .list : .grid
    }
}

@MainActor public final class CollectionsStore {
    public let file: URL
    private let library: LibraryStore
    public private(set) var shelves: Shelves
    public var onChange: ((Shelves) -> Void)?

    public init(storage: Storage, library: LibraryStore) {
        file = storage.file("shelves.json")
        self.library = library
        shelves = readJson(file, as: Shelves.self) ?? Shelves()
    }

    private func set(_ change: (inout Shelves) -> Void) {
        change(&shelves)
        saveJson(file, encoding: shelves)
        onChange?(shelves)
    }

    public func setSort(_ sort: SortKey) { set { $0.sort = sort } }

    public func setView(_ view: ViewMode) { set { $0.view = view } }

    /// The collection with this name, made if there is none (restoring a backup).
    public func collectionNamed(_ name: String) -> Collection {
        shelves.collections.first { $0.name == name } ?? createCollection(name)
    }

    @discardableResult
    public func createCollection(_ name: String) -> Collection {
        let c = Collection(id: newId(), name: name)
        set { $0.collections.append(c) }
        return c
    }

    public func renameCollection(_ id: String, _ name: String) {
        set { $0.collections = $0.collections.map { $0.id == id ? Collection(id: id, name: name) : $0 } }
    }

    public func deleteCollection(_ id: String) {
        set { $0.collections.removeAll { $0.id == id } }
        for b in library.books where b.collections?.contains(id) == true {
            library.update(b.id) { $0.collections = $0.collections?.filter { $0 != id } }
        }
    }

    public func toggleInCollection(_ bookId: String, _ collectionId: String) {
        guard let b = library.book(bookId) else { return }
        let has = b.collections?.contains(collectionId) == true
        library.update(bookId) { $0.collections = has ? $0.collections!.filter { $0 != collectionId } : ($0.collections ?? []) + [collectionId] }
    }
}

/// Built-in filters plus user collections.
public enum Filter: Sendable, Hashable {
    case all, reading, unread, finished
    case collection(String)
}

public func isFinished(_ b: BookEntry) -> Bool {
    b.finished ?? ((b.percent ?? 0) >= 0.995)
}

/// The book being read: the last one opened that isn't finished.
public func currentBook(_ books: [BookEntry]) -> BookEntry? {
    books.filter { ($0.percent ?? 0) > 0 && !isFinished($0) && $0.status != .error }.max { $0.openedAt < $1.openedAt }
}

public func matches(_ b: BookEntry, _ f: Filter) -> Bool {
    switch f {
    case .all: true
    case .reading: !isFinished(b) && (b.percent ?? 0) > 0
    case .unread: !isFinished(b) && (b.percent ?? 0) <= 0
    case .finished: isFinished(b)
    case .collection(let id): b.collections?.contains(id) == true
    }
}

/// Compares titles and names as the phone's language sorts them, ignoring case (not accents).
private func compare(_ a: String, _ b: String, _ locale: Locale) -> ComparisonResult {
    a.compare(b, options: [.caseInsensitive], range: nil, locale: locale)
}

/// Books sorted by `key` (a stable sort).
public func sortBooks(_ books: [BookEntry], _ key: SortKey, locale: Locale = .current) -> [BookEntry] {
    let indexed = Array(books.enumerated())
    func stable(_ less: (BookEntry, BookEntry) -> Bool?) -> [BookEntry] {
        indexed.sorted { x, y in less(x.element, y.element) ?? (x.offset < y.offset) }.map(\.element)
    }
    func by(_ a: Double, _ b: Double) -> Bool? { a == b ? nil : a > b }
    switch key {
    case .recent: return stable { by($0.openedAt, $1.openedAt) }
    case .added: return stable { by($0.addedAt, $1.addedAt) }
    case .progress: return stable { by($0.percent ?? 0, $1.percent ?? 0) }
    case .title, .author:
        // Books without an author go last.
        return stable { x, y in
            let xa = x.author.jsTrimmed
            let ya = y.author.jsTrimmed
            if key == .author && xa.isEmpty != ya.isEmpty { return !xa.isEmpty }
            if key == .author {
                let c = compare(xa, ya, locale)
                if c != .orderedSame { return c == .orderedAscending }
            }
            let c = compare(x.title.jsTrimmed, y.title.jsTrimmed, locale)
            return c == .orderedSame ? nil : c == .orderedAscending
        }
    }
}

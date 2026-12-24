import Foundation

// A book's data from a backup (see Backup), put back on the book: at once if
// it's on this device, otherwise kept in restore.json until the same book
// file is added (LibraryImport). Books are recognised by their file's
// fingerprint, whatever the file is called. Marks are block numbers of the
// conversion the backup was made from: where this device's conversion of the
// book is another (another converter version), they are found again by their
// text once the book is ready (Remap).

/// An anchor as a backup keeps it: a highlight's leaves out its text (it's the highlight's own).
public struct SavedAnchor: Codable, Sendable, Equatable {
    public var at: Double?
    public var b: Int?
    public var o: Int?
    public var text: String?
    public var before: String?
    public var after: String?

    public init(at: Double? = nil, b: Int? = nil, o: Int? = nil, text: String? = nil, before: String? = nil, after: String? = nil) {
        self.at = at
        self.b = b
        self.o = o
        self.text = text
        self.before = before
        self.after = after
    }

    init(_ a: Anchor) {
        self.init(at: a.at, b: a.b, o: a.o, text: a.text, before: a.before, after: a.after)
    }
}

/// What a backup keeps of one book.
public struct SavedBook: Codable, Sendable, Equatable {
    /// The book file's fingerprint (fingerprintOf).
    public var fp: String
    public var title: String
    public var author: String
    public var titleEdited: Bool?
    /// ENGINE_VERSION of the conversion the block numbers below belong to.
    public var engine: Int?
    public var position: Position?
    public var percent: Double?
    public var finished: Bool?
    public var finishedAt: Double?
    public var unshared: Bool?
    public var openedAt: Double?
    /// Collection names in a backup file; collection ids once restored.
    public var collections: [String]?
    public var annotations: Annotations
    /// Where each mark is in that conversion, with its text and the text around
    /// it (`h<id>`, `m<id>`, `place`), to find it in another one.
    public var anchors: [String: SavedAnchor]?
    /// The book's language as set by hand.
    public var lang: String?
    public var stats: BookStats?

    public init(fp: String, title: String, author: String, annotations: Annotations) {
        self.fp = fp
        self.title = title
        self.author = author
        self.annotations = annotations
    }
}

/// Data from backups for books not on this device yet (restore.json).
@MainActor public final class PendingRestores {
    private let file: URL
    private var pending: [SavedBook]?

    public init(storage: Storage) {
        file = storage.file("restore.json")
    }

    private func all() -> [SavedBook] {
        if let pending { return pending }
        let saved = readJson(file, valid: { $0.arrayValue != nil })?.arrayValue ?? []
        let list = saved.compactMap { v -> SavedBook? in
            guard let o = v.objectValue, o["fp"]?.stringValue != nil, let a = o["annotations"]?.objectValue, a["highlights"]?.arrayValue != nil,
                a["bookmarks"]?.arrayValue != nil, let data = try? JSONEncoder().encode(v)
            else { return nil }
            return try? JSONDecoder().decode(SavedBook.self, from: data)
        }
        pending = list
        return list
    }

    private func set(_ list: [SavedBook]) -> Bool {
        pending = list
        return saveJson(file, encoding: list)
    }

    /// Keep data for books that aren't on this device yet. A later backup of the
    /// same book replaces an earlier one. False if it couldn't be saved (the
    /// device is full): it's kept only until the app is closed.
    @discardableResult
    public func add(_ list: [SavedBook]) -> Bool {
        let fps = Set(list.map(\.fp))
        return set(all().filter { !fps.contains($0.fp) } + list)
    }

    public var list: [SavedBook] { all() }

    func take(_ fp: String) -> SavedBook? { all().first { $0.fp == fp } }

    func drop(_ fp: String) { _ = set(all().filter { $0.fp != fp }) }
}

/// A backup's marks and place, to be found by their text on another
/// conversion of the book. `hadPlace`: the book had a reading place of its own
/// when the backup was restored.
public func savedMarkSet(_ saved: SavedBook, hadPlace: Bool? = nil) -> MarkSet {
    let highlights = saved.annotations.highlights
    let bookmarks = saved.annotations.bookmarks
    var anchors = savedAnchors(marksOf(highlights, bookmarks, saved.position))
    // A backup from before anchors were kept: the place is best found at the same share of the book.
    if anchors["place"] != nil, let p = saved.percent { anchors["place"] = Anchor(at: p, text: "") }
    for (key, a) in saved.anchors ?? [:] {
        guard let here = anchors[key] else { continue }
        anchors[key] = Anchor(at: a.at, b: a.b, o: a.o, text: a.text ?? here.text, before: a.before, after: a.after)
    }
    return MarkSet(
        merge: true, highlights: highlights, bookmarks: bookmarks, anchors: anchors,
        place: saved.position.map { MarkSet.Place(position: $0, percent: saved.percent, openedAt: saved.openedAt, hadPlace: hadPlace) })
}

/// Changes to a library entry.
typealias EntryPatch = (inout BookEntry) -> Void

extension Library {
    /// Put saved data on a book in the library: its annotations and stats are
    /// added; the returned changes are for its library entry. The saved reading
    /// place wins when it is newer, or the book has none yet. `here`: the
    /// converter version of the book's conversion on this device (the one it is
    /// about to get, for a book being converted); when it isn't the backup's,
    /// the marks and place wait in marks.json, to be found by their text once
    /// the book is ready. Throws if they can't be saved.
    func applySaved(_ bookId: String, _ current: BookEntry, _ saved: SavedBook, here: Int?) throws -> EntryPatch {
        var changes: [EntryPatch] = []
        let marks = !saved.annotations.highlights.isEmpty || !saved.annotations.bookmarks.isEmpty || saved.position != nil
        if marks && (saved.engine == nil || saved.engine != here) {
            try queueMarks(bookId, savedMarkSet(saved, hadPlace: current.position != nil))
            changes.append { $0.marksWaiting = true }
        } else {
            annotations.merge(bookId, saved.annotations)
            if let pos = saved.position, current.position == nil || (saved.openedAt ?? 0) > current.openedAt {
                let openedAt = max(current.openedAt, saved.openedAt ?? 0)
                changes.append {
                    $0.position = pos
                    if let p = saved.percent { $0.percent = p }
                    $0.openedAt = openedAt
                }
            }
        }
        if let s = saved.stats { stats.mergeBookStats(bookId, s) }
        if saved.finished == true && current.finished != true {
            changes.append {
                $0.finished = true
                $0.finishedAt = saved.finishedAt
            }
        }
        if saved.unshared == true && current.unshared == nil { changes.append { $0.unshared = true } }
        if saved.titleEdited == true && current.titleEdited != true {
            changes.append {
                $0.title = saved.title
                $0.author = saved.author
                $0.titleEdited = true
            }
        }
        if let l = saved.lang, current.lang == nil { changes.append { $0.lang = l } }
        let mine = current.collections ?? []
        var cols = mine
        for c in saved.collections ?? [] where !cols.contains(c) { cols.append(c) }
        if cols.count != mine.count { changes.append { $0.collections = cols } }
        return { e in for c in changes { c(&e) } }
    }

    /// For a book just added (not yet on the shelf): the saved data waiting for it, applied.
    func claimPending(_ book: inout BookEntry) {
        guard let fp = book.fp, let saved = restores.take(fp) else { return }
        do {
            // It is about to be converted by this version of the converter.
            let patch = try applySaved(book.id, book, saved, here: ENGINE_VERSION)
            patch(&book)
            restores.drop(fp)
        } catch {
            // Adding the book matters more; the saved data stays waiting.
        }
    }
}

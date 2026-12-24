import Foundation

// The shelf as the app holds it: which books exist and their reading
// progress, saved to library.json. The rest of the library changes it only
// through here.

public enum BookStatus: String, Codable, Sendable { case processing, ready, error }

public struct BookEntry: Codable, Sendable, Equatable, Identifiable {
    public var id: String
    public var title: String
    public var author: String
    public var format: BookFormat?
    public var fileName: String
    public var sourceName: String
    public var size: Double
    public var addedAt: Double
    public var openedAt: Double
    public var status: BookStatus
    /// Conversion progress 0..1 while processing.
    public var progress: Double
    public var error: String?
    /// Where the reader left off.
    public var position: Position?
    /// Reading progress 0..1, for the shelf.
    public var percent: Double?
    /// Cover image file name inside the book's img folder.
    public var coverFile: String?
    /// Collection ids this book belongs to.
    public var collections: [String]?
    /// Marked as finished by the reader (or by reaching the end).
    public var finished: Bool?
    /// When it was finished (books finished before this was kept don't have it).
    public var finishedAt: Double?
    /// Hidden from friends, whatever is shared.
    public var unshared: Bool?
    /// Conversions started and not finished; a book that keeps killing the app stops being retried.
    public var attempts: Int?
    /// Title/author were edited by hand: conversion must not overwrite them.
    public var titleEdited: Bool?
    /// Identity of the original file, to notice it being added again (see fingerprintOf).
    public var fp: String?
    /// The book's language as set by hand in Book details (two-letter code); overrides the manifest's.
    public var lang: String?
    /// ENGINE_VERSION of the conversion in the book's folder.
    public var engine: Int?
    /// The converter version that failed to convert this book again.
    public var upgradeFailed: Int?
    /// Its original file is gone; adding the same file again repairs the book.
    public var sourceMissing: Bool?
    /// Marks wait in marks.json to be put on its conversion.
    public var marksWaiting: Bool?

    public init(
        id: String, title: String, author: String, format: BookFormat? = nil, fileName: String, sourceName: String, size: Double, addedAt: Double,
        openedAt: Double, status: BookStatus, progress: Double
    ) {
        self.id = id
        self.title = title
        self.author = author
        self.format = format
        self.fileName = fileName
        self.sourceName = sourceName
        self.size = size
        self.addedAt = addedAt
        self.openedAt = openedAt
        self.status = status
        self.progress = progress
    }

    /// A saved entry with what the app can't do without; anything else (a damaged or hand-edited file) is left out.
    public init(from decoder: Decoder) throws {
        let v = try JSONValue(from: decoder)
        guard let e = BookEntry(saved: v) else { throw DecodingError.dataCorrupted(.init(codingPath: decoder.codingPath, debugDescription: "not a book")) }
        self = e
    }

    init?(saved v: JSONValue) {
        guard let o = v.objectValue, let id = o["id"]?.stringValue, !id.isEmpty, let sourceName = o["sourceName"]?.stringValue,
            let status = o["status"]?.stringValue.flatMap(BookStatus.init(rawValue:))
        else { return nil }
        func str(_ k: String, _ d: String) -> String { o[k]?.stringValue ?? d }
        func num(_ k: String) -> Double { o[k]?.numberValue ?? 0 }
        func int(_ k: String) -> Int? { o[k]?.numberValue.map { Int($0) } }
        func bool(_ k: String) -> Bool? { o[k]?.boolValue }
        self.init(
            id: id, title: str("title", "Untitled"), author: str("author", ""), format: o["format"]?.stringValue.flatMap(BookFormat.init(rawValue:)),
            fileName: str("fileName", sourceName), sourceName: sourceName, size: num("size"), addedAt: num("addedAt"), openedAt: num("openedAt"), status: status,
            progress: num("progress"))
        error = o["error"]?.stringValue
        if let p = o["position"]?.objectValue, let b = p["b"]?.numberValue, let off = p["o"]?.numberValue { position = Position(b: Int(b), o: Int(off)) }
        percent = o["percent"]?.numberValue
        coverFile = o["coverFile"]?.stringValue
        collections = o["collections"]?.arrayValue?.compactMap(\.stringValue)
        finished = bool("finished")
        finishedAt = o["finishedAt"]?.numberValue
        unshared = bool("unshared")
        attempts = int("attempts")
        titleEdited = bool("titleEdited")
        fp = o["fp"]?.stringValue
        lang = o["lang"]?.stringValue
        engine = int("engine")
        upgradeFailed = int("upgradeFailed")
        sourceMissing = bool("sourceMissing")
        marksWaiting = bool("marksWaiting")
    }
}

/// What the reader needs about a book that is still being converted.
public struct LiveBook: Sendable, Equatable {
    public var chunks: [[Int]] = []
    /// Page space of each chunk so far (see Manifest.weights).
    public var weights: [Int]?
    /// The chunks so far that start a chapter (see Manifest.opens).
    public var opens: [Int]?
    public var totalBlocks = 0
    public var totalChars = 0
    public var progress = 0.0

    public init() {}
}

/// Shown for a book whose original file an earlier version lost.
public let MISSING_SOURCE =
    "The book’s file is missing: an earlier version of the app lost it. Add the same file again (or open it with this app again) to repair the book; its highlights, notes and place stay."

/// The shelf, library.json, books being converted and books open in the reader.
@MainActor public final class LibraryStore {
    public let storage: Storage
    public private(set) var books: [BookEntry] = []
    public private(set) var loaded = false
    private var live: [String: LiveBook] = [:]
    private var saveTask: Task<Void, Never>?
    /// Told the person that saving the library fails; not again until a save works.
    private var warned = false
    /// Books open in the reader now: a book converted again is swapped in only once it's closed.
    private var openBooks: [String: Int] = [:]
    /// Backups running: no new conversion is swapped in meanwhile.
    private var swapsHeld = 0

    /// The shelf changed.
    public var onChange: (() -> Void)?
    /// A book being converted moved on (its id).
    public var onLiveChange: ((String) -> Void)?

    public init(storage: Storage) {
        self.storage = storage
    }

    private var libraryFile: URL { storage.file("library.json") }

    func markLoaded() { loaded = true }

    func setBookList(_ list: [BookEntry]) {
        books = list
        didEmit?()
    }

    /// Change the shelf in place; then emit().
    func mutate(_ change: (inout [BookEntry]) -> Void) {
        change(&books)
        didEmit?()
    }

    /// The library's own work hears of every change first.
    var didEmit: (() -> Void)?

    /// The shelf changed: screens are told.
    func emit() {
        didEmit?()
        onChange?()
    }

    /// library.json as saved (its saved copies if it's damaged); an empty shelf if there's none.
    func readLibraryFile() -> [BookEntry] {
        (readJson(libraryFile, valid: { $0.arrayValue != nil })?.arrayValue ?? []).compactMap(BookEntry.init(saved:))
    }

    /// Save soon: at most every 400 ms, however often things change.
    public func scheduleSave() {
        guard saveTask == nil else { return }
        saveTask = Task { [weak self] in
            try? await Task.sleep(for: .milliseconds(400))
            guard let self, !Task.isCancelled else { return }
            self.saveTask = nil
            self.flush()
        }
    }

    /// A failed save is tried again this much later, if nothing saves first.
    private let RETRY = Duration.seconds(15)

    /// Save pending changes now (the app is going to the background, or before
    /// risky work). A save that fails (the phone is full) keeps the changes in
    /// memory, says so once, and is tried again. Returns whether it was saved.
    @discardableResult
    public func flush() -> Bool {
        saveTask?.cancel()
        saveTask = nil
        if !loaded { return true }
        if saveJson(libraryFile, encoding: books) {
            warned = false
            return true
        }
        saveTask = Task { [weak self, RETRY] in
            try? await Task.sleep(for: RETRY)
            guard let self, !Task.isCancelled else { return }
            self.saveTask = nil
            self.flush()
        }
        if !warned {
            warned = true
            notice(
                "Couldn’t save",
                "Your reading places and changes to the library couldn’t be saved, probably because the phone is out of space. They’re kept while the app is open and saved as soon as there’s room."
            )
        }
        return false
    }

    public func book(_ id: String) -> BookEntry? { books.first { $0.id == id } }

    public func update(_ id: String, _ change: (inout BookEntry) -> Void) {
        guard let i = books.firstIndex(where: { $0.id == id }) else { return }
        change(&books[i])
        emit()
        scheduleSave()
    }

    // MARK: books being converted

    public func liveBook(_ id: String) -> LiveBook? { live[id] }

    /// A conversion's progress so far (nil: it's over); `quiet`: screens aren't told yet.
    func setLive(_ id: String, _ state: LiveBook?, quiet: Bool = false) {
        live[id] = state
        if !quiet { onLiveChange?(id) }
    }

    // MARK: a book's files

    public func loadManifest(_ id: String) -> Manifest? { readManifest(storage.manifestFile(id)) }

    /// A manifest file (a book's, or one in its next/) read the way loadManifest() reads one.
    public func readManifest(_ file: URL) -> Manifest? { readJson(file, as: Manifest.self) }

    public func coverURL(_ b: BookEntry) -> URL? { b.coverFile.map { storage.imageFile(b.id, $0) } }

    public func sourceFile(_ b: BookEntry) -> URL { storage.bookDir(b.id).appendingPathComponent(b.sourceName) }

    public func sourceExists(_ b: BookEntry) -> Bool { fileExists(sourceFile(b)) }

    // MARK: books open in the reader, and backups being made

    /// Count a reader opening (true) or closing (false) a book; returns whether it is still open.
    func countOpen(_ id: String, _ open: Bool) -> Bool {
        let n = (openBooks[id] ?? 0) + (open ? 1 : -1)
        openBooks[id] = n > 0 ? n : nil
        return n > 0
    }

    public func isBookOpen(_ id: String) -> Bool { openBooks[id] != nil }

    func holdSwaps(_ by: Int) -> Int {
        swapsHeld += by
        return swapsHeld
    }

    var swapsAreHeld: Bool { swapsHeld > 0 }
}

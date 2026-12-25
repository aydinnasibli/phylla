import Foundation

// A backup of what the person made in the app, as one JSON file to keep
// anywhere and restore on any phone, Android or iPhone: highlights, notes and
// bookmarks, reading places, finished marks, edited titles, collections,
// reading stats and settings. Not the books: a book's data waits until the
// same file is added again (Restore). The format is shared with the Android
// app: keep it as it is.

public let BACKUP_KIND = "phylla-backup"

public struct Backup: Codable, Sendable, Equatable {
    public var kind = BACKUP_KIND
    public var version = 1
    public var createdAt: Double
    public var build: Int
    public var settings: JSONValue
    public var sort: SortKey?
    public var view: ViewMode?
    /// Collection names.
    public var collections: [String]
    /// Local date -> milliseconds read.
    public var days: [String: Double]
    public var books: [SavedBook]

    public init(
        createdAt: Double, build: Int, settings: JSONValue, sort: SortKey? = nil, view: ViewMode? = nil, collections: [String] = [], days: [String: Double] = [:],
        books: [SavedBook] = []
    ) {
        self.createdAt = createdAt
        self.build = build
        self.settings = settings
        self.sort = sort
        self.view = view
        self.collections = collections
        self.days = days
        self.books = books
    }

    /// The backup file's text.
    public func json() throws -> Data {
        let e = JSONEncoder()
        e.outputFormatting = [.sortedKeys, .withoutEscapingSlashes]
        return try e.encode(self)
    }
}

public struct BackupReport: Sendable {
    public var backup: Backup
    /// Titles of books left out: without their file (or its fingerprint) another device can't tell which book they are.
    public var skipped: [String]
}

public struct RestoreResult: Sendable, Equatable {
    /// Books on this device that got their data back.
    public var applied = 0
    /// Titles of books whose data waits for their file to be added.
    public var waiting: [String] = []
    /// Titles of books whose data couldn't be saved (the device is full): restoring again later puts it back.
    public var failed: [String] = []
}

/// Bigger than any backup this app makes (thousands of highlights are a few MB): not read at all.
public let MAX_BACKUP_BYTES = 50 * 1024 * 1024

/// The picked file is too big to be a backup.
public struct BackupTooBig: Error {}

// MARK: - reading a backup: any file can be picked, so every field is checked

private func num(_ v: JSONValue?) -> Double? {
    guard let n = v?.numberValue, n.isFinite else { return nil }
    return n
}

private func index(_ v: JSONValue?) -> Int? {
    guard let n = num(v), n >= 0, n == n.rounded(), n < 9e15 else { return nil }
    return Int(n)
}

private func position(_ v: JSONValue?) -> Position? {
    guard let o = v?.objectValue, let b = index(o["b"]), let off = index(o["o"]) else { return nil }
    return Position(b: b, o: off)
}

private func highlight(_ v: JSONValue) -> Highlight? {
    guard let o = v.objectValue, let id = o["id"]?.stringValue, let b = index(o["b"]), let s = index(o["s"]), let e = index(o["e"]), e > s,
        let text = o["text"]?.stringValue, let color = o["color"]?.stringValue.flatMap(HighlightColor.init(rawValue:))
    else { return nil }
    return Highlight(
        id: id, b: b, s: s, e: e, color: color, text: text, note: o["note"]?.stringValue, chapter: o["chapter"]?.stringValue, createdAt: num(o["createdAt"]) ?? 0)
}

private func bookmark(_ v: JSONValue) -> Bookmark? {
    guard let o = v.objectValue, let id = o["id"]?.stringValue, let b = index(o["b"]), let off = index(o["o"]) else { return nil }
    return Bookmark(
        id: id, b: b, o: off, snippet: o["snippet"]?.stringValue ?? "", chapter: o["chapter"]?.stringValue, createdAt: num(o["createdAt"]) ?? 0,
        name: o["name"]?.stringValue)
}

private func annotationsOf(_ v: JSONValue?) -> Annotations {
    let o = v?.objectValue ?? [:]
    return Annotations(bookmarks: (o["bookmarks"]?.arrayValue ?? []).compactMap(bookmark), highlights: (o["highlights"]?.arrayValue ?? []).compactMap(highlight))
}

/// Longest text kept in an anchor (a long highlight's own text is the highlight's).
private let ANCHOR_TEXT = 4000

private func anchorsOf(_ v: JSONValue?, _ ann: Annotations) -> [String: SavedAnchor]? {
    guard let o = v?.objectValue else { return nil }
    let keys = Set(["place"] + ann.highlights.map { "h\($0.id)" } + ann.bookmarks.map { "m\($0.id)" })
    var out: [String: SavedAnchor] = [:]
    for (key, raw) in o {
        guard keys.contains(key), let a = raw.objectValue else { continue }
        var anchor = SavedAnchor()
        if let at = num(a["at"]), at >= 0 && at <= 1 {
            anchor.at = at
        } else if let b = index(a["b"]), let off = index(a["o"]) {
            anchor.b = b
            anchor.o = off
        } else {
            continue
        }
        anchor.text = a["text"]?.stringValue?.jsSlice(0, ANCHOR_TEXT)
        anchor.before = a["before"]?.stringValue?.jsSlice(0, 200)
        anchor.after = a["after"]?.stringValue?.jsSlice(0, 200)
        out[key] = anchor
    }
    return out.isEmpty ? nil : out
}

private func bookStats(_ v: JSONValue?) -> BookStats? {
    guard let o = v?.objectValue, let ms = num(o["ms"]), ms >= 0 else { return nil }
    if let sMs = num(o["sMs"]), let sChars = num(o["sChars"]) { return BookStats(ms: ms, sMs: sMs, sChars: sChars) }
    return BookStats(ms: ms)
}

private func savedBook(_ v: JSONValue) -> SavedBook? {
    guard let o = v.objectValue, let fp = o["fp"]?.stringValue, !fp.isEmpty else { return nil }
    let ann = annotationsOf(o["annotations"])
    var s = SavedBook(fp: fp, title: o["title"]?.stringValue ?? "", author: o["author"]?.stringValue ?? "", annotations: ann)
    if o["titleEdited"]?.boolValue == true { s.titleEdited = true }
    if let e = num(o["engine"]) { s.engine = Int(e) }
    if let pos = position(o["position"]) {
        s.position = pos
        if let p = num(o["percent"]) { s.percent = min(1, max(0, p)) }
    }
    if o["finished"]?.boolValue == true {
        s.finished = true
        s.finishedAt = num(o["finishedAt"])
    }
    if o["unshared"]?.boolValue == true { s.unshared = true }
    s.openedAt = num(o["openedAt"])
    s.collections = (o["collections"]?.arrayValue ?? []).compactMap(\.stringValue)
    s.anchors = anchorsOf(o["anchors"], ann)
    s.lang = o["lang"]?.stringValue.flatMap { normaliseLanguage($0) }
    s.stats = bookStats(o["stats"])
    return s
}

/// /^\d{4}-\d{2}-\d{2}$/
private func isDayKey(_ s: String) -> Bool {
    let u = Array(s.utf8)
    guard u.count == 10, u[4] == 0x2D, u[7] == 0x2D else { return false }
    return u.enumerated().allSatisfy { i, c in i == 4 || i == 7 || (c >= 0x30 && c <= 0x39) }
}

/// A backup made by this app (or the Android one), checked field by field; nil for anything else.
public func parseBackup(_ data: Data) -> Backup? {
    // Any "-backup" kind: backups made under the app's earlier name still open.
    guard let raw = JSONValue.parse(data), let o = raw.objectValue, o["kind"]?.stringValue?.hasSuffix("-backup") == true, o["version"]?.numberValue == 1 else {
        return nil
    }
    var days: [String: Double] = [:]
    for (d, v) in o["days"]?.objectValue ?? [:] {
        if isDayKey(d), let ms = num(v), ms >= 0 { days[d] = ms }
    }
    let view = o["view"]?.stringValue.flatMap { $0 == "grid" || $0 == "list" ? ViewMode(rawValue: $0) : nil }
    return Backup(
        createdAt: num(o["createdAt"]) ?? 0, build: Int(num(o["build"]) ?? 0), settings: o["settings"]?.objectValue.map(JSONValue.object) ?? .object([:]),
        sort: o["sort"]?.stringValue.flatMap(SortKey.init(rawValue:)), view: view,
        collections: (o["collections"]?.arrayValue ?? []).compactMap { $0.stringValue }.filter { !$0.jsTrimmed.isEmpty }, days: days,
        books: (o["books"]?.arrayValue ?? []).compactMap(savedBook))
}

public func parseBackup(_ text: String) -> Backup? { parseBackup(Data(text.utf8)) }

/// Read a picked file as a backup.
public func readBackupFile(_ url: URL) throws -> Backup? {
    let scoped = url.startAccessingSecurityScopedResource()
    defer { if scoped { url.stopAccessingSecurityScopedResource() } }
    if fileSize(url) > MAX_BACKUP_BYTES { throw BackupTooBig() }
    return parseBackup(try Data(contentsOf: url))
}

extension Library {
    /// Where a book's marks are in its conversion, with their text and the text
    /// around them, so that a device with another conversion of the book finds
    /// them all the same. Highlights' own text is left out: it is the highlight's.
    private func anchorsFor(_ b: BookEntry, _ ann: Annotations, _ manifest: Manifest) async -> [String: SavedAnchor]? {
        if ann.highlights.isEmpty && ann.bookmarks.isEmpty && b.position == nil { return nil }
        guard let conv = bookConversion(b.id, manifest), let anchors = try? await anchorsOn(conv, marksOf(ann.highlights, ann.bookmarks, b.position)) else {
            // The block numbers and texts are still there.
            return nil
        }
        let own = Dictionary(ann.highlights.map { ("h\($0.id)", $0.text) }, uniquingKeysWith: { a, _ in a })
        var out: [String: SavedAnchor] = [:]
        for (key, a) in anchors {
            var saved = SavedAnchor(a)
            if own[key] == a.text { saved.text = nil }
            out[key] = saved
        }
        return out
    }

    /// A backup of everything; no book's new conversion is swapped in while it is made.
    public func createBackup(settings: ReaderSettings, shelves: Shelves, build: Int, now: Double = nowMs()) async -> BackupReport {
        await withoutSwaps { await makeBackup(settings: settings, shelves: shelves, build: build, now: now) }
    }

    private func makeBackup(settings: ReaderSettings, shelves: Shelves, build: Int, now: Double) async -> BackupReport {
        let names = Dictionary(shelves.collections.map { ($0.id, $0.name) }, uniquingKeysWith: { a, _ in a })
        let s = stats.stats
        var books: [SavedBook] = []
        var skipped: [String] = []
        for b in store.books {
            // Without a readable file there's nothing to recognise the book by later.
            guard let fp = fingerprintBook(b) else {
                skipped.append(b.title.isEmpty ? "Untitled" : b.title)
                continue
            }
            let ann = annotations.annotations(b.id)
            // One conversion's manifest for both its version and the anchors read from it.
            let manifest = b.status == .ready ? store.loadManifest(b.id) : nil
            var saved = SavedBook(fp: fp, title: b.title, author: b.author, annotations: ann)
            if b.titleEdited == true { saved.titleEdited = true }
            if let m = manifest { saved.engine = m.v }
            if let p = b.position {
                saved.position = p
                saved.percent = b.percent
            }
            if b.finished == true {
                saved.finished = true
                saved.finishedAt = b.finishedAt
            }
            if b.unshared == true { saved.unshared = true }
            saved.openedAt = b.openedAt
            saved.collections = (b.collections ?? []).compactMap { names[$0] }
            if let m = manifest { saved.anchors = await anchorsFor(b, ann, m) }
            saved.lang = b.lang
            saved.stats = s.books[b.id]
            books.append(saved)
        }
        let settingsJson = (try? JSONEncoder().encode(settings)).flatMap { JSONValue.parse($0) } ?? .object([:])
        let backup = Backup(
            createdAt: now, build: build, settings: settingsJson, sort: shelves.sort, view: shelves.view, collections: shelves.collections.map(\.name),
            days: s.days, books: books)
        return BackupReport(backup: backup, skipped: skipped)
    }

    /// Put a backup's data back. Annotations are added to what's here; reading
    /// places return where the backup's are newer; collections, the library's
    /// view and the reader settings come back as they were.
    public func restoreBackup(_ backup: Backup, settings: SettingsStore, collections: CollectionsStore) -> RestoreResult {
        let restored = sanitizeSettings(backup.settings, defaults: settings.settings)
        settings.set { $0 = restored }
        if let s = backup.sort { collections.setSort(s) }
        if let v = backup.view { collections.setView(v) }
        var ids: [String: String] = [:]
        for name in backup.collections + backup.books.flatMap({ $0.collections ?? [] }) where ids[name] == nil {
            ids[name] = collections.collectionNamed(name).id
        }
        stats.mergeDays(backup.days)

        var here: [String: String] = [:]
        for b in store.books {
            if let fp = fingerprintBook(b) { here[fp] = b.id }
        }
        var waiting: [SavedBook] = []
        var result = RestoreResult()
        for saved in backup.books {
            var local = saved
            local.collections = (saved.collections ?? []).compactMap { ids[$0] }
            guard let id = here[saved.fp], let book = book(id) else {
                waiting.append(local)
                continue
            }
            // The converter version of this device's conversion of the book: the backup's block numbers are only good for that one.
            let converted = book.status == .ready ? (book.engine ?? store.loadManifest(book.id)?.v) : ENGINE_VERSION
            do {
                let patch = try applySaved(book.id, book, local, here: converted)
                update(book.id, patch)
                result.applied += 1
            } catch {
                // Its marks couldn't be saved to be placed (the device is full); the others go on.
                result.failed.append(saved.title.isEmpty ? "Untitled" : saved.title)
            }
        }
        let title = { (w: SavedBook) in w.title.isEmpty ? "Untitled" : w.title }
        if !waiting.isEmpty && !restores.add(waiting) { result.failed += waiting.map(title) }
        result.waiting = waiting.map(title)
        store.flush()
        return result
    }
}

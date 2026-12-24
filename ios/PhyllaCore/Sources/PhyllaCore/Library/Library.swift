import Foundation
import Synchronization

// The shelf: which books exist, their reading progress, and the background
// job that converts newly imported files, and converts every book again when
// the converter changes (ENGINE_VERSION), with its highlights, bookmarks and
// place moved along (Remap). The parts: the shelf itself (LibraryStore),
// books coming in (LibraryImport), the background job (LibraryQueue) and
// putting a new conversion in place (LibrarySwap). Here: starting up, and
// what the person does to a book.

/// What background work reads of the shelf, from any thread: whether a book is
/// still there, and whether a new book waits to be converted.
final class QueueSignal: Sendable {
    private let state = Mutex<(ids: Set<String>, processing: Bool)>(([], false))

    func update(_ books: [BookEntry]) {
        let ids = Set(books.map(\.id))
        let processing = books.contains { $0.status == .processing }
        state.withLock { $0 = (ids, processing) }
    }

    /// Background work on book `id` gives way: it was removed, or a new book waits.
    func shouldYield(_ id: String) -> Bool {
        state.withLock { !$0.ids.contains(id) || $0.processing }
    }
}

@MainActor public final class Library {
    public let storage: Storage
    public let store: LibraryStore
    public let annotations: AnnotationStore
    public let stats: StatsStore
    public let restores: PendingRestores
    /// Errors that aren't the book's fault, for the crash log.
    public var recordError: ((Error) -> Void)?

    let signal = QueueSignal()
    // Background job state (LibraryQueue).
    var running = false
    var idleWaiters: [CheckedContinuation<Void, Never>] = []
    var converting: String?
    var counted = false
    /// The app is in the background (attempts aren't counted meanwhile; see countAttempt).
    var inBackground = false
    var skipped = Set<String>()
    var missing: [String] = []

    public init(storage: Storage, annotations: AnnotationStore? = nil, stats: StatsStore? = nil) {
        self.storage = storage
        store = LibraryStore(storage: storage)
        self.annotations = annotations ?? AnnotationStore(storage: storage)
        self.stats = stats ?? StatsStore(storage: storage)
        restores = PendingRestores(storage: storage)
        store.didEmit = { [weak self] in
            guard let self else { return }
            self.signal.update(self.store.books)
        }
    }

    public var books: [BookEntry] { store.books }

    public func book(_ id: String) -> BookEntry? { store.book(id) }

    public func update(_ id: String, _ change: (inout BookEntry) -> Void) { store.update(id, change) }

    func crash(_ e: Error) { recordError?(e) }

    /// Read the shelf and start the background job. `runQueue`: false in tests that drive it themselves.
    public func load(runQueue start: Bool = true) {
        if store.loaded { return }
        store.markLoaded()
        try? ensureDir(storage.booksDir)
        store.setBookList(store.readLibraryFile())
        for i in store.books.indices {
            // A new conversion that was being put in place when the app closed:
            // done first, before anything reads the book. (Only books not yet on
            // this converter can have one.)
            if store.books[i].engine != ENGINE_VERSION {
                do { _ = try finishSwap(store.books[i].id) } catch { crash(error) }
            }
            store.mutate { list in
                var b = list[i]
                defer { list[i] = b }
                if b.status == .error {
                    b.error = store.sourceExists(b) ? friendlyStoredError(b.error) : MISSING_SOURCE
                    return
                }
                if b.status == .ready {
                    // Converting it again kept closing the app: it keeps the conversion it has.
                    if (b.attempts ?? 0) >= MAX_ATTEMPTS {
                        b.attempts = nil
                        b.upgradeFailed = ENGINE_VERSION
                        dropNext(b.id)
                    }
                    return
                }
                // Interrupted mid-conversion (app closed) starts over, unless converting it is what keeps closing the app.
                b.progress = 0
                if (b.attempts ?? 0) >= MAX_ATTEMPTS {
                    b.status = .error
                    b.error = "Preparing this book stopped the app. The file may be damaged or unusual."
                }
            }
        }
        recoverOrphans()
        store.emit()
        if start { Task { await self.runQueue() } }
    }

    /// Book folders the library doesn't list (the list was lost, or the app died
    /// right after an import): put books back on the shelf, drop empty leftovers.
    private func recoverOrphans() {
        let fm = FileManager.default
        guard let dirs = try? fm.contentsOfDirectory(at: storage.booksDir, includingPropertiesForKeys: [.isDirectoryKey]) else { return }
        let known = Set(store.books.map(\.id))
        var changed = false
        for d in dirs where (try? d.resourceValues(forKeys: [.isDirectoryKey]).isDirectory) == true {
            let id = d.lastPathComponent
            if known.contains(id) { continue }
            let files = (try? fm.contentsOfDirectory(at: d, includingPropertiesForKeys: [.isRegularFileKey])) ?? []
            let source = files.first { $0.lastPathComponent.hasPrefix("source.") && (try? $0.resourceValues(forKeys: [.isRegularFileKey]).isRegularFile) == true }
            let m = store.loadManifest(id)
            if source == nil && m == nil {
                try? fm.removeItem(at: d)
                continue
            }
            let now = nowMs()
            let name = source?.lastPathComponent ?? "source.\(m!.format.rawValue)"
            var b = BookEntry(
                id: id, title: (m?.title).flatMap { $0.isEmpty ? nil : $0 } ?? "Recovered book", author: m?.author ?? "", format: m?.format, fileName: name,
                sourceName: name, size: Double(source.map(fileSize) ?? 0), addedAt: now, openedAt: 0, status: m != nil ? .ready : .processing,
                progress: m != nil ? 1 : 0)
            if let m { b.engine = m.v }
            if source == nil { b.sourceMissing = true }
            store.mutate { $0.append(b) }
            changed = true
        }
        if changed { store.scheduleSave() }
    }

    /// Mark a book as finished, or not. When it was first finished is kept.
    public func setFinished(_ id: String, _ on: Bool, now: Double = nowMs()) {
        update(id) {
            if on && $0.finished == true { return }
            $0.finished = on
            $0.finishedAt = on ? now : nil
        }
    }

    /// Edit a book's title and/or author; kept even if the book is converted again.
    public func renameBook(_ id: String, title: String? = nil, author: String? = nil) {
        let t = title?.jsTrimmed
        let a = author?.jsTrimmed
        update(id) {
            if let t, !t.isEmpty { $0.title = t }
            if let a { $0.author = a }
            $0.titleEdited = true
        }
    }

    /// Set the book's language by hand (Book details); nil goes back to the book's own or guessed one.
    public func setBookLanguage(_ id: String, _ lang: String?) {
        update(id) { $0.lang = normaliseLanguage(lang) }
    }

    /// Go back to the title and author the book file itself gives.
    public func restoreBookTitle(_ id: String) {
        guard let b = book(id) else { return }
        let m = store.loadManifest(id)
        update(id) {
            $0.title = (m?.title).flatMap { $0.isEmpty ? nil : $0 } ?? titleFromFileName(b.fileName)
            $0.author = m?.author ?? ""
            $0.titleEdited = false
        }
    }

    public func deleteBook(_ id: String) {
        store.mutate { $0.removeAll { $0.id == id } }
        store.setLive(id, nil, quiet: true)
        annotations.forget(id)
        store.emit()
        store.flush()
        removeFolderSoon(storage.bookDir(id))
    }

    /// Save everything pending (the app is going to the background).
    public func flush() {
        store.flush()
        annotations.flush()
        stats.flush()
    }
}

/// Take `dir` off the shelf at once and delete its files in the background: a big book is thousands of
/// chunk files, and removing them on the main thread froze the screen for a second or more. The move is a
/// rename within the app's own volume (the system clears its temporary folder if the app dies first).
func removeFolderSoon(_ dir: URL) {
    let fm = FileManager.default
    let gone = fm.temporaryDirectory.appendingPathComponent("removed-\(UUID().uuidString)", isDirectory: true)
    guard (try? fm.moveItem(at: dir, to: gone)) != nil else {
        try? fm.removeItem(at: dir)
        return
    }
    Task.detached(priority: .utility) { try? FileManager.default.removeItem(at: gone) }
}

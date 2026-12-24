import Foundation
import Synchronization

// The background job: converts newly imported books, puts marks waiting in
// marks.json onto their book's conversion, and converts every book again
// when the converter changes (ENGINE_VERSION), the new conversion swapped in
// with its marks (LibrarySwap). One book at a time, off the main thread.

/// Conversions started and not finished before a book stops being tried (see Library.load).
public let MAX_ATTEMPTS = 2
/// Room left free when a book is copied in or converted again: converting it needs some too.
public let SPARE_BYTES = 20 * 1024 * 1024

/// A conversion's progress, gathered on the converting thread and handed to the main actor.
private final class LiveState: @unchecked Sendable {
    private let lock = Mutex(())
    private var state = LiveBook()
    private var lastPublish = Date.distantPast

    func chunk(_ index: Int, _ info: ChunkInfo) -> (LiveBook, Bool) {
        lock.withLock { _ in
            while state.chunks.count <= index { state.chunks.append([]) }
            state.chunks[index] = [info.firstBlock, info.firstChar]
            if let w = info.weight {
                var ws = state.weights ?? []
                while ws.count <= index { ws.append(0) }
                ws[index] = w
                state.weights = ws
            }
            if info.opens { state.opens = (state.opens ?? []) + [index] }
            state.totalBlocks = info.firstBlock + info.blocks
            state.totalChars = info.firstChar + info.chars
            // The very first chunk is published right away so the book can be opened.
            return (state, due(force: index == 0))
        }
    }

    func progress(_ f: Double) -> (LiveBook, Bool) {
        lock.withLock { _ in
            state.progress = f
            return (state, due(force: false))
        }
    }

    private func due(force: Bool) -> Bool {
        let now = Date()
        if !force && now.timeIntervalSince(lastPublish) < 0.25 { return false }
        lastPublish = now
        return true
    }
}

/// A picture that couldn't be written, kept to fail a conversion that must be whole.
private final class FirstError: @unchecked Sendable {
    private let lock = Mutex(())
    private var error: Error?
    func note(_ e: Error) { lock.withLock { _ in if error == nil { error = e } } }
    var value: Error? { lock.withLock { _ in error } }
}

/// The sink a conversion writes through, noting failed pictures.
private final class NotingSink: BookSink, @unchecked Sendable {
    let files: FileSink
    let lost: FirstError
    init(_ files: FileSink, _ lost: FirstError) {
        self.files = files
        self.lost = lost
    }
    func writeChunk(_ index: Int, json: Data, info: ChunkInfo) throws { try files.writeChunk(index, json: json, info: info) }
    func writeImage(_ name: String, data: Data) throws {
        do { try files.writeImage(name, data: data) } catch {
            lost.note(error)
            throw error
        }
    }
    func writeImageBase64(_ name: String, base64: String) throws {
        do { try files.writeImageBase64(name, base64: base64) } catch {
            lost.note(error)
            throw error
        }
    }
}

extension Library {
    // MARK: marks waiting for a conversion

    private func marksFile(_ id: String) -> URL { storage.bookDir(id).appendingPathComponent("marks.json") }

    func waitingMarks(_ id: String) -> [MarkSet] {
        let saved = readJson(marksFile(id), valid: { $0.arrayValue != nil })?.arrayValue ?? []
        return saved.enumerated().compactMap { i, v in
            guard isRecord(v), let data = try? JSONEncoder().encode(v), var set = try? JSONDecoder().decode(MarkSet.self, from: data) else { return nil }
            if set.key == nil { set.key = "set\(i)" }
            return set
        }
    }

    /// Keep marks to be put on the book's conversion once it is ready, found by
    /// their text: a backup's made on another conversion (Restore), or the
    /// book's own before it is converted again. Throws if they can't be saved.
    public func queueMarks(_ id: String, _ set: MarkSet) throws {
        var s = set
        if s.key == nil { s.key = newId() }
        try writeJson(marksFile(id), encoding: waitingMarks(id) + [s])
        update(id) { $0.marksWaiting = true }
        store.flush()
        if book(id)?.status == .ready { Task { await self.runQueue() } }
    }

    /// Marks waiting for this book (claimed from a backup when it was added, say).
    func hasWaitingMarks(_ id: String) -> Bool { fileExists(marksFile(id)) }

    /// Put the waiting marks on the book's conversion. Each set leaves marks.json
    /// once placed, and sets queued meanwhile are placed too. A backup's marks
    /// wait while the book is open. Returns whether none are left.
    private func placeWaitingMarks(_ id: String, _ pause: @escaping Pause) async throws -> Bool {
        let m = store.loadManifest(id)
        var placed = Set<String>()
        while true {
            let sets = waitingMarks(id).filter { !placed.contains($0.key!) && !($0.merge && store.isBookOpen(id)) }
            guard !sets.isEmpty, let m else { break }
            let conv = conversionAt(storage.bookDir(id), m)
            for set in sets {
                let moved = try await moveMarks(set, conv, toc: m.toc, pause: pause)
                guard let book = book(id) else { return true }
                try annotations.replace(id, withMoved(annotations.annotations(id), set, moved))
                if let place = movedPlace(position: book.position, percent: book.percent, openedAt: book.openedAt, set, moved) {
                    update(id) {
                        $0.position = place.position
                        $0.percent = place.percent
                        if let at = place.openedAt { $0.openedAt = at }
                    }
                }
                placed.insert(set.key!)
                // Off the list; whatever was queued meanwhile stays.
                let rest = waitingMarks(id).filter { $0.key != set.key }
                if rest.isEmpty { removeJson(marksFile(id)) } else { try writeJson(marksFile(id), encoding: rest) }
            }
        }
        let left = !waitingMarks(id).isEmpty
        update(id) { $0.marksWaiting = left ? true : nil }
        return !left
    }

    // MARK: background conversion

    // A conversion that kills the app must not be retried forever, so each one
    // is counted on disk while it runs (attempts; see load). The system also
    // ends apps in the background, which says nothing about the book: the
    // attempt is taken back while the app is in the background and counted
    // again when it comes back.

    /// The app came to the front (true) or went to the background (false).
    public func countAttempt(_ on: Bool) {
        inBackground = !on
        guard let id = converting, let b = book(id), counted != on else { return }
        counted = on
        update(b.id) { $0.attempts = max(0, ($0.attempts ?? 0) + (on ? 1 : -1)) }
        store.flush()
    }

    /// Run a book's conversion job, counted as an attempt while it runs.
    private func attempt(_ id: String, _ job: () async throws -> Void) async rethrows {
        converting = id
        counted = false
        if !inBackground { countAttempt(true) }
        defer {
            converting = nil
            // Finished, failed or given up: not a crash.
            if book(id)?.attempts != nil { update(id) { $0.attempts = nil } }
        }
        try await job()
    }

    /// Work through what there is to do: new books, waiting marks, books to convert again.
    public func runQueue() async {
        if running { return }
        running = true
        skipped = []
        defer {
            running = false
            // Said before anyone waiting for the queue hears it's done.
            noteMissingSources()
            let waiters = idleWaiters
            idleWaiters = []
            for w in waiters { w.resume() }
        }
        while true {
            // New books first, then marks waiting for a ready book, then books converted again.
            if let next = store.books.first(where: { $0.status == .processing }) {
                do {
                    try await attempt(next.id) { try await convert(next) }
                } catch {
                    // Not the book's fault as far as anyone can tell, but it mustn't be tried forever.
                    crash(error)
                    update(next.id) {
                        $0.status = .error
                        $0.error = describeError(error)
                    }
                }
                continue
            }
            if let marked = store.books.first(where: { $0.status == .ready && $0.marksWaiting == true && !skipped.contains($0.id) }) {
                do {
                    // Open (a backup's marks wait until it's closed), or its conversion can't be read.
                    if !(try await placeWaitingMarks(marked.id, makePause(marked.id))) { skipped.insert(marked.id) }
                } catch is CancelledError {
                    // Given way to a new book: back to it after that.
                    continue
                } catch {
                    crash(error)
                    skipped.insert(marked.id)
                }
                continue
            }
            guard let old = toUpgrade() else { break }
            do {
                try await attempt(old.id) { try await upgrade(old) }
            } catch {
                crash(error)
                skipped.insert(old.id)
            }
        }
    }

    /// Returns once the background job has nothing left to do for now (at once if it isn't running).
    public func whenQueueIdle() async {
        if !running { return }
        await withCheckedContinuation { idleWaiters.append($0) }
    }

    /// Work on book `id` gives way (CancelledError) when a new book waits to be converted, or the book is removed.
    func makePause(_ id: String? = nil) -> Pause {
        let signal = self.signal
        return {
            if let id, signal.shouldYield(id) { throw CancelledError() }
            await Task.yield()
        }
    }

    /// The same, for the converter's synchronous checkpoints.
    private func makeCheckpoint(_ id: String?) -> @Sendable () throws -> Void {
        let signal = self.signal
        return {
            if let id, signal.shouldYield(id) { throw CancelledError() }
        }
    }

    /// Remove a book's conversion (and what belongs to it) before converting it again in place.
    private func clearConversion(_ id: String) {
        let dir = storage.bookDir(id)
        for d in [dir.appendingPathComponent("c"), dir.appendingPathComponent("img"), storage.nextDir(id)] { try? FileManager.default.removeItem(at: d) }
        removeJson(storage.manifestFile(id))
        removeJson(pagesJson(id))
    }

    /// Convert a book's original file into `root`, off the main thread. Returns
    /// the manifest, saved there last (so a manifest means the conversion is
    /// complete). `whole`: a picture that can't be written fails it, so that
    /// converting a book again never puts a conversion missing pictures in
    /// place of a whole one.
    private func ingestInto(
        _ book: BookEntry, _ root: URL, cancelFor: String?, whole: Bool = false, live: String? = nil
    ) async throws -> Manifest {
        let source = store.sourceFile(book)
        let fileName = book.fileName
        let id = book.id
        let checkpoint = makeCheckpoint(cancelFor)
        let state = LiveState()
        let publish: @Sendable (LiveBook) -> Void = { [weak self] snapshot in
            Task { @MainActor in
                guard let self, self.store.liveBook(id) != nil else { return }
                self.store.setLive(id, snapshot)
            }
        }
        let meta: @Sendable (BookMeta) -> Void = { [weak self] info in
            Task { @MainActor in
                guard let self else { return }
                let edited = self.book(id)?.titleEdited == true
                self.update(id) {
                    if let t = info.title, !t.isEmpty, !edited { $0.title = t }
                    if let a = info.author, !a.isEmpty, !edited { $0.author = a }
                    if let c = info.coverFile { $0.coverFile = c }
                }
            }
        }
        let tracksLive = live != nil
        return try await Task.detached(priority: .utility) {
            let src = try FileByteSource(url: source)
            defer { src.close() }
            let lost = FirstError()
            let files = try FileSink(root: root) { index, info in
                let (s, due) = state.chunk(index, info)
                if tracksLive && due { publish(s) }
            }
            let ctx = IngestContext(
                src: src, sink: NotingSink(files, lost), fallbackTitle: titleFromFileName(fileName),
                progress: { f in
                    let (s, due) = state.progress(f)
                    if tracksLive && due { publish(s) }
                }, checkpoint: checkpoint, meta: tracksLive ? { meta($0) } : nil)
            let manifest = try ingestBook(ctx, fileName)
            if whole, let e = lost.value { throw e }
            try writeJson(root.appendingPathComponent("manifest.json"), encoding: manifest)
            return manifest
        }.value
    }

    /// First conversion of a book, or "Try again": converted in place, readable as it goes.
    private func convert(_ book: BookEntry) async throws {
        let id = book.id
        // Without its file nothing can be converted: what it has stays.
        if !store.sourceExists(book) {
            let readable = store.loadManifest(id) != nil
            update(id) {
                if readable {
                    $0.status = .ready
                    $0.progress = 1
                    $0.error = nil
                } else {
                    $0.status = .error
                    $0.error = MISSING_SOURCE
                }
                $0.sourceMissing = true
            }
            store.flush()
            if readable { noteMissingSources([book.title]) }
            return
        }
        // Converted before ("Try again"): its marks are kept with their text first, to find them again once it's done.
        do {
            try await keepOwnMarks(id)
        } catch {
            if self.book(id) == nil { return }
            // Its old conversion and marks stay as they are.
            update(id) {
                $0.status = .error
                $0.error = describeError(error)
            }
            return
        }
        clearConversion(id)
        store.setLive(id, LiveBook(), quiet: true)
        defer { store.setLive(id, nil) }
        let manifest: Manifest
        do {
            manifest = try await ingestInto(book, storage.bookDir(id), cancelFor: nil, live: id)
        } catch {
            update(id) {
                $0.status = .error
                $0.error = describeError(error)
                $0.attempts = nil
            }
            return
        }
        // Marks kept from before, or a backup's, find their places before the
        // book counts as ready: it is never shown with marks on the wrong words.
        if self.book(id)?.marksWaiting == true || hasWaitingMarks(id) {
            do { _ = try await placeWaitingMarks(id, makePause()) } catch { crash(error) }
        }
        let edited = self.book(id)?.titleEdited == true
        var cover: String?
        if let c = manifest.cover, case .file(let name)? = manifest.images[c] { cover = name }
        update(id) {
            $0.status = .ready
            $0.progress = 1
            $0.attempts = nil
            $0.engine = manifest.v
            $0.upgradeFailed = nil
            $0.sourceMissing = nil
            if !edited {
                $0.title = manifest.title
                $0.author = manifest.author
            }
            $0.format = manifest.format
            if let cover { $0.coverFile = cover }
        }
    }

    /// Before a book that was converted before is converted again in place
    /// ("Try again"): its marks, anchored by their text on the old conversion,
    /// wait in marks.json, and a copy of its annotations is kept. Done once:
    /// after a restart the old conversion may be gone.
    private func keepOwnMarks(_ id: String) async throws {
        guard let book = book(id), let old = store.loadManifest(id), !waitingMarks(id).contains(where: { !$0.merge }) else { return }
        let ann = annotations.annotations(id)
        if ann.highlights.isEmpty && ann.bookmarks.isEmpty && book.position == nil { return }
        keepAnnotations(id, old.v)
        try queueMarks(id, try await ownMarks(conversionAt(storage.bookDir(id), old), ann, book.position, book.percent, makePause()))
    }

    /// The next book to convert again with this converter (most recently read first), if any.
    private func toUpgrade() -> BookEntry? {
        let order = store.books.enumerated().sorted { a, b in a.element.openedAt != b.element.openedAt ? a.element.openedAt > b.element.openedAt : a.offset < b.offset }
        for (_, b) in order {
            if b.status != .ready || skipped.contains(b.id) || b.upgradeFailed == ENGINE_VERSION { continue }
            var v = b.engine
            if v == nil {
                // Converted by a version that didn't note it: its manifest says (none: damaged, so converted again).
                let mv = store.loadManifest(b.id)?.v ?? 0
                update(b.id) { $0.engine = mv }
                v = mv
            }
            if v! >= ENGINE_VERSION { continue }
            if !store.sourceExists(b) {
                if b.sourceMissing != true {
                    // Said once (noteMissingSources), so noted on disk at once.
                    update(b.id) { $0.sourceMissing = true }
                    store.flush()
                    missing.append(b.title)
                }
                continue
            }
            // Its new conversion is ready and waits for the book to be closed (or a backup to finish).
            if (store.isBookOpen(b.id) || store.swapsAreHeld) && finishedNext(b.id) != nil { continue }
            return b
        }
        return nil
    }

    /// Convert a ready book again with this converter, into next/ while it is
    /// read as it was, then swap it in with its marks moved (once it isn't open).
    /// A conversion complete in next/ from before the app was closed is used as it is.
    private func upgrade(_ book: BookEntry) async throws {
        let id = book.id
        let pause = makePause(id)
        var m = finishedNext(id)
        if m == nil {
            dropNext(id)
            // Room for a second conversion of it beside the first, or not now.
            if freeSpace(at: storage.root) < conversionSize(id) + SPARE_BYTES {
                skipped.insert(id)
                return
            }
            do {
                m = try await ingestInto(book, storage.nextDir(id), cancelFor: id, whole: true)
            } catch {
                dropNext(id)
                // A new book to convert first, or the book was removed: back to it later, or never.
                if error is CancelledError || self.book(id) == nil { return }
                // The device is full: not the book's fault, tried again another time.
                if isNoSpace(error) {
                    skipped.insert(id)
                    return
                }
                // It keeps the conversion it has; not tried again until a newer converter.
                update(id) { $0.upgradeFailed = ENGINE_VERSION }
                crash(error)
                return
            }
        }
        do {
            // Open: swapped in once it's closed (toUpgrade() passes it over until then).
            if try await swapIn(id, m!, pause) == .busy { skipped.insert(id) }
        } catch is CancelledError {
            return
        } catch {
            skipped.insert(id)
            // The moved marks couldn't be saved: the space the new conversion takes is given back.
            if isNoSpace(error) { dropNext(id) } else { crash(error) }
        }
    }

    /// Bytes a book's conversion takes (its chunks and pictures).
    private func conversionSize(_ id: String) -> Int {
        ["c", "img"].reduce(0) { $0 + folderSize(storage.bookDir(id).appendingPathComponent($1)) }
    }

    /// Run `job` with no book's new conversion swapped in meanwhile: a backup
    /// reads each book's marks and the conversion they belong to, which must not
    /// change half way.
    public func withoutSwaps<T>(_ job: () async throws -> T) async rethrows -> T {
        _ = store.holdSwaps(1)
        defer {
            if store.holdSwaps(-1) == 0 && store.loaded { Task { await self.runQueue() } }
        }
        return try await job()
    }

    /// The reader opened (true) or closed (false) a book.
    public func setBookOpen(_ id: String, _ open: Bool) {
        if store.countOpen(id, open) { return }
        // Its new conversion, or a backup's marks, may be waiting for it to be closed.
        skipped.remove(id)
        if !open && store.loaded { Task { await self.runQueue() } }
    }

    /// Convert a book again from its original file (after damage or an engine upgrade).
    public func reprocessBook(_ id: String) {
        update(id) {
            $0.status = .processing
            $0.progress = 0
            $0.error = nil
            $0.attempts = 0
        }
        Task { await self.runQueue() }
    }

    /// Tell once about books found without their original file.
    func noteMissingSources(_ titles: [String] = []) {
        let list = missing + titles
        missing = []
        if list.isEmpty { return }
        let one = list.count == 1
        notice(
            one ? "A book needs its file again" : "Some books need their files again",
            "An earlier version of the app lost the original \(one ? "file of this book" : "files of these books") when \(one ? "it was" : "they were") opened from another app. \(one ? "It" : "They") can still be read, but pictures in \(one ? "it" : "them") can’t be shown and \(one ? "it doesn’t" : "they don’t") get this update’s improvements. To repair one, add its file again (or open it with this app again): its highlights, notes and place stay.\n\n\(list.joined(separator: "\n"))"
        )
    }
}

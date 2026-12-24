import Foundation

// Books coming in: picked with the document picker, or handed over by another
// app ("Open in"). Each file is copied into the app, recognised from its
// bytes when its name can't be trusted, checked against the shelf (the same
// file twice is the same book), and put on the shelf to be converted.

public struct ImportResult: Sendable, Equatable {
    public var added = 0
    /// Not a supported format.
    public var skipped: [String] = []
    /// Couldn't be stored: not enough free space.
    public var failed: [String] = []
    /// Couldn't be read: the app or service holding it didn't allow it, or it's gone.
    public var unreadable: [String] = []
    /// Couldn't be added for another reason (kept in the crash log).
    public var other: [String] = []
    /// Already on the shelf: (file name, title of the book on the shelf).
    public var duplicates: [Duplicate] = []

    public struct Duplicate: Sendable, Equatable {
        public var fileName: String
        public var title: String
    }

    public init() {}
}

public enum SharedFileResult: Sendable, Equatable {
    case book(BookEntry, duplicate: Bool)
    /// Not a book this app reads.
    case unsupported
    /// Couldn't be read (no permission, gone), there's no room for it, or something else went wrong (in the crash log).
    case failed(SharedFailure)
}

public enum SharedFailure: String, Sendable { case unreadable, space, other }

/// A file the document picker gave: its URL, the name to show, and its size if known.
public struct PickedFile: Sendable {
    public var url: URL
    public var name: String
    public var size: Int?

    public init(url: URL, name: String? = nil, size: Int? = nil) {
        self.url = url
        self.name = name ?? url.lastPathComponent
        self.size = size
    }
}

private enum AddOutcome {
    case added(BookEntry)
    case duplicate(BookEntry)
    case failed
}

private enum Incoming {
    case add(AddOutcome)
    case unsupported, unreadable, noSpace
}

/// Fingerprint of a file, or nil when it can't be read.
func fingerprintFile(_ url: URL) -> String? {
    guard let src = try? FileByteSource(url: url) else { return nil }
    defer { src.close() }
    return fingerprintOf(src)
}

/// What book a file is from its bytes: .some(nil) if none, nil if it can't be read.
private func sniffFile(_ url: URL) -> SniffedFormat?? {
    guard let src = try? FileByteSource(url: url) else { return nil }
    defer { src.close() }
    return src.size > 0 ? .some(sniffFormat(src)) : nil
}

/// A name for a shared file to show as its title, from the end of its URL: no
/// folders, control characters or leading dots, and not endless. Many apps
/// share a file under an id rather than its name: then none (the book's own
/// title, or a text's first line, is used instead).
public func sharedFileName(_ url: URL) -> String {
    var name = url.lastPathComponent
    name = name.removingPercentEncoding ?? name
    let last = name.split(omittingEmptySubsequences: false) { $0 == "/" || $0 == "\\" }.last.map(String.init) ?? ""
    var scalars = String.UnicodeScalarView(last.unicodeScalars.filter { $0.properties.generalCategory != .control })
    while let f = scalars.first, f == "." || isJSSpace(UInt16(truncatingIfNeeded: f.value)) && f.value <= 0xFFFF { scalars.removeFirst() }
    let clean = String(scalars).jsSlice(0, 120)
    return bookExtension(clean) != nil ? clean : ""
}

extension Library {
    /// The book file's fingerprint; worked out (and kept) for books added by older versions.
    public func fingerprintBook(_ b: BookEntry) -> String? {
        if let fp = b.fp { return fp }
        let fp = fingerprintFile(store.sourceFile(b))
        if let fp { update(b.id) { $0.fp = fp } }
        return fp
    }

    /// The book on the shelf that is this file, if any. Books added by older
    /// versions get their fingerprint here, the first time a file of the same
    /// size comes in. A book that failed to prepare counts too.
    private func findDuplicate(_ fp: String, _ size: Int) -> BookEntry? {
        for i in store.books.indices {
            var b = store.books[i]
            if b.fp == nil && Int(b.size) == size, let f = fingerprintFile(store.sourceFile(b)) {
                b.fp = f
                store.mutate { $0[i].fp = f }
            }
            if b.fp == fp { return b }
        }
        return nil
    }

    /// Put one file on the shelf by moving it into the book's folder; a file
    /// already on the shelf is dropped instead, unless that book lost its own
    /// file: then this one repairs it. `file` must be the app's own copy, so
    /// moving it is instant even for huge files.
    private func addFile(_ file: URL, _ name: String, _ size: Int) -> AddOutcome {
        let fm = FileManager.default
        let fp = fingerprintFile(file)
        if let fp, let dup = findDuplicate(fp, size) {
            if !store.sourceExists(dup) && repairSource(dup, file) { return .added(book(dup.id)!) }
            try? fm.removeItem(at: file)
            return .duplicate(dup)
        }
        let id = newId()
        let dir = storage.bookDir(id)
        do {
            try ensureDir(dir)
            let dest = dir.appendingPathComponent("source.\(bookExtension(name) ?? "bin")")
            try fm.moveItem(at: file, to: dest)
            let now = nowMs()
            var book = BookEntry(
                id: id, title: titleFromFileName(name), author: "", fileName: name, sourceName: dest.lastPathComponent, size: Double(fileSize(dest)),
                addedAt: now, openedAt: now, status: .processing, progress: 0)
            book.fp = fp
            // A restored backup may hold this book's highlights, place and collections.
            claimPending(&book)
            store.mutate { $0.insert(book, at: 0) }
            return .added(book)
        } catch {
            // Usually storage full; kept in the crash log in case it's something else.
            crash(error)
            // Don't leave a half-copied book behind.
            try? fm.removeItem(at: dir)
            return .failed
        }
    }

    /// A book whose original file was lost gets this copy of it: its pictures
    /// show again, and it is converted again (with its marks) if it needs to be.
    private func repairSource(_ book: BookEntry, _ file: URL) -> Bool {
        do {
            try ensureDir(storage.bookDir(book.id))
            try FileManager.default.moveItem(at: file, to: store.sourceFile(book))
        } catch {
            return false
        }
        let failed = book.status == .error
        update(book.id) {
            $0.sourceMissing = nil
            $0.upgradeFailed = nil
            if failed {
                $0.status = .processing
                $0.progress = 0
                $0.error = nil
                $0.attempts = 0
            }
        }
        return true
    }

    /// Save what addFile() did and start converting the new books.
    private func finishAdding(_ added: Int) {
        if added > 0 {
            store.emit()
            store.flush()
            Task { await self.runQueue() }
        } else {
            // Fingerprints filled in by findDuplicate().
            store.scheduleSave()
        }
    }

    private var incomingDir: URL { FileManager.default.temporaryDirectory.appendingPathComponent("incoming", isDirectory: true) }

    /// Copy a file from elsewhere (picked, or handed over by another app) into
    /// the app off the main thread, recognise it and put it on the shelf. A
    /// shared file is always recognised from its bytes (its name could be anything).
    private func addIncoming(_ src: URL, name: String, size: Int?, shared: Bool) async -> Incoming {
        let trustName = !shared && isSupportedName(name)
        let known = size ?? 0
        if known > 0 && freeSpace(at: storage.root) < known + SPARE_BYTES { return .noSpace }
        // Copied under a name of our own: the sending app's name could be "../../library.json".
        let copy = incomingDir.appendingPathComponent(newId())
        defer { try? FileManager.default.removeItem(at: copy) }
        let dir = incomingDir
        let copied: Result<Int, Error> = await Task.detached(priority: .userInitiated) {
            let scoped = src.startAccessingSecurityScopedResource()
            defer { if scoped { src.stopAccessingSecurityScopedResource() } }
            do {
                try ensureDir(dir)
                // Read through a file coordinator: a cloud file is downloaded first.
                var coordError: NSError?
                var inner: Error?
                NSFileCoordinator().coordinate(readingItemAt: src, options: .withoutChanges, error: &coordError) { at in
                    do { try FileManager.default.copyItem(at: at, to: copy) } catch { inner = error }
                }
                if let e = coordError ?? inner { throw e }
                return .success(fileSize(copy))
            } catch {
                return .failure(error)
            }
        }.value
        let bytes: Int
        switch copied {
        case .failure(let e):
            if isNoSpace(e) || (known > 0 && freeSpace(at: storage.root) < known) { return .noSpace }
            // Why it couldn't be read (a permission, a provider that went away) is kept for the crash log.
            crash(e)
            return .unreadable
        case .success(let n): bytes = n
        }
        // An empty file.
        if bytes == 0 { return .unsupported }
        var format: SniffedFormat??
        if !trustName {
            format = sniffFile(copy)
            guard let f = format else { return .unreadable }
            if f == nil { return .unsupported }
        }
        let shown: String
        if trustName { shown = name } else { shown = bookFileName(shared ? sharedFileName(src) : name, format!!) }
        let r = addFile(copy, shown, bytes)
        if case .failed = r, freeSpace(at: storage.root) < bytes + SPARE_BYTES { return .noSpace }
        return .add(r)
    }

    /// Add files the person picked. Security-scoped URLs from the document picker are read as they are.
    public func importBooks(_ files: [PickedFile]) async -> ImportResult {
        var result = ImportResult()
        for f in files {
            let r = await addIncoming(f.url, name: f.name, size: f.size, shared: false)
            switch r {
            case .add(.added):
                result.added += 1
                finishAdding(1)
            case .add(.duplicate(let d)): result.duplicates.append(.init(fileName: f.name, title: d.title))
            case .add(.failed): result.other.append(f.name)
            case .unsupported: result.skipped.append(f.name)
            case .unreadable: result.unreadable.append(f.name)
            case .noSpace: result.failed.append(f.name)
            }
        }
        if result.added == 0 { finishAdding(0) }
        return result
    }

    /// Add a file another app handed over ("Open in"). Its URL may only be
    /// readable for a short while, so it's copied right away. Shared files often
    /// come without a usable name, so the format is recognised from the bytes.
    public func importSharedFile(_ url: URL) async -> SharedFileResult {
        load()
        let r = await addIncoming(url, name: "", size: nil, shared: true)
        if case .add(.added(let b)) = r {
            finishAdding(1)
            return .book(b, duplicate: false)
        }
        finishAdding(0)
        switch r {
        case .add(.duplicate(let d)): return .book(d, duplicate: true)
        case .unsupported: return .unsupported
        case .unreadable: return .failed(.unreadable)
        case .noSpace: return .failed(.space)
        default: return .failed(.other)
        }
    }
}

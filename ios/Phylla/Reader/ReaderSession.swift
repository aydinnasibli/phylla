import CryptoKit
import PhyllaCore
import Foundation
import Observation

// What the reader screen keeps for the book it shows: the book (read once,
// kept in step while it's still converting, marked open for as long as it's
// read), the place read, auto reading, the Display panel's draft, the
// highlight tool and the page controller.

/// The build of the page (page.html), which a layout's page sizes are kept for: the first 8 bytes of its SHA-256.
nonisolated func pageHash(_ assetsDir: URL) -> String {
    guard let data = try? Data(contentsOf: assetsDir.appendingPathComponent("reader/page.html")) else { return "none" }
    return SHA256.hash(data: data).prefix(8).map { String(format: "%02x", $0) }.joined()
}

/// Read once: page.html doesn't change while the app runs.
private var pageHashCache: String?

@Observable final class ReaderSession {
    let id: String
    @ObservationIgnored let book: BookData
    @ObservationIgnored let maker: ChunkMaker
    @ObservationIgnored let bookDir: URL
    let place: ReadingPlace
    let auto: AutoReader
    let listener: Listener
    let draft = DisplayDraft()
    let tool: HighlightTool
    let ctl: PageController
    let startPos: Position

    /// Goes up as the book grows or finishes converting.
    private(set) var version = 0
    /// The book's data couldn't be read: what went wrong.
    var failed: String?
    /// Asks the page for a page turn (auto page turn).
    private(set) var turn: Turn?

    @ObservationIgnored private var model: AppModel { AppModel.shared }

    init(entry: BookEntry, atB: Int?, atO: Int?) {
        let model = AppModel.shared
        let id = entry.id
        self.id = id
        bookDir = model.storage.bookDir(id)
        // The library doesn't swap in a book converted again while it's open here. It's marked open
        // before its manifest is read: a swap in between would leave the reader with the old manifest over the new chunks.
        model.library.setBookOpen(id, true)
        let source = model.library.store.sourceFile(entry)
        let book = BookData(id: id, storage: model.storage, sourceURL: source)
        if entry.status == .ready, let m = model.library.store.loadManifest(id) { book.setManifest(m) }
        if !book.complete, let live = model.library.store.liveBook(id) { book.setLive(live) }
        self.book = book
        maker = ChunkMaker(id: id, storage: model.storage, sourceURL: source, hyphenation: model.hyphenation)

        let savedPos = entry.position ?? Position(b: 0, o: 0)
        let start = atB.map { Position(b: $0, o: atO ?? 0) } ?? savedPos
        startPos = start
        let stats = model.library.stats
        let tracker = ReadingTracker(speed: { stats.charsPerMinute(id) }, record: { ms, sMs, sChars in stats.recordReading(id, ms, sMs, sChars) })
        place = ReadingPlace(
            book: book, startPos: start, savedPos: savedPos, savedPercent: entry.percent, openedElsewhere: atB != nil, tracker: tracker,
            save: { p, pct in
                let now = nowMs()
                model.library.update(id) { e in
                    e.openedAt = now
                    if let p {
                        e.position = p
                        if let pct { e.percent = pct }
                    }
                }
            },
            onFinished: {
                if model.book(id)?.finished != true { model.library.setFinished(id, true) }
            })
        tool = HighlightTool(bookId: id, textOf: bookTextOf(book), chapterOf: { book.chapterAt($0)?.t })
        ctl = PageController(
            book: book, maker: maker, storage: model.storage, crashLog: model.crashLog, pageHash: pageHashCache ?? { let h = pageHash(model.assetsDir); pageHashCache = h; return h }(), hyphenation: model.hyphenation,
            fontsDir: model.assetsDir.appendingPathComponent("fonts", isDirectory: true))
        var turnBox: (() -> Void)?
        auto = AutoReader(book: book) { turnBox?() }
        listener = Listener(id: id, book: book, place: place) { turnBox?() }
        turnBox = { [weak self] in
            guard let self else { return }
            self.turn = Turn(dir: 1, n: (self.turn?.n ?? 0) + 1)
        }
        ctl.bookState = { [weak self] in
            guard let self else { return BookState(version: 0) }
            return BookState(version: self.version, manifest: self.book.manifest, live: self.book.complete ? nil : model.library.store.liveBook(id))
        }
        place.pageInfo = { [weak self] in self?.ctl.pageInfo }
    }

    /// Turn a page as a tap at the side of the page would (`dir` 1 forward, -1 back).
    func turnPage(_ dir: Int) { turn = Turn(dir: dir, n: (turn?.n ?? 0) + 1) }

    /// Converting: what's been converted so far.
    func liveChanged(_ live: LiveBook?) {
        guard let live, !book.complete else { return }
        book.setLive(live)
        bookChanged()
    }

    /// The book's status changed: once converted, its manifest.
    func statusChanged(_ status: BookStatus?) {
        guard status == .ready else { return }
        if !book.complete, let m = model.library.store.loadManifest(id) { book.setManifest(m) }
        bookChanged()
    }

    private func bookChanged() {
        version += 1
        place.bookChanged()
    }

    func close() {
        listener.close()
        place.close()
        auto.close()
        draft.close()
        ctl.close()
        let maker = maker
        Task { await maker.close() }
        book.close()
        model.library.setBookOpen(id, false)
    }
}

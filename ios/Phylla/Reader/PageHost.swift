import PhyllaCore
import Foundation

// The native side of the page's conversation that is pure logic: the keys a
// layout is known by, drawn points to and from book positions, marks and
// selections, a chunk made ready for the page (off the main actor), and the
// page numbers worked out from what the page reports. A port of the Android
// app's core PageHost.

// MARK: - keys

/// Everything that changes where lines and pages break: the layout part of a key sent to the page.
func layoutKey(_ mode: ReadMode, _ settings: ReaderSettings, _ lang: String?, _ frame: PageFrame) -> String {
    [
        mode.rawValue, layoutKeyOf(settings), lang ?? "", jsNum(frame.width), jsNum(frame.height), jsNum(frame.left), jsNum(frame.right), jsNum(frame.top),
        jsNum(frame.bottom),
    ].joined(separator: "|")
}

/// What changes only how the page looks or answers: no text moves.
func lookKey(_ theme: Theme, _ settings: ReaderSettings) -> String {
    [theme.bg, theme.text, theme.accent, theme.muted, settings.pageTurn.rawValue, String(settings.tapForward)].joined(separator: "|")
}

/// What the chunks' HTML depends on besides the book.
func htmlKey(_ settings: ReaderSettings, _ lang: String?) -> String { "\(settings.indent)|\(settings.hyphenate)|\(lang ?? "")" }

/// The layout part of a key sent to the page (`<layout>#<content>`).
func layoutOf(_ key: String) -> String {
    if let at = key.lastIndex(of: "#") { return String(key[..<at]) }
    return String(key.dropLast())
}

/// Where a layout's page size is saved: for this build of the page (`pageHash`).
func sizeKey(_ unit: String, _ pageHash: String, _ layout: String) -> String { "\(unit)|\(pageHash)|\(layout)" }

/// A number as JavaScript writes it ("20", "19.5").
nonisolated func jsNum(_ x: Double) -> String {
    if x.isFinite && x == x.rounded() && abs(x) < 1e15 { return String(Int64(x)) }
    return "\(x)"
}

// MARK: - drawn points

/// A selection's end on screen, in whole points from the top-left of the reader.
struct Caret: Equatable {
    var x: Double
    var y: Double
    var h: Double
}

/// A selection on the page: its first and last character, and where its ends are on screen.
struct PageSelection: Equatable {
    var a: TextPoint
    var z: TextPoint
    var start: Caret
    var end: Caret
}

/// Drawn points to and from book positions, for the book drawn with these settings and language.
final class DrawnMap {
    private let book: BookData
    private let settings: ReaderSettings
    private let lang: String?
    private let hyphenation: Hyphenation

    init(book: BookData, settings: ReaderSettings, lang: String?, hyphenation: Hyphenation) {
        self.book = book
        self.settings = settings
        self.lang = lang
        self.hyphenation = hyphenation
    }

    /// Block `b` as drawn; nil when its chunk isn't in memory.
    func drawnOf(_ b: Int) -> Drawn? {
        guard let blk = book.block(b) else { return nil }
        return drawn(blk, lookOf(blk, settings, lang), hyphenation)
    }

    func toBook(_ p: DrawnPoint) -> Position { Position(b: p.b, o: drawnOf(p.b).map { toBlock($0, p.i) } ?? 0) }

    func toPage(_ p: Position) -> DrawnPoint { DrawnPoint(b: p.b, i: drawnOf(p.b).map { toDrawn($0, p.o) } ?? 0) }

    func toPoint(_ p: DrawnPoint) -> TextPoint {
        let q = toBook(p)
        return TextPoint(b: q.b, o: q.o)
    }

    /// The marks (highlights, search hits) of the blocks in these chunks, in drawn offsets.
    func marks(_ chunks: Set<Int>, _ marksFor: (Int) -> [Mark]?) -> [PageMark] {
        var out: [PageMark] = []
        for c in chunks.sorted() {
            var b = book.chunkStart(c)
            let end = book.chunkEnd(c)
            while b < end {
                defer { b += 1 }
                guard let ms = marksFor(b), !ms.isEmpty, let d = drawnOf(b) else { continue }
                for m in ms { out.append(PageMark(b: b, s: toDrawn(d, m.s), e: toDrawn(d, m.e), color: m.color, id: m.id, line: m.line, badge: m.badge)) }
            }
        }
        return out
    }

    /// The highlight tool's drag as it goes, in drawn offsets.
    func stroke(_ marks: [StrokeMark]) -> [PageMark] {
        marks.compactMap { m in drawnOf(m.b).map { PageMark(b: m.b, s: toDrawn($0, m.s), e: toDrawn($0, m.e), color: m.color) } }
    }

    /// Text selected on the page, in book positions: its first and last character (the page's end is
    /// exclusive), and its carets in the reader's coordinates (`top`: where the web view starts), in whole points.
    func selection(start: DrawnPoint, end: DrawnPoint, startCaret: PageCaret, endCaret: PageCaret, top: Double) -> PageSelection {
        let a = toBook(start)
        let zEnd = toBook(end)
        let z = zEnd.o > 0 || zEnd.b == a.b ? TextPoint(b: zEnd.b, o: max(0, zEnd.o - 1)) : TextPoint(b: zEnd.b - 1, o: Int.max)
        func caret(_ c: PageCaret) -> Caret { Caret(x: jsRound(c.x), y: jsRound(c.y + top), h: jsRound(c.h)) }
        return PageSelection(a: TextPoint(b: a.b, o: a.o), z: z, start: caret(startCaret), end: caret(endCaret))
    }
}

// MARK: - chunks

/// Where the web view loads the page and its files from (see PageWebView).
nonisolated let PAGE_SCHEME = "phylla-page"
nonisolated let PAGE_ORIGIN = "\(PAGE_SCHEME)://app/"

/// A file URL in `dir` as the web view loads it (under `as`), or the text as it was if it isn't one.
nonisolated func pageURL(_ fileURL: String, in dir: URL, as path: String) -> String {
    let base = dir.absoluteString.hasSuffix("/") ? dir.absoluteString : dir.absoluteString + "/"
    guard fileURL.hasPrefix(base) else { return fileURL }
    return PAGE_ORIGIN + path + fileURL.dropFirst(base.count)
}

/// A chunk made for the page; `missingPictures`: drawn without pictures not there yet (still converting).
nonisolated struct PreparedChunk: Sendable {
    var chunk: PageChunk
    var missingPictures: Bool
}

/// Makes chunks' HTML (and takes their pictures out of the book) off the main actor, with a copy of
/// the book of its own: BookData isn't thread-safe.
actor ChunkMaker {
    private let book: BookData
    private let bookDir: URL
    private let hyphenation: Hyphenation

    init(id: String, storage: Storage, sourceURL: URL, hyphenation: Hyphenation) {
        book = BookData(id: id, storage: storage, sourceURL: sourceURL)
        bookDir = storage.bookDir(id)
        self.hyphenation = hyphenation
    }

    private var version = -1

    /// Chunk `c` as the page takes it, from the book's data as `state` says it is. Throws if the chunk can't be read.
    func make(_ c: Int, settings: ReaderSettings, lang: String?, state: BookState) throws -> PreparedChunk {
        if state.version > version {
            version = state.version
            if let m = state.manifest { book.setManifest(m) } else if let l = state.live { book.setLive(l) }
        }
        let blocks = try book.loadChunk(c)
        var images: [String: ImageInfo] = [:]
        var seen = Set<String>()
        var missing = false
        for b in blocks where b.k == .img {
            guard let key = b.s, !key.isEmpty, !seen.contains(key) else { continue }
            seen.insert(key)
            if var info = book.imageInfo(key) {
                info.uri = pageURL(info.uri, in: bookDir, as: "book/")
                images[key] = info
            } else if !book.complete {
                missing = true
            }
        }
        let html = chunkHtml(blocks, book.chunkStart(c), settings, lang, images: images, hyphenation: hyphenation)
        return PreparedChunk(chunk: PageChunk(c: c, html: html, chars: book.chunkChars(c), joins: book.joins(c)), missingPictures: missing)
    }

    func close() { book.close() }
}

// MARK: - page numbers

/// Chunks like most of the book to lay out out of sight, to measure layout `sizeKey` on, asked of the page set up as `pageKey`.
struct MeasureRequest {
    var sizeKey: String
    var chunks: [Int]
    var pageKey: String
}

/// The page numbers of a book in the layouts it's read in: the page size measured for each (kept with
/// the book), and the numbers for what the page reports. `pageHash`: the build of the page.
final class PageNumbering {
    private let book: BookData
    private let storage: Storage
    private let pageHash: String
    private var sizes: PageSizes?
    private var measuring: [String: String] = [:]
    private var unmeasurable = Set<String>()
    private var cached: (String, PageNumbers)?

    init(book: BookData, storage: Storage, pageHash: String) {
        self.book = book
        self.storage = storage
        self.pageHash = pageHash
    }

    private func bookWeight() -> Double? { book.complete ? book.estimatedWeight : nil }

    private func allSizes() -> PageSizes {
        if let s = sizes { return s }
        let s = loadPageSizes(storage, book.id, weight: bookWeight())
        sizes = s
        return s
    }

    private func size(_ key: String) -> Double? { allSizes().first { $0.key == key }?.perPage }

    /// Kept for good: page N means the same place from now on, in this layout.
    private func keepSize(_ key: String, _ per: Double) {
        var s = allSizes().filter { $0.key != key }
        s.append((key: key, perPage: per))
        sizes = s
        savePageSizes(storage, book.id, s, weight: bookWeight())
    }

    /// A page set up again: measures asked of another set-up aren't answered (the page drops them) and are asked again.
    func setUp(_ pageKey: String) { measuring = measuring.filter { $0.value == pageKey } }

    /// Pictures that weren't there yet are now: layouts measured without them are measured again.
    func picturesArrived() { measuring.removeAll() }

    private func numbers(_ key: String, _ per: Double) -> PageNumbers {
        let id = "\(key)|\(per)|\(book.chunkCount)|\(book.complete)|\(jsRound(book.estimatedWeight))"
        if let c = cached, c.0 == id { return c.1 }
        let bk = book
        let n = PageNumbers(bk.chunkWeights(), perPage: per, complete: bk.complete, estimatedWeight: bk.estimatedWeight) { bk.joins($0) }
        cached = (id, n)
        return n
    }

    /// The page numbers for a page shown: `counts` as the page reported them for layout `layout`. `steady`: the
    /// reading area has stopped changing, so a size measured now can be kept.
    func update(_ counts: PageCounts, layout: String, steady: Bool, missingPictures: Set<Int>, pageKey: String) -> (PageInfo, MeasureRequest?) {
        let key = sizeKey(book.weightUnit, pageHash, layout)
        var per = size(key)
        var request: MeasureRequest?
        if per == nil {
            // Measured on chunks that start a page of their own (one going on from the one before shares its first page).
            let samples = counts.counts.filter { $0.c < book.chunkCount && !book.joins($0.c) }.map { Sample(weight: book.chunkWeight($0.c), pages: $0.pages) }
            let weights = book.chunkWeights()
            let measured = measure(samples, typicalWeight(weights))
            let picks = unmeasurable.contains(key) ? [] : typicalChunks(weights, (0..<book.chunkCount).map { Double(book.chunkChars($0)) })
            // Only kept from chunks drawn with all their pictures, in an area that has stopped changing (not mid-rotation).
            let keepable = steady && !counts.counts.contains { missingPictures.contains($0.c) }
            if !picks.isEmpty {
                if steady && measuring[key] != pageKey {
                    measuring[key] = pageKey
                    request = MeasureRequest(sizeKey: key, chunks: picks, pageKey: pageKey)
                }
                per = measured ?? roughMeasure(samples) ?? 1
            } else if let m = measured, keepable {
                // A book of a few chunks: the ones laid out are all there is.
                per = m
                keepSize(key, m)
            } else {
                per = measured ?? roughMeasure(samples) ?? 1
            }
        }
        let numbers = numbers(key, per!)
        let pages = counts.counts.first { $0.c == counts.chunk }?.pages ?? 1
        let page = numbers.number(counts.chunk, counts.page, pages)
        // In a spread the right-hand page can be the first of the chunk going on from this one.
        let right = counts.page + 1 < pages ? numbers.number(counts.chunk, counts.page + 1, pages) : numbers.first(counts.chunk + 1)
        let last = counts.span == 2 ? max(page, min(right, numbers.total)) : page
        return (PageInfo(page: page, last: last, total: numbers.total, approx: !book.complete, numbers: numbers, key: key), request)
    }

    /// The chunks asked for by `request` couldn't be read: the layout is measured on the chunks laid out instead.
    func measureFailed(_ request: MeasureRequest) {
        measuring[request.sizeKey] = nil
        unmeasurable.insert(request.sizeKey)
    }

    /// The page's answer to a measure: kept for the layout it was measured in.
    func measured(key pageKey: String, counts: [MeasuredCount]) {
        let key = sizeKey(book.weightUnit, pageHash, layoutOf(pageKey))
        measuring[key] = nil
        let samples = counts.map { Sample(weight: book.chunkWeight($0.c), pages: $0.pages) }
        if let per = measure(samples, typicalWeight(book.chunkWeights())) ?? roughMeasure(samples) {
            keepSize(key, per)
        } else {
            unmeasurable.insert(key)
        }
    }
}

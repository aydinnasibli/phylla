import PhyllaCore
import Foundation
import Observation

// The reader's conversation with its page (the book drawn as HTML in a web
// view; see shared/reader-page): what it is given (setup, the chunks around
// the place read, marks, jumps, turns) and what it says back (the place shown,
// page numbers, taps, links, the selection, the highlight tool's touches).
// Only the chunks around the place read are ever in the page. Chunks are made
// off the main actor (ChunkMaker). A port of the Android app's PageController.

/// The reader's own window and the safe-area insets around it, in points.
struct Area: Equatable {
    var width: Double
    var height: Double
    var top: Double
    var bottom: Double
    var left: Double
    var right: Double
}

/// A turn asked for from outside (auto page turn); `n` goes up with each request.
struct Turn: Equatable {
    var dir: Int
    var n: Int
}

/// What the book's converted data is now: given to the chunk maker with each chunk asked for, so it
/// never makes one from older data than the screen has.
nonisolated struct BookState: Sendable {
    var version: Int
    var manifest: Manifest?
    var live: LiveBook?
}

/// What the reader screen tells the page, each time it draws.
struct PageProps: Equatable {
    var settings: ReaderSettings
    var theme: Theme
    /// The book's language: hyphenation and the page's own language rules.
    var lang: String?
    /// The window and insets the book is laid out for; nothing is laid out until `settled`, page sizes only measured while `steady`.
    var area: Area
    var settled: Bool
    var steady: Bool
    /// Where to open; a new `startKey` jumps there (to page `startPage` by its number, page mode).
    var start: Position
    var startKey: Int
    var startPage: Int?
    /// Goes up whenever the book grows (still converting) or finishes.
    var version: Int
    /// Highlights and the search hit, by block.
    var marks: [Int: [Mark]]
    /// The highlight tool's drag as it goes, in book offsets.
    var stroke: [StrokeMark]?
    var turn: Turn?
    /// Scroll mode: auto-scroll speed in points a second; 0 = off.
    var autoScroll: Double
    /// The highlight tool is out: touches mark text.
    var marking: Bool
    /// A selection is shown (false ends one the page still has).
    var selected: Bool
}

/// What the page tells the reader screen.
struct PageEvents {
    var onPosition: (Position, Position?, Bool, Bool) -> Void = { _, _, _, _ in }
    var onTap: () -> Void = {}
    var onLink: (String) -> Void = { _ in }
    var onLayoutReady: (String) -> Void = { _ in }
    /// Highlights tapped, by their marks' ids, the one on top first.
    var onOpenMark: ([String]) -> Void = { _ in }
    var onEnd: () -> Void = {}
    var onAutoInterrupt: () -> Void = {}
    var onAutoEnd: () -> Void = {}
    var onReachEnd: () -> Void = {}
    var onMarkTap: (TextPoint?) -> Void = { _ in }
    var onMarkDrag: (TextPoint?, TextPoint?, Bool) -> Void = { _, _, _ in }
    var onSelection: (PageSelection?) -> Void = { _ in }
    /// A chunk the reader needs couldn't be read (the book's data is damaged).
    var onChunkError: (Error) -> Void = { _ in }
}

/// The frame the page lays the text out in, for these props.
func frameOf(_ p: PageProps) -> PageFrame {
    frameFor(p.area, p.settings, p.settings.mode)
}

func frameFor(_ a: Area, _ s: ReaderSettings, _ mode: ReadMode) -> PageFrame {
    webFrame(
        width: a.width, height: a.height, insets: Insets(top: a.top, bottom: a.bottom, left: a.left, right: a.right), margin: s.margin, mode: mode,
        type: TypeMetrics(fontSize: s.fontSize, font: s.font, letterSpacing: s.letterSpacing))
}

/// The page's look as the text is laid out: the mode and the width (see the cover in WebReader).
func geometryOf(_ p: PageProps) -> String { "\(p.settings.mode.rawValue)|\(frameOf(p).width)" }

private enum ChunkUse { case show, ahead, measure }

private struct Sent {
    var layout: String
    var look: String
    var mode: ReadMode
}

/// Chunks kept around the one read: the one before and the one after.
private let AROUND = 1
/// Chunks' HTML kept ready: what the page holds, and a few it held last.
private let HTML_KEPT = 8
/// The page says it's ready within this long, or it's loaded again (then given up on).
private let READY_MS = 10_000.0
/// The page's process dying again this soon after it was started again: something is wrong with the book's page.
private let DIED_AGAIN_MS = 10_000.0

private struct ChunkError: LocalizedError {
    let c: Int
    var errorDescription: String? { "Part \(c + 1) of the book can’t be read." }
}

@Observable final class PageController {
    @ObservationIgnored private let book: BookData
    @ObservationIgnored private let maker: ChunkMaker
    @ObservationIgnored private let crashLog: CrashLog
    @ObservationIgnored private let hyphenation: Hyphenation
    @ObservationIgnored private let fontsDir: URL
    @ObservationIgnored private let numbering: PageNumbering
    /// What the book's data is now (see BookState).
    @ObservationIgnored var bookState: () -> BookState = { BookState(version: 0) }

    @ObservationIgnored var events = PageEvents()
    /// Hands a script to the page (the web view, while there is one).
    @ObservationIgnored var evaluate: ((String) -> Void)?
    /// The web view the page runs in now: a replaced one may still have messages on their way, and only this one is heard.
    @ObservationIgnored var webID: ObjectIdentifier?

    // ---- what the screen draws from ----
    private(set) var shownAt = Position(b: 0, o: 0)
    private(set) var pageInfo: PageInfo?
    /// The page couldn't be shown: what to say.
    private(set) var broken: String?
    /// A new web view is made (a new key) when its content process dies or the page never loads.
    private(set) var webKey = 0
    /// The geometry (geometryOf) the text was last drawn for.
    private(set) var drawnFor = ""

    @ObservationIgnored private var props: PageProps?
    @ObservationIgnored private var drawnMap: DrawnMap?
    @ObservationIgnored private var drawnKey: (ReaderSettings, String?)?

    // ---- talking to the page ----
    @ObservationIgnored private var ready = false
    @ObservationIgnored private var loads = 0
    @ObservationIgnored private var startedFor = 0
    @ObservationIgnored private var closed = false
    /// Bumped whenever what the page holds is replaced (a jump, a new page): chunks made for what it held before aren't sent.
    @ObservationIgnored private var gen = 0
    @ObservationIgnored private var pageKey = ""
    @ObservationIgnored private var pageLayout = ""
    @ObservationIgnored private var pageContent = 0

    // ---- chunks ----
    @ObservationIgnored private var htmlCache: [String: (id: Int, task: Task<PageChunk, Error>)] = [:]
    @ObservationIgnored private var nextTask = 0
    @ObservationIgnored private var htmlOrder: [String] = []
    @ObservationIgnored private var missingPictures = Set<Int>()
    @ObservationIgnored private var shown = Set<Int>()
    @ObservationIgnored private var wanted = Set<Int>()

    /// The place kept across layout changes: where the reader last arrived (a page turn, a jump, opening the book).
    @ObservationIgnored private var anchor = Position(b: 0, o: 0)
    @ObservationIgnored private var lastShown: (DrawnPoint, String)?
    @ObservationIgnored private var toPageNumber = false
    @ObservationIgnored private var sent: Sent?
    @ObservationIgnored private var pagesMsg: (PageCounts, String)?
    @ObservationIgnored private var readyKey = ""
    @ObservationIgnored private var pageSelected = false
    @ObservationIgnored private var lastSelection: PageSelection?
    @ObservationIgnored private var readyTimer: Cancellable?
    @ObservationIgnored private var retried = false
    @ObservationIgnored private var deaths: [Double] = []

    init(book: BookData, maker: ChunkMaker, storage: Storage, crashLog: CrashLog, pageHash: String, hyphenation: Hyphenation, fontsDir: URL) {
        self.book = book
        self.maker = maker
        self.crashLog = crashLog
        self.hyphenation = hyphenation
        self.fontsDir = fontsDir
        numbering = PageNumbering(book: book, storage: storage, pageHash: pageHash)
    }

    private func drawn() -> DrawnMap {
        let p = props!
        if let k = drawnKey, k.0 == p.settings, k.1 == p.lang, let m = drawnMap { return m }
        drawnKey = (p.settings, p.lang)
        let m = DrawnMap(book: book, settings: p.settings, lang: p.lang, hyphenation: hyphenation)
        drawnMap = m
        return m
    }

    private func toPage(_ p: Position) -> DrawnPoint { drawn().toPage(p) }

    private func send(_ m: ToPage) {
        guard ready, !closed, let evaluate, let json = try? m.json() else { return }
        evaluate("window.__phylla(\(json))")
    }

    private var waitingForPlace: Bool {
        guard let p = props else { return true }
        return !book.complete && p.start.b >= book.totalBlocks
    }

    private var currentLayoutKey: String {
        let p = props!
        return layoutKey(p.settings.mode, p.settings, p.lang, frameOf(p))
    }

    private func setShown(_ cs: Set<Int>) {
        shown = cs
        book.keep(cs)
    }

    // MARK: chunks

    private func chunkTask(_ c: Int, _ use: ChunkUse) -> Task<PageChunk, Error> {
        let p = props!
        let key = "\(c)|\(htmlKey(p.settings, p.lang))"
        if let t = htmlCache[key] {
            htmlOrder.removeAll { $0 == key }
            htmlOrder.append(key)
            return t.task
        }
        let settings = p.settings
        let lang = p.lang
        let state = bookState()
        let maker = maker
        nextTask += 1
        let me = nextTask
        let t = Task { @MainActor [weak self] () throws -> PageChunk in
            do {
                let made = try await maker.make(c, settings: settings, lang: lang, state: state)
                guard let self else { throw CancellationError() }
                // The screen's copy of the book needs the chunk's blocks too: drawn offsets and positions are worked out from them.
                if self.book.cached(c) == nil {
                    do { _ = try self.book.loadChunk(c) } catch {
                        // A chunk only measured on fails quietly instead of stopping the book.
                        if use != .measure { throw error }
                    }
                }
                if made.missingPictures {
                    self.missingPictures.insert(c)
                    if self.htmlCache[key]?.id == me { self.forget(key) }
                }
                return made.chunk
            } catch {
                if let self {
                    if self.htmlCache[key]?.id == me { self.forget(key) }
                    if use != .measure && !(error is CancellationError) && !self.closed {
                        self.crashLog.record(.error, error)
                        self.events.onChunkError(ChunkError(c: c))
                    }
                }
                throw error
            }
        }
        htmlCache[key] = (me, t)
        htmlOrder.append(key)
        while htmlOrder.count > HTML_KEPT { forget(htmlOrder[0]) }
        return t
    }

    private func forget(_ key: String) {
        htmlCache[key] = nil
        htmlOrder.removeAll { $0 == key }
    }

    private func chunks(_ cs: [Int], _ use: ChunkUse) async throws -> [PageChunk] {
        let tasks = cs.map { chunkTask($0, use) }
        var out: [PageChunk] = []
        for t in tasks { out.append(try await t.value) }
        return out
    }

    private func addChunks(_ cs: [Int], _ use: ChunkUse) {
        let g = gen
        let fresh = cs.filter { $0 >= 0 && !shown.contains($0) }
        for c in fresh where c >= book.chunkCount { wanted.insert(c) }
        let have = fresh.filter { $0 < book.chunkCount }
        if have.isEmpty { return }
        setShown(shown.union(have))
        Task { [weak self] in
            guard let self, let made = try? await self.chunks(have, use) else { return }
            // The page was given other chunks meanwhile (a jump), or dropped some of these: not added.
            let still = made.filter { self.shown.contains($0.c) }
            if g != self.gen || still.isEmpty { return }
            self.send(.add(still))
            self.sendMarks()
        }
    }

    /// Keep the chunks around `c` in the page, and drop the ones far away.
    private func around(_ c: Int) {
        let far = shown.filter { abs($0 - c) > AROUND + 1 }
        if !far.isEmpty {
            setShown(shown.subtracting(far))
            send(.drop(far.sorted()))
        }
        // Ahead of the reader, in the background (the page asks for one it reaches first: 'need').
        addChunks(Array(max(0, c - AROUND)...(c + AROUND)), .ahead)
    }

    // MARK: marks

    private func sendMarks() {
        guard let p = props, ready else { return }
        send(.marks(drawn().marks(shown) { p.marks[$0] }))
    }

    private func sendStroke() {
        guard let p = props else { return }
        send(.stroke(drawn().stroke(p.stroke ?? [])))
    }

    /// Put the chunks around chunk `c` in the page and show the target (made once they're loaded: drawn offsets need the blocks).
    private func showIn(_ c: Int, _ target: @escaping () -> Target) {
        gen += 1
        let g = gen
        let cs = (max(0, c - AROUND)...(c + AROUND)).filter { $0 < book.chunkCount }
        Task { [weak self] in
            guard let self, let made = try? await self.chunks(cs, .show) else { return }
            // A later jump, or a new page, took over meanwhile.
            if g != self.gen || !self.ready { return }
            self.setShown(Set(cs))
            self.pageContent = g
            self.pageKey = "\(self.pageLayout)#\(g)"
            self.send(.bounds(count: self.book.chunkCount, complete: self.book.complete))
            self.send(.content(made, target: target(), key: self.pageKey))
            self.sendMarks()
        }
    }

    /// Show `at`; `top`: its line marked for a moment (the layout changed).
    private func showAt(_ at: Position, top: Bool) {
        showIn(book.chunkOf(at.b)) { [weak self] in .at(self?.toPage(at) ?? DrawnPoint(b: at.b, i: 0), top: top ? true : nil) }
    }

    // MARK: setup

    private func sendSetup(_ target: Target) {
        guard ready, let p = props else { return }
        let s = p.settings
        let frame = frameOf(p)
        let layout = currentLayoutKey
        pageLayout = layout
        pageKey = "\(layout)#\(pageContent)"
        // A measure asked of another set-up isn't answered if this one reached the page first: asked again.
        numbering.setUp(pageKey)
        var font = webFont(s.font, fontsDir: fontsDir)
        // The page loads the fonts through its own scheme, not from files.
        font.css = rewriteFonts(font.css)
        if let faces = font.faces { font.faces = faces.map { var f = $0; f.css = rewriteFonts(f.css); return f } }
        send(
            .setup(
                PageSetup(
                    mode: s.mode, frame: frame, css: bookCss(s, p.theme, frame, font, s.mode), turn: s.pageTurn, tapForward: s.tapForward,
                    // No percentage here: the page keeps this text, which would soon be out of date.
                    processing: "Still preparing the rest of this book…", theEnd: "— The End —", lang: p.lang),
                target: target, key: pageKey))
    }

    private func rewriteFonts(_ css: String) -> String {
        let base = fontsDir.absoluteString.hasSuffix("/") ? fontsDir.absoluteString : fontsDir.absoluteString + "/"
        return css.replacingOccurrences(of: base, with: PAGE_ORIGIN + "fonts/")
    }

    /// The highlight tool and auto-scroll, told again to a page set up afresh.
    private func sendState() {
        guard let p = props else { return }
        send(.tool(marking: p.marking))
        if p.settings.mode == .scroll { send(.auto(speed: p.autoScroll)) }
    }

    /// First load (and a page loaded again): set up, then the content. Not before the reading area has settled.
    private func maybeStart() {
        guard let p = props else { return }
        if loads == 0 || startedFor == loads || !p.settled || waitingForPlace { return }
        startedFor = loads
        sent = Sent(layout: currentLayoutKey, look: lookKey(p.theme, p.settings), mode: p.settings.mode)
        sendSetup(.at(toPage(anchor), top: true))
        sendState()
        showAt(anchor, top: true)
    }

    // MARK: page numbers

    private func updatePages() {
        guard let (counts, layout) = pagesMsg, let p = props else { return }
        let (info, req) = numbering.update(counts, layout: layout, steady: p.steady, missingPictures: missingPictures, pageKey: pageKey)
        if let req { measureLayout(req) }
        pageInfo = info
    }

    /// Lay out chunks like most of the book out of sight, to measure a layout on.
    private func measureLayout(_ req: MeasureRequest) {
        Task { [weak self] in
            guard let self else { return }
            let made: [PageChunk]
            do { made = try await self.chunks(req.chunks, .measure) } catch {
                self.numbering.measureFailed(req)
                self.updatePages()
                return
            }
            // Drawn without pictures still to come, they'd take fewer pages than they will: measured once the book is complete.
            if made.contains(where: { self.missingPictures.contains($0.c) }) { return }
            if self.pageKey == req.pageKey { self.send(.measure(key: req.pageKey, made)) }
        }
    }

    // MARK: what the screen says

    func update(_ next: PageProps) {
        guard let old = props else {
            props = next
            anchor = next.start
            shownAt = next.start
            drawnFor = geometryOf(next)
            return
        }
        props = next
        let looksChanged = old.settings != next.settings || old.lang != next.lang
        if looksChanged || old.marks != next.marks { sendMarks() }
        if looksChanged || old.stroke != next.stroke { sendStroke() }

        let oldLayout = layoutKey(old.settings.mode, old.settings, old.lang, frameOf(old))
        let newLayout = currentLayoutKey
        let oldLook = lookKey(old.theme, old.settings)
        let newLook = lookKey(next.theme, next.settings)
        if oldLayout != newLayout || oldLook != newLook { settingsChanged(newLayout, newLook) }

        if htmlKey(old.settings, old.lang) != htmlKey(next.settings, next.lang) {
            htmlCache.removeAll()
            htmlOrder.removeAll()
            if ready && sent != nil && !waitingForPlace { showAt(anchor, top: true) }
        }
        if next.steady && !old.steady { updatePages() }
        if next.settings.mode != old.settings.mode && next.settings.mode == .scroll {
            pagesMsg = nil
            pageInfo = nil
        }
        if next.startKey != old.startKey { jump() }
        if next.version != old.version { bookChanged() }
        if next.turn != old.turn, let t = next.turn { send(.turn(t.dir)) }
        if next.marking != old.marking { send(.tool(marking: next.marking)) }
        if (next.autoScroll != old.autoScroll || next.settings.mode != old.settings.mode) && next.settings.mode == .scroll {
            send(.auto(speed: next.autoScroll))
        }
        if next.selected != old.selected && !next.selected {
            lastSelection = nil
            if pageSelected {
                pageSelected = false
                send(.clearSelection)
            }
        }
        maybeStart()
    }

    /// Settings changed: lay out again at the same place. Colours and the like only restyle the page shown.
    private func settingsChanged(_ layout: String, _ look: String) {
        guard let was = sent, let p = props, ready, !waitingForPlace else { return }
        sent = Sent(layout: layout, look: look, mode: p.settings.mode)
        if layout != was.layout {
            sendSetup(.at(toPage(anchor), top: true))
            // In the other mode the page starts empty.
            if p.settings.mode != was.mode {
                sendState()
                showAt(anchor, top: true)
            }
        } else if look != was.look {
            if let at = lastShown?.0 { sendSetup(.at(at, top: nil)) } else { sendSetup(.at(toPage(anchor), top: nil)) }
        }
    }

    /// Jumps (contents, search, slider, a page by its number).
    private func jump() {
        guard let p = props else { return }
        anchor = p.start
        // Not set up yet: it opens there.
        guard ready, sent != nil else { return }
        let place = p.startPage != nil && p.settings.mode == .page ? pageInfo?.numbers.find(p.startPage!) : nil
        toPageNumber = place != nil
        if let place {
            showIn(place.c) { place.last ? .edge(chunk: place.c, .last) : .page(chunk: place.c, page: place.index) }
        } else {
            showAt(p.start, top: false)
        }
    }

    /// Scroll mode: the page slides along to `p`, if its text is there.
    func slideTo(_ p: Position) -> Bool {
        guard ready, sent != nil, shown.contains(book.chunkOf(p.b)) else { return false }
        send(.go(.at(toPage(p), top: nil)))
        return true
    }

    /// The book grew (still converting) or finished.
    private func bookChanged() {
        send(.bounds(count: book.chunkCount, complete: book.complete))
        let now = wanted.filter { $0 < book.chunkCount }
        wanted.subtract(now)
        // Asked for by the page at its edge: wanted on screen.
        if !now.isEmpty { addChunks(now.sorted(), .show) }
        updatePages()
        // Pictures that weren't there yet while converting: their chunks are drawn again, and layouts measured again.
        if book.complete && !missingPictures.isEmpty {
            let redraw = !missingPictures.isDisjoint(with: shown)
            for c in missingPictures { htmlCache.keys.filter { $0.hasPrefix("\(c)|") }.forEach(forget) }
            missingPictures.removeAll()
            numbering.picturesArrived()
            if redraw && ready && sent != nil && !waitingForPlace { showAt(anchor, top: true) }
        }
    }

    // MARK: what the page says

    func onMessage(_ text: String) {
        guard let m = FromPage.parse(text), let p = props, !closed else { return }
        switch m {
        case .ready:
            ready = true
            readyTimer?.cancel()
            retried = false
            loads += 1
            send(.tool(marking: p.marking))
            if p.settings.mode == .scroll { send(.auto(speed: p.autoScroll)) }
            maybeStart()
        case .shown(let first, let next, let chunk, let turned, let key, let lastPage, let pages):
            shownMessage(first: first, next: next, chunk: chunk, turned: turned, key: key, lastPage: lastPage, pages: pages)
        case .measured(let key, let counts):
            numbering.measured(key: key, counts: counts)
            updatePages()
        case .need(let cs):
            guard let lo = shown.min(), let hi = shown.max() else { return }
            // Only the chunks next to what the page holds (a request about chunks it held before a jump is out of date).
            let next = cs.filter { $0 == lo - 1 || $0 == hi + 1 }
            if !next.isEmpty { addChunks(next, .show) }
        case .tap: events.onTap()
        case .link(let target): events.onLink(target)
        case .openMark(let ids): if !p.marking { events.onOpenMark(ids) }
        case .end: events.onEnd()
        case .reachEnd: events.onReachEnd()
        case .autoInterrupt: events.onAutoInterrupt()
        case .autoEnd: events.onAutoEnd()
        case .selection(let start, let end, let startCaret, let endCaret):
            pageSelected = true
            let top = p.settings.mode == .page ? p.area.top + HEADER : 0
            let sel = drawn().selection(start: start, end: end, startCaret: startCaret, endCaret: endCaret, top: top)
            // The page may tell the same selection again and again (while its handles show): no change.
            if sel == lastSelection { return }
            lastSelection = sel
            events.onSelection(sel)
        case .noSelection:
            pageSelected = false
            lastSelection = nil
            events.onSelection(nil)
        case .markTap(let at):
            // The highlight tool put away: the page may not have heard yet, and a touch meanwhile marks nothing.
            if p.marking { events.onMarkTap(at.map { drawn().toPoint($0) }) }
        case .markDrag(let from, let to, let done):
            if !p.marking {
                events.onMarkDrag(nil, nil, true)
            } else {
                events.onMarkDrag(from.map { drawn().toPoint($0) }, to.map { drawn().toPoint($0) }, done)
            }
        case .error(let message):
            crashLog.record(.error, message: "Reader page: \(message)")
        case .unknown:
            break
        }
    }

    private func shownMessage(first: DrawnPoint, next: DrawnPoint?, chunk: Int, turned: Bool, key: String, lastPage: Bool, pages: PageCounts?) {
        // Shown before the page got the latest layout or content (a page turned just before a jump): out of date.
        if key != pageKey {
            lastShown = nil
            return
        }
        let d = drawn()
        let pos = d.toBook(first)
        // The text moved: a selection moved with it, so the next report of it is news.
        if turned { lastSelection = nil }
        // Arrived here by reading (a turn, scrolling) or at a page by its number: the place kept from now on.
        if turned || toPageNumber { anchor = pos }
        toPageNumber = false
        let layout = layoutOf(key)
        lastShown = (first, layout)
        if shownAt != pos { shownAt = pos }
        events.onPosition(pos, next.map { d.toBook($0) }, turned, lastPage && turned)
        if let pages {
            pagesMsg = (pages, layout)
            updatePages()
        }
        around(chunk)
        if layout == currentLayoutKey {
            // Drawn for the size it's shown at: nothing to cover any more.
            let g = geometryOf(props!)
            if drawnFor != g { drawnFor = g }
            if readyKey != layout {
                readyKey = layout
                events.onLayoutReady(layout)
            }
        }
    }

    // MARK: the page's process, and a page that never loads

    /// Whatever the page held is gone: it's set up and given its chunks again once it's back.
    private func lost() {
        ready = false
        gen += 1
        pageKey = ""
        pageLayout = ""
        lastShown = nil
        setShown([])
    }

    /// A new web view started loading the page.
    func pageLoading() {
        readyTimer?.cancel()
        readyTimer = after(READY_MS) { [weak self] in
            guard let self, !self.ready, !self.closed else { return }
            self.crashLog.record(.error, message: "Reader page: not ready after \(Int(READY_MS / 1000)) s")
            if !self.retried {
                self.retried = true
                self.lost()
                self.webKey += 1
            } else {
                self.broken = "The page didn’t load."
            }
        }
    }

    /// The web view's content process ended (it crashed, or the system took its memory back).
    func rendererGone() {
        let now = Date().timeIntervalSince1970 * 1000
        crashLog.record(.error, message: "Reader page: the web view's content process ended")
        let again = deaths.contains { now - $0 < DIED_AGAIN_MS }
        deaths.removeAll { now - $0 >= 60_000 }
        deaths.append(now)
        lost()
        if again { broken = "The page stopped working twice in a row." } else { webKey += 1 }
    }

    func tryAgain() {
        deaths.removeAll()
        retried = false
        lost()
        broken = nil
        webKey += 1
    }

    func close() {
        closed = true
        readyTimer?.cancel()
        for t in htmlCache.values { t.task.cancel() }
        htmlCache.removeAll()
        evaluate = nil
    }
}

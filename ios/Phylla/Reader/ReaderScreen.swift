import PhyllaCore
import SwiftUI
import UIKit

// The reader screen: the book's page (WebReader) and what's drawn over it, the
// menu, sheets, panels and chips. What it keeps track of outside SwiftUI is in
// ReaderSession: the book, the place read, auto reading, the Display panel's
// draft and the highlight tool.

private enum SheetKind { case nav, search, display, goTo }

/// What's presented as a system sheet over the page (one at a time).
private enum Presented: Identifiable, Equatable {
    case nav, search, goTo, note(String), lookup, together, passage
    var id: String {
        switch self {
        case .nav: "nav"
        case .search: "search"
        case .goTo: "goTo"
        case .note(let t): "note|\(t)"
        case .lookup: "lookup"
        case .together: "together"
        case .passage: "passage"
        }
    }
}

private func before(_ a: Position, _ b: Position) -> Bool { a.b < b.b || (a.b == b.b && a.o <= b.o) }
private func strictlyBefore(_ a: Position, _ b: Position) -> Bool { a.b < b.b || (a.b == b.b && a.o < b.o) }

/// Milliseconds the screen stays on after activity; 0 = always, nil = the phone's own timeout.
private func awakeMs(_ s: ScreenAwake) -> Double? {
    switch s {
    case .system: nil
    case .always: 0
    default: Double(s.rawValue).map { $0 > 0 ? $0 * 60_000 : 0 } ?? 0
    }
}

private func orientationMask(_ r: Rotation) -> UIInterfaceOrientationMask {
    switch r {
    case .portrait: .portrait
    case .landscape: .landscape
    case .auto: UIDevice.current.userInterfaceIdiom == .pad ? .all : .allButUpsideDown
    }
}

/// The rotation lock while reading; free rotation again when leaving the book.
private func lockRotation(_ mask: UIInterfaceOrientationMask) {
    AppDelegate.orientations = mask
    for case let scene as UIWindowScene in UIApplication.shared.connectedScenes {
        for w in scene.windows { w.rootViewController?.setNeedsUpdateOfSupportedInterfaceOrientations() }
        scene.requestGeometryUpdate(.iOS(interfaceOrientations: mask)) { _ in }
    }
}

struct ReaderScreen: View {
    let route: ReaderRoute
    let systemDark: Bool
    @State private var session: ReaderSession?
    @State private var missing = false
    private let model = AppModel.shared

    var body: some View {
        let theme = readerTheme(model.settings, systemDark: systemDark)
        ZStack {
            if let session {
                // A session of its own each: iOS can take the reader away and bring it back at once (opened
                // as a sheet leaves), and the page on screen would stay with the closed session.
                ReaderView(session: session, systemDark: systemDark).id(ObjectIdentifier(session))
            } else if missing {
                ErrorScreen(t: ThemeColors(theme), title: "Book not found", message: nil, actions: [("Back to library", true, { Router.shared.closeReader() })])
            } else {
                Color(hex: theme.bg)
            }
        }
        .ignoresSafeArea()
        .preferredColorScheme(theme.dark ? .dark : .light)
        .onAppear {
            guard session == nil, !missing else { return }
            if let entry = model.book(route.bookId) {
                session = ReaderSession(entry: entry, atB: route.b, atO: route.o)
            } else {
                missing = true
            }
        }
        .onDisappear {
            session?.close()
            session = nil
            Friends.shared.closed(route.bookId)
            lockRotation(orientationMask(.auto))
            UIApplication.shared.isIdleTimerDisabled = false
        }
        .onChange(of: model.settings.rotation, initial: true) { _, r in lockRotation(orientationMask(r)) }
    }
}

/// A full-screen message with buttons (the book couldn't be opened, or isn't there).
private struct ErrorScreen: View {
    let t: ThemeColors
    let title: String
    let message: String?
    let actions: [(String, Bool, () -> Void)]

    var body: some View {
        VStack(spacing: 12) {
            Text(title).font(.app(.title3, .bold)).foregroundStyle(t.text).multilineTextAlignment(.center)
            if let message { Text(message).font(.app(.subheadline)).foregroundStyle(t.muted).multilineTextAlignment(.center) }
            VStack(spacing: 10) {
                ForEach(Array(actions.enumerated()), id: \.offset) { _, a in
                    Button(action: a.2) {
                        Text(a.0).font(.app(.callout, a.1 ? .semibold : .regular)).foregroundStyle(a.1 ? t.accentText : t.text)
                            .frame(minWidth: 200).padding(.vertical, 12)
                            .background(a.1 ? t.accent : .clear, in: Capsule())
                    }
                }
            }
            .padding(.top, 12)
        }
        .padding(24)
        .frame(maxWidth: .infinity, maxHeight: .infinity)
        .background(t.bg)
    }
}

private struct ReaderView: View {
    let session: ReaderSession
    let systemDark: Bool
    @Environment(\.scenePhase) private var phase
    @State private var reading = ReadingArea(Area(width: 0, height: 0, top: 0, bottom: 0, left: 0, right: 0))
    @State private var insets = UIEdgeInsets.zero
    @State private var guessed: String?
    @State private var guessedYet = false
    @State private var chrome = false
    @State private var sheet: SheetKind?
    @State private var note: String?
    @State private var highlighting = false
    @State private var sel: TextSel?
    @State private var selEnds: (Caret, Caret)?
    @State private var lookup: LookupRequest?
    @State private var tickedFor = ""
    @State private var editing: EditingNote?
    /// Reading together: its sheet, for all the notes or only the page's.
    @State private var togetherOpen = false
    @State private var pageNotes: Set<String>?
    @State private var passage: Passage?
    @State private var passageQuote = ""
    @State private var together: TogetherInBook
    private let model = AppModel.shared

    init(session: ReaderSession, systemDark: Bool) {
        self.session = session
        self.systemDark = systemDark
        _together = State(initialValue: TogetherInBook(session: session))
    }

    private var id: String { session.id }
    private var book: BookData { session.book }
    private var place: ReadingPlace { session.place }

    var body: some View {
        let settings = model.settings
        let theme = readerTheme(settings, systemDark: systemDark)
        // The page is in the reader's theme; what comes over it, in the app's colours to go with it.
        let page = ThemeColors(theme)
        let t = ThemeColors(theme.bars)
        let entry = model.book(id)
        let status = entry?.status
        let _ = session.version
        let ownLang = ownLanguage(entry?.lang, book.manifest?.lang)
        let needGuess = ownLang == nil && !guessedYet
        let lang = ownLang ?? guessed

        ZStack {
            if status == .error || session.failed != nil || (status == .ready && !book.complete) {
                // Converted data missing or damaged: offer to convert again from the original file.
                ErrorScreen(
                    t: t, title: "This book couldn’t be opened", message: session.failed ?? entry?.error ?? "Its prepared data is missing or damaged.",
                    actions: [
                        (
                            "Try again", true,
                            {
                                model.library.reprocessBook(id)
                                Router.shared.closeReader()
                            }
                        ),
                        ("Back to library", false, { Router.shared.closeReader() }),
                    ])
            } else if book.chunkCount == 0 || needGuess {
                VStack(spacing: 12) {
                    ProgressView().controlSize(.large).tint(t.muted)
                    if book.chunkCount == 0 {
                        Text("Preparing book… \(Int(jsRound((model.live[id]?.progress ?? 0) * 100)))%").foregroundStyle(t.muted)
                    }
                    Button("Back to library") { Router.shared.closeReader() }.font(.app(.callout)).foregroundStyle(t.text).padding(.top, 12)
                }
                .frame(maxWidth: .infinity, maxHeight: .infinity)
                .background(page.bg)
            } else {
                GeometryReader { g in
                    reader(settings, theme, t, lang, Area(width: g.size.width, height: g.size.height, top: insets.top, bottom: insets.bottom, left: insets.left, right: insets.right))
                }
            }
            SafeAreaProbe { insets = $0 }.allowsHitTesting(false)
        }
        .ignoresSafeArea()
        .background(page.bg)
        .onChange(of: model.live[id]) { _, live in session.liveChanged(live) }
        .onChange(of: status) { _, s in session.statusChanged(s) }
        .task(id: needGuess && book.chunkCount > 0) {
            guard needGuess, book.chunkCount > 0 else { return }
            guessed = await guessLanguage()
            guessedYet = true
        }
        .onChange(of: phase) { _, p in
            // The app left the front (the app switcher can end it from there) or came back: the place
            // is saved, and time away isn't reading.
            place.setActive(p == .active)
            session.listener.setActive(p == .active)
            if p == .background { together.tell() }
        }
        .onChange(of: place.jump.key) { sel = nil }
        .onChange(of: sel) { _, s in
            if s == nil {
                selEnds = nil
                tickedFor = ""
            }
        }
        .task(id: place.backNeedsChunk) {
            // Opened at a highlight: the place the chip goes back to may be in a chunk not in memory.
            guard let c = place.backNeedsChunk else { return }
            if (try? book.loadChunk(c)) != nil { place.backChunkLoaded() }
        }
    }

    /// Told from the text, for a book converted before languages were worked out (hyphenation depends on it).
    private func guessLanguage() async -> String? {
        let id = book.id
        let storage = book.storage
        let source = book.sourceURL
        let state = BookState(version: 0, manifest: book.manifest, live: book.complete ? nil : model.live[id])
        let at = session.startPos
        return await Task.detached(priority: .userInitiated) { () -> String? in
            let copy = BookData(id: id, storage: storage, sourceURL: source)
            if let m = state.manifest { copy.setManifest(m) } else if let l = state.live { copy.setLive(l) }
            defer { copy.close() }
            return copy.guessLanguage(at: at)
        }.value
    }

    // MARK: - the reader

    @ViewBuilder
    private func reader(_ settings: ReaderSettings, _ theme: Theme, _ t: ThemeColors, _ lang: String?, _ now: Area) -> some View {
        let ctl = session.ctl
        let auto = session.auto
        let tool = session.tool
        let pos = place.pos
        let end = place.end
        let running = auto.running
        let listener = session.listener
        let listening = listener.playing != nil
        let menu = chrome && sheet != .display
        let area = reading.area
        let ann = model.annotations(id)
        let pageInfo = ctl.pageInfo
        let cpm = model.library.stats.charsPerMinute(id)
        let info = readerInfo(book, pos, pageInfo, place.back, cpm)
        let title = model.book(id)?.title ?? ""
        let readings = together.readings
        let placed = readings.isEmpty ? [] : together.placed
        let covered = chrome || sheet != nil || togetherOpen || passage != nil || note != nil || sel != nil || highlighting
        let showGuide = settings.mode == .page && !settings.seenTapZones && !highlighting && sheet == nil
        // Bookmarks on the visible page. `end` is where the next page starts, so it isn't part of this page.
        let pageBookmarks = ann.bookmarks.filter { bm in
            let p = Position(b: bm.b, o: bm.o)
            return before(pos, p) && (end.map { strictlyBefore(p, $0) } ?? (bm.b == pos.b))
        }
        let props = PageProps(
            settings: settings, theme: theme, lang: lang, area: area, settled: reading.settled, steady: reading.steady, start: place.latest,
            startKey: place.jump.key, startPage: place.jump.page, version: session.version, marks: marks(theme, listener.current, placed), stroke: tool.strokeMarks(theme),
            turn: session.turn, autoScroll: auto.scrollSpeedNow, marking: highlighting, selected: sel != nil)
        let texts = sel.map { SelectionTexts($0, bookTextOf(book), bookContinues(book)) }
        let _ = wire(settings, tool, lang)

        ZStack(alignment: .topLeading) {
            WebReader(
                ctl: ctl, props: props, now: now, book: book, bookDir: session.bookDir, title: title, bookmarked: !pageBookmarks.isEmpty,
                footerRight: info.footerRight,
                onCoveredTap: { if auto.running == true { auto.pause() } else { chrome.toggle() } })
            if sel == nil && !highlighting && sheet == nil && note == nil {
                EdgeBack(
                    t: t, onBack: { Router.shared.closeReader() },
                    onTap: {
                        if settings.mode == .page {
                            session.turnPage(settings.tapForward ? 1 : -1)
                        } else if auto.running == true {
                            auto.pause()
                        } else {
                            chrome.toggle()
                        }
                    })
            }

            chips(t, area, info, running, placed)
            if let d = session.draft.draft { LivePreview(book: book, lang: lang, area: area, settings: d, t: ThemeColors(theme), pos: pos) }
            ChromeBars(
                visible: menu, t: t, safe: now, title: title, chapter: book.chapterAt(pos.b)?.t, chapterAt: info.dragChapter, fraction: info.fraction,
                info: info.chromeInfo, infoAt: info.dragInfo, pageLabel: info.pageLabel, bookmarked: !pageBookmarks.isEmpty,
                autoLabel: settings.mode == .page ? "Auto page turn" : "Auto-scroll",
                a: ChromeActions(
                    onBack: { Router.shared.closeReader() },
                    onAuto: {
                        chrome = false
                        listener.stop()
                        auto.start()
                    },
                    onFriends: readings.isEmpty ? nil : {
                        chrome = false
                        pageNotes = nil
                        togetherOpen = true
                    },
                    onListen: {
                        chrome = false
                        auto.stop()
                        if !listening { listener.start() }
                    },
                    onSearch: { sheet = .search },
                    onBookmark: { toggleBookmark(pageBookmarks, pos) },
                    onContents: { sheet = .nav },
                    onDisplay: { sheet = .display },
                    onHighlight: {
                        chrome = false
                        highlighting = true
                    },
                    // With page numbers the slider goes to the page its label says.
                    onSeek: { f in goToPlace(f, info.sliderPage?(f)) },
                    onGoTo: { sheet = .goTo },
                    onPrevChapter: info.prevChapter.map { b in { place.goTo(Position(b: b, o: 0)) } },
                    onNextChapter: info.nextChapter.map { b in { place.goTo(Position(b: b, o: 0)) } }
                ))
            if showGuide {
                TapZones(t: t, tapForward: settings.tapForward) { model.setSettings { $0.seenTapZones = true } }
            }
            if let running, !chrome && !highlighting && sel == nil {
                let wpm = autoWpm(settings, cpm)
                AutoBar(
                    t: t, bottom: area.bottom + (settings.mode == .page ? FOOTER : SCROLL_BADGE) + 6, wpm: wpm, running: running, pageTimer: auto.pageTimer,
                    onSlower: { model.setSettings { $0.autoWpm = stepWpm(Double(wpm), -1) } },
                    onFaster: { model.setSettings { $0.autoWpm = stepWpm(Double(wpm), 1) } },
                    onToggle: { running ? auto.pause() : auto.start() },
                    onStop: { auto.stop() })
            }
            if listening && !chrome && !highlighting && sel == nil {
                ListenBar(t: t, bottom: area.bottom + (settings.mode == .page ? FOOTER : SCROLL_BADGE) + 6, listener: listener)
            }
            if highlighting { highlightBar(settings, t, area, tool) }
            if let ends = selEnds, let texts, sel != nil, !highlighting {
                SelectionMenu(
                    start: ends.0, end: ends.1, width: now.width, height: now.height, safe: now, canLookUp: texts.oneWord,
                    onCopy: {
                        Clipboard.copy(texts.exact)
                        Haptics.light()
                        sel = nil
                    },
                    onLookUp: {
                        lookup = LookupRequest(kind: .define, text: texts.words.trimmed)
                        sel = nil
                    },
                    onTranslate: {
                        lookup = LookupRequest(kind: .translate, text: texts.words.trimmed)
                        sel = nil
                    },
                    onShare: {
                        if let s = sel, !readings.isEmpty, !texts.exact.trimmed.isEmpty {
                            let z = Position(b: s.z.b, o: s.z.o)
                            let textOf = bookTextOf(book)
                            passageQuote = texts.exact
                            passage = passageOf(texts.exact, Position(b: s.a.b, o: s.a.o), z, at: book.fraction(z)) { textOf($0) ?? "" }
                        } else {
                            QuoteCards.show(Quote(text: texts.exact, title: title, author: model.book(id)?.author ?? "", bookId: id))
                        }
                        sel = nil
                    })
            }
            DisplayPanel(
                visible: sheet == .display,
                onClose: {
                    sheet = nil
                    chrome = false
                }, settings: settings, t: t, safe: now,
                onSlide: { patch, done in session.draft.onSlide(settings, patch, done: done) })
        }
        .frame(width: now.width, height: now.height)
        .statusBarHidden(!menu)
        .persistentSystemOverlays(menu ? .automatic : .hidden)
        .onChange(of: now, initial: true) { _, a in reading.feed(a, barsShown: menu) }
        .onChange(of: menu) { _, m in reading.feed(now, barsShown: m) }
        .onChange(of: props, initial: true) { _, p in ctl.update(p) }
        .onChange(of: pos) { listener.pageMoved() }
        .onChange(of: AutoKey(settings: settings, cpm: cpm, pos: pos, end: end, covered: covered, width: area.width), initial: true) { _, k in
            auto.update(AutoReader.Inputs(settings: k.settings, cpm: k.cpm, pos: k.pos, end: k.end, covered: k.covered, width: k.width))
        }
        .task(id: AwakeKey(ms: awakeMs(settings.screenAwake), pos: pos, chrome: chrome, sheet: sheet != nil, sel: sel != nil, note: note != nil, highlighting: highlighting, hold: auto.active)) {
            await keepAwake(awakeMs(settings.screenAwake), hold: auto.active)
        }
        .task(id: together.missing.map(\.id)) { await together.find() }
        // At a note, to open it here; now and then while reading; and at leaving (Friends.closed).
        .onChange(of: together.due) { _, due in if !due.isEmpty { together.tell() } }
        .task(id: readings.map(\.id)) {
            while !readings.isEmpty && !Task.isCancelled {
                if phase == .active { together.tell() }
                try? await Task.sleep(for: .seconds(45))
            }
        }
        .sheet(item: presented) { p in sheetContent(p, settings, t, lang, info) }
        .sheet(item: $editing) { e in
            NoteEditor(t: t, highlight: e.h) { n in model.library.annotations.updateHighlight(id, e.h.id, note: n) }
                .presentationDetents([.medium, .large])
                .presentationBackground(t.chrome)
                .preferredColorScheme(t.dark ? .dark : .light)
        }
        .onDisappear { reading.close() }
    }

    /// Highlights and the current search hit, as drawable marks per block.
    private func marks(_ theme: Theme, _ said: SpokenPiece?, _ placed: [PlacedNote]) -> [Int: [Mark]] {
        _ = model.annotationsVersion
        var m = marksOf(placed, theme)
        for (b, list) in model.library.annotations.highlightsByBlock(id) {
            m[b, default: []] += list.map { Mark(s: $0.s, e: $0.e, color: highlightColor($0.color, dark: theme.dark)) }
        }
        if let p = said { m[p.b, default: []].append(Mark(s: p.s, e: p.e, color: theme.accent + "33")) }
        if let s = place.searchMark { m[s.b, default: []].append(Mark(s: s.s, e: s.e, color: theme.accent + "55")) }
        return m
    }

    /// What the page and the place tell the screen.
    private func wire(_ settings: ReaderSettings, _ tool: HighlightTool, _ lang: String?) {
        let place = place
        let auto = session.auto
        let draft = session.draft
        place.onJump = {
            sheet = nil
            chrome = false
        }
        let listener = session.listener
        listener.lang = lang
        listener.pageMode = settings.mode == .page
        // The voice's pace isn't the reader's speed either.
        place.autoRunning = { auto.running == true || listener.playing == true }
        tool.feedback = { Haptics.light() }
        tool.color = settings.highlightColor
        let mode = settings.mode
        session.ctl.events = PageEvents(
            onPosition: { p, e, turned, toLast in
                // Scroll mode: the text scrolled under the selection, so its menu no longer points at it.
                if turned && mode == .scroll { selEnds = nil }
                place.onPosition(p, e, turned: turned, turnedToLast: toLast)
            },
            // A tap in the middle of the page pauses auto reading rather than opening the menu.
            onTap: { if auto.running == true { auto.pause() } else { chrome.toggle() } },
            onLink: onLink,
            onLayoutReady: { _ in draft.onLayoutReady() },
            // Turning past the last page: the book is read; say so (instead of nothing happening).
            onEnd: {
                auto.stop()
                if place.readingStory() { place.markFinished() }
            },
            onAutoInterrupt: { auto.pause() },
            onAutoEnd: { auto.stop() },
            onReachEnd: { place.onScrolledToEnd() },
            onMarkTap: { p in if let p { tool.markTap(p) } },
            onMarkDrag: { a, z, done in tool.markDrag(a, z, done: done) },
            onSelection: { s in
                let range = s.map { "\($0.a.b):\($0.a.o)-\($0.z.b):\($0.z.o)" } ?? ""
                if s != nil && range != tickedFor { Haptics.select() }
                tickedFor = range
                chrome = false
                sel = s.map { TextSel(a: $0.a, z: $0.z) }
                selEnds = s.map { ($0.start, $0.end) }
            },
            onChunkError: { e in session.failed = e.localizedDescription })
    }

    /// A link on the page: a note opens over the page; any other place in the book (a note's link back to its reference) is jumped to.
    private func onLink(_ target: String) {
        chrome = false
        let m = book.manifest
        // To the page with the reference itself, where the converter says where in its paragraph it is.
        if let anchor = m?.anchors?[target], m?.notes?[target] == nil {
            place.goTo(Position(b: anchor, o: m?.anchorOffsets?[target] ?? 0))
        } else {
            note = target
        }
    }

    /// Go to page `n` by its number, or to a fraction of the book.
    private func goToPlace(_ f: Double, _ n: Int?) {
        guard let p = try? book.positionAt(f) else { return }
        place.goTo(p, page: n)
    }

    private func toggleBookmark(_ onPage: [Bookmark], _ pos: Position) {
        Haptics.light()
        let store = model.library.annotations
        if !onPage.isEmpty {
            for bm in onPage { store.removeBookmark(id, bm.id) }
        } else {
            // The label the library also makes for a bookmark moved to a book converted again.
            store.addBookmark(id, b: pos.b, o: pos.o, snippet: snippetAt(book.block(pos.b)?.text ?? "", pos.o), chapter: book.chapterAt(pos.b)?.t)
        }
    }

    // MARK: - over the page

    @ViewBuilder private func chips(_ t: ThemeColors, _ area: Area, _ info: ReaderInfo, _ running: Bool?, _ placed: [PlacedNote]) -> some View {
        let here = together.here(placed, place.pos, place.end)
        if place.endChip && !chrome && !highlighting && sel == nil && sheet == nil {
            BackChip(
                label: "Finished. Look back", t: t, safe: area, icon: "checkmark.circle", onPress: { Router.shared.showFinished(id) },
                onDismiss: { place.hideEndChip() })
        } else if let back = place.back, !chrome && !highlighting && sel == nil && sheet == nil && running == nil && session.listener.playing == nil {
            BackChip(
                label: info.backLabel, t: t, safe: area,
                onPress: {
                    place.setBack(nil)
                    place.goTo(back.pos, remember: false)
                }, onDismiss: { place.setBack(nil) })
        } else if !here.isEmpty && !chrome && !highlighting && sel == nil && sheet == nil && running == nil && session.listener.playing == nil {
            let ids = Set(here.map(\.note.id))
            BackChip(
                label: chipLabel(here), t: t, safe: area, icon: "person.2.fill", solid: true,
                onPress: {
                    pageNotes = ids
                    togetherOpen = true
                    together.seen.formUnion(ids)
                }, onDismiss: { together.seen.formUnion(ids) })
        }
    }

    private func highlightBar(_ settings: ReaderSettings, _ t: ThemeColors, _ area: Area, _ tool: HighlightTool) -> some View {
        let bar = toolBar(area.top, settings.mode)
        let made = tool.made
        return HighlightBar(
            t: t, height: bar.height, row: bar.row, reach: bar.reach, left: area.left, right: area.right, color: settings.highlightColor,
            made: !made.isEmpty, hasNote: made.first.map(hasNote) == true,
            onColor: { c in model.setSettings { $0.highlightColor = c } },
            onNote: { editing = made.first.map(EditingNote.init) },
            onCopy: {
                if !made.isEmpty {
                    Clipboard.copy(tool.madeText())
                    Haptics.light()
                }
            },
            onRemove: { tool.removeMade() },
            onDone: {
                highlighting = false
                tool.endMarking()
            })
    }

    // MARK: - sheets

    private var presented: Binding<Presented?> {
        Binding(
            get: {
                if let note { return .note(note) }
                if lookup != nil { return .lookup }
                if togetherOpen { return .together }
                if passage != nil { return .passage }
                switch sheet {
                case .nav: return .nav
                case .search: return .search
                case .goTo: return .goTo
                default: return nil
                }
            },
            set: { v in
                if v == nil {
                    note = nil
                    lookup = nil
                    togetherOpen = false
                    passage = nil
                    if sheet != .display { sheet = nil }
                }
            })
    }

    @ViewBuilder
    private func sheetContent(_ p: Presented, _ settings: ReaderSettings, _ t: ThemeColors, _ lang: String?, _ info: ReaderInfo) -> some View {
        Group {
            switch p {
            case .nav:
                NavigatorSheet(t: t, book: book, currentBlock: place.pos.b) { pos in place.goTo(pos) }
                    .presentationDetents([.large])
            case .search:
                SearchSheet(
                    t: t, book: book, state: BookState(version: session.version, manifest: book.manifest, live: book.complete ? nil : model.live[id])
                ) { pos, mark in place.goTo(pos, mark: mark) }
                .presentationDetents([.large])
            case .goTo:
                let pi = session.ctl.pageInfo
                GoToSheet(
                    t: t, page: pi.map { GoToPage(page: $0.page, total: $0.total, approx: $0.approx, ready: $0.numbers.ready) },
                    preparing: book.complete ? nil : Int(jsRound(book.progress * 100)), fraction: info.fraction, onClose: { sheet = nil },
                    onGo: { f, page in goToPlace(f, page) }
                )
                .presentationDetents([.height(340), .large])
            case .note(let target):
                NoteSheet(
                    book: book, lang: lang, target: target, settings: settings, t: t, onClose: { note = nil },
                    onGo: { pos in
                        note = nil
                        place.goTo(pos)
                    }
                )
            case .together:
                TogetherSheet(t: t, together: together, only: pageNotes) { at in
                    togetherOpen = false
                    place.goTo(Position(b: at.b, o: at.o), mark: at.b == at.endB ? (at.o, at.endO) : nil)
                }
                .presentationDetents([.medium, .large])
            case .passage:
                if let p = passage {
                    PassageSheet(t: t, passage: p, readings: together.readings) {
                        passage = nil
                        let quote = Quote(text: passageQuote, title: model.book(id)?.title ?? "", author: model.book(id)?.author ?? "", bookId: id)
                        // Once this sheet is gone: another can't open over one that's leaving.
                        Task {
                            try? await Task.sleep(for: .milliseconds(600))
                            QuoteCards.show(quote)
                        }
                    }
                    .presentationDetents([.medium, .large])
                }
            case .lookup:
                if let l = lookup {
                    LookupSheet(request: l, lang: lang, t: t, onClose: { lookup = nil }, onSwitch: { k in lookup?.kind = k })
                        .id("\(l.kind)|\(l.text)")
                        .presentationDetents([.medium, .large])
                }
            }
        }
        .presentationBackground(p == .together || p == .passage ? t.bg : t.chrome)
        .presentationDragIndicator(.visible)
        .preferredColorScheme(t.dark ? .dark : .light)
    }

    // MARK: - the screen kept on

    /// Keeps the screen on while reading: always, or until some minutes pass without a page turn (or any
    /// other activity), or not at all. `hold` keeps it on regardless (auto reading).
    private func keepAwake(_ ms: Double?, hold: Bool) async {
        let app = UIApplication.shared
        guard ms != nil || hold else {
            app.isIdleTimerDisabled = false
            return
        }
        app.isIdleTimerDisabled = true
        guard let ms, ms > 0, !hold else { return }
        try? await Task.sleep(for: .milliseconds(ms))
        if !Task.isCancelled { app.isIdleTimerDisabled = false }
    }
}

private struct EditingNote: Identifiable {
    let h: Highlight
    var id: String { h.id }
}

private struct AutoKey: Equatable {
    var settings: ReaderSettings
    var cpm: Double
    var pos: Position
    var end: Position?
    var covered: Bool
    var width: Double
}

private struct AwakeKey: Equatable {
    var ms: Double?
    var pos: Position
    var chrome: Bool
    var sheet: Bool
    var sel: Bool
    var note: Bool
    var highlighting: Bool
    var hold: Bool
}

/// "Add note" / "Edit note" for a highlight just made. Emptying an existing note removes it.
private struct NoteEditor: View {
    let t: ThemeColors
    let highlight: Highlight
    let onSave: (String) -> Void
    @Environment(\.dismiss) private var dismiss
    @State private var text = ""
    @FocusState private var focused: Bool

    var body: some View {
        let had = !(highlight.note ?? "").isEmpty
        NavigationStack {
            VStack(alignment: .leading, spacing: 12) {
                Text(highlight.text).font(.quote(15)).foregroundStyle(t.muted).lineLimit(3)
                TextField("Your note", text: $text, axis: .vertical)
                    .font(.app(.body)).foregroundStyle(t.text).tint(t.accent)
                    .lineLimit(4...12)
                    .focused($focused)
                    .padding(12)
                    .background(t.bg, in: RoundedRectangle(cornerRadius: 10))
                Spacer(minLength: 0)
            }
            .padding(20)
            .navigationTitle(had ? "Edit note" : "Add note")
            .navigationBarTitleDisplayMode(.inline)
            .toolbar {
                ToolbarItem(placement: .cancellationAction) { Button("Cancel") { dismiss() } }
                ToolbarItem(placement: .confirmationAction) {
                    Button("Save") {
                        onSave(text.trimmed)
                        dismiss()
                    }
                    .disabled(text.trimmed.isEmpty && !had)
                }
            }
        }
        .onAppear {
            text = highlight.note ?? ""
            focused = true
        }
    }
}

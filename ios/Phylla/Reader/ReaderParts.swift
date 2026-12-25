import PhyllaCore
import Foundation
import Observation

// Smaller pieces of the reader screen's logic, free of the UI: auto reading,
// the Display panel's draft, the highlight tool (a marker pen), what a
// selection's menu acts on, and the book's language. Ports of the Android
// app's core ReaderParts and AutoReader.

// MARK: - text helpers

extension String {
    /// UTF-16 units [s, e) (offsets on the page and in the book are UTF-16).
    func utf16Slice(_ s: Int, _ e: Int) -> String {
        let u = Array(utf16)
        let a = max(0, min(s, u.count))
        let z = max(a, min(e, u.count))
        return String(decoding: u[a..<z], as: UTF16.self)
    }

    var trimmed: String { trimmingCharacters(in: .whitespacesAndNewlines) }
}

private func isSpaceUnit(_ u: UInt16) -> Bool {
    u == 0x20 || u == 0x09 || u == 0x0A || u == 0x0D || u == 0x0B || u == 0x0C || u == 0xA0 || u == 0x1680 || (u >= 0x2000 && u <= 0x200A)
        || u == 0x2028 || u == 0x2029 || u == 0x202F || u == 0x205F || u == 0x3000 || u == 0xFEFF
}

/// The nearest character of a word to offset `o` (a tap between words lands on the closer one).
func nearestWord(_ text: String, _ o: Int) -> Int {
    let u = Array(text.utf16)
    if o < 0 || o >= u.count || !isSpaceUnit(u[o]) { return o }
    var l = o
    while l >= 0 && isSpaceUnit(u[l]) { l -= 1 }
    var r = o
    while r < u.count && isSpaceUnit(u[r]) { r += 1 }
    if l < 0 { return r < u.count ? r : o }
    if r >= u.count { return l }
    return o - l <= r - o ? l : r
}

/// A book's text for selections: the text of loaded text blocks, nil for pictures and blocks not in memory.
func bookTextOf(_ book: BookData) -> TextOf { { b in book.block(b).flatMap { $0.r != nil ? $0.text : nil } } }

/// Whether a block of the book goes on with the paragraph before it.
func bookContinues(_ book: BookData) -> (Int) -> Bool { { b in book.block(b)?.isContinuation == true } }

/// The text shared for a selection: in quotes, with the book's title.
func shareText(_ exact: String, _ title: String) -> String { "“\(exact.trimmed)”\n— \(title)" }

/// The book's language: set by hand in Book details, or the book's own, as a two-letter code.
func ownLanguage(_ entryLang: String?, _ manifestLang: String?) -> String? { normaliseLanguage(entryLang ?? manifestLang) }

/// What Copy, Share, Look Up and Translate take from a selection.
struct SelectionTexts {
    let ranges: [BlockRange]
    /// The whole words selected (Look Up, Translate).
    let words: String
    /// Exactly the characters selected (Copy, Share).
    let exact: String

    /// One word is selected (look up needs that).
    var oneWord: Bool { ranges.count == 1 && !words.trimmed.unicodeScalars.contains { CharacterSet.whitespacesAndNewlines.contains($0) } }

    init(_ sel: TextSel, _ textOf: TextOf, _ continues: ((Int) -> Bool)?) {
        ranges = selectionRanges(sel, textOf)
        words = selectionText(sel, textOf, continues)
        exact = exactText(sel, textOf, continues)
    }
}

// MARK: - auto reading

/// The speed auto reading goes at: the one set, or the reader's own (`cpm`), in words a minute.
func autoWpm(_ s: ReaderSettings, _ cpm: Double) -> Int {
    s.autoWpm != 0 ? Int(jsRound(s.autoWpm)) : max(60, Int(jsRound(cpm / CHARS_PER_WORD / 10) * 10))
}

/// How long the page on screen stays (`ms`); `n` goes up with each page, for the auto bar to start filling again.
struct PageTimer: Equatable {
    var ms: Double
    var n: Int
}

@Observable final class AutoReader {
    struct Inputs {
        var settings: ReaderSettings
        var cpm: Double
        var pos: Position
        var end: Position?
        /// Something is in front of the page (the menu, a sheet, a note, a selection, the highlighter): it waits.
        var covered: Bool
        var width: Double
    }

    @ObservationIgnored private let book: BookData
    /// Turn to the next page; asked again after the same time if the page didn't move.
    @ObservationIgnored private let onTurn: () -> Void

    /// nil: off. A tap in the middle of the page pauses it rather than opening the menu.
    private(set) var running: Bool?
    private(set) var pageTimer: PageTimer?
    /// Scroll mode: the auto-scroll speed to send the page, points a second; 0 = off.
    private(set) var scrollSpeedNow = 0.0

    @ObservationIgnored private var timer: Cancellable?
    @ObservationIgnored private var armedFor: String?
    @ObservationIgnored private var inputs: Inputs?

    init(book: BookData, onTurn: @escaping () -> Void) {
        self.book = book
        self.onTurn = onTurn
    }

    /// Runs only while nothing else is in front of the page.
    var active: Bool { running == true && inputs?.covered == false }

    func start() { set(true) }
    func pause() { set(false) }
    /// The end of the book: auto reading is over.
    func stop() { set(nil) }

    private func set(_ r: Bool?) {
        running = r
        refresh()
    }

    func update(_ i: Inputs) {
        inputs = i
        refresh()
    }

    private func refresh() {
        let i = inputs
        let wpm = i.map { autoWpm($0.settings, $0.cpm) } ?? 0
        var delay: Double?
        var last = false
        if let i, active, i.settings.mode == .page {
            let from = book.charOffset(i.pos)
            let to = i.end.map { book.charOffset($0) } ?? (from + 1500)
            delay = pageDelay(Double(max(1, to - from)), Double(wpm))
            last = book.complete && to >= book.totalChars
        }
        let speed =
            if let i, active, i.settings.mode == .scroll {
                scrollSpeed(Double(wpm), i.width - i.settings.margin * 2, i.settings.fontSize, jsRound(i.settings.fontSize * i.settings.lineSpacing))
            } else { 0.0 }
        if speed != scrollSpeedNow { scrollSpeedNow = speed }
        // The bar starts filling once a page: when a page comes (or its time changes), not when a turn is asked for.
        let key = delay.map { d in "\(d)|\(last)|\(i!.pos.b):\(i!.pos.o)|\(i!.end.map { "\($0.b):\($0.o)" } ?? "")" }
        if key != armedFor {
            armedFor = key
            timer?.cancel()
            timer = nil
            pageTimer = delay.map { PageTimer(ms: $0, n: (pageTimer?.n ?? 0) + 1) }
            if let delay { arm(delay, last) }
        }
    }

    private func arm(_ delay: Double, _ last: Bool) {
        timer = after(delay) { [weak self] in
            guard let self else { return }
            self.timer = nil
            // The last page: stop when it's read.
            if last {
                self.stop()
            } else {
                // Re-armed by every turn (and retried if a turn had to wait for text).
                self.arm(delay, false)
                self.onTurn()
            }
        }
    }

    func close() {
        timer?.cancel()
        timer = nil
    }
}

// MARK: - the Display panel's draft

/// The preview is taken off this long after a release at most, laid out or not.
private let DRAFT_MS = 4000.0

/// The Display panel's sliders: `draft` holds the values being dragged, drawn as a live preview over the
/// page. On release the values are saved and the preview stays until the reader has laid out pages with
/// them (or a few seconds at most).
@Observable final class DisplayDraft {
    private(set) var draft: ReaderSettings?
    @ObservationIgnored private var readyCount = 0
    @ObservationIgnored private var waitingAfter: Int?
    @ObservationIgnored private var timer: Cancellable?

    private func endDraft() {
        waitingAfter = nil
        timer?.cancel()
        timer = nil
        draft = nil
    }

    /// The reader has laid out pages in a layout.
    func onLayoutReady() {
        readyCount += 1
        if let w = waitingAfter, readyCount > w { endDraft() }
    }

    /// A slider moved (`done`: released): `patch` applied to the settings.
    func onSlide(_ settings: ReaderSettings, _ patch: (inout ReaderSettings) -> Void, done: Bool) {
        if !done {
            timer?.cancel()
            timer = nil
            waitingAfter = nil
            var d = draft ?? settings
            patch(&d)
            draft = d
            return
        }
        var next = settings
        patch(&next)
        let changed = next != settings
        AppModel.shared.setSettings(patch)
        // Scroll mode redraws at once; page mode needs its new pages first.
        if !changed || settings.mode != .page {
            endDraft()
            return
        }
        waitingAfter = readyCount
        timer?.cancel()
        timer = after(DRAFT_MS) { [weak self] in self?.endDraft() }
    }

    func close() {
        timer?.cancel()
        timer = nil
    }
}

// MARK: - the highlight tool

/// A drag in progress, drawn as it goes: the text it covers, and whether it takes highlighting away.
struct MarkStroke: Equatable {
    var ranges: [BlockRange]
    var erase: Bool
}

/// A piece of the highlight tool's drag: block `b`, characters [s, e), in book offsets.
struct StrokeMark: Equatable {
    var b: Int
    var s: Int
    var e: Int
    var color: String
}

/// A question the highlight tool asks before a note, or friends' comments, would be lost.
enum Confirm { case deleteNotedHighlight, highlightOverNote }

/// The highlight tool, which works like a marker pen: a tap or a drag highlights the text under the
/// finger, or takes the highlighting away if it starts on a highlight; Note, Copy and Remove act on the
/// highlight just made.
@Observable final class HighlightTool {
    @ObservationIgnored private let bookId: String
    @ObservationIgnored private let textOf: TextOf
    @ObservationIgnored private let chapterOf: (Int) -> String?
    @ObservationIgnored var feedback: () -> Void = {}

    /// The colour the tool uses (the last one picked: settings.highlightColor).
    @ObservationIgnored var color: HighlightColor = .yellow
    private(set) var stroke: MarkStroke?
    @ObservationIgnored private var strokeErases: Bool?
    /// The highlights the tool just made: Note, Copy and Remove act on them.
    private var madeIds: [String] = []

    private var store: AnnotationStore { AppModel.shared.library.annotations }

    init(bookId: String, textOf: @escaping TextOf, chapterOf: @escaping (Int) -> String?) {
        self.bookId = bookId
        self.textOf = textOf
        self.chapterOf = chapterOf
    }

    private var highlights: [Highlight] { AppModel.shared.annotations(bookId).highlights }

    var made: [Highlight] {
        let ids = Set(madeIds)
        return highlights.filter { ids.contains($0.id) }
    }

    private func confirm(_ kind: Confirm, _ yes: @escaping () -> Void) {
        switch kind {
        case .highlightOverNote:
            Alerts.alert(
                "Highlight over what’s written here?", "Text here is already highlighted, with a note or comments on it. The new highlight replaces it, and they’re deleted.",
                [AlertButton("Cancel", .cancel), AlertButton("Highlight", .destructive, yes)])
        case .deleteNotedHighlight:
            Alerts.alert("Delete highlight and what’s written on it?", nil, [AlertButton("Cancel", .cancel), AlertButton("Delete", .destructive, yes)])
        }
    }

    /// Something is written on it: a note, or friends' comments.
    private func isNoted(_ h: Highlight) -> Bool { hasNote(h) || !Friends.shared.commentsOnMine(h.id).isEmpty }

    private func highlightAt(_ p: TextPoint) -> Highlight? { highlights.first { $0.b == p.b && $0.s <= p.o && p.o < $0.e } }

    private func wordAt(_ p: TextPoint) -> TextPoint { TextPoint(b: p.b, o: nearestWord(textOf(p.b) ?? "", p.o)) }

    /// Take highlighting off these ranges. What's written goes when its whole highlight does: ask first.
    private func clearRanges(_ rs: [BlockRange], then: @escaping () -> Void) {
        let id = bookId
        let clearAll = { [store] in
            for r in rs { store.clearHighlightRange(id, r.b, r.s, r.e) }
            then()
        }
        let loseNote = highlights.contains { h in isNoted(h) && rs.contains { $0.b == h.b && $0.s <= h.s && h.e <= $0.e } }
        if loseNote { confirm(.deleteNotedHighlight, clearAll) } else { clearAll() }
    }

    /// Highlight the text of a selection, or take its highlighting away.
    private func mark(_ s: TextSel?, erase: Bool) {
        guard let s else { return }
        let rs = selectionRanges(s, textOf)
        if rs.isEmpty { return }
        feedback()
        if erase {
            clearRanges(rs) { [weak self] in self?.madeIds = [] }
            return
        }
        let add = { [weak self] in
            guard let self else { return }
            self.madeIds = rs.map { r in
                self.store.addHighlight(
                    self.bookId, b: r.b, s: r.s, e: r.e, color: self.color, text: (self.textOf(r.b) ?? "").utf16Slice(r.s, r.e), chapter: self.chapterOf(r.b)
                ).id
            }
        }
        // A highlight with something written on it that the new one takes over whole goes, note and all: ask first, as erasing does.
        if rs.contains(where: { !store.notedHighlightsTakenOver(bookId, $0.b, $0.s, $0.e, isNoted: isNoted).isEmpty }) {
            confirm(.highlightOverNote, add)
        } else {
            add()
        }
    }

    /// A tap with the highlight tool: the word highlighted, or the highlight tapped taken away.
    func markTap(_ p: TextPoint) {
        let w = wordAt(p)
        guard let on = highlightAt(w) else {
            mark(selectBetween(w, w, textOf), erase: false)
            return
        }
        feedback()
        clearRanges([BlockRange(b: on.b, s: on.s, e: on.e)]) { [weak self] in self?.madeIds = [] }
    }

    /// A drag with the highlight tool, from where it started to where the finger is; done when lifted. nils: cancelled.
    func markDrag(_ from: TextPoint?, _ to: TextPoint?, done: Bool) {
        guard let from, let to else {
            strokeErases = nil
            stroke = nil
            return
        }
        let erase: Bool
        if let e = strokeErases {
            erase = e
        } else {
            erase = highlightAt(wordAt(from)) != nil
            strokeErases = erase
        }
        let s = selectBetween(from, to, textOf)
        if !done {
            stroke = s.map { MarkStroke(ranges: selectionRanges($0, textOf), erase: erase) }
            return
        }
        strokeErases = nil
        stroke = nil
        mark(s, erase: erase)
    }

    /// The stroke drawn over the marks: the new highlight, or the page showing through where it erases.
    func strokeMarks(_ theme: Theme) -> [StrokeMark]? {
        guard let st = stroke else { return nil }
        let c = st.erase ? theme.bg : color.hex(dark: theme.dark)
        return st.ranges.map { StrokeMark(b: $0.b, s: $0.s, e: $0.e, color: c) }
    }

    /// The text of the highlights just made, for Copy.
    func madeText() -> String { made.map(\.text).joined(separator: "\n") }

    func removeMade() { clearRanges(made.map { BlockRange(b: $0.b, s: $0.s, e: $0.e) }) { [weak self] in self?.madeIds = [] } }

    /// The highlight tool is put away.
    func endMarking() {
        strokeErases = nil
        stroke = nil
        madeIds = []
    }
}

// MARK: - footnotes

/// Words a note's link back to its reference is often written with.
nonisolated private let BACK_LABEL = try! NSRegularExpression(
    pattern: "^[\\s\\[(]*(?:back|return|geri|dön|назад|↩︎?|↑|⇑|⤴|\\^)[\\s.)\\]]*$", options: [.caseInsensitive])
nonisolated private let LEADING_PUNCT = try! NSRegularExpression(pattern: "^[\\s.):\\]]+")

private func matchesWhole(_ re: NSRegularExpression, _ s: String) -> Bool {
    re.firstMatch(in: s, range: NSRange(s.startIndex..., in: s)) != nil
}

/// A note without its link back to the reference (the popup is over the reference already): a link written
/// like one ("Back", "↩"), or a short one ("1", "[1]") to a place that isn't a note. nil if nothing is left.
func withoutBackLinks(_ b: Block, _ anchors: [String: Int]?) -> Block? {
    guard let all = b.r else { return b }
    var runs = all.filter { r in
        guard let link = r.link, !link.isEmpty else { return true }
        return !(matchesWhole(BACK_LABEL, r.text) || (anchors?[link] != nil && r.text.trimmed.utf16.count <= 4))
    }
    if runs.count == all.count { return b }
    if !runs.isEmpty {
        let t = runs[0].text
        let stripped = LEADING_PUNCT.stringByReplacingMatches(in: t, range: NSRange(t.startIndex..., in: t), withTemplate: "")
        runs[0] = Run.make(stripped, runs[0].style, runs[0].link)
    }
    if runs.map(\.text).joined().trimmed.isEmpty { return nil }
    var out = b
    out.r = runs
    return out
}

import PhyllaCore
import Foundation
import Observation

// The place read on the reader screen: where the page shows (`pos`, `end`),
// jumps to other places (`goTo`) and the chip back from them, saving the place
// and the reading time, and the book counted finished when it's read to its
// end. The same as the Android app's core ReadingPlace.

/// A timer on the main actor that can be called off.
final class Cancellable {
    private var task: Task<Void, Never>?

    init(_ task: Task<Void, Never>) { self.task = task }

    func cancel() {
        task?.cancel()
        task = nil
    }
}

/// Run `task` on the main actor after `ms` milliseconds (unless cancelled first).
@discardableResult
func after(_ ms: Double, _ task: @escaping @MainActor () -> Void) -> Cancellable {
    Cancellable(
        Task { @MainActor in
            try? await Task.sleep(for: .milliseconds(max(0, ms)))
            if !Task.isCancelled { task() }
        })
}

/// The place is saved a moment after it stops changing, and at least this often while it keeps changing (auto-scroll).
private let SAVE_DEBOUNCE_MS = 800.0
private let SAVE_EVERY_MS = 5000.0

/// Where the reader is told to go: `key` goes up with every jump; `page`: to that page by its number (page mode).
struct Jump: Equatable {
    var pos: Position
    var key: Int
    var page: Int?
}

struct SearchMark: Equatable {
    var b: Int
    var s: Int
    var e: Int
}

private func nowMsDouble() -> Double { Date().timeIntervalSince1970 * 1000 }

@Observable final class ReadingPlace {
    @ObservationIgnored private let book: BookData
    @ObservationIgnored private let tracker: ReadingTracker?
    /// Saves the place read: `position` and `percent` (nil: left as they are), and that the book was opened now.
    @ObservationIgnored private let save: (Position?, Double?) -> Void
    /// The book is read to its end: the library marks it finished (if it isn't) and the end chip shows.
    @ObservationIgnored private let onFinished: () -> Void
    /// A jump was made: what was over the page (a sheet, the menu) goes.
    @ObservationIgnored var onJump: () -> Void = {}

    /// Readers open at `jump.pos`; a new `jump.key` makes them jump there.
    private(set) var jump: Jump
    private(set) var pos: Position
    private(set) var end: Position?
    private(set) var searchMark: SearchMark?
    /// The place read last (it moves at once with a jump; `pos` when the page shows it).
    private(set) var latest: Position
    private(set) var back: Back?
    private(set) var endChip = false

    /// Auto page turn or auto-scroll is running (its time counts as reading at its pace).
    @ObservationIgnored var autoRunning: () -> Bool = { false }
    /// The page numbers the reader reported last.
    @ObservationIgnored var pageInfo: () -> PageInfo? = { nil }

    @ObservationIgnored private var storyEndBlock: Int?
    @ObservationIgnored private var runStart: Position?
    @ObservationIgnored private var finishedHere = false
    @ObservationIgnored private var jumped = true
    @ObservationIgnored private var saveTimer: Cancellable?
    // Opening the book isn't a save: the first one waits for the place to change.
    @ObservationIgnored private var lastSave = nowMsDouble()
    /// The place read before jumps not read on from yet, with its percent (worked out while it was
    /// read: its chunk may be out of memory by the time it's saved); nil when the place read is where the reader is.
    @ObservationIgnored private var jumpedFrom: (Position, Double?)?

    init(
        book: BookData, startPos: Position, savedPos: Position, savedPercent: Double?, openedElsewhere: Bool, tracker: ReadingTracker?,
        save: @escaping (Position?, Double?) -> Void, onFinished: @escaping () -> Void
    ) {
        self.book = book
        self.tracker = tracker
        self.save = save
        self.onFinished = onFinished
        jump = Jump(pos: startPos, key: 0)
        pos = startPos
        latest = startPos
        back = openedElsewhere ? Back(pos: savedPos, turns: 0) : nil
        jumpedFrom = openedElsewhere ? (savedPos, savedPercent) : nil
        bookChanged()
    }

    /// The book grew or finished converting.
    func bookChanged() {
        let bk = book
        storyEndBlock =
            bk.complete
            ? storyEnd(
                bk.toc,
                { b in
                    let c = bk.chunkOf(b)
                    return c < bk.chunks.count && bk.chunks[c].count > 1 ? bk.chunks[c][1] : 0
                }, bk.totalChars) : nil
    }

    /// Where the back matter (notes, about the author) starts, once known.
    var storyEndsAt: Int? { storyEndBlock }

    func setBack(_ b: Back?) { back = b }

    func hideEndChip() { endChip = false }

    func markFinished() {
        finishedHere = true
        onFinished()
        endChip = true
    }

    // Once per visit: dismissing the chip at the end must not bring it back on every scroll.
    private func reachEnd() {
        if !finishedHere { markFinished() }
    }

    /// Reading since the last jump started in the story (not in notes jumped to).
    func readingStory() -> Bool {
        guard let start = runStart?.b else { return false }
        guard let se = storyEndBlock else { return true }
        return start < se
    }

    /// Scroll mode: the end came into view while reading on from the story.
    func onScrolledToEnd() {
        if readingStory() { reachEnd() }
    }

    private func saveNow() {
        lastSave = nowMsDouble()
        let place = jumpedFrom?.0 ?? latest
        // Still converting up to the saved place: its percent can't be worked out yet.
        if !book.complete && place.b >= book.totalBlocks {
            save(nil, nil)
            return
        }
        let percent = jumpedFrom != nil ? jumpedFrom!.1 : book.fraction(place)
        save(place, percent)
    }

    /// The first and last position shown. `turned`: got there by reading on (a page turn, scrolling), not by a
    /// jump or the page laid out again; `turnedToLast`: a page turn arrived at the book's last page.
    func onPosition(_ p: Position, _ e: Position?, turned: Bool, turnedToLast: Bool) {
        let prev = latest
        latest = p
        if pos != p { pos = p }
        if end != e { end = e }
        let ch = Double(book.charOffset(p))
        if !turned {
            // A jump landing (or the page laid out again): reading starts here, once the reader reads on.
            if jumped {
                runStart = p
                tracker?.reset(ch)
            }
        } else {
            // Only reading on finishes a book: not a jump, nor the same page laid out again.
            let step = Step(runStart: runStart?.b, prev: prev.b, now: p.b, turnedToLast: turnedToLast, storyEnd: storyEndBlock)
            if finishesBook(step) { reachEnd() }
            if autoRunning() { tracker?.autoTurn(ch) } else { tracker?.turn(ch) }
            jumped = false
            // Read on from a jump: this is the place read now.
            jumpedFrom = nil
            if let b = back { back = b.turns >= 10 ? nil : Back(pos: b.pos, turns: b.turns + 1, shown: b.shown, f: b.f) }
        }
        scheduleSave()
    }

    private func scheduleSave() {
        saveTimer?.cancel()
        // Saved at least every few seconds while the place keeps changing (auto-scroll reports it all the time).
        if nowMsDouble() - lastSave > SAVE_EVERY_MS {
            saveNow()
        } else {
            saveTimer = after(SAVE_DEBOUNCE_MS) { [weak self] in self?.saveNow() }
        }
    }

    /// Read aloud up to `p` while the page isn't on screen to follow: it's the place read.
    func heard(_ p: Position) {
        latest = p
        jumpedFrom = nil
        scheduleSave()
    }

    /// The app went to the background (`active` false) or came back. Time in other apps (or with the screen locked) isn't reading.
    func setActive(_ active: Bool) {
        if !active {
            tracker?.pause()
            saveNow()
        } else {
            tracker?.resume()
        }
    }

    func close() {
        saveTimer?.cancel()
        tracker?.stop()
        saveNow()
    }

    /// Jump to `p` (with `page`, to that page by its number). `mark`: a search hit there to show.
    /// `remember`: offer the way back here, until used, dismissed, or read past. `quiet`: the page follows
    /// the voice; nothing over it closes, and this is the place read.
    func goTo(_ p: Position, mark: (Int, Int)? = nil, remember: Bool = true, page: Int? = nil, quiet: Bool = false) {
        let info = pageInfo()
        let here = latest
        if remember {
            back = Back(pos: here, turns: 0, shown: info.map { (page: $0.page, key: $0.key) }, f: book.fractionInChunk(here))
            // The place read stays where it was until the reader reads on from where this lands.
            if jumpedFrom == nil { jumpedFrom = (here, book.fraction(here)) }
        } else if let from = jumpedFrom, from.0.b == p.b, from.0.o == p.o {
            // Back at the place read: it's where the reader is again (not so for a place only jumped to).
            jumpedFrom = nil
        }
        if quiet { jumpedFrom = nil }
        latest = p
        jumped = true
        searchMark = mark.map { SearchMark(b: p.b, s: $0.0, e: $0.1) }
        jump = Jump(pos: p, key: jump.key + 1, page: page)
        if !quiet { onJump() }
    }

    /// The chunk to read for the page the chip goes back to (opened at a highlight, it may not be in memory).
    var backNeedsChunk: Int? {
        guard let b = back, b.f == nil else { return nil }
        return book.chunkOf(b.pos.b)
    }

    func backChunkLoaded() {
        guard let b = back, b.f == nil, book.cached(book.chunkOf(b.pos.b)) != nil else { return }
        back = Back(pos: b.pos, turns: b.turns, shown: b.shown, f: book.fractionInChunk(b.pos))
    }
}

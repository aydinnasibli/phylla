import PhyllaCore
import SwiftUI

// Reading together, in the book: friends' highlights and notes drawn on the
// page, a chip when the page has one, and everyone's progress.

/// A friend's note or highlight, or this person's own note, where it is in this copy of the book.
struct PlacedNote: Equatable {
    var reading: String
    var note: ReadingNote
    var at: Located
}

/// Finds the open notes of a book's readings in this copy, and tells the others how far this reader is.
@Observable final class TogetherInBook {
    let id: String
    @ObservationIgnored private let book: BookData
    @ObservationIgnored private let place: ReadingPlace
    @ObservationIgnored private let dir: URL
    /// By note; nil: looked for, and not in this copy.
    private var places: [String: Located?] = [:]
    /// Notes whose chip was opened or put away.
    var seen = Set<String>()
    private let friends = Friends.shared

    init(session: ReaderSession) {
        id = session.id
        book = session.book
        place = session.place
        dir = session.bookDir
    }

    var readings: [Reading] { friends.on ? friends.readingsOf(id) : [] }

    private func open(_ r: Reading) -> [ReadingNote] { friends.passagesOf(r.id).filter { !$0.locked } }

    var missing: [ReadingNote] { readings.flatMap(open).filter { places[$0.id] == nil } }

    func find() async {
        let notes = missing
        guard !notes.isEmpty, let m = book.manifest else { return }
        let dir = dir
        let found = await Task.detached(priority: .utility) { try? await placeNotes(conversionAt(dir, m), notes) }.value
        guard let found else { return }
        for n in notes { places.updateValue(found[n.id], forKey: n.id) }
    }

    var placed: [PlacedNote] {
        let total = Double(book.manifest?.totalChars ?? 0)
        let read = progress?.reached ?? 0
        return readings.flatMap { r in
            open(r).compactMap { n -> PlacedNote? in
                guard let found = places[n.id], let at = found else { return nil }
                // Another edition may have the passage further on than the friend had it: not before it's read here.
                if n.by != friends.meId, total > 0, Double(at.chars) / total > max(read, friends.reachedIn(r.id)) { return nil }
                return PlacedNote(reading: r.id, note: n, at: at)
            }
        }
    }

    /// Friends' notes on the page shown, not seen yet.
    func here(_ placed: [PlacedNote], _ pos: Position, _ end: Position?) -> [PlacedNote] {
        placed.filter { $0.note.by != friends.meId && !seen.contains($0.note.id) && onPage($0.at, pos, end) }
    }

    /// How far this reader is, and has read.
    private var progress: (percent: Double, reached: Double)? {
        guard let e = AppModel.shared.library.book(id) else { return nil }
        if isFinished(e) { return (1, 1) }
        let percent = e.percent ?? 0
        // A page only looked at (a jump ahead) isn't read: its notes stay closed.
        let end = e.position == place.pos ? place.end : nil
        return (percent, end.map(book.fraction) ?? percent)
    }

    /// Notes still closed that this reader has got to: the server opens them once it's told.
    var due: [String] {
        guard !readings.isEmpty, let reached = progress?.reached else { return [] }
        return readings.flatMap { friends.passagesOf($0.id) }.filter { $0.locked && $0.at <= reached }.map(\.id)
    }

    /// Tells the others how far this reader is.
    func tell() {
        guard !readings.isEmpty, let p = progress else { return }
        friends.readOn(id, percent: p.percent, reached: p.reached)
    }
}

/// What a mark on the page stands for, as its id there.
enum Marked {
    /// One's own highlight.
    case mine(String)
    /// A friend's highlight, or a note.
    case theirs(reading: String, note: String)

    init?(_ id: String) {
        let parts = id.split(separator: ":").map(String.init)
        if parts.count == 2, parts[0] == "m" { self = .mine(parts[1]) } else if parts.count == 3, parts[0] == "f" { self = .theirs(reading: parts[1], note: parts[2]) } else { return nil }
    }
}

/// A highlight of one's own: a line under it and a mark in the margin when something is written on it. `said`: the comments on it.
func ownMark(_ h: Highlight, _ theme: Theme, _ said: [Comment]) -> Mark {
    let line = highlightLine(h.color, dark: theme.dark)
    let badge = !said.isEmpty ? PageBadge(text: "\(said.count)", color: theme.text, ink: theme.bg) : hasNote(h) ? PageBadge(text: "", color: line, ink: theme.bg) : nil
    return Mark(s: h.s, e: h.e, color: highlightColor(h.color, dark: theme.dark), id: "m:\(h.id)", line: badge != nil ? line : nil, badge: badge)
}

/// Friends' passages, as drawable marks per block, under the highlights.
func marksOf(_ placed: [PlacedNote], _ theme: Theme) -> [Int: [Mark]] {
    let friends = Friends.shared
    var out: [Int: [Mark]] = [:]
    for p in placed where p.at.endB >= p.at.b {
        let n = p.note
        // Paler than this reader's own.
        let color = n.kind == .highlight ? highlightColor(n.color, dark: theme.dark) + "99" : theme.accent + "2A"
        let said = n.ref.map { friends.commentsOn(p.reading, n.by, $0).count } ?? 0
        let face = String(format: "#%06X", coverColor(n.by))
        let badge: PageBadge? =
            said > 0 ? PageBadge(text: "\(said)", color: face, ink: "#FFFFFF")
            : n.by == friends.meId ? nil : PageBadge(text: friends.nameOf(n.by).prefix(1).uppercased(), color: face, ink: "#FFFFFF")
        for b in p.at.b...p.at.endB {
            // The page stops at the paragraph's end.
            out[b, default: []].append(
                Mark(
                    s: b == p.at.b ? p.at.o : 0, e: b == p.at.endB ? p.at.endO : 1_000_000, color: color, id: "f:\(p.reading):\(n.id)",
                    line: said > 0 ? highlightLine(n.color, dark: theme.dark) : nil, badge: b == p.at.endB ? badge : nil))
        }
    }
    return out
}

func chipLabel(_ here: [PlacedNote]) -> String {
    guard here.count == 1, let n = here.first?.note else { return "\(here.count) \(passageWord(here.map(\.note))) here" }
    let name = Friends.shared.nameOf(n.by)
    switch n.kind {
    case .reaction: return "\(name) \(n.body ?? "")"
    case .highlight: return "\(name) highlighted this"
    default: return "\(name) left a note"
    }
}

/// The app's colours, taken from the bars' theme: the sheet as the page is, cards on it as the bars.
func colorsOf(_ t: ThemeColors) -> AppColors {
    let base = t.dark ? AppColors.darkColors : .light
    return AppColors(
        bg: t.bg, card: t.chrome, elevated: t.bg, text: t.text, secondary: t.muted, border: t.border, accent: t.accent, accentText: t.accentText,
        danger: base.danger, dangerText: base.dangerText, chip: t.chrome, dark: t.dark)
}

/// Something in the sheet's list: a friend's note or highlight, or a highlight of one's own that's talked about.
private enum Entry: Identifiable {
    case note(ReadingNote)
    case own(Highlight, Double)

    var id: String {
        switch self {
        case .note(let n): n.id
        case .own(let h, _): "own:\(h.id)"
        }
    }

    var at: Double {
        switch self {
        case .note(let n): n.at
        case .own(_, let at): at
        }
    }
}

/// Who else is reading the book, and what's been said so far. `only`: just these notes (the page's).
/// `own`: one's highlights in this copy, with how far in they are.
struct TogetherSheet: View {
    let t: ThemeColors
    let together: TogetherInBook
    let own: [(Highlight, Double)]
    let only: Set<String>?
    let onThread: (HighlightThread) -> Void
    let onGo: (Located) -> Void
    @Environment(\.dismiss) private var dismiss
    private let friends = Friends.shared

    private func entries(_ r: Reading) -> [Entry] {
        let notes = friends.passagesOf(r.id).filter { !$0.locked && only?.contains($0.id) != false }.map(Entry.note)
        guard only == nil, let me = friends.meId else { return notes.reversed() }
        let said = own.filter { h, _ in !friends.commentsOn(r.id, me, h.id).isEmpty }.map { Entry.own($0, $1) }
        return (notes + said).sorted { $0.at > $1.at }
    }

    var body: some View {
        let c = colorsOf(t)
        let readings = together.readings
        let placed = together.placed
        VStack(spacing: 0) {
            HStack {
                Text(only == nil ? "Reading together" : "On this page").font(.app(.headline)).foregroundStyle(t.text).accessibilityAddTraits(.isHeader)
                Spacer()
                SheetCloseButton(t: t) { dismiss() }.padding(.trailing, -8)
            }
            .padding(.horizontal, 20).padding(.top, 14)
            ScrollView {
                VStack(alignment: .leading, spacing: 0) {
                    ForEach(readings) { r in
                        let entries = entries(r)
                        if only == nil {
                            if readings.count > 1 { SmallHeading(text: "With \(withWhom(r))", c: c) }
                            Card(c: c) { ForEach(r.members) { MemberRow(m: $0, c: c) } }
                        }
                        ForEach(entries) { e in entry(e, r, placed, c) }
                        if only == nil {
                            let notes = friends.passagesOf(r.id)
                            let locked = notes.filter(\.locked)
                            if let next = locked.first { LockedLine(count: locked.count, at: next.at, c: c) }
                            if notes.isEmpty && entries.isEmpty {
                                Text("Highlights you share show up here once they’re commented on, and your friends’ once you reach them.").font(.app(16))
                                    .foregroundStyle(c.secondary).padding(.horizontal, 4).padding(.vertical, 12)
                            }
                        }
                    }
                }
                .padding(.horizontal, 16).padding(.top, 8).padding(.bottom, 16)
            }
        }
    }

    @ViewBuilder private func entry(_ e: Entry, _ r: Reading, _ placed: [PlacedNote], _ c: AppColors) -> some View {
        switch e {
        case .own(let h, let at):
            let thread = HighlightThread(reading: r.id, owner: friends.meId ?? "", ref: h.id)
            SharedHighlightCard(thread: thread, by: thread.owner, quote: h.text, color: h.color, at: percentText(at), c: c) { onThread(thread) }.padding(.top, 8)
        case .note(let n):
            let at = placed.first { $0.note.id == n.id }?.at
            // Not found here, or in this edition not read up to yet: it waits.
            if at != nil || n.by == friends.meId {
                if n.kind == .highlight {
                    let thread = n.ref.map { HighlightThread(reading: r.id, owner: n.by, ref: $0) }
                    SharedHighlightCard(thread: thread, by: n.by, quote: n.quote ?? "", color: n.color, at: percentText(n.at), c: c) {
                        if let thread { onThread(thread) } else if let at { onGo(at) }
                    }
                    .padding(.top, 8)
                } else {
                    Card(c: c) { NoteLine(reading: r.id, n: n, c: c, onOpen: only != nil ? nil : at.map { at in { onGo(at) } }) }.padding(.top, 8)
                }
            }
        }
    }
}

/// With the same book read in two groups, asks which one it's for.
func toReading(_ readings: [Reading], _ then: @escaping (String) -> Void) {
    if readings.count == 1 { return then(readings[0].id) }
    Alerts.alert("With whom?", nil, readings.map { r in AlertButton(withWhom(r)) { then(r.id) } } + [AlertButton("Cancel", .cancel)])
}

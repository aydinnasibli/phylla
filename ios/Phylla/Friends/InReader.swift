import PhyllaCore
import SwiftUI

// Reading together, in the book: friends' notes drawn on the page, a chip
// when the page has one, everyone's progress, and leaving a note.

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

/// Friends' passages, as drawable marks per block, under the highlights.
func marksOf(_ placed: [PlacedNote], _ theme: Theme) -> [Int: [Mark]] {
    var out: [Int: [Mark]] = [:]
    for p in placed where p.at.endB >= p.at.b {
        // Paler than this reader's own.
        let color = p.note.kind == .highlight ? highlightColor(p.note.color, dark: theme.dark) + "99" : theme.accent + "2A"
        for b in p.at.b...p.at.endB {
            // The page stops at the paragraph's end.
            out[b, default: []].append(Mark(s: b == p.at.b ? p.at.o : 0, e: b == p.at.endB ? p.at.endO : 1_000_000, color: color))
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
private func colorsOf(_ t: ThemeColors) -> AppColors {
    let base = t.dark ? AppColors.darkColors : .light
    return AppColors(
        bg: t.bg, card: t.chrome, elevated: t.bg, text: t.text, secondary: t.muted, border: t.border, accent: t.accent, accentText: t.accentText,
        danger: base.danger, dangerText: base.dangerText, chip: t.chrome, dark: t.dark)
}

/// Who else is reading the book, and the notes so far. `only`: just these notes (the page's).
struct TogetherSheet: View {
    let t: ThemeColors
    let together: TogetherInBook
    let only: Set<String>?
    let onGo: (Located) -> Void
    @Environment(\.dismiss) private var dismiss
    private let friends = Friends.shared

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
                        let notes = friends.passagesOf(r.id)
                        if only == nil {
                            if readings.count > 1 { SmallHeading(text: "With \(withWhom(r))", c: c) }
                            Card(c: c) { ForEach(r.members) { MemberRow(m: $0, c: c) } }
                        }
                        ForEach(Array(notes.filter { !$0.locked && only?.contains($0.id) != false }.reversed())) { n in
                            let at = placed.first { $0.note.id == n.id }?.at
                            // Not found here, or in this edition not read up to yet: it waits.
                            if at != nil || n.by == friends.meId {
                                Card(c: c) { NoteLine(reading: r.id, n: n, c: c, onOpen: only != nil ? nil : at.map { at in { onGo(at) } }) }.padding(.top, 8)
                            }
                        }
                        if only == nil {
                            let locked = notes.filter(\.locked)
                            if let next = locked.first { LockedLine(count: locked.count, at: next.at, c: c) }
                            if notes.isEmpty {
                                Text("Select some text and tap Share to leave a note or a reaction.").font(.app(16)).foregroundStyle(c.secondary)
                                    .padding(.horizontal, 4).padding(.vertical, 12)
                            }
                        }
                    }
                }
                .padding(.horizontal, 16).padding(.top, 8).padding(.bottom, 16)
            }
        }
    }
}

/// What to do with a passage selected in a book read together.
struct PassageSheet: View {
    let t: ThemeColors
    let passage: Passage
    let readings: [Reading]
    let onQuote: () -> Void
    @Environment(\.dismiss) private var dismiss
    @State private var writing = false
    @State private var text = ""
    @State private var target = ""
    @FocusState private var focused: Bool

    var body: some View {
        let c = colorsOf(t)
        VStack(alignment: .leading, spacing: 14) {
            Text(passage.quote).font(.quote(15)).foregroundStyle(c.secondary).lineLimit(3)
            // The same book read in two groups: which one it's for.
            if readings.count > 1 {
                Picker("For", selection: $target) { ForEach(readings) { r in Text(withWhom(r)).tag(r.id) } }.tint(c.text)
            }
            if writing {
                TextField("Opens when they get here", text: $text, axis: .vertical).font(.app(.body)).foregroundStyle(c.text).tint(c.text).lineLimit(3...8)
                    .focused($focused).padding(12).background(c.card, in: RoundedRectangle(cornerRadius: 16))
                WideButton(label: "Send", c: c) { if !text.trimmed.isEmpty { add(.note, String(text.prefix(2000))) } }
            } else {
                HStack(spacing: 8) {
                    ForEach(REACTIONS, id: \.self) { r in
                        Button {
                            Haptics.light()
                            add(.reaction, r)
                        } label: {
                            Text(r).font(.system(size: 24)).frame(maxWidth: .infinity, minHeight: 52).background(c.card, in: RoundedRectangle(cornerRadius: 16))
                        }
                        .buttonStyle(CardPress())
                        .accessibilityLabel("React with \(r)")
                    }
                }
                Card(c: c) {
                    ActionLine(icon: "text.bubble", text: "Write a note", c: c) {
                        writing = true
                        focused = true
                    }
                    ActionLine(icon: "square.and.arrow.up", text: "Share as a quote", c: c, action: onQuote)
                }
            }
            Spacer(minLength: 0)
        }
        .padding(20)
        .onAppear { if target.isEmpty { target = readings.first?.id ?? "" } }
    }

    private func add(_ kind: ReadingNote.Kind, _ body: String) {
        Friends.shared.addNote(target, kind, body, passage)
        dismiss()
    }
}

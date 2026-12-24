import PhyllaCore
import SwiftUI

// Pieces the friends screens share: rows, a person's initial, and a note.

func percentText(_ p: Double) -> String { "\(Int(jsRound(p * 100)))%" }

/// "Ana", "Ana and Ben", "Ana, Ben and 2 more": everyone in it but this person.
func withWhom(_ r: Reading) -> String {
    let names = r.members.filter { $0.id != Friends.shared.meId }.map(\.name)
    switch names.count {
    case 0: return "nobody yet"
    case 1: return names[0]
    case 2: return "\(names[0]) and \(names[1])"
    default: return "\(names[0]), \(names[1]) and \(names.count - 2) more"
    }
}

struct Initial: View {
    let id: String
    let name: String
    var size: CGFloat = 40

    var body: some View {
        Text(name.prefix(1).uppercased()).font(.app(size * 0.46, .bold)).foregroundStyle(.white)
            .frame(width: size, height: size).background(Color(rgb: coverColor(id)), in: Circle())
            .accessibilityHidden(true)
    }
}

/// A card with rows in it.
struct Card<Rows: View>: View {
    let c: AppColors
    @ViewBuilder let rows: () -> Rows

    var body: some View {
        VStack(spacing: 0) { rows() }.background(c.card, in: RoundedRectangle(cornerRadius: 20)).clipShape(RoundedRectangle(cornerRadius: 20))
    }
}

struct CardRow<Content: View>: View {
    @ViewBuilder let content: () -> Content

    var body: some View {
        HStack(spacing: 12) { content() }
            .padding(.horizontal, 14).padding(.vertical, 10)
            .frame(maxWidth: .infinity, minHeight: 56, alignment: .leading)
            .contentShape(Rectangle())
    }
}

/// A row that does something: an icon and what it does.
struct ActionLine: View {
    let icon: String
    let text: String
    let c: AppColors
    let action: () -> Void

    var body: some View {
        Button(action: action) {
            CardRow {
                Image(systemName: icon).font(.system(size: 18)).frame(width: 24)
                Text(text).font(.app(18, .semibold))
            }
            .foregroundStyle(c.text)
        }
        .buttonStyle(RowPress(c: c))
    }
}

struct Field: View {
    let hint: String
    @Binding var text: String
    let c: AppColors
    var big = false

    var body: some View {
        TextField(hint, text: $text, prompt: Text(hint).foregroundStyle(c.secondary).font(.app(17)))
            .font(.app(big ? 24 : 17)).foregroundStyle(c.text).tint(c.text)
            .padding(.horizontal, 14).frame(minHeight: 52)
            .background(c.card, in: RoundedRectangle(cornerRadius: 20))
    }
}

/// Hidden as it's typed, unless asked to show.
struct PasswordField: View {
    let hint: String
    @Binding var text: String
    let c: AppColors
    @State private var shown = false

    var body: some View {
        let prompt = Text(hint).foregroundStyle(c.secondary)
        HStack(spacing: 0) {
            Group {
                if shown { TextField(hint, text: $text, prompt: prompt).plainTyping() } else { SecureField(hint, text: $text, prompt: prompt) }
            }
            .font(.app(17)).foregroundStyle(c.text).tint(c.text)
            Button { shown.toggle() } label: {
                Image(systemName: shown ? "eye.slash" : "eye").font(.system(size: 16)).foregroundStyle(c.secondary).frame(width: 48, height: 52).contentShape(Rectangle())
            }
            .buttonStyle(.plain).accessibilityLabel(shown ? "Hide password" : "Show password")
        }
        .padding(.leading, 14).frame(minHeight: 52)
        .background(c.card, in: RoundedRectangle(cornerRadius: 20))
    }
}

extension View {
    /// For what isn't words: no capitals or corrections put in.
    func plainTyping() -> some View { textInputAutocapitalization(.never).autocorrectionDisabled() }
}

/// A line to tap under a button.
struct TextButton: View {
    let label: String
    let c: AppColors
    let action: () -> Void

    var body: some View {
        Button(action: action) {
            Text(label).font(.app(17, .semibold)).foregroundStyle(c.text).multilineTextAlignment(.center)
                .frame(maxWidth: .infinity, minHeight: 44).contentShape(Rectangle())
        }
        .buttonStyle(.plain)
    }
}

struct MemberRow: View {
    let m: Member
    let c: AppColors

    var body: some View {
        if m.id == Friends.shared.meId {
            row
        } else {
            Menu { PersonMenu(id: m.id, name: m.name) } label: { row }
        }
    }

    private var row: some View {
        CardRow {
            Initial(id: m.id, name: m.name)
            VStack(alignment: .leading, spacing: 8) {
                HStack {
                    Text(m.id == Friends.shared.meId ? "You" : m.name).font(.app(18, .semibold)).foregroundStyle(c.text).lineLimit(1)
                    Spacer(minLength: 8)
                    Text(!m.joined ? "Invited" : m.percent >= 1 ? "Finished" : percentText(m.percent)).font(.app(16)).foregroundStyle(c.secondary)
                }
                if m.joined { ProgressLine(value: m.percent, color: c.text, track: c.border, height: 4) }
            }
        }
        .accessibilityElement(children: .combine)
    }
}

extension ReadingNote {
    /// A highlight's colour.
    var color: HighlightColor { HighlightColor(rawValue: body ?? "") ?? .yellow }
}

/// What several of them are called together.
func passageWord(_ notes: [ReadingNote]) -> String {
    let highlights = notes.count { $0.kind == .highlight }
    return highlights == 0 ? "notes" : highlights == notes.count ? "highlights" : "notes and highlights"
}

/// A passage highlighted, beside the highlighter's colour.
struct HighlightedText: View {
    let n: ReadingNote
    let c: AppColors

    var body: some View {
        // Bright on dark too: a thin bar in the page's dark colours is hard to tell apart.
        Text(n.quote ?? "").font(.quote(16)).foregroundStyle(c.text).lineLimit(6).padding(.leading, 14)
            .overlay(alignment: .leading) { Color(hex: highlightColor(n.color, dark: false)).frame(width: 4) }
    }
}

/// A switch with what it does under its name.
struct SwitchRow: View {
    let title: String
    let text: String
    @Binding var on: Bool
    let c: AppColors

    var body: some View {
        Toggle(isOn: $on) {
            VStack(alignment: .leading, spacing: 2) {
                Text(title).font(.app(18, .semibold)).foregroundStyle(c.text)
                Text(text).font(.app(15)).foregroundStyle(c.secondary)
            }
        }
        .tint(c.switchOn).padding(16)
    }
}

/// A note with the passage it's about.
struct NoteLine: View {
    let reading: String
    let n: ReadingNote
    let c: AppColors
    var onOpen: (() -> Void)?
    private let friends = Friends.shared

    var body: some View {
        HStack(alignment: .center, spacing: 0) {
            if let onOpen {
                Button(action: onOpen) { text }.buttonStyle(CardPress())
            } else {
                text
            }
            NoteMenu(reading: reading, n: n) {
                Image(systemName: "ellipsis").font(.system(size: 16)).foregroundStyle(c.secondary).frame(width: 44, height: 44).contentShape(Rectangle())
            }
        }
        .padding(.leading, 14).padding(.vertical, 10)
    }

    private var text: some View {
        VStack(alignment: .leading, spacing: 5) {
            HStack {
                Text(friends.nameOf(n.by) + (n.kind == .reaction ? "  \(n.body ?? "")" : n.kind == .highlight ? " highlighted" : "")).font(.app(15, .semibold)).foregroundStyle(c.text)
                Spacer(minLength: 8)
                Text(friends.isWaiting(n.id) ? "Not sent yet" : percentText(n.at)).font(.app(15)).foregroundStyle(c.secondary)
            }
            if n.kind == .highlight {
                HighlightedText(n: n, c: c)
            } else {
                if n.kind != .reaction { Text(n.body ?? "").font(.app(19, .semibold)).foregroundStyle(c.text) }
                Text("“\(n.quote ?? "")”").font(.quote(15)).foregroundStyle(c.secondary).lineLimit(3)
            }
        }
        .multilineTextAlignment(.leading)
        .frame(maxWidth: .infinity, alignment: .leading)
        .contentShape(Rectangle())
    }
}

/// What can be done with a note: delete this person's own, report or block for a friend's.
struct NoteMenu<Face: View>: View {
    let reading: String
    let n: ReadingNote
    @ViewBuilder let face: () -> Face
    private let friends = Friends.shared

    var body: some View {
        Menu {
            let what = (n.kind ?? .note).rawValue
            if n.by == friends.meId {
                Button(role: .destructive) { friends.deleteNote(reading, n.id) } label: { Label("Delete \(what)", systemImage: "trash") }
            } else {
                let name = friends.nameOf(n.by)
                Button { report(n.by, name, n.kind == .highlight ? nil : n.id) } label: { Label("Report this \(what)", systemImage: "exclamationmark.bubble") }
                Button(role: .destructive) { confirmBlock(n.by, name) } label: { Label("Block \(name)", systemImage: "hand.raised") }
            }
        } label: {
            face()
        }
        .accessibilityLabel("More")
    }
}

struct LockedLine: View {
    let count: Int
    let at: Double
    let c: AppColors

    var body: some View {
        Label(count == 1 ? "1 more, at \(percentText(at))" : "\(count) more further on, the next at \(percentText(at))", systemImage: "lock")
            .font(.app(16)).foregroundStyle(c.secondary).padding(.horizontal, 4).padding(.vertical, 12)
    }
}

struct PersonMenu: View {
    let id: String
    let name: String

    var body: some View {
        if Friends.shared.home?.friends.contains(where: { $0.id == id }) == true {
            Button(role: .destructive) {
                Alerts.alert(
                    "Remove \(name)?",
                    "You’ll no longer see each other’s books, and you’ll leave the books either of you started reading together. \(name) isn’t told.",
                    [AlertButton("Cancel", .cancel), AlertButton("Remove", .destructive) { Friends.shared.remove(id, block: false) }])
            } label: {
                Label("Remove friend", systemImage: "person.badge.minus")
            }
        }
        Button(role: .destructive) { confirmBlock(id, name) } label: { Label("Block", systemImage: "hand.raised") }
        Button { report(id, name, nil) } label: { Label("Report", systemImage: "exclamationmark.bubble") }
    }
}

private func confirmBlock(_ id: String, _ name: String) {
    Alerts.alert(
        "Block \(name)?", "You’ll see nothing of each other on Phylla, even in books read with others. \(name) isn’t told.",
        [AlertButton("Cancel", .cancel), AlertButton("Block", .destructive) { Friends.shared.remove(id, block: true) }])
}

private func report(_ id: String, _ name: String, _ note: String?) {
    Alerts.prompt("Report \(name)", placeholder: "What’s wrong?", confirm: "Send") { Friends.shared.report(id, note: note, reason: $0) }
}

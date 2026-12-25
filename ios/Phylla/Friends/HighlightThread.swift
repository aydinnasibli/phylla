import PhyllaCore
import SwiftUI

// A highlight in a book read together: what everyone says about it, and the
// card it has in lists.

/// `owner`'s highlight `ref` in a reading.
struct HighlightThread: Hashable, Identifiable {
    var reading: String
    var owner: String
    var ref: String
    var id: Self { self }
}

private let MAX_COMMENT = 2000

private func timeText(_ made: Double) -> String {
    agoText(made, nowMs()) ?? Date(timeIntervalSince1970: made / 1000).formatted(date: .numeric, time: .omitted)
}

/// What's said on a highlight. `book`: this phone's copy. `onGo`: to its place in the book.
struct ThreadSheet: View {
    let thread: HighlightThread
    let book: String?
    let c: AppColors
    let onClose: () -> Void
    var onGo: (() -> Void)?
    private let friends = Friends.shared
    /// Kept while the sheet slides away.
    @State private var last: About?
    @State private var text = ""
    @State private var onlyMe = false

    /// The highlight, as it is now. `mine`: this person's own.
    private struct About: Equatable {
        var quote: String
        var color: HighlightColor
        var mine: Highlight?
    }

    private var now: About? {
        if thread.owner == friends.meId {
            return book.flatMap { b in AppModel.shared.annotations(b).highlights.first { $0.id == thread.ref } }.map { About(quote: $0.text, color: $0.color, mine: $0) }
        }
        return friends.passagesOf(thread.reading).first { $0.by == thread.owner && $0.ref == thread.ref && !$0.locked }.map { About(quote: $0.quote ?? "", color: $0.color) }
    }

    var body: some View {
        let now = now
        VStack(alignment: .leading, spacing: 12) {
            if let about = now ?? last { content(about) }
        }
        .foregroundStyle(c.text)
        .padding(.horizontal, 20).padding(.top, 16).padding(.bottom, 10)
        .frame(maxHeight: .infinity, alignment: .top)
        .onChange(of: now, initial: true) { _, about in
            // Deleted, or left the reading: nothing more to show.
            if let about { last = about } else { onClose() }
        }
    }

    @ViewBuilder private func content(_ about: About) -> some View {
        let said = friends.commentsOn(thread.reading, thread.owner, thread.ref)
        let notes = said.filter { $0.kind != .reaction }
        let reactions = said.filter { $0.kind == .reaction }
        HStack(spacing: 0) {
            Text(about.mine != nil ? "Your highlight" : "\(friends.nameOf(thread.owner))’s highlight").font(.app(20, .bold)).lineLimit(1).accessibilityAddTraits(.isHeader)
            Spacer(minLength: 8)
            Menu { menu(about) } label: { Image(systemName: "ellipsis").font(.system(size: 18, weight: .semibold)).foregroundStyle(c.text).frame(width: 44, height: 44).contentShape(Rectangle()) }
                .accessibilityLabel("More")
            Button(action: onClose) { Image(systemName: "xmark").font(.system(size: 17, weight: .semibold)).frame(width: 44, height: 44).contentShape(Rectangle()) }
                .buttonStyle(.plain).accessibilityLabel("Close").padding(.trailing, -12)
        }
        ScrollViewReader { proxy in
            ScrollView {
                VStack(alignment: .leading, spacing: 14) {
                    BarredQuote(text: about.quote, color: about.color, c: c)
                    if let mine = about.mine, hasNote(mine), let book { ownNote(mine, book) }
                    ForEach(notes) { line($0) }
                    if !reactions.isEmpty {
                        Text(reactions.map { "\($0.body) \(friends.nameOf($0.by))" }.joined(separator: "   ")).font(.app(15)).foregroundStyle(c.secondary)
                    }
                    Color.clear.frame(height: 1).id("end")
                }
                .frame(maxWidth: .infinity, alignment: .leading)
            }
            .scrollBounceBehavior(.basedOnSize)
            .onChange(of: notes.count, initial: true) { withAnimation { proxy.scrollTo("end", anchor: .bottom) } }
        }
        let picked = reactions.first { $0.by == friends.meId }?.body
        HStack(spacing: 6) {
            ForEach(REACTIONS, id: \.self) { r in
                Button {
                    Haptics.light()
                    friends.react(thread.reading, thread.owner, thread.ref, r)
                } label: {
                    Text(r).font(.system(size: 21)).frame(maxWidth: .infinity, minHeight: 44).background(r == picked ? c.text : c.bg, in: RoundedRectangle(cornerRadius: 14))
                }
                .buttonStyle(CardPress())
                .accessibilityLabel("React with \(r)")
                .accessibilityAddTraits(r == picked ? .isSelected : [])
            }
        }
        write(about.mine)
            .onChange(of: said.map(\.id), initial: true) { friends.seen(thread.reading, said) }
    }

    private func ownNote(_ h: Highlight, _ book: String) -> some View {
        Button { askNote(book, h, c) } label: {
            HStack(alignment: .firstTextBaseline, spacing: 10) {
                Image(systemName: "lock").font(.system(size: 13, weight: .semibold)).foregroundStyle(c.secondary)
                VStack(alignment: .leading, spacing: 2) {
                    Text("Only you see this").font(.app(14)).foregroundStyle(c.secondary)
                    Text(h.note ?? "").font(.app(18)).foregroundStyle(c.text)
                }
                .multilineTextAlignment(.leading)
            }
            .frame(maxWidth: .infinity, alignment: .leading)
            .padding(12).background(c.bg, in: RoundedRectangle(cornerRadius: 14))
        }
        .buttonStyle(CardPress())
        .accessibilityHint("Edit")
    }

    private func line(_ n: Comment) -> some View {
        let name = friends.nameOf(n.by)
        return HStack(alignment: .top, spacing: 10) {
            Initial(id: n.by, name: n.by == friends.meId ? friends.home?.me?.name ?? name : name, size: 32)
            VStack(alignment: .leading, spacing: 1) {
                HStack(spacing: 6) {
                    Text(name).font(.app(14, .semibold)).lineLimit(1)
                    Text(friends.isUnsent(n.id) ? "not sent yet" : timeText(n.made)).font(.app(14)).foregroundStyle(c.secondary).lineLimit(1).layoutPriority(1)
                }
                Text(n.body).font(.app(18)).fixedSize(horizontal: false, vertical: true)
            }
            .frame(maxWidth: .infinity, alignment: .leading)
            .accessibilityElement(children: .combine)
            Menu {
                if n.by == friends.meId {
                    Button(role: .destructive) { friends.deleteComment(thread.reading, n.id) } label: { Label("Delete comment", systemImage: "trash") }
                } else {
                    ReportButtons(by: n.by, what: "comment", id: n.id)
                }
            } label: {
                Image(systemName: "ellipsis").font(.system(size: 14)).foregroundStyle(c.secondary).frame(width: 44, height: 44).contentShape(Rectangle())
            }
            .accessibilityLabel("More")
        }
    }

    /// The field to write in; on one's own highlight, also for oneself only.
    private func write(_ mine: Highlight?) -> some View {
        let others = (friends.reading(thread.reading)?.members ?? []).filter { $0.id != friends.meId }
        let seenBy = others.count == 1 ? "\(others[0].name) sees it" : "Friends see it"
        let ready = !text.trimmed.isEmpty
        let hint = onlyMe ? "Add a note for yourself" : "Add a comment"
        return VStack(alignment: .leading, spacing: 8) {
            TextField(hint, text: $text, prompt: Text(hint).foregroundStyle(c.secondary), axis: .vertical).font(.app(18)).tint(c.text).lineLimit(1...4).frame(minHeight: 28)
            HStack(spacing: 8) {
                if mine != nil {
                    HStack(spacing: 0) {
                        side(seenBy, nil, !onlyMe) { onlyMe = false }
                        side("Only me", "lock", onlyMe) { onlyMe = true }
                    }
                    .background(c.border, in: Capsule())
                    .padding(.leading, -8)
                } else {
                    Text(seenBy).font(.app(15)).foregroundStyle(c.secondary).lineLimit(1)
                }
                Spacer(minLength: 0)
                Button { send(mine) } label: {
                    Image(systemName: onlyMe ? "checkmark" : "arrow.up").font(.system(size: 18, weight: .bold)).foregroundStyle(c.accentText)
                        .frame(width: 44, height: 44).background(c.accent, in: Circle())
                }
                .buttonStyle(CardPress())
                .disabled(!ready).opacity(ready ? 1 : 0.4)
                .accessibilityLabel(onlyMe ? "Save" : "Send")
            }
        }
        .padding(.leading, 16).padding(.trailing, 8).padding(.top, 12).padding(.bottom, 8)
        .background(c.bg, in: RoundedRectangle(cornerRadius: 20))
    }

    private func side(_ label: String, _ icon: String?, _ on: Bool, _ action: @escaping () -> Void) -> some View {
        Button {
            Haptics.select()
            action()
        } label: {
            HStack(spacing: 5) {
                if let icon { Image(systemName: icon).font(.system(size: 12, weight: .semibold)) }
                Text(label).font(.app(15, .semibold)).lineLimit(1)
            }
            .foregroundStyle(on ? c.card : c.text)
            .padding(.horizontal, 14).frame(minHeight: 44)
            .background(on ? c.text : .clear, in: Capsule())
            .contentShape(Capsule())
        }
        .buttonStyle(.plain)
        .accessibilityAddTraits(on ? .isSelected : [])
    }

    private func send(_ mine: Highlight?) {
        Haptics.light()
        let said = String(text.trimmed.prefix(MAX_COMMENT))
        if onlyMe, let mine, let book {
            // Added to what's there: nothing written is lost.
            AppModel.shared.library.annotations.updateHighlight(book, mine.id, note: hasNote(mine) ? "\(mine.note ?? "")\n\(said)" : said)
        } else {
            friends.addComment(thread.reading, thread.owner, thread.ref, said)
        }
        text = ""
    }

    @ViewBuilder private func menu(_ about: About) -> some View {
        if let onGo { Button(action: onGo) { Label("Go to this page", systemImage: "book") } }
        if let h = about.mine, let book {
            Picker(selection: Binding(get: { h.color }, set: { AppModel.shared.library.annotations.updateHighlight(book, h.id, color: $0) })) {
                ForEach(HighlightColor.allCases, id: \.self) { Text($0.rawValue.capitalized).tag($0) }
            } label: {
                Label("Change colour", systemImage: "highlighter")
            }
            .pickerStyle(.menu)
            Button { shareQuote(book, h) } label: { Label("Share", systemImage: "square.and.arrow.up") }
            Button(role: .destructive) { confirmDelete(book, h) } label: { Label("Delete highlight", systemImage: "trash") }
        } else {
            ReportButtons(by: thread.owner, what: "highlight", id: nil)
        }
    }
}

/// A highlight in a list: its words, the last thing said on it, and whose it is.
struct SharedHighlightCard: View {
    let thread: HighlightThread?
    let by: String
    let quote: String
    let color: HighlightColor
    let at: String
    let c: AppColors
    let onOpen: () -> Void
    private let friends = Friends.shared

    var body: some View {
        let said = thread.map { friends.commentsOn($0.reading, $0.owner, $0.ref) } ?? []
        let latest = said.last { $0.kind != .reaction }
        let news = thread.map { t in friends.newIn(t.reading).contains { $0.owner == t.owner && $0.ref == t.ref } } ?? false
        let count = commentCount(said)
        Button(action: onOpen) {
            VStack(alignment: .leading, spacing: 6) {
                Text("“\(quote)”").font(.quote(15)).lineSpacing(3).lineLimit(4)
                if let latest { Text("\(friends.nameOf(latest.by)): \(latest.body)").font(.app(17, .semibold)).lineLimit(3) }
                HStack(spacing: 6) {
                    Text("\(friends.nameOf(by)), \(at)" + (count.isEmpty ? "" : " · \(count)")).font(.app(14)).foregroundStyle(c.secondary).lineLimit(1)
                    if news { Circle().fill(c.accent).frame(width: 8, height: 8).accessibilityLabel("New") }
                }
            }
            .foregroundStyle(c.text)
            .multilineTextAlignment(.leading)
            .frame(maxWidth: .infinity, alignment: .leading)
            .padding(.leading, 22).padding(.trailing, 14).padding(.vertical, 12)
            .background(c.card)
            .overlay(alignment: .leading) { highlightSwiftColor(color, dark: c.dark).frame(width: 8) }
            .clipShape(RoundedRectangle(cornerRadius: 4))
            .contentShape(Rectangle())
        }
        .buttonStyle(CardPress())
        .accessibilityElement(children: .combine)
    }
}

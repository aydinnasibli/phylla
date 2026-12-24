import PhyllaCore
import SwiftUI

// Every highlight and note across the library: search, open at the spot,
// copy, share, delete, and export as a Markdown file.

private struct Section_: Identifiable {
    let book: BookEntry
    let data: [Highlight]
    var id: String { book.id }
}

private func exportBooks(_ sections: [Section_]) -> [ExportBook] {
    sections.map { s in
        ExportBook(
            title: s.book.title, author: s.book.author,
            highlights: s.data.map { ExportBook.Item(text: $0.text, note: $0.note, chapter: $0.chapter, color: $0.color.rawValue) })
    }
}

func confirmDeleteHighlight(withNote: Bool, onDelete: @escaping () -> Void) {
    Alerts.alert(
        withNote ? "Delete highlight and its note?" : "Delete highlight?", nil,
        [AlertButton("Cancel", .cancel), AlertButton("Delete", .destructive, onDelete)])
}

private func export(_ name: String, _ sections: [Section_]) {
    do { try Alerts.shareFile(name, notesMarkdown(exportBooks(sections))) } catch {
        Alerts.alert("Couldn’t export", "Try again in a moment. If the phone is nearly full, free some space first.")
    }
}

struct NotesView: View {
    @Environment(\.colorScheme) private var scheme
    private let model = AppModel.shared
    @State private var query = ""
    @State private var searching = false
    @State private var notesOnly = false

    var body: some View {
        let c = AppColors.of(scheme)
        let all: [Section_] = model.books.sorted { $0.openedAt > $1.openedAt }
            .map { Section_(book: $0, data: model.annotations($0.id).highlights) }
            .filter { !$0.data.isEmpty }
        // Case, accents and the Turkish I/ı/İ/i don't matter: "istanbul" finds "İstanbul".
        let q = foldQuery(query)
        let sections = all.map { s in
            let title = fold(s.book.title)
            return Section_(
                book: s.book,
                data: s.data.filter { h in
                    (!notesOnly || LibraryActions.hasNote(h)) && (q.isEmpty || title.contains(q) || fold("\(h.text)\n\(h.note ?? "")\n\(h.chapter ?? "")").contains(q))
                })
        }
        .filter { !$0.data.isEmpty }
        let count = all.reduce(0) { $0 + $1.data.count }

        VStack(spacing: 0) {
            if searching {
                SearchHead(hint: "Search highlights and notes", text: $query, c: c) {
                    query = ""
                    searching = false
                }
            } else {
                ScreenHead(title: "Notes", c: c) {
                    if count > 0 {
                        RoundButton(icon: "magnifyingglass", label: "Search", c: c) { searching = true }
                        RoundButton(icon: "square.and.arrow.up", label: "Export highlights", c: c) { export("Highlights.md", sections) }
                    }
                }
            }
            if count > 0 {
                HStack(spacing: 8) {
                    Chip(label: "All", on: !notesOnly, c: c) { notesOnly = false }
                    Chip(label: "With notes", on: notesOnly, c: c) { notesOnly = true }
                }
                .frame(maxWidth: .infinity, alignment: .leading)
                .padding(.horizontal, WALL).padding(.bottom, 6)
            }
            ScrollView {
                LazyVStack(alignment: .leading, spacing: 0) {
                    if sections.isEmpty {
                        VStack(spacing: 8) {
                            Text(count > 0 ? "Nothing matches" : "No highlights yet").font(.app(24, .bold)).foregroundStyle(c.text)
                            Text(
                                count > 0
                                    ? "Try other words, or show highlights without notes too."
                                    : "While reading, use Highlight in the menu and tap or drag over text."
                            )
                            .font(.app(17)).foregroundStyle(c.secondary).multilineTextAlignment(.center)
                        }
                        .frame(maxWidth: .infinity)
                        .padding(32).padding(.top, 80)
                    }
                    ForEach(sections) { s in
                        HStack(spacing: 12) {
                            Button { Router.shared.pushOnce(.book(s.book.id)) } label: {
                                HStack(spacing: 12) {
                                    CoverView(book: s.book, width: 34)
                                    VStack(alignment: .leading, spacing: 2) {
                                        Text(s.book.title).font(.app(20, .bold)).foregroundStyle(c.text).lineLimit(2).multilineTextAlignment(.leading)
                                        Text(plural(s.data.count, "highlight", "highlights")).font(.app(15)).foregroundStyle(c.secondary)
                                    }
                                }
                                .frame(maxWidth: .infinity, alignment: .leading)
                                .contentShape(Rectangle())
                            }
                            .buttonStyle(CardPress())
                            Button { export(exportFileName(s.book.title), [s]) } label: {
                                Image(systemName: "square.and.arrow.up").font(.system(size: 18, weight: .medium)).foregroundStyle(c.text).frame(width: 44, height: 44)
                            }
                            .accessibilityLabel("Export \(s.book.title)")
                        }
                        .padding(.leading, WALL).padding(.trailing, WALL - 10).padding(.top, 20).padding(.bottom, 12)
                        ForEach(s.data, id: \.id) { h in HighlightRow(h: h, book: s.book, c: c) }
                    }
                }
                .padding(.bottom, 40)
                .readableColumn()
            }
            .scrollDismissesKeyboard(.immediately)
        }
        .background(c.bg)
    }
}

private struct HighlightRow: View {
    let h: Highlight
    let book: BookEntry
    let c: AppColors

    private func open() { Router.shared.openReader(book.id, b: h.b, o: h.s) }

    var body: some View {
        let day = h.createdAt > 0 ? Date(timeIntervalSince1970: h.createdAt / 1000).formatted(date: .numeric, time: .omitted) : nil
        let where_ = [h.chapter?.isEmpty == false ? h.chapter : nil, day].compactMap { $0 }
        Button(action: open) {
            QuoteCard(
                color: highlightSwiftColor(h.color, dark: c.dark), text: h.text, note: LibraryActions.hasNote(h) ? h.note : nil,
                under: where_.joined(separator: ", "), lines: 5, c: c)
        }
        .buttonStyle(CardPress())
        .contextMenu {
            Button(action: open) { Label("Open in book", systemImage: "book") }
            Button { Clipboard.copy(h.note.map { "\(h.text)\n\n\($0)" } ?? h.text) } label: { Label("Copy", systemImage: "doc.on.doc") }
            Button { QuoteCards.show(Quote(text: h.text, title: book.title, author: book.author, bookId: book.id, note: h.note)) } label: {
                Label("Share", systemImage: "square.and.arrow.up")
            }
            Button(role: .destructive) {
                confirmDeleteHighlight(withNote: LibraryActions.hasNote(h)) { AppModel.shared.library.annotations.removeHighlight(book.id, h.id) }
            } label: {
                Label("Delete highlight", systemImage: "trash")
            }
        }
        .accessibilityElement(children: .ignore)
        .accessibilityLabel(([h.text, h.note.map { "note: \($0)" } ?? ""] + where_).filter { !$0.isEmpty }.joined(separator: ", "))
        .accessibilityAddTraits(.isButton)
        .padding(.horizontal, WALL).padding(.bottom, 12)
    }
}

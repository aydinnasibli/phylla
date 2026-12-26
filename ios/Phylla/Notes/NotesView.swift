import PhyllaCore
import SwiftUI

// Every highlight, note and bookmark across the library, or one book's:
// search, open at the spot, copy, share, delete, and export as a Markdown file.

private struct Section_: Identifiable {
    let book: BookEntry
    let data: [Kept]
    var id: String { book.id }

    var highlights: [Highlight] {
        data.compactMap { if case .passage(let h) = $0 { h } else { nil } }
    }

    var count: String {
        let bookmarks = data.compactMap { k -> Bookmark? in if case .page(let bm) = k { bm } else { nil } }
        return KeptCount(Annotations(bookmarks: bookmarks, highlights: highlights)).line
    }
}

private func wordsOf(_ k: Kept) -> String {
    switch k {
    case .passage(let h): "\(h.text)\n\(h.note ?? "")\n\(h.chapter ?? "")"
    case .page(let bm): "\(bm.name ?? "")\n\(bm.snippet)\n\(bm.chapter ?? "")"
    }
}

private func export(_ name: String, _ sections: [Section_]) {
    let books = sections.filter { !$0.highlights.isEmpty }.map { s in
        ExportBook(
            title: s.book.title, author: s.book.author,
            highlights: s.highlights.map { ExportBook.Item(text: $0.text, note: $0.note, chapter: $0.chapter, color: $0.color.rawValue) })
    }
    if books.isEmpty { return }
    do { try Alerts.shareFile(name, notesMarkdown(books)) } catch {
        Alerts.alert("Couldn’t export", "Try again in a moment. If the phone is nearly full, free some space first.")
    }
}

/// `only`: one book's, over the main screens.
struct NotesView: View {
    let only: String?
    @Environment(\.colorScheme) private var scheme
    private let model = AppModel.shared
    @State private var query = ""
    @State private var searching = false
    @State private var filter: KeptFilter

    init(only: String? = nil, start: KeptFilter = .all) {
        self.only = only
        _filter = State(initialValue: start)
    }

    var body: some View {
        let c = AppColors.of(scheme)
        let books = model.books.filter { only == nil || $0.id == only }.sorted { $0.openedAt > $1.openedAt }
        // Case, accents and the Turkish I/ı/İ/i don't matter: "istanbul" finds "İstanbul".
        let q = foldQuery(query)
        let any = books.contains { KeptCount(model.annotations($0.id)).all > 0 }
        let sections = books.map { b in
            let title = fold(b.title)
            let kept = keptIn(model.annotations(b.id), filter)
            return Section_(book: b, data: q.isEmpty || title.contains(q) ? kept : kept.filter { fold(wordsOf($0)).contains(q) })
        }
        .filter { !$0.data.isEmpty }

        VStack(spacing: 0) {
            if searching {
                SearchHead(hint: "Search notes and bookmarks", text: $query, c: c) {
                    query = ""
                    searching = false
                }
            } else if only == nil {
                ScreenHead(title: "Notes", plainEnd: true, c: c) {
                    if any {
                        PlainButton(icon: "magnifyingglass", label: "Search", c: c) { searching = true }
                        if sections.contains(where: { !$0.highlights.isEmpty }) {
                            PlainButton(icon: "square.and.arrow.up", label: "Export highlights", c: c) { export("Highlights.md", sections) }
                        }
                    }
                }
            }
            if any {
                HStack(spacing: 8) {
                    ForEach(KeptFilter.allCases, id: \.self) { f in Chip(label: f.rawValue, on: filter == f, c: c) { filter = f } }
                }
                .frame(maxWidth: .infinity, alignment: .leading)
                .padding(.horizontal, WALL).padding(.top, only != nil && !searching ? 8 : 0).padding(.bottom, 6)
            }
            ScrollView {
                LazyVStack(alignment: .leading, spacing: 0) {
                    if sections.isEmpty { empty(any, c) }
                    ForEach(sections) { s in
                        head(s, c)
                        ForEach(s.data) { k in row(k, s.book, c) }
                    }
                }
                .padding(.bottom, 40)
                .readableColumn()
            }
            .scrollDismissesKeyboard(.immediately)
        }
        .background(c.bg)
        .navigationTitle(only != nil ? "Notes" : "")
        .navigationBarTitleDisplayMode(.inline)
        .toolbar(only == nil || searching ? .hidden : .visible, for: .navigationBar)
        .toolbar {
            if only != nil, any {
                ToolbarItem(placement: .topBarTrailing) {
                    Button { searching = true } label: { Image(systemName: "magnifyingglass") }.accessibilityLabel("Search")
                }
            }
        }
    }

    private func empty(_ any: Bool, _ c: AppColors) -> some View {
        let (title, text) =
            if !any {
                ("Nothing here yet", "While reading, use Highlight in the menu and drag over text, or tap Bookmark to keep a page.")
            } else if !query.trimmed.isEmpty {
                ("Nothing matches", "Try other words.")
            } else if filter == .notes {
                ("No notes yet", "Tap a highlight in a book to write a note on it.")
            } else {
                ("No bookmarks yet", "Open the menu while reading and tap Bookmark to keep a page.")
            }
        return VStack(spacing: 8) {
            Text(title).font(.app(22, .bold)).foregroundStyle(c.text)
            Text(text).font(.app(17)).foregroundStyle(c.secondary).multilineTextAlignment(.center)
        }
        .frame(maxWidth: .infinity)
        .padding(32).padding(.top, 80)
    }

    private func head(_ s: Section_, _ c: AppColors) -> some View {
        let name = HStack(spacing: 12) {
            CoverView(book: s.book, width: 34)
            VStack(alignment: .leading, spacing: 2) {
                Text(s.book.title).font(.app(20, .bold)).foregroundStyle(c.text).lineLimit(2).multilineTextAlignment(.leading)
                Text(s.count).font(.app(15)).foregroundStyle(c.secondary).multilineTextAlignment(.leading)
            }
        }
        .frame(maxWidth: .infinity, alignment: .leading)
        .contentShape(Rectangle())
        return HStack(spacing: 12) {
            if only == nil {
                Button { Router.shared.pushOnce(.book(s.book.id)) } label: { name }.buttonStyle(CardPress())
            } else {
                name
            }
            if !s.highlights.isEmpty {
                Button { export(exportFileName(s.book.title), [s]) } label: {
                    Image(systemName: "square.and.arrow.up").font(.system(size: 18, weight: .medium)).foregroundStyle(c.text).frame(width: 44, height: 44)
                }
                .accessibilityLabel("Export \(s.book.title)")
            }
        }
        .padding(.leading, WALL).padding(.trailing, WALL - 10).padding(.top, 20).padding(.bottom, 12)
    }

    private func row(_ k: Kept, _ book: BookEntry, _ c: AppColors) -> some View {
        let open = { Router.shared.openReader(book.id, b: k.pos.b, o: k.pos.o) }
        let day = k.createdAt > 0 ? Date(timeIntervalSince1970: k.createdAt / 1000).formatted(date: .numeric, time: .omitted) : ""
        let place = [k.chapter ?? "", day].filter { !$0.isEmpty }.joined(separator: ", ")
        return Button(action: open) { KeptCard(k: k, place: place, c: c) }
            .buttonStyle(CardPress())
            .contextMenu { KeptMenu(book: book.id, k: k, c: c, open: open) }
            .accessibilityElement(children: .ignore)
            .accessibilityLabel(keptLabel(k, place))
            .accessibilityAddTraits(.isButton)
            .padding(.horizontal, WALL).padding(.bottom, 12)
    }
}

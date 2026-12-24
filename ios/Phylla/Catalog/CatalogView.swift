import PhyllaCore
import SwiftUI

// Free books: shelves to browse, a search over the whole catalog, and a sheet
// for the book tapped, with "Read now".

struct FreeCover: View {
    let book: CatalogBook
    let width: CGFloat

    var body: some View {
        CoverBox(key: String(book.id), title: book.title, author: book.author, width: width, radius: 3) {
            AsyncImage(url: book.coverURL) { img in img.resizable().scaledToFill() } placeholder: { Color.clear }
        }
    }
}

/// Free books cover out on a shelf, to scroll sideways.
struct FreeShelf: View {
    let books: [CatalogBook]
    var width: CGFloat = 108
    let c: AppColors
    let onPick: (CatalogBook) -> Void

    var body: some View {
        Shelf(c: c, height: width * 1.5, spacing: 8) {
            ForEach(books) { b in
                Button { onPick(b) } label: { FreeCover(book: b, width: width) }
                    .buttonStyle(CardPress())
                    .accessibilityElement(children: .ignore)
                    .accessibilityLabel("\(b.title), \(b.author)")
                    .accessibilityAddTraits(.isButton)
            }
        }
    }
}

/// The language of a book that isn't in English.
private func languageOf(_ b: CatalogBook) -> String? {
    b.lang == "en" ? nil : Locale(identifier: "en").localizedString(forLanguageCode: b.lang)
}

struct CatalogView: View {
    @Environment(\.colorScheme) private var scheme
    private let free = FreeBooks.shared
    @State private var query = ""
    @State private var results: [CatalogBook]?
    @State private var picked: CatalogBook?

    var body: some View {
        let c = AppColors.of(scheme)
        Group {
            if let catalog = free.catalog {
                ScrollView {
                    if let results { found(results, c) } else { shelves(catalog, c) }
                }
                .scrollDismissesKeyboard(.immediately)
            } else {
                ProgressView().frame(maxWidth: .infinity, maxHeight: .infinity)
            }
        }
        .safeAreaInset(edge: .top, spacing: 0) {
            SearchPill(hint: "Search title or author", text: $query, c: c)
                .padding(.horizontal, WALL).padding(.top, 6).padding(.bottom, 10).background(c.bg)
        }
        .background(c.bg)
        .navigationTitle("Free books")
        .navigationBarTitleDisplayMode(.inline)
        .task { await free.load() }
        .task(id: query) {
            let q = query.trimmingCharacters(in: .whitespaces)
            guard q.count >= 2 else {
                results = nil
                return
            }
            try? await Task.sleep(for: .milliseconds(120))  // typing goes on
            guard !Task.isCancelled, let catalog = free.catalog else { return }
            let r = await Task.detached(priority: .userInitiated) { catalog.search(q) }.value
            if !Task.isCancelled { results = r }
        }
        .sheet(item: $picked) { FreeBookSheet(book: $0) }
    }

    private func shelves(_ catalog: Catalog, _ c: AppColors) -> some View {
        LazyVStack(alignment: .leading, spacing: 0) {
            ForEach(catalog.shelves) { s in
                ShelfTitle(title: s.name, c: c).padding(.horizontal, WALL).padding(.top, 22).padding(.bottom, 16)
                FreeShelf(books: s.books, c: c) { picked = $0 }
            }
            Text("Tap a book to add it. They come from Project Gutenberg, free in the United States because their copyright has run out. Elsewhere the rules can differ.")
                .font(.app(15)).lineSpacing(3).foregroundStyle(c.secondary)
                .padding(.horizontal, WALL).padding(.top, 24).padding(.bottom, 40)
        }
    }

    private func found(_ books: [CatalogBook], _ c: AppColors) -> some View {
        LazyVStack(alignment: .leading, spacing: 0) {
            if books.isEmpty {
                Text("No free book matches. Newer books usually aren’t free to share.").font(.app(15)).foregroundStyle(c.secondary)
                    .multilineTextAlignment(.center).padding(40).frame(maxWidth: .infinity)
            }
            ForEach(books) { b in
                Button { picked = b } label: {
                    HStack(spacing: 14) {
                        FreeCover(book: b, width: 44)
                        VStack(alignment: .leading, spacing: 2) {
                            Text(b.title).font(.app(18, .semibold)).foregroundStyle(c.text).lineLimit(2).multilineTextAlignment(.leading)
                            Text([b.author, languageOf(b)].compactMap { $0 }.joined(separator: ", ")).font(.app(16)).foregroundStyle(c.secondary).lineLimit(1)
                        }
                        .frame(maxWidth: .infinity, alignment: .leading)
                    }
                    .padding(.horizontal, WALL).padding(.vertical, 10)
                    .contentShape(Rectangle())
                }
                .buttonStyle(RowPress(c: c))
            }
        }
        .readableColumn()
        .padding(.bottom, 40)
    }
}

/// The book tapped: get it and read, or keep it for later.
struct FreeBookSheet: View {
    let book: CatalogBook
    @Environment(\.colorScheme) private var scheme
    @Environment(\.dismiss) private var dismiss
    private let free = FreeBooks.shared
    @State private var shown = false
    /// The book to read once the sheet has gone.
    @State private var opening: String?

    var body: some View {
        let c = AppColors.of(scheme)
        let got = free.progress[book.id]
        VStack(alignment: .leading, spacing: 20) {
            HStack(alignment: .top, spacing: 16) {
                FreeCover(book: book, width: 96)
                VStack(alignment: .leading, spacing: 4) {
                    Text(book.title).font(.app(24, .bold)).foregroundStyle(c.text).lineLimit(4)
                    Text(book.author).font(.app(17)).foregroundStyle(c.secondary)
                    if let l = languageOf(book) { Text("In \(l)").font(.app(15)).foregroundStyle(c.secondary) }
                    Text("Free, from Project Gutenberg").font(.app(15)).foregroundStyle(c.secondary)
                }
                .frame(maxWidth: .infinity, alignment: .leading)
            }
            if let got {
                VStack(spacing: 6) {
                    ProgressLine(value: got, color: c.text, track: c.border, height: 5)
                    HStack {
                        Text(got > 0 ? "Getting the book… \(Int((got * 100).rounded()))%" : "Getting the book…").font(.app(14)).foregroundStyle(c.secondary)
                        Spacer()
                        Button("Cancel") { free.cancel(book.id) }.font(.app(15)).foregroundStyle(c.text).frame(minHeight: 44)
                    }
                }
            } else if let mine = free.onShelf(book) {
                button("Open", c.accent, c.accentText) { open(mine) }
            } else {
                HStack(spacing: 10) {
                    button("Add to library", c.chip, c.text) { free.add(book) }
                    button("Read now", c.accent, c.accentText) { free.add(book) { b in if shown { open(b) } } }
                }
            }
            Spacer(minLength: 0)
        }
        .padding(20).padding(.top, 14)
        .onAppear { shown = true }
        .onDisappear {
            shown = false
            if let opening { Router.shared.openReader(opening, once: false) }
            opening = nil
        }
        .presentationDetents([.height(300), .medium])
        .presentationDragIndicator(.visible)
        .presentationBackground(c.elevated)
    }

    /// The reader covers the screen under this sheet, so it opens once the sheet has gone.
    private func open(_ b: BookEntry) {
        opening = b.id
        dismiss()
    }

    private func button(_ label: String, _ bg: Color, _ fg: Color, _ action: @escaping () -> Void) -> some View {
        Button(action: action) {
            Text(label).font(.app(18, .bold)).foregroundStyle(fg)
                .frame(maxWidth: .infinity, minHeight: 52)
                .background(bg, in: Capsule())
        }
        .buttonStyle(CardPress())
    }
}

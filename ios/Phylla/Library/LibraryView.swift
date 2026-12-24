import PhyllaCore
import SwiftUI
import UniformTypeIdentifiers

// The library: the books being read cover out on the top shelf, the rest
// spine out on shelves under it, or all of them as a list; search, and adding
// books.

struct LibraryView: View {
    @Environment(\.colorScheme) private var scheme
    private let model = AppModel.shared
    @State private var query = ""
    @State private var searching = false
    @State private var filter: Filter = .all
    @State private var importing = false
    @State private var picking = false
    @State private var freeBook: CatalogBook?

    var body: some View {
        let c = AppColors.of(scheme)
        let books = model.books
        let shelves = model.shelves
        let q = foldQuery(query)

        VStack(spacing: 0) {
            if searching {
                SearchHead(hint: "Search title or author", text: $query, c: c) {
                    query = ""
                    searching = false
                }
            } else if !books.isEmpty {
                ScreenHead(title: "Your books", c: c) { buttons(c) }
            }
            ScrollView {
                LazyVStack(alignment: .leading, spacing: 0) {
                    if model.addingShared > 0 || importing {
                        HStack(spacing: 10) {
                            ProgressView()
                            Text("Adding book…").font(.app(16)).foregroundStyle(c.secondary)
                        }
                        .padding(.horizontal, WALL).padding(.bottom, 10)
                    }
                    if books.isEmpty {
                        Welcome(c: c, onAdd: add) { freeBook = $0 }
                    } else if !q.isEmpty {
                        BookList(books: sortBooks(books.filter { fold("\($0.title)\n\($0.author)").contains(q) }, shelves.sort), nothing: "No books match.", c: c)
                    } else if shelves.view == .list {
                        FilterChips(c: c, filter: $filter, collections: shelves.collections)
                        BookList(books: sortBooks(books.filter { matches($0, filter) }, shelves.sort), nothing: "No books here yet.", c: c)
                    } else {
                        Bookcase(books: books, shelves: shelves, c: c)
                    }
                }
                .padding(.bottom, 40)
            }
            .scrollDismissesKeyboard(.immediately)
        }
        .background(c.bg)
        .sheet(item: $freeBook) { FreeBookSheet(book: $0) }
        .fileImporter(isPresented: $picking, allowedContentTypes: [.item], allowsMultipleSelection: true) { result in
            guard case .success(let urls) = result, !urls.isEmpty else { return }
            importing = true
            Task {
                await LibraryActions.importBooks(urls)
                importing = false
            }
        }
        .onChange(of: books, initial: true) { ShelfFacts.shared.look(books) }
        .onChange(of: shelves.collections) { _, cols in
            // A shelf deleted elsewhere (a restored backup) leaves its filter.
            if case .collection(let id) = filter, !cols.contains(where: { $0.id == id }) { filter = .all }
        }
    }

    private func add() { if !importing { picking = true } }

    @ViewBuilder private func buttons(_ c: AppColors) -> some View {
        RoundButton(icon: "magnifyingglass", label: "Search", c: c) { searching = true }
        ViewMenu(c: c)
        Menu {
            Button { Router.shared.pushOnce(.catalog) } label: { Label("Find a free book", systemImage: "globe") }
            Button(action: add) { Label("Add from this phone", systemImage: "folder") }
        } label: {
            RoundFace(icon: "plus", c: c)
        }
        .disabled(importing)
        .accessibilityLabel("Add books")
    }
}

/// The library as shelves.
private struct Bookcase: View {
    let books: [BookEntry]
    let shelves: Shelves
    let c: AppColors

    var body: some View {
        let groups = shelfGroups(books, shelves.sort)
        if let first = groups.reading.first {
            Shelf(c: c, height: COVER_BIG * 1.5 + 6, spacing: 14) {
                ForEach(groups.reading) { b in BookFacing(book: b, first: b.id == first.id, c: c) }
            }
            .zIndex(1)
            ReadOn(book: first, c: c)
        }
        row("Not started", .unread, groups.unread)
        row("Finished", .finished, groups.finished)
        ForEach(shelves.collections) { col in
            row(col.name, .collection(col.id), sortBooks(books.filter { matches($0, .collection(col.id)) }, shelves.sort), empty: true)
                .contextMenu { CollectionMenu(col: col) }
        }
        Button { LibraryActions.newCollection() } label: {
            Label("New shelf", systemImage: "plus").font(.app(18, .semibold)).foregroundStyle(c.text)
                .frame(maxWidth: 420, minHeight: 54)
                .overlay(Capsule().strokeBorder(c.text, lineWidth: 2))
                .contentShape(Capsule())
        }
        .buttonStyle(CardPress())
        .frame(maxWidth: .infinity)
        .padding(.horizontal, WALL).padding(.top, 28)
    }

    @ViewBuilder private func row(_ title: String, _ filter: Filter, _ books: [BookEntry], empty: Bool = false) -> some View {
        if !books.isEmpty || empty {
            VStack(spacing: 0) {
                Button { Router.shared.pushOnce(.shelf(filter)) } label: {
                    ShelfTitle(title: title, note: books.isEmpty ? "Empty" : plural(books.count, "book", "books"), c: c)
                        .padding(.horizontal, WALL).frame(minHeight: 44).contentShape(Rectangle())
                }
                .buttonStyle(CardPress())
                .padding(.top, 14)
                Shelf(c: c, height: books.isEmpty ? 60 : SPINE_SHELF) { ForEach(books) { b in BookSpine(book: b, c: c) } }
            }
        }
    }
}

/// Under the top shelf: the book read last, where it was left, and on with it.
private struct ReadOn: View {
    let book: BookEntry
    let c: AppColors
    @State private var chapter: String?
    private let model = AppModel.shared

    private struct Place: Equatable {
        var id: String
        var b: Int?
        var engine: Int?
    }

    var body: some View {
        let left = ShelfFacts.shared.chars(book.id).map { Double($0) * (1 - (book.percent ?? 0)) / model.library.stats.readingSpeed(book.id).cpm }
        let under = [chapter, left.map { "\(formatMinutes($0)) left" }].compactMap { $0 }.joined(separator: ", ")
        let place = Place(id: book.id, b: book.position?.b, engine: book.engine)
        HStack(spacing: 14) {
            VStack(alignment: .leading, spacing: 3) {
                Text(book.title).font(.app(21, .bold)).foregroundStyle(c.text).lineLimit(2)
                Text(under.isEmpty ? book.author : under).font(.app(16)).foregroundStyle(c.secondary).lineLimit(2)
            }
            .frame(maxWidth: .infinity, alignment: .leading)
            Button { LibraryActions.open(book) } label: {
                Text("Continue").font(.app(19, .bold)).foregroundStyle(c.accentText).fixedSize()
                    .padding(.horizontal, 26).frame(minHeight: 50).background(c.accent, in: Capsule())
            }
            .buttonStyle(CardPress())
            .accessibilityLabel("Continue \(book.title)")
        }
        .padding(.horizontal, WALL).padding(.top, 18)
        .task(id: place) {
            guard let b = place.b else {
                chapter = nil
                return
            }
            let file = model.library.store.storage.manifestFile(place.id)
            let found = await Task.detached(priority: .userInitiated) {
                chapterAt((try? JSONDecoder().decode(Manifest.self, from: Data(contentsOf: file)))?.toc, b)
            }.value
            if !Task.isCancelled { chapter = found }
        }
    }
}

struct BookList: View {
    let books: [BookEntry]
    let nothing: String
    let c: AppColors

    var body: some View {
        if books.isEmpty {
            Text(nothing).font(.app(17)).foregroundStyle(c.secondary).multilineTextAlignment(.center)
                .padding(40).frame(maxWidth: .infinity, minHeight: 260)
        }
        ForEach(books) { b in
            ListRow(book: b, c: c)
            if b.id != books.last?.id { Rule(c: c).padding(.leading, WALL + 64) }
        }
    }
}

/// One shelf's books, as a list.
struct ShelfView: View {
    let filter: Filter
    @Environment(\.colorScheme) private var scheme
    private let model = AppModel.shared

    private var collection: Collection? {
        guard case .collection(let id) = filter else { return nil }
        return model.shelves.collections.first { $0.id == id }
    }

    var body: some View {
        let c = AppColors.of(scheme)
        let books = sortBooks(model.books.filter { matches($0, filter) }, model.shelves.sort)
        ScrollView {
            LazyVStack(alignment: .leading, spacing: 0) {
                BookList(books: books, nothing: collection == nil ? "No books here yet." : "No books here yet. Hold a book in your library, then Put on a shelf.", c: c)
            }
            .readableColumn().padding(.bottom, 40)
        }
        .background(c.bg)
        .navigationTitle(collection?.name ?? (filter == .finished ? "Finished" : filter == .unread ? "Not started" : "Reading"))
        .navigationBarTitleDisplayMode(.inline)
        .toolbar {
            if let collection {
                Menu {
                    CollectionMenu(col: collection) { Router.shared.path.removeAll { $0 == .shelf(filter) } }
                } label: {
                    Image(systemName: "ellipsis")
                }
                .accessibilityLabel("More")
            }
        }
    }
}

/// How the library is laid out.
private struct ViewMenu: View {
    let c: AppColors
    private let model = AppModel.shared

    var body: some View {
        let shelves = model.shelves
        Menu {
            Picker("Layout", selection: Binding(get: { shelves.view }, set: { model.collections.setView($0) })) {
                Label("Shelves", systemImage: "books.vertical").tag(ViewMode.grid)
                Label("List", systemImage: "list.bullet").tag(ViewMode.list)
            }
            Picker("Sort", selection: Binding(get: { shelves.sort }, set: { model.collections.setSort($0) })) {
                ForEach(SortKey.allCases, id: \.self) { k in Text("Sort by \(k.label.lowercased())").tag(k) }
            }
        } label: {
            RoundFace(icon: "slider.horizontal.3", c: c)
        }
        .accessibilityLabel("View options")
    }
}

/// An empty library: a free book to start with, or the person's own.
private struct Welcome: View {
    let c: AppColors
    let onAdd: () -> Void
    let onPick: (CatalogBook) -> Void
    private let free = FreeBooks.shared

    var body: some View {
        VStack(alignment: .leading, spacing: 0) {
            Text("What will you read first?").font(.app(34, .bold)).foregroundStyle(c.text).padding(.horizontal, WALL).padding(.top, 16)
                .accessibilityAddTraits(.isHeader)
            Text("Start one of these free classics, or add your own.").font(.app(18)).lineSpacing(3)
                .foregroundStyle(c.secondary).padding(.horizontal, WALL).padding(.top, 10).padding(.bottom, 30)
            FreeShelf(books: free.catalog?.shelves.first?.books ?? [], width: 122, c: c, onPick: onPick)
            VStack(spacing: 12) {
                big("globe", "Browse free books", "Classics, ready to read") { Router.shared.pushOnce(.catalog) }
                big("folder", "Add from this phone", "EPUB, FB2, MOBI, AZW3 or TXT", onAdd)
            }
            .padding(.horizontal, WALL).padding(.top, 28)
            .readableColumn()
        }
        .task { await free.load() }
    }

    private func big(_ icon: String, _ label: String, _ under: String, _ action: @escaping () -> Void) -> some View {
        Button(action: action) {
            HStack(spacing: 18) {
                Image(systemName: icon).font(.system(size: 23, weight: .medium)).foregroundStyle(c.text).frame(width: 28)
                VStack(alignment: .leading, spacing: 2) {
                    Text(label).font(.app(19, .semibold)).foregroundStyle(c.text)
                    Text(under).font(.app(16)).foregroundStyle(c.secondary)
                }
                Spacer(minLength: 0)
            }
            .padding(.horizontal, 20).frame(minHeight: 84)
            .background(c.card, in: RoundedRectangle(cornerRadius: 24))
        }
        .buttonStyle(CardPress())
    }
}

import PhyllaCore
import SwiftUI
import UniformTypeIdentifiers

// The library: the book being read on the top shelf, the rest on shelves
// under it, or all of them as a list; search, and adding books.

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
                            Text("Adding book…").font(.app(15)).foregroundStyle(c.secondary)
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
                        Bookcase(books: books, shelves: shelves, c: c, onAdd: add)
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
        PlainButton(icon: "magnifyingglass", label: "Search", c: c) { searching = true }
        ViewMenu(c: c)
        AddMenu(onAdd: add) { MainFace(icon: "plus", c: c) }.disabled(importing)
    }
}

/// Up to this many books on a shelf stand cover out: a few spines alone would leave it looking empty.
private let FEW = 4
/// With fewer than this a shelf has room for one more on the narrowest phones.
private let ROOM = 3

/// The library as shelves.
private struct Bookcase: View {
    let books: [BookEntry]
    let shelves: Shelves
    let c: AppColors
    let onAdd: () -> Void

    var body: some View {
        let groups = shelfGroups(books, shelves.sort)
        let others = Array(groups.reading.dropFirst())
        if let first = groups.reading.first { ReadOn(book: first, c: c).zIndex(1) }
        if !others.isEmpty {
            VStack(spacing: 0) {
                title("Also reading", .reading, others.count)
                Shelf(c: c, height: COVER_SMALL * 1.5, spacing: 12) { ForEach(others) { b in BookFacing(book: b, reading: true, c: c) } }
            }
            .padding(.top, 22).zIndex(1)
        }
        // Under a ribbon the next title needs more room.
        row("Not started", .unread, groups.unread, top: groups.reading.isEmpty ? 6 : 22, empty: true, adds: true)
        row("Finished", .finished, groups.finished)
        ForEach(shelves.collections) { col in
            row(col.name, .collection(col.id), sortBooks(books.filter { matches($0, .collection(col.id)) }, shelves.sort), empty: true)
                .contextMenu { CollectionMenu(col: col) }
        }
        Button { LibraryActions.newCollection() } label: {
            HStack(spacing: 10) {
                Image(systemName: "plus").font(.system(size: 16, weight: .semibold))
                Text("New shelf").font(.app(17, .semibold))
            }
            .foregroundStyle(c.secondary).frame(minHeight: 48).contentShape(Rectangle())
        }
        .buttonStyle(CardPress())
        .padding(.horizontal, WALL).padding(.top, 20)
    }

    private func title(_ title: String, _ filter: Filter, _ count: Int) -> some View {
        Button { Router.shared.pushOnce(.shelf(filter)) } label: {
            ShelfTitle(title: title, note: count == 0 ? "Empty" : plural(count, "book", "books"), c: c)
                .padding(.horizontal, WALL).frame(minHeight: 44).contentShape(Rectangle())
        }
        .buttonStyle(CardPress())
    }

    /// `empty`: shown with nothing on it too. `adds`: a place at the end of a shelf with room on it, to add a book.
    @ViewBuilder private func row(_ name: String, _ filter: Filter, _ books: [BookEntry], top: CGFloat = 14, empty: Bool = false, adds: Bool = false) -> some View {
        if !books.isEmpty || empty {
            VStack(spacing: 0) {
                title(name, filter, books.count)
                if books.count > FEW {
                    Shelf(c: c) { ForEach(books) { b in BookSpine(book: b, c: c) } }
                } else if books.isEmpty && !adds {
                    Shelf(c: c, height: 60) {}
                } else {
                    Shelf(c: c, height: COVER_SMALL * 1.5, spacing: 10) {
                        ForEach(books) { b in BookFacing(book: b, c: c) }
                        if adds, books.count < ROOM { AddMenu(onAdd: onAdd) { AddSlot(c: c) } }
                    }
                }
            }
            .padding(.top, top)
        }
    }
}

/// Where a new book comes from.
private struct AddMenu<Face: View>: View {
    let onAdd: () -> Void
    @ViewBuilder let face: () -> Face

    var body: some View {
        Menu {
            Button { Router.shared.pushOnce(.catalog) } label: { Label("Find a free book", systemImage: "globe") }
            Button(action: onAdd) { Label("Add from this phone", systemImage: "folder") }
        } label: {
            face()
        }
        .accessibilityLabel("Add books")
    }
}

/// Room on the shelf for one more book.
private struct AddSlot: View {
    let c: AppColors

    var body: some View {
        VStack(spacing: 4) {
            Image(systemName: "plus").font(.system(size: 18, weight: .medium))
            Text("Add").font(.app(15, .semibold))
        }
        .foregroundStyle(c.secondary)
        .frame(width: COVER_SMALL, height: COVER_SMALL * 1.5)
        .background(SlotShape().stroke(c.dark ? c.board : c.edge, style: StrokeStyle(lineWidth: 1.5, dash: [5, 4])))
        .contentShape(Rectangle())
    }
}

/// Open at the foot, where it stands on the board.
nonisolated private struct SlotShape: Shape {
    func path(in r: CGRect) -> Path {
        Path { p in
            let b = r.insetBy(dx: 0.75, dy: 0.75)
            p.move(to: CGPoint(x: b.minX, y: r.maxY))
            p.addLine(to: CGPoint(x: b.minX, y: b.minY))
            p.addLine(to: CGPoint(x: b.maxX, y: b.minY))
            p.addLine(to: CGPoint(x: b.maxX, y: r.maxY))
        }
    }
}

/// The first shelf: the book read last, where it was left, and on with it.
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
        let under = statusText(book).map { [$0] } ?? [chapter, left.map { "\(formatMinutes($0)) left" }].compactMap { $0 }
        let place = Place(id: book.id, b: book.position?.b, engine: book.engine)
        VStack(spacing: 0) {
            HStack(alignment: .bottom, spacing: 18) {
                BookFacing(book: book, width: COVER_BIG, reading: true, first: true, c: c)
                VStack(alignment: .leading, spacing: 0) {
                    Text(book.title).font(.app(22, .bold)).foregroundStyle(c.text).lineLimit(2)
                    if !book.author.isEmpty { Text(book.author).font(.app(15)).foregroundStyle(c.secondary).lineLimit(1).padding(.top, 2) }
                    VStack(alignment: .leading, spacing: 2) {
                        ForEach(under, id: \.self) { Text($0).font(.app(15)).foregroundStyle(c.secondary).lineLimit(1) }
                    }
                    .padding(.top, 8).padding(.bottom, 12)
                    Button { LibraryActions.open(book) } label: {
                        Text("Continue").font(.app(17, .bold)).foregroundStyle(c.accentText).lineLimit(1)
                            .padding(.horizontal, 12).frame(maxWidth: 320, minHeight: 50).background(c.accent, in: Capsule())
                    }
                    .buttonStyle(CardPress())
                    .accessibilityLabel("Continue \(book.title)")
                }
                .frame(maxWidth: .infinity, alignment: .leading)
                .padding(.bottom, 16)
            }
            .padding(.horizontal, WALL)
            .zIndex(1)
            Board(c: c)
        }
        .padding(.top, 4)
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
            PlainFace(icon: "slider.horizontal.3", c: c)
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
            Text("What will you read first?").font(.app(30, .bold)).foregroundStyle(c.text).padding(.horizontal, WALL).padding(.top, 16)
                .accessibilityAddTraits(.isHeader)
            Text("Start one of these free classics, or add your own.").font(.app(17)).lineSpacing(3)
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
                    Text(label).font(.app(17, .semibold)).foregroundStyle(c.text)
                    Text(under).font(.app(15)).foregroundStyle(c.secondary)
                }
                Spacer(minLength: 0)
            }
            .padding(.horizontal, 20).frame(minHeight: 84)
            .background(c.card, in: RoundedRectangle(cornerRadius: 24))
        }
        .buttonStyle(CardPress())
    }
}

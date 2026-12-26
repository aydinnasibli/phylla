import PhyllaCore
import SwiftUI

// The library's books as they're drawn: spine out, cover out and as a list's
// row, with their menu, and the list's filter chips.

private func pct(_ b: BookEntry) -> Int { Int(jsRound((b.percent ?? 0) * 100)) }

/// How far it's been read, as the list says it.
private func readText(_ b: BookEntry) -> String {
    if isFinished(b) { return "Finished" }
    return (b.percent ?? 0) > 0 ? "\(pct(b))% read" : "New"
}

@MainActor private func preparing(_ b: BookEntry) -> Int { Int(jsRound((AppModel.shared.live[b.id]?.progress ?? 0) * 100)) }

/// "Preparing 40%" while converting (live), or the failure.
@MainActor func statusText(_ b: BookEntry) -> String? {
    switch b.status {
    case .processing: "Preparing \(preparing(b))%"
    case .error: "Failed to open"
    case .ready: nil
    }
}

/// What VoiceOver says for a book: what the cell shows, once.
private func bookLabel(_ b: BookEntry, _ status: String?, _ more: [String] = []) -> String {
    ([b.title, b.author, status ?? readText(b)] + more).filter { !$0.isEmpty }.joined(separator: ", ")
}

/// A book's menu (long press).
struct BookMenu: View {
    let book: BookEntry
    /// On the book's own page there's no way to it.
    var details = true
    private let model = AppModel.shared

    var body: some View {
        let finished = isFinished(book)
        if details { Button { Router.shared.pushOnce(.book(book.id)) } label: { Label("Details", systemImage: "info.circle") } }
        if Friends.shared.on { Button { readWithFriends(book) } label: { Label("Read with a friend", systemImage: "person.2") } }
        Menu {
            ForEach(model.shelves.collections) { col in
                let on = book.collections?.contains(col.id) == true
                Button { model.collections.toggleInCollection(book.id, col.id) } label: {
                    if on { Label(col.name, systemImage: "checkmark") } else { Text(col.name) }
                }
            }
            Button { LibraryActions.newCollection { id in model.collections.toggleInCollection(book.id, id) } } label: {
                Label("New shelf…", systemImage: "plus")
            }
        } label: {
            Label("Put on a shelf", systemImage: "books.vertical")
        }
        Button { LibraryActions.setFinished(book, !finished) } label: {
            Label(finished ? "Mark as unread" : "Mark as finished", systemImage: finished ? "book" : "checkmark.circle")
        }
        if Friends.shared.home?.me?.sharing == true {
            let hidden = book.unshared == true
            Button { Friends.shared.setHidden(book.id, !hidden) } label: {
                Label(hidden ? "Show to friends" : "Hide from friends", systemImage: hidden ? "eye" : "eye.slash")
            }
        }
        Button(role: .destructive) {
            if let b = model.book(book.id) { LibraryActions.confirmRemove(b) }
        } label: {
            Label("Remove from library", systemImage: "trash")
        }
    }
}

struct ProgressLine: View {
    let value: Double
    let color: Color
    let track: Color
    var height: CGFloat = 3

    var body: some View {
        GeometryReader { g in
            ZStack(alignment: .leading) {
                track
                color.clipShape(Capsule()).frame(width: g.size.width * CGFloat(min(1, max(0, jsRound(value * 100) / 100))))
            }
        }
        .frame(height: height)
        .clipShape(Capsule())
    }
}

struct ListRow: View {
    let book: BookEntry
    let c: AppColors

    var body: some View {
        let status = statusText(book)
        let format = book.format?.rawValue.uppercased() ?? ""
        let size = formatBytes(Int(book.size))
        Button { LibraryActions.open(book) } label: {
            HStack(spacing: 14) {
                CoverView(book: book, width: 50)
                VStack(alignment: .leading, spacing: 2) {
                    Text(book.title).font(.app(17, .semibold)).foregroundStyle(c.text).lineLimit(2)
                        .multilineTextAlignment(.leading)
                    if !book.author.isEmpty {
                        Text(book.author).font(.app(15)).foregroundStyle(c.secondary).lineLimit(1)
                    }
                    Text([status ?? readText(book), "\(format) \(size)"].joined(separator: ", ")).font(.app(13))
                        .foregroundStyle(status != nil && book.status == .error ? c.danger : c.secondary)
                        .padding(.top, 4)
                }
                .frame(maxWidth: .infinity, alignment: .leading)
                Image(systemName: "chevron.right").font(.system(size: 14, weight: .semibold)).foregroundStyle(c.secondary)
            }
            .padding(.horizontal, WALL).padding(.vertical, 10)
            .contentShape(Rectangle())
        }
        .buttonStyle(RowPress(c: c))
        .contextMenu { BookMenu(book: book) }
        .accessibilityElement(children: .ignore)
        .accessibilityLabel(bookLabel(book, status, [format, size]))
        .accessibilityAddTraits(.isButton)
    }
}

/// Cards dim a little while pressed.
struct CardPress: ButtonStyle {
    func makeBody(configuration: Configuration) -> some View {
        configuration.label.opacity(configuration.isPressed ? 0.7 : 1)
    }
}

/// Rows get the chip colour behind them while pressed.
struct RowPress: ButtonStyle {
    let c: AppColors
    func makeBody(configuration: Configuration) -> some View {
        configuration.label.background(configuration.isPressed ? c.chip : .clear)
    }
}

/// Over a book that isn't ready: how far it is being prepared, or that it failed.
private struct Badge: View {
    let book: BookEntry
    let c: AppColors

    var body: some View {
        Group {
            if book.status == .error {
                Image(systemName: "exclamationmark").font(.system(size: 14, weight: .bold)).foregroundStyle(c.dangerText)
            } else {
                Text("\(preparing(book))%").font(.app(12, .bold)).foregroundStyle(c.bg)
            }
        }
        .frame(width: 38, height: 26)
        .background(book.status == .error ? c.danger : c.text, in: Capsule())
    }
}

@MainActor private func openPage(_ b: BookEntry) {
    if b.status == .error { LibraryActions.open(b) } else { Router.shared.pushOnce(.book(b.id)) }
}

/// A book standing with the others, spine out: a tap opens its page.
struct BookSpine: View {
    let book: BookEntry
    let c: AppColors

    var body: some View {
        let status = statusText(book)
        let width = max(ShelfFacts.shared.width(book), status == nil ? 0 : 44)
        Button { openPage(book) } label: {
            Spine(title: book.title, width: width, height: spineHeight(book.id), color: ShelfFacts.shared.color(book))
                .opacity(status == nil ? 1 : 0.55)
                .overlay { if status != nil { Badge(book: book, c: c) } }
        }
        .buttonStyle(CardPress())
        .contextMenu { BookMenu(book: book) }
        .accessibilityElement(children: .ignore)
        .accessibilityLabel(bookLabel(book, status))
        .accessibilityAddTraits(.isButton)
    }
}

/// A book cover out.
struct BookFacing: View {
    let book: BookEntry
    var width = COVER_SMALL
    /// With how far it's been read, and a tap reads on; otherwise it opens the book's page.
    var reading = false
    var first = false
    let c: AppColors

    var body: some View {
        let status = statusText(book)
        Button { if reading { LibraryActions.open(book) } else { openPage(book) } } label: {
            Group {
                if reading {
                    cover(status).ribbon(book.percent ?? 0, c, first: first)
                } else {
                    cover(status)
                }
            }
            .overlay { if status != nil { Badge(book: book, c: c) } }
        }
        .buttonStyle(CardPress())
        .contextMenu { BookMenu(book: book) }
        .accessibilityElement(children: .ignore)
        .accessibilityLabel(bookLabel(book, status))
        .accessibilityAddTraits(.isButton)
    }

    private func cover(_ status: String?) -> some View { CoverView(book: book, width: width).opacity(status == nil ? 1 : 0.55) }
}

/// Which books the list shows: all of them, being read, not started, finished, or a shelf's.
struct FilterChips: View {
    let c: AppColors
    @Binding var filter: Filter
    let collections: [Collection]

    var body: some View {
        ScrollView(.horizontal, showsIndicators: false) {
            HStack(spacing: 8) {
                chip("All", .all)
                chip("Reading", .reading)
                chip("Not started", .unread)
                chip("Finished", .finished)
                ForEach(collections) { col in
                    chip(col.name, .collection(col.id)).contextMenu { CollectionMenu(col: col) { if filter == .collection(col.id) { filter = .all } } }
                }
                Button { LibraryActions.newCollection() } label: {
                    Image(systemName: "plus").font(.system(size: 15, weight: .semibold)).foregroundStyle(c.text)
                        .frame(width: 46, height: 40)
                        .overlay(Capsule().strokeBorder(c.text, lineWidth: 1))
                        .frame(height: 44)
                }
                .accessibilityLabel("New shelf")
            }
            .padding(.horizontal, WALL)
        }
        .padding(.bottom, 6)
    }

    private func chip(_ label: String, _ f: Filter) -> some View { Chip(label: label, on: f == filter, c: c) { filter = f } }
}

struct CollectionMenu: View {
    let col: Collection
    /// Before it's deleted.
    var onDelete: () -> Void = {}

    var body: some View {
        Button { LibraryActions.renameCollection(col) } label: { Label("Rename shelf", systemImage: "pencil") }
        Button(role: .destructive) { LibraryActions.confirmDeleteCollection(col, onDelete: onDelete) } label: { Label("Delete shelf", systemImage: "trash") }
    }
}

import PhyllaCore
import SwiftUI

// A finished book looked back on: when, how long it took, and the lines and
// notes kept from it.

struct FinishedView: View {
    let id: String
    @Environment(\.colorScheme) private var scheme
    private let model = AppModel.shared

    var body: some View {
        let c = AppColors.of(scheme)
        Group {
            if let book = model.book(id) {
                content(book, c)
            } else {
                Text("This book is no longer in the library.").foregroundStyle(c.secondary).frame(maxWidth: .infinity, maxHeight: .infinity)
            }
        }
        .background(c.bg)
        .navigationTitle("Finished")
        .navigationBarTitleDisplayMode(.inline)
    }

    private func content(_ book: BookEntry, _ c: AppColors) -> some View {
        let ann = model.annotations(id)
        let timeMs = model.bookTimeMs(id)
        let lines = ann.highlights.sorted { ($0.b, $0.s) < ($1.b, $1.s) }
        return ScrollView {
            LazyVStack(alignment: .leading, spacing: 0) {
                BookScene(book: book, c: c).padding(.horizontal, -WALL)
                Text(book.title).font(.app(34, .bold)).foregroundStyle(c.text).padding(.top, 24)
                if !book.author.isEmpty { Text(book.author).font(.app(18)).foregroundStyle(c.secondary).padding(.top, 4) }
                if let at = book.finishedAt { Text("Finished on \(formatLongDate(at))").font(.app(17)).foregroundStyle(c.secondary).padding(.top, 10) }
                TileGrid(
                    tiles: [
                        ("Time read", timeMs >= 30_000 ? formatMinutes(timeMs / 60_000) : "—"), ("Highlights", "\(lines.count)"),
                        ("Notes", "\(lines.filter(LibraryActions.hasNote).count)"),
                    ], c: c
                )
                .padding(.top, 24)
                WideButton(label: "Back to library", c: c) { Router.shared.path = []; Router.shared.tab = .library }.padding(.top, 20)
                if !lines.isEmpty {
                    SmallHeading(text: "Lines you kept", c: c)
                    ForEach(lines, id: \.id) { h in
                        Button { QuoteCards.show(Quote(text: h.text, title: book.title, author: book.author, bookId: book.id, note: h.note)) } label: { row(h, c) }
                            .buttonStyle(CardPress())
                            .accessibilityHint("Share as a picture")
                            .padding(.bottom, 8)
                    }
                }
            }
            .padding(.horizontal, WALL).padding(.top, 8).padding(.bottom, 48)
            .readableColumn()
        }
    }

    private func row(_ h: Highlight, _ c: AppColors) -> some View {
        QuoteCard(color: highlightSwiftColor(h.color, dark: c.dark), text: h.text, note: LibraryActions.hasNote(h) ? h.note : nil, under: h.chapter ?? "", c: c)
    }
}

import PhyllaCore
import SwiftUI

/// The open book's contents. `onGo(pos)`.
struct NavigatorSheet: View {
    let t: ThemeColors
    let book: BookData
    let currentBlock: Int
    let onClose: () -> Void
    let onGo: (Position) -> Void

    var body: some View {
        VStack(spacing: 0) {
            HStack {
                Text("Contents").font(.app(.headline)).foregroundStyle(t.text).accessibilityAddTraits(.isHeader)
                Spacer()
                SheetCloseButton(t: t, action: onClose).padding(.trailing, -8)
            }
            .padding(.horizontal, 20).padding(.top, 14).padding(.bottom, 4)
            TocList(book: book, t: t, currentBlock: currentBlock, onGo: onGo)
        }
        .frame(maxHeight: .infinity, alignment: .top)
    }
}

struct EmptyText: View {
    let text: String
    let t: ThemeColors

    var body: some View {
        Text(text).font(.app(.subheadline)).lineSpacing(5).foregroundStyle(t.muted).multilineTextAlignment(.center)
            .frame(maxWidth: .infinity)
            .padding(.horizontal, 24).padding(.vertical, 28)
    }
}

private struct TocList: View {
    let book: BookData
    let t: ThemeColors
    let currentBlock: Int
    let onGo: (Position) -> Void

    var body: some View {
        let toc = book.toc
        let current = toc.lastIndex { $0.b <= currentBlock } ?? -1
        if toc.isEmpty {
            EmptyText(
                text: book.complete ? "This book has no table of contents." : "The contents will appear when the book has finished preparing.", t: t)
        } else {
            ScrollViewReader { proxy in
                List {
                    ForEach(Array(toc.enumerated()), id: \.offset) { i, item in
                        let on = i == current
                        Button { onGo(Position(b: item.b, o: 0)) } label: {
                            HStack(spacing: 12) {
                                Text(item.t).font(.app(.callout, on ? .semibold : .regular)).foregroundStyle(on ? t.accent : t.text).lineLimit(1)
                                    .frame(maxWidth: .infinity, alignment: .leading)
                                Text(pct(item.b)).font(.app(.footnote)).foregroundStyle(t.muted)
                            }
                            .frame(minHeight: 50)
                            .contentShape(Rectangle())
                        }
                        .buttonStyle(PressDim())
                        .listRowBackground(Color.clear)
                        .listRowSeparator(.hidden)
                        .listRowInsets(EdgeInsets(top: 0, leading: 20 + Double(min(item.l, 4)) * 18, bottom: 0, trailing: 20))
                        .accessibilityAddTraits(on ? .isSelected : [])
                        .id(i)
                    }
                }
                .listStyle(.plain)
                .scrollContentBackground(.hidden)
                .onAppear {
                    // A little below the top, as the other apps place it.
                    if current > 3 { proxy.scrollTo(current, anchor: UnitPoint(x: 0, y: 0.3)) }
                }
            }
        }
    }

    private func pct(_ b: Int) -> String {
        guard book.totalChars > 0 else { return "" }
        let c = book.chunkOf(b)
        guard c < book.chunks.count, book.chunks[c].count > 1 else { return "" }
        return "\(Int(jsRound(Double(book.chunks[c][1]) / book.estimatedChars * 100)))%"
    }
}

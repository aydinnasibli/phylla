import PhyllaCore
import SwiftUI

// The navigator: contents, bookmarks and highlights of the open book.

private enum NavTab: String, CaseIterable {
    case contents = "Contents", bookmarks = "Bookmarks", highlights = "Highlights"
}

/// Contents, bookmarks and highlights. `onGo(pos)`.
struct NavigatorSheet: View {
    let t: ThemeColors
    let book: BookData
    let currentBlock: Int
    let onGo: (Position) -> Void
    @State private var tab = NavTab.contents
    private let model = AppModel.shared

    var body: some View {
        let ann = model.annotations(book.id)
        VStack(spacing: 0) {
            Segmented(value: tab, options: NavTab.allCases, onPick: { tab = $0 }, track: t.bg, thumb: t.chrome, fill: true) { k, on in
                let n = k == .bookmarks ? ann.bookmarks.count : k == .highlights ? ann.highlights.count : 0
                Text(k.rawValue + (n > 0 ? " \(n)" : "")).font(.app(.subheadline, on ? .bold : .medium)).foregroundStyle(t.text).lineLimit(1)
            }
            .padding(.horizontal, 16).padding(.top, 16).padding(.bottom, 8)
            switch tab {
            case .contents: TocList(book: book, t: t, currentBlock: currentBlock, onGo: onGo)
            case .bookmarks:
                if ann.bookmarks.isEmpty {
                    EmptyText(text: "No bookmarks yet. Open the menu and tap the bookmark icon to save a page.", t: t)
                } else {
                    List {
                        ForEach(ann.bookmarks, id: \.id) { bm in
                            row(onPress: { onGo(Position(b: bm.b, o: bm.o)) }, onDelete: { model.library.annotations.removeBookmark(book.id, bm.id) }) {
                                Image(systemName: "bookmark.fill").font(.system(size: 15)).foregroundStyle(t.accent).padding(.top, 2)
                                VStack(alignment: .leading, spacing: 4) {
                                    Text(bm.snippet.isEmpty ? "…" : bm.snippet).font(.app(.subheadline)).foregroundStyle(t.text).lineLimit(2)
                                    let date = bm.createdAt > 0 ? Date(timeIntervalSince1970: bm.createdAt / 1000).formatted(date: .numeric, time: .omitted) : nil
                                    Text([bm.chapter?.isEmpty == false ? bm.chapter : nil, date].compactMap { $0 }.joined(separator: " · "))
                                        .font(.app(.caption)).foregroundStyle(t.muted).lineLimit(1)
                                }
                                .frame(maxWidth: .infinity, alignment: .leading)
                            }
                        }
                    }
                    .listStyle(.plain)
                    .scrollContentBackground(.hidden)
                }
            case .highlights:
                if ann.highlights.isEmpty {
                    EmptyText(text: "No highlights yet. Open the menu and tap Highlight, then tap or drag over the text.", t: t)
                } else {
                    List {
                        ForEach(ann.highlights, id: \.id) { h in
                            row(
                                onPress: { onGo(Position(b: h.b, o: h.s)) },
                                onDelete: { confirmDeleteHighlight(withNote: hasNote(h)) { model.library.annotations.removeHighlight(book.id, h.id) } }
                            ) {
                                RoundedRectangle(cornerRadius: 2).fill(highlightSwiftColor(h.color, dark: t.dark)).frame(width: 4)
                                VStack(alignment: .leading, spacing: 4) {
                                    Text(h.text).font(.app(.subheadline)).foregroundStyle(t.text).lineLimit(3)
                                    if let note = h.note, !note.isEmpty {
                                        Text(note).font(.quote(15)).foregroundStyle(t.text.opacity(0.8)).lineLimit(3)
                                    }
                                    if let ch = h.chapter, !ch.isEmpty {
                                        Text(ch).font(.app(.caption)).foregroundStyle(t.muted).lineLimit(1)
                                    }
                                }
                                .frame(maxWidth: .infinity, alignment: .leading)
                            }
                        }
                    }
                    .listStyle(.plain)
                    .scrollContentBackground(.hidden)
                }
            }
        }
        .frame(maxHeight: .infinity, alignment: .top)
    }

    private func row<V: View>(onPress: @escaping () -> Void, onDelete: @escaping () -> Void, @ViewBuilder _ content: () -> V) -> some View {
        HStack(alignment: .top, spacing: 12) {
            Button(action: onPress) {
                HStack(alignment: .top, spacing: 12) { content() }.contentShape(Rectangle())
            }
            .buttonStyle(PressDim())
            Button(action: onDelete) { Image(systemName: "trash").font(.system(size: 16)).foregroundStyle(t.muted).frame(width: 32, height: 32) }
                .buttonStyle(.plain)
                .accessibilityLabel("Delete")
        }
        .fixedSize(horizontal: false, vertical: true)
        .listRowBackground(Color.clear)
        .listRowSeparatorTint(t.border)
        .listRowInsets(EdgeInsets(top: 12, leading: 20, bottom: 12, trailing: 14))
        .swipeActions { Button("Delete", role: .destructive, action: onDelete) }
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

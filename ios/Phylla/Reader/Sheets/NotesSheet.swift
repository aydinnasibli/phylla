import PhyllaCore
import SwiftUI

// Everything kept in the open book, in the book's order, with where the reader
// is among it.

extension BookData {
    /// How far into the book each of these is, reading the chunks it takes: from a copy, off the main thread. nil while the book is still converting.
    func exactFractions(_ kept: [Kept]) async -> [String: Double]? {
        guard complete, let m = manifest else { return nil }
        let (id, storage, source) = (id, storage, sourceURL)
        return await Task.detached(priority: .userInitiated) {
            let copy = BookData(id: id, storage: storage, sourceURL: source)
            copy.setManifest(m)
            defer { copy.close() }
            var out: [String: Double] = [:]
            for k in kept {
                _ = try? copy.loadChunk(copy.chunkOf(k.pos.b))
                out[k.id] = copy.roughFraction(k.pos)
            }
            return out
        }.value
    }
}

struct NotesSheet: View {
    let c: AppColors
    let book: BookData
    let ann: Annotations
    let pos: Position
    /// "page 9" or "3%", for a place.
    let placeOf: (Kept) -> String
    let here: String
    let onClose: () -> Void
    let onGo: (Kept) -> Void
    @State private var filter = KeptFilter.all

    var body: some View {
        let list = keptIn(ann, filter)
        let count = KeptCount(ann)
        let before = keptBefore(list, pos)
        VStack(alignment: .leading, spacing: 0) {
            HStack {
                Text("Notes in this book").font(.app(20, .bold)).accessibilityAddTraits(.isHeader)
                Spacer(minLength: 8)
                Button(action: onClose) { Image(systemName: "xmark").font(.system(size: 17, weight: .semibold)).frame(width: 44, height: 44).contentShape(Rectangle()) }
                    .buttonStyle(.plain).accessibilityLabel("Close").padding(.trailing, -12)
            }
            .foregroundStyle(c.text)
            .padding(.horizontal, 20).padding(.top, 16)
            ScrollView(.horizontal, showsIndicators: false) {
                HStack(spacing: 8) {
                    ForEach(KeptFilter.allCases, id: \.self) { f in Chip(label: "\(f.rawValue) \(count.of(f))", on: filter == f, c: c) { filter = f } }
                }
                .padding(.horizontal, 20)
            }
            .fixedSize(horizontal: false, vertical: true)
            .padding(.bottom, 6)
            if list.isEmpty {
                Text(empty).font(.app(17)).lineSpacing(3).foregroundStyle(c.secondary).padding(.horizontal, 20).padding(.vertical, 24)
                Spacer(minLength: 0)
            } else {
                ScrollViewReader { proxy in
                    ScrollView {
                        LazyVStack(spacing: 0) {
                            ForEach(Array(list.enumerated()), id: \.element.id) { i, k in
                                VStack(spacing: 0) {
                                    if i == before { hereLine }
                                    row(k)
                                    if i == list.count - 1 && before == list.count { hereLine }
                                }
                            }
                        }
                        .padding(.bottom, 24)
                    }
                    // Opened where the reader is.
                    .onChange(of: filter, initial: true) { if before > 2 { proxy.scrollTo(list[before - 2].id, anchor: .top) } }
                }
            }
        }
    }

    private var empty: String {
        switch filter {
        case .all: "Nothing here yet. Highlight something, or tap Bookmark to keep a page."
        case .notes: "No notes yet. Tap a highlight on the page to write one."
        case .bookmarks: "No bookmarks yet. Tap Bookmark in the menu to keep a page."
        }
    }

    private var hereLine: some View {
        HStack(spacing: 10) {
            c.accent.frame(height: 2)
            Text("You are here, \(here)").font(.app(14, .semibold)).foregroundStyle(c.accent).fixedSize()
            c.accent.frame(height: 2)
        }
        .padding(.horizontal, 20).padding(.vertical, 14)
        .accessibilityElement(children: .combine)
    }

    private func row(_ k: Kept) -> some View {
        let (own, quote): (String?, String) =
            switch k {
            case .passage(let h): (hasNote(h) ? h.note : nil, h.text)
            case .page(let bm): (bm.title, bm.snippet.isEmpty ? "…" : bm.snippet)
            }
        let place = [k.chapter ?? book.chapterAt(k.pos.b)?.t ?? "", placeOf(k)].filter { !$0.isEmpty }.joined(separator: ", ")
        let open = { onGo(k) }
        return HStack(spacing: 0) {
            Button(action: open) {
                VStack(alignment: .leading, spacing: 4) {
                    if let own { Text(own).font(.app(18, .semibold)).foregroundStyle(c.text).lineLimit(6) }
                    Text(quote).font(.quote(15)).lineSpacing(3).foregroundStyle(own != nil ? c.secondary : c.text).lineLimit(own != nil ? 2 : 4)
                    Text(place).font(.app(13)).foregroundStyle(c.secondary).lineLimit(1)
                }
                .multilineTextAlignment(.leading)
                .frame(maxWidth: .infinity, alignment: .leading)
                .padding(.leading, 28)
                .overlay(alignment: .topLeading) {
                    if case .passage(let h) = k {
                        RoundedRectangle(cornerRadius: 3).fill(highlightSwiftColor(h.color, dark: c.dark)).frame(width: 5).padding(.leading, 5.5)
                    } else {
                        RibbonShape().fill(RIBBON_RED).frame(width: 16, height: 24).padding(.top, 2)
                    }
                }
                .padding(.vertical, 13)
                .contentShape(Rectangle())
            }
            .buttonStyle(CardPress())
            .contextMenu { KeptMenu(book: book.id, k: k, c: c, open: open) }
            .accessibilityElement(children: .ignore)
            .accessibilityLabel(keptLabel(k, place))
            .accessibilityAddTraits(.isButton)
            Menu { KeptMenu(book: book.id, k: k, c: c, open: open) } label: {
                Image(systemName: "ellipsis").font(.system(size: 16)).foregroundStyle(c.secondary).frame(width: 44, height: 44).contentShape(Rectangle())
            }
            .accessibilityLabel("More")
        }
        .padding(.leading, 20).padding(.trailing, 6)
        .overlay(alignment: .bottom) { c.border.frame(height: hairline).padding(.horizontal, 20) }
    }
}

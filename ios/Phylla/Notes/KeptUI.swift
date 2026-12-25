import PhyllaCore
import SwiftUI
import UIKit

// What was kept in a book, on screen: a card for each highlight and bookmark,
// and what can be done with them. Shared by the Notes screens and the reader.

private var annotations: AnnotationStore { AppModel.shared.library.annotations }

/// Write or change a highlight's note, over whatever is on top; emptied, it's gone.
func askNote(_ book: String, _ h: Highlight, _ c: AppColors) {
    guard let top = Alerts.topController() else { return }
    let vc = UIHostingController(rootView: NoteEditor(highlight: h, c: c) { annotations.updateHighlight(book, h.id, note: $0) })
    vc.overrideUserInterfaceStyle = c.dark ? .dark : .light
    vc.sheetPresentationController?.detents = [.medium(), .large()]
    vc.sheetPresentationController?.prefersGrabberVisible = true
    top.present(vc, animated: true)
}

func askName(_ book: String, _ bm: Bookmark) {
    let had = bm.title != nil
    Alerts.prompt(had ? "Rename bookmark" : "Name this bookmark", initial: bm.title ?? "", placeholder: "What’s here?", confirm: "Save", allowEmpty: had) {
        annotations.nameBookmark(book, bm.id, $0)
    }
}

/// Delete a highlight, saying what goes with it.
func confirmDelete(_ book: String, _ h: Highlight) {
    let commented = !Friends.shared.commentsOnMine(h.id).isEmpty
    let title =
        switch (hasNote(h), commented) {
        case (true, true): "Delete highlight, its note and the comments?"
        case (false, true): "Delete highlight and the comments on it?"
        case (true, false): "Delete highlight and its note?"
        case (false, false): "Delete highlight?"
        }
    Alerts.alert(title, nil, [AlertButton("Cancel", .cancel), AlertButton("Delete", .destructive) { annotations.removeHighlight(book, h.id) }])
}

func shareQuote(_ book: String, _ h: Highlight) {
    guard let b = AppModel.shared.library.book(book) else { return }
    QuoteCards.show(Quote(text: h.text, title: b.title, author: b.author, bookId: b.id, note: h.note))
}

/// What a menu offers for it.
struct KeptMenu: View {
    let book: String
    let k: Kept
    let c: AppColors
    let open: () -> Void

    var body: some View {
        Button(action: open) { Label("Open in book", systemImage: "book") }
        switch k {
        case .passage(let h):
            Button { askNote(book, h, c) } label: { Label(hasNote(h) ? "Edit note" : "Add note", systemImage: "square.and.pencil") }
            Button { Clipboard.copy(hasNote(h) ? "\(h.text)\n\n\(h.note ?? "")" : h.text) } label: { Label("Copy", systemImage: "doc.on.doc") }
            Button { shareQuote(book, h) } label: { Label("Share", systemImage: "square.and.arrow.up") }
            Button(role: .destructive) { confirmDelete(book, h) } label: { Label("Delete highlight", systemImage: "trash") }
        case .page(let bm):
            Button { askName(book, bm) } label: { Label(bm.title != nil ? "Rename" : "Add a name", systemImage: "square.and.pencil") }
            Button(role: .destructive) { annotations.removeBookmark(book, bm.id) } label: { Label("Delete bookmark", systemImage: "trash") }
        }
    }
}

/// What a screen reader says for it.
func keptLabel(_ k: Kept, _ place: String) -> String {
    let parts: [String] =
        switch k {
        case .passage(let h): [hasNote(h) ? "Note: \(h.note ?? "")" : "", h.text, place]
        case .page(let bm): ["Bookmark", bm.title ?? "", bm.snippet, place]
        }
    return parts.filter { !$0.isEmpty }.joined(separator: ", ")
}

struct KeptCard: View {
    let k: Kept
    let place: String
    let c: AppColors

    var body: some View {
        switch k {
        case .passage(let h):
            QuoteCard(color: highlightSwiftColor(h.color, dark: c.dark), text: h.text, note: hasNote(h) ? h.note : nil, under: place, lines: 5, c: c)
        case .page(let bm):
            let name = bm.title
            VStack(alignment: .leading, spacing: 6) {
                if let name { Text(name).font(.app(19, .semibold)).foregroundStyle(c.text) }
                Text(bm.snippet.isEmpty ? "…" : bm.snippet).font(.quote(name != nil ? 15 : 17)).lineSpacing(4)
                    .foregroundStyle(name != nil ? c.secondary : c.text).lineLimit(2)
                if !place.isEmpty { Text(place).font(.app(15)).foregroundStyle(c.secondary).lineLimit(1) }
            }
            .multilineTextAlignment(.leading)
            .frame(maxWidth: .infinity, alignment: .leading)
            .padding(.leading, 52).padding(.trailing, 18).padding(.top, 14).padding(.bottom, 16)
            .background(c.card)
            .overlay(alignment: .topLeading) { RibbonShape().fill(RIBBON_RED).frame(width: 19, height: 44).padding(.leading, 18) }
            .clipShape(RoundedRectangle(cornerRadius: 4))
            .contentShape(Rectangle())
        }
    }
}

/// "Add note" / "Edit note". Emptying an existing note removes it.
private struct NoteEditor: View {
    let highlight: Highlight
    let c: AppColors
    let onSave: (String) -> Void
    @Environment(\.dismiss) private var dismiss
    @State private var text = ""
    @FocusState private var focused: Bool

    var body: some View {
        let had = hasNote(highlight)
        NavigationStack {
            VStack(alignment: .leading, spacing: 12) {
                Text(highlight.text).font(.quote(15)).foregroundStyle(c.secondary).lineLimit(3)
                TextField("Your note", text: $text, axis: .vertical)
                    .font(.app(.body)).foregroundStyle(c.text).tint(c.accent)
                    .lineLimit(4...12)
                    .focused($focused)
                    .padding(12)
                    .background(c.bg, in: RoundedRectangle(cornerRadius: 10))
                Spacer(minLength: 0)
            }
            .padding(20)
            .background(c.card)
            .navigationTitle(had ? "Edit note" : "Add note")
            .navigationBarTitleDisplayMode(.inline)
            .toolbar {
                ToolbarItem(placement: .cancellationAction) { Button("Cancel") { dismiss() } }
                ToolbarItem(placement: .confirmationAction) {
                    Button("Save") {
                        onSave(text.trimmed)
                        dismiss()
                    }
                    .disabled(text.trimmed.isEmpty && !had)
                }
            }
        }
        .tint(c.text)
        .onAppear {
            text = highlight.note ?? ""
            focused = true
        }
    }
}

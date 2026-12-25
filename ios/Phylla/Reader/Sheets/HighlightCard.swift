import PhyllaCore
import SwiftUI

// A highlight tapped on the page: its note first, then the words, and what can
// be done with it.

/// Highlighted words beside a bar in the highlight's colour.
struct BarredQuote: View {
    let text: String
    let color: HighlightColor
    let c: AppColors
    var lines = 6

    var body: some View {
        Text(text).font(.quote(15)).lineSpacing(4).foregroundStyle(c.secondary).lineLimit(lines).padding(.leading, 17)
            .overlay(alignment: .leading) { RoundedRectangle(cornerRadius: 3).fill(highlightSwiftColor(color, dark: c.dark)).frame(width: 5) }
    }
}

struct HighlightCard: View {
    let book: String
    let h: Highlight
    /// "Letter 2, page 9".
    let place: String
    let c: AppColors
    let onClose: () -> Void
    @State private var height: CGFloat = 300

    var body: some View {
        ScrollView {
            VStack(alignment: .leading, spacing: 12) {
                HStack {
                    Text(place).font(.app(15)).foregroundStyle(c.secondary).lineLimit(1)
                    Spacer(minLength: 8)
                    Button(action: onClose) { Image(systemName: "xmark").font(.system(size: 17, weight: .semibold)).frame(width: 44, height: 44).contentShape(Rectangle()) }
                        .accessibilityLabel("Close").padding(.trailing, -12)
                }
                if hasNote(h) { Text(h.note ?? "").font(.app(21, .semibold)).fixedSize(horizontal: false, vertical: true) }
                BarredQuote(text: h.text, color: h.color, c: c)
                c.border.frame(height: 1).padding(.top, 2)
                HStack(spacing: 0) {
                    ForEach(HighlightColor.allCases, id: \.self) { k in
                        let on = k == h.color
                        Button {
                            Haptics.select()
                            AppModel.shared.library.annotations.updateHighlight(book, h.id, color: k)
                        } label: {
                            Circle().fill(highlightSwiftColor(k, dark: c.dark)).frame(width: 24, height: 24)
                                .padding(4).overlay(Circle().strokeBorder(on ? c.text : .clear, lineWidth: 2))
                                .frame(width: 44, height: 44).contentShape(Rectangle())
                        }
                        .accessibilityLabel("Highlight colour \(k.rawValue)")
                        .accessibilityAddTraits(on ? .isSelected : [])
                    }
                    Spacer(minLength: 0)
                    icon("square.and.arrow.up", "Share") { shareQuote(book, h) }
                    icon("trash", "Delete highlight") { confirmDelete(book, h) }
                }
                .padding(.horizontal, -10)
                WideButton(label: hasNote(h) ? "Edit note" : "Add note", c: c) { askNote(book, h, c) }
            }
            .buttonStyle(.plain)
            .foregroundStyle(c.text)
            .padding(.horizontal, 20).padding(.top, 16).padding(.bottom, 8)
            .onGeometryChange(for: CGFloat.self) { $0.size.height } action: { height = $0 }
        }
        .scrollBounceBehavior(.basedOnSize)
        // As tall as what's in it.
        .presentationDetents([.height(height)])
    }

    private func icon(_ name: String, _ label: String, _ action: @escaping () -> Void) -> some View {
        Button(action: action) { Image(systemName: name).font(.system(size: 19)).frame(width: 44, height: 44).contentShape(Rectangle()) }.accessibilityLabel(label)
    }
}

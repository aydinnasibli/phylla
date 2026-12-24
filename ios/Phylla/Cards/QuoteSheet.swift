import PhyllaCore
import SwiftUI
import UIKit

// A quote as a picture to share: pick a colour, send it, or send the plain text.

enum QuoteCards {
    /// Shown over whatever is on top (the reader, a sheet, a screen), like the share sheet.
    static func show(_ q: Quote) {
        guard !q.text.trimmed.isEmpty, let top = Alerts.topController() else { return }
        let vc = UIHostingController(rootView: QuoteSheet(q: q))
        vc.sheetPresentationController?.detents = [.large()]
        vc.sheetPresentationController?.prefersGrabberVisible = true
        top.present(vc, animated: true)
    }
}

private struct QuoteSheet: View {
    let q: Quote
    @Environment(\.colorScheme) private var scheme
    @Environment(\.dismiss) private var dismiss
    @AppStorage("quoteCardStyle") private var saved = CardStyle.paper.rawValue

    var body: some View {
        let c = AppColors.of(scheme)
        let style = CardStyle(rawValue: saved) ?? .paper
        let image = CardImages.quote(q, style)
        NavigationStack {
            VStack(spacing: 18) {
                Image(uiImage: image).resizable().scaledToFit()
                    .clipShape(RoundedRectangle(cornerRadius: 14))
                    .overlay(RoundedRectangle(cornerRadius: 14).stroke(c.border, lineWidth: hairline))
                    .frame(maxWidth: 420, maxHeight: .infinity)
                    .accessibilityLabel("“\(q.text)”, \(q.title)")
                CardStylePicker(styles: CardStyle.allCases, bookId: q.bookId, selected: style, c: c) { saved = $0.rawValue }
                VStack(spacing: 4) {
                    WideButton(label: "Share picture", c: c) { CardImages.share(image, "Quote.png") }
                    Button { Alerts.share([q.plain]) } label: {
                        Text("Share as text").font(.app(17, .semibold)).foregroundStyle(c.text).frame(maxWidth: .infinity, minHeight: 44)
                    }
                }
            }
            .padding(.horizontal, 20).padding(.vertical, 12)
            .readableColumn()
            .frame(maxHeight: .infinity)
            .background(c.elevated)
            .navigationTitle("Share quote")
            .navigationBarTitleDisplayMode(.inline)
            .toolbar { ToolbarItem(placement: .cancellationAction) { Button("Close") { dismiss() } } }
        }
        .tint(c.text)
    }
}

/// The colours a card can have, as round swatches.
struct CardStylePicker: View {
    let styles: [CardStyle]
    let bookId: String
    let selected: CardStyle
    let c: AppColors
    let onPick: (CardStyle) -> Void

    var body: some View {
        HStack(spacing: 10) {
            ForEach(styles, id: \.self) { s in
                Button {
                    Haptics.select()
                    onPick(s)
                } label: {
                    Circle().fill(Color(uiColor: s.background(bookId))).frame(width: 32, height: 32)
                        .overlay(Circle().stroke(c.border, lineWidth: 1))
                        .padding(4)
                        .overlay(Circle().stroke(s == selected ? c.accent : .clear, lineWidth: 2.5))
                        .frame(width: 48, height: 48)
                }
                .accessibilityLabel("\(s.label) colour")
                .accessibilityAddTraits(s == selected ? .isSelected : [])
            }
        }
        .buttonStyle(.plain)
    }
}

/// The main button of a screen: as wide as its column, in the accent colour.
struct WideButton: View {
    let label: String
    let c: AppColors
    let action: () -> Void

    var body: some View {
        Button(action: action) {
            Text(label).font(.app(19, .bold)).foregroundStyle(c.accentText)
                .frame(maxWidth: .infinity, minHeight: 54)
                .background(c.accent, in: Capsule())
        }
        .buttonStyle(CardPress())
    }
}

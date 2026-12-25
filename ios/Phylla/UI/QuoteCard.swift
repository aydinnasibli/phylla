import SwiftUI

/// A line kept from a book: a white card under a strip in the highlight's colour.
struct QuoteCard: View {
    let color: Color
    let text: String
    let note: String?
    let under: String
    var lines: Int?
    let c: AppColors

    var body: some View {
        VStack(alignment: .leading, spacing: 0) {
            color.frame(height: 8)
            VStack(alignment: .leading, spacing: 8) {
                // One's own words first: they're what's looked for.
                if let note {
                    Text(note).font(.app(19, .semibold)).foregroundStyle(c.text)
                    Text("“\(text)”").font(.quote(15)).lineSpacing(4).foregroundStyle(c.secondary).lineLimit(min(lines ?? 3, 3))
                } else {
                    Text("“\(text)”").font(.quote(18)).lineSpacing(5).foregroundStyle(c.text).lineLimit(lines)
                }
                if !under.isEmpty { Text(under).font(.app(15)).foregroundStyle(c.secondary).lineLimit(1) }
            }
            .multilineTextAlignment(.leading)
            .padding(.horizontal, 18).padding(.top, 14).padding(.bottom, 16)
        }
        .frame(maxWidth: .infinity, alignment: .leading)
        .background(c.card)
        .clipShape(RoundedRectangle(cornerRadius: 4))
        .contentShape(Rectangle())
    }
}

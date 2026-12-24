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
                Text("“\(text)”").font(.quote(18)).lineSpacing(5).foregroundStyle(c.text).lineLimit(lines)
                if !under.isEmpty { Text(under).font(.app(15)).foregroundStyle(c.secondary).lineLimit(1) }
                if let note { Text(note).font(.app(17, .semibold)).foregroundStyle(c.text) }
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

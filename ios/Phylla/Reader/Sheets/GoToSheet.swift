import PhyllaCore
import SwiftUI

// "Go to page": type a page number (or a percentage) and go there.

/// The page shown, for "Go to page".
struct GoToPage {
    var page: Int
    var total: Int
    var approx: Bool
    var ready: Int
}

private enum GoUnit { case page, percent }

private let DANGER = Color(rgb: 0xDD3333)

/// Go to a page or a percentage. `preparing`: the book is still being converted (percent done), else nil.
struct GoToSheet: View {
    let t: ThemeColors
    let page: GoToPage?
    let preparing: Int?
    let fraction: Double
    let onClose: () -> Void
    let onGo: (Double, Int?) -> Void
    @State private var unit = GoUnit.page
    @State private var text = ""
    @State private var problem: String?
    @FocusState private var focused: Bool

    var body: some View {
        // Scroll mode has no page numbers: percentages only.
        let by = page != nil ? unit : .percent
        let pct = Int(jsRound(fraction * 100))
        VStack(alignment: .leading, spacing: 14) {
            HStack {
                Text("Go to page").font(.app(.headline)).foregroundStyle(t.text)
                Spacer()
                SheetCloseButton(t: t, action: onClose).padding(.trailing, -8)
            }
            Text(page.map { "You’re on page \($0.page) of \($0.approx ? "~" : "")\($0.total) · \(pct)%" } ?? "You’re at \(pct)%")
                .font(.app(.subheadline)).foregroundStyle(t.muted)
            if page != nil {
                Segmented(
                    value: unit, options: [.page, .percent],
                    onPick: {
                        unit = $0
                        text = ""
                        problem = nil
                    }, track: t.bg, thumb: t.accent, itemPadding: EdgeInsets(top: 7, leading: 18, bottom: 7, trailing: 18),
                    accessibility: { $0 == .page ? "By page number" : "By percentage" }
                ) { u, on in
                    Text(u == .page ? "Page" : "Percent").font(.app(.subheadline, .semibold)).foregroundStyle(on ? t.accentText : t.text)
                }
            }
            HStack {
                TextField(
                    "", text: $text,
                    prompt: Text(by == .page && page != nil ? "1–\(page!.approx ? "~" : "")\(page!.total)" : "0–100").foregroundStyle(t.muted)
                )
                .font(.app(.title, .semibold)).foregroundStyle(t.text).tint(t.accent)
                .multilineTextAlignment(.center)
                .keyboardType(.numberPad)
                .focused($focused)
                .onSubmit { go(by) }
                .onChange(of: text) { _, v in
                    let digits = String(v.filter(\.isASCIIDigit).prefix(7))
                    if digits != v { text = digits }
                    problem = nil
                }
                .accessibilityLabel(by == .page ? "Page number" : "Percentage")
                if by == .percent { Text("%").font(.app(.title2, .semibold)).foregroundStyle(t.muted) }
            }
            .padding(.horizontal, 16).padding(.vertical, 10)
            .background(t.bg, in: RoundedRectangle(cornerRadius: 12))
            .overlay(RoundedRectangle(cornerRadius: 12).stroke(problem != nil ? DANGER : t.border, lineWidth: 1))
            if let problem { Text(problem).font(.app(.subheadline)).foregroundStyle(DANGER) }
            HStack(spacing: 10) {
                Button(action: onClose) {
                    Text("Cancel").font(.app(.callout)).foregroundStyle(t.text).frame(maxWidth: .infinity).padding(.vertical, 12)
                        .background(t.bg, in: RoundedRectangle(cornerRadius: 10))
                }
                Button { go(by) } label: {
                    Text("Go").font(.app(.callout, .bold)).foregroundStyle(t.accentText).frame(maxWidth: .infinity).padding(.vertical, 12)
                        .background(t.accent, in: RoundedRectangle(cornerRadius: 10))
                }
            }
            .buttonStyle(PressDim())
        }
        .padding(20)
        .frame(maxHeight: .infinity, alignment: .top)
        .onAppear { focused = true }
    }

    private func go(_ by: GoUnit) {
        guard let f = parseGoTo(by == .percent ? "\(text)%" : text, page?.total) else {
            problem = by == .page && page != nil ? "Enter a page from 1 to \(page!.total)." : "Enter a percentage from 0 to 100."
            return
        }
        // A part not converted yet: stay here (going to the last page converted would be somewhere else).
        let ready = by == .page ? (Int(text) ?? 0) <= (page?.ready ?? Int.max) : preparing == nil || f <= Double(preparing!) / 100
        if !ready {
            problem = "That part is still being prepared (\(preparing ?? 0)%)."
            return
        }
        onGo(f, by == .page && page != nil ? Int(text) : nil)
    }
}

extension Character {
    var isASCIIDigit: Bool { isASCII && isNumber }
}

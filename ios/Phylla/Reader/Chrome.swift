import PhyllaCore
import SwiftUI

// The bars shown over the page when you tap the middle of the screen.

/// The least a button is to the finger, both ways.
let TARGET: CGFloat = 44

/// A text size that grows with the phone's text size only up to `max` times.
func cappedSize(_ size: CGFloat, _ max: CGFloat) -> CGFloat { min(size * max, UIFontMetrics.default.scaledValue(for: size)) }

/// A sheet's close button: the round one iOS sheets use, in the reader theme's colours.
struct SheetCloseButton: View {
    let t: ThemeColors
    var label = "Close"
    let action: () -> Void

    var body: some View {
        Button(action: action) {
            Image(systemName: "xmark").font(.system(size: 13, weight: .bold)).foregroundStyle(t.muted)
                .frame(width: 30, height: 30).background(t.border.opacity(0.6), in: Circle())
                .frame(width: TARGET, height: TARGET)
                .contentShape(Rectangle())
        }
        .buttonStyle(.plain)
        .accessibilityLabel(label)
    }
}

struct ChromeActions {
    var onBack: () -> Void
    var onAuto: () -> Void
    /// Who else is reading it; nil: nobody.
    var onFriends: (() -> Void)?
    var onListen: () -> Void
    var onSearch: () -> Void
    var onBookmark: () -> Void
    var onContents: () -> Void
    var onDisplay: () -> Void
    var onHighlight: () -> Void
    var onSeek: (Double) -> Void
    var onGoTo: () -> Void
    /// Previous / next chapter; nil when there is none that way.
    var onPrevChapter: (() -> Void)?
    var onNextChapter: (() -> Void)?
}

struct ChromeBars: View {
    let visible: Bool
    let t: ThemeColors
    let safe: Area
    let title: String
    let chapter: String?
    let chapterAt: (Double) -> String?
    let fraction: Double
    let info: String
    let infoAt: (Double) -> String
    let pageLabel: ((Double) -> String)?
    let bookmarked: Bool
    let autoLabel: String
    let a: ChromeActions
    @State private var drag: Double?
    @Environment(\.accessibilityReduceMotion) private var still

    var body: some View {
        let shown = drag ?? fraction
        let labelSize = cappedSize(11, 1.3)
        let small = cappedSize(12, 1.3)
        VStack(spacing: 0) {
            if visible {
                HStack(spacing: 4) {
                    Button(action: a.onBack) { Image(systemName: "chevron.backward").font(.system(size: 20, weight: .semibold)).frame(width: TARGET, height: TARGET) }
                        .accessibilityLabel("Back to library")
                    Text(title).font(.app(15, .semibold)).lineLimit(1).frame(maxWidth: .infinity).padding(.leading, TARGET)
                    if let onFriends = a.onFriends {
                        Button(action: onFriends) { Image(systemName: "person.2").font(.system(size: 18)).frame(width: TARGET, height: TARGET) }
                            .accessibilityLabel("Reading together")
                    }
                    Button(action: a.onListen) { Image(systemName: "headphones").font(.system(size: 20)).frame(width: TARGET, height: TARGET) }
                        .accessibilityLabel("Listen")
                    Button(action: a.onAuto) { Image(systemName: "play.circle").font(.system(size: 22)).frame(width: TARGET, height: TARGET) }
                        .accessibilityLabel(autoLabel)
                }
                .foregroundStyle(t.text)
                .padding(.leading, safe.left + 8).padding(.trailing, safe.right + 8)
                .padding(.top, safe.top + 4).padding(.bottom, 8)
                .background(t.chrome)
                .overlay(alignment: .bottom) { t.border.frame(height: hairline) }
                .contentShape(Rectangle())
                .geometryGroup()
                .transition(still ? .opacity : .move(edge: .top).combined(with: .opacity))
            }
            Spacer(minLength: 0).allowsHitTesting(false)
            if visible {
                VStack(spacing: 0) {
                    HStack(spacing: 8) {
                        chapterButton("backward.end", "Previous chapter", a.onPrevChapter)
                        Text((drag != nil ? chapterAt(shown) : chapter) ?? " ").font(.app(14, .semibold)).lineLimit(1)
                            .frame(maxWidth: .infinity)
                        chapterButton("forward.end", "Next chapter", a.onNextChapter)
                    }
                    Slider(
                        value: Binding(get: { drag ?? fraction }, set: { drag = $0 }), in: 0...1,
                        onEditingChanged: { editing in
                            if !editing, let d = drag { a.onSeek(d) }
                        }
                    )
                    .tint(t.accent)
                    .frame(height: 40)
                    .accessibilityLabel("Place in book")
                    ViewThatFits(in: .horizontal) {
                        HStack(spacing: 12) {
                            goTo(shown, small)
                            infoText(shown, small).frame(minWidth: 150, maxWidth: .infinity, alignment: .trailing)
                        }
                        VStack(alignment: .trailing, spacing: 4) {
                            goTo(shown, small)
                            infoText(shown, small)
                        }
                        .frame(maxWidth: .infinity, alignment: .trailing)
                    }
                    HStack(spacing: 0) {
                        tool("list.bullet", "Contents", labelSize, t.text, a.onContents)
                        tool("magnifyingglass", "Search", labelSize, t.text, a.onSearch)
                        tool(bookmarked ? "bookmark.fill" : "bookmark", "Bookmark", labelSize, bookmarked ? t.accent : t.text, a.onBookmark)
                        tool("highlighter", "Highlight", labelSize, t.text, a.onHighlight)
                        tool("textformat.size", "Display", labelSize, t.text, a.onDisplay)
                    }
                    .padding(.top, 10)
                    .overlay(alignment: .top) { t.border.frame(height: hairline) }
                    .padding(.top, 2)
                }
                .foregroundStyle(t.text)
                .padding(.leading, safe.left + 18).padding(.trailing, safe.right + 18)
                .padding(.top, 4).padding(.bottom, safe.bottom + 8)
                .background(t.chrome)
                .overlay(alignment: .top) { t.border.frame(height: hairline) }
                .contentShape(Rectangle())
                // As one piece: the row of ViewThatFits would stay in its place while the bar slides.
                .geometryGroup()
                .transition(still ? .opacity : .move(edge: .bottom).combined(with: .opacity))
            }
        }
        .animation(.easeOut(duration: visible ? 0.16 : 0.12), value: visible)
        .onChange(of: fraction) { drag = nil }
        .onChange(of: visible) { drag = nil }
    }

    private func goTo(_ shown: Double, _ size: CGFloat) -> some View {
        Button(action: a.onGoTo) {
            HStack(spacing: 6) {
                Image(systemName: "number").font(.system(size: 12, weight: .semibold)).foregroundStyle(t.accent)
                Text((pageLabel.map { "\($0(shown)) · " } ?? "") + "\(fixed1(shown * 100))%").font(.app(size, .semibold))
                    .foregroundStyle(t.text).lineLimit(1)
            }
            .padding(.horizontal, 10).padding(.vertical, 5)
            .overlay(RoundedRectangle(cornerRadius: 14).stroke(t.accent, lineWidth: 1))
            .frame(minHeight: TARGET)
            .fixedSize()
        }
        .accessibilityLabel("Go to page")
    }

    private func infoText(_ shown: Double, _ size: CGFloat) -> some View {
        Text(drag != nil ? infoAt(shown) : info).font(.app(size)).foregroundStyle(t.muted).multilineTextAlignment(.trailing).lineLimit(2)
    }

    private func chapterButton(_ icon: String, _ label: String, _ action: (() -> Void)?) -> some View {
        Button { action?() } label: { Image(systemName: icon).font(.system(size: 17)).frame(width: TARGET, height: TARGET) }
            .disabled(action == nil)
            .opacity(action == nil ? 0.3 : 1)
            .accessibilityLabel(label)
    }

    private func tool(_ icon: String, _ label: String, _ size: CGFloat, _ color: Color, _ action: @escaping () -> Void) -> some View {
        Button(action: action) {
            VStack(spacing: 3) {
                Image(systemName: icon).font(.system(size: 20)).frame(height: 24)
                Text(label).font(.app(size)).lineLimit(1)
            }
            .foregroundStyle(color)
            .frame(minWidth: 58, maxWidth: .infinity)
            .padding(.vertical, 2)
            .contentShape(Rectangle())
        }
        .buttonStyle(.plain)
    }
}

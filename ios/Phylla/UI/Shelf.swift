import PhyllaCore
import SwiftUI

// The furniture of the app's screens: books standing on shelves, the ribbon
// that hangs from one, round buttons, and the head of a screen.

/// A screen's side margin.
let WALL: CGFloat = 24
/// How tall a shelf of spines is, with a little air above the tallest.
let SPINE_SHELF: CGFloat = 176
/// The covers facing out: the book being read, and the ones beside it.
let COVER_BIG: CGFloat = 154
let COVER_SMALL: CGFloat = 112

struct Board: View {
    let c: AppColors

    var body: some View {
        VStack(spacing: 0) {
            // As backgrounds, they run on under the notch when the phone is sideways.
            Color.clear.frame(height: 12).background(c.board, ignoresSafeAreaEdges: .horizontal)
            Color.clear.frame(height: 6).background(c.edge, ignoresSafeAreaEdges: .horizontal)
        }
        .accessibilityHidden(true)
    }
}

/// Books in a row on a board, to scroll sideways.
struct Shelf<Books: View>: View {
    let c: AppColors
    var height: CGFloat = SPINE_SHELF
    var spacing: CGFloat = 3
    @ViewBuilder let books: () -> Books

    var body: some View {
        VStack(spacing: 0) {
            ScrollView(.horizontal, showsIndicators: false) {
                LazyHStack(alignment: .bottom, spacing: spacing) { books() }
                    .frame(height: height, alignment: .bottom)
                    .padding(.horizontal, WALL)
            }
            .frame(height: height)
            // Ribbons hang over the board.
            .scrollClipDisabled()
            .zIndex(1)
            Board(c: c)
        }
    }
}

extension View {
    /// The thin line around every book: it keeps pale ones off a pale wall.
    func bookEdge(_ radius: CGFloat = 3) -> some View {
        overlay(RoundedRectangle(cornerRadius: radius).strokeBorder(Color(rgb: UInt32(INK), alpha: 0.16), lineWidth: 1))
    }
}

/// A book seen from its side.
struct Spine: View {
    let title: String
    let width: CGFloat
    let height: CGFloat
    /// 0xRRGGBB
    let color: Int

    var body: some View {
        let two = spineTwoLines(title)
        let band = Color(rgb: UInt32(bandOn(color)))
        ZStack {
            Color(rgb: UInt32(color))
            VStack {
                band.frame(height: 4)
                Spacer(minLength: 0)
                band.frame(height: 4)
            }
            .padding(.vertical, 9)
            Text(title)
                .font(.app(spineTextSize(width, title), .semibold))
                .foregroundStyle(Color(rgb: UInt32(textOn(color))))
                .multilineTextAlignment(.center)
                .lineLimit(two ? 2 : 1)
                .lineSpacing(-1)
                .minimumScaleFactor(0.6)
                .frame(width: height - 38, height: width - 4)
                .rotationEffect(.degrees(90))
                .frame(width: width, height: height)
                .allowsHitTesting(false)
        }
        .frame(width: width, height: height)
        .clipShape(RoundedRectangle(cornerRadius: 3))
        .bookEdge()
        // The title's box before it's turned is wider than the spine: a touch there is the next book's.
        .contentShape([.interaction, .accessibility], Rectangle())
    }
}

/// A bookmark's ribbon, on a page and in lists.
let RIBBON_RED = Color(rgb: 0xC4371F)

nonisolated struct RibbonShape: Shape {
    func path(in r: CGRect) -> Path {
        Path { p in
            p.move(to: r.origin)
            p.addLine(to: CGPoint(x: r.maxX, y: r.minY))
            p.addLine(to: CGPoint(x: r.maxX, y: r.maxY))
            p.addLine(to: CGPoint(x: r.midX, y: r.maxY - r.width * 0.24))
            p.addLine(to: CGPoint(x: r.minX, y: r.maxY))
            p.closeSubpath()
        }
    }
}

/// The ribbon hanging out of a book, with how far it's been read.
struct Ribbon: View {
    let percent: Double
    let fill: Color
    let ink: Color

    var body: some View {
        // A book just begun is not at 0%.
        Text("\(max(1, Int(jsRound(percent * 100))))%").font(.app(14, .bold)).foregroundStyle(ink)
            .frame(width: 38, height: 46).padding(.bottom, 0)
            .background(RibbonShape().fill(fill))
            .accessibilityHidden(true)
    }
}

extension View {
    /// A ribbon over a cover's foot, hanging past the board.
    func ribbon(_ percent: Double, _ c: AppColors, first: Bool) -> some View {
        overlay(alignment: first ? .bottomLeading : .bottomTrailing) {
            Ribbon(percent: percent, fill: first ? c.ribbon : RIBBON_RED, ink: first ? c.ribbonText : .white)
                .padding(.horizontal, 12).offset(y: 22)
        }
    }
}

/// The face of a round button.
struct RoundFace: View {
    let icon: String
    let c: AppColors
    var size: CGFloat = 44

    var body: some View {
        Image(systemName: icon).font(.system(size: size * 0.42, weight: .semibold)).foregroundStyle(c.bg)
            .frame(width: size, height: size).background(c.text, in: Circle()).contentShape(Circle())
    }
}

struct RoundButton: View {
    let icon: String
    let label: String
    let c: AppColors
    let action: () -> Void

    var body: some View {
        Button(action: action) { RoundFace(icon: icon, c: c) }.buttonStyle(CardPress()).accessibilityLabel(label)
    }
}

/// The head of one of the four main screens: its name and round buttons.
struct ScreenHead<Buttons: View>: View {
    let title: String
    let c: AppColors
    @ViewBuilder let buttons: () -> Buttons

    var body: some View {
        HStack(spacing: 8) {
            Text(title).font(.app(30, .bold)).foregroundStyle(c.text).lineLimit(1).minimumScaleFactor(0.7)
                .frame(maxWidth: .infinity, alignment: .leading)
                .accessibilityAddTraits(.isHeader)
            buttons()
        }
        .frame(minHeight: 46)
        .padding(.horizontal, WALL).padding(.top, 10).padding(.bottom, 12)
        .background(c.bg)
    }
}

/// A place to type what to look for, white and round.
struct SearchPill: View {
    let hint: String
    @Binding var text: String
    let c: AppColors

    var body: some View {
        HStack(spacing: 10) {
            Image(systemName: "magnifyingglass").font(.system(size: 17, weight: .medium)).foregroundStyle(c.secondary)
            TextField(hint, text: $text, prompt: Text(hint).foregroundStyle(c.secondary)).font(.app(17)).foregroundStyle(c.text).tint(c.text)
                .submitLabel(.search).autocorrectionDisabled()
            if !text.isEmpty {
                Button { text = "" } label: { Image(systemName: "xmark.circle.fill").foregroundStyle(c.secondary).frame(width: 40, height: 44) }
                    .accessibilityLabel("Clear")
            }
        }
        .padding(.leading, 18).padding(.trailing, text.isEmpty ? 18 : 6)
        .frame(minHeight: 46)
        .background(c.card, in: Capsule())
    }
}

/// The head while searching: the field and a way out.
struct SearchHead: View {
    let hint: String
    @Binding var text: String
    let c: AppColors
    let onClose: () -> Void
    @FocusState private var focused: Bool

    var body: some View {
        HStack(spacing: 8) {
            SearchPill(hint: hint, text: $text, c: c).focused($focused)
            RoundButton(icon: "xmark", label: "Close search", c: c, action: onClose)
        }
        .padding(.horizontal, WALL).padding(.top, 10).padding(.bottom, 12)
        .background(c.bg)
        .onAppear { focused = true }
    }
}

/// One of a few to choose from: filled when chosen.
struct Chip: View {
    let label: String
    let on: Bool
    let c: AppColors
    let action: () -> Void

    var body: some View {
        Button {
            Haptics.select()
            action()
        } label: {
            Text(label).font(.app(16, .semibold)).foregroundStyle(on ? c.bg : c.text).lineLimit(1)
                .padding(.horizontal, 16).frame(minHeight: 40)
                .background(on ? c.text : .clear, in: Capsule())
                .overlay(Capsule().strokeBorder(c.text, lineWidth: 2))
                .frame(minHeight: 44)
        }
        .buttonStyle(CardPress())
        .accessibilityAddTraits(on ? .isSelected : [])
    }
}

/// A shelf's name and what's on it.
struct ShelfTitle: View {
    let title: String
    var note = ""
    let c: AppColors

    var body: some View {
        HStack(alignment: .firstTextBaseline, spacing: 10) {
            Text(title).font(.app(20, .bold)).foregroundStyle(c.text).lineLimit(2).multilineTextAlignment(.leading).accessibilityAddTraits(.isHeader)
            Spacer(minLength: 0)
            Text(note).font(.app(16)).foregroundStyle(c.secondary).lineLimit(1)
        }
    }
}

/// A row of a white page: an icon, what it is, and what it says now.
struct RuleRow: View {
    let icon: String
    let label: String
    var value = ""
    var more = false
    var ink: Color?
    let c: AppColors

    var body: some View {
        HStack(spacing: 14) {
            Image(systemName: icon).font(.system(size: 19, weight: .medium)).frame(width: 26)
            Text(label).font(.app(18, .semibold)).multilineTextAlignment(.leading)
            Spacer(minLength: 0)
            Text(value).font(.app(17)).foregroundStyle(c.secondary).lineLimit(1)
            if more { Image(systemName: "chevron.right").font(.system(size: 15, weight: .semibold)) }
        }
        .foregroundStyle(ink ?? c.text)
        .frame(minHeight: 56)
        .contentShape(Rectangle())
        .accessibilityElement(children: .combine)
    }
}

/// The line between such rows.
struct Rule: View {
    let c: AppColors
    var body: some View { c.border.frame(height: 2) }
}

import PhyllaCore
import SwiftUI
import UIKit

// App-wide colours for everything outside the reading page (the page uses the
// reader themes in core's Settings). Text in them is at least 4.5:1 against
// what it's drawn on. The same values as the Android app.

struct AppColors {
    let bg: Color
    let card: Color
    let elevated: Color
    let text: Color
    let secondary: Color
    let border: Color
    let accent: Color
    /// Text on an accent-coloured button.
    let accentText: Color
    let danger: Color
    let dangerText: Color
    let chip: Color
    let dark: Bool
    /// A shelf's board and the edge under it.
    var board = Color(rgb: 0xE8D5A9)
    var edge = Color(rgb: 0xC9AE76)

    /// The current book's ribbon, and what's written on it.
    var ribbon: Color { dark ? accent : text }
    var ribbonText: Color { dark ? accentText : bg }
    /// A switch that's on: its knob is white.
    var switchOn: Color { dark ? SWITCH_GREEN : text }

    static let light = AppColors(
        bg: Color(rgb: 0xFBF4E2), card: Color(rgb: 0xFFFDF7), elevated: Color(rgb: 0xFFFDF7), text: Color(rgb: UInt32(INK)), secondary: Color(rgb: 0x5F634D),
        border: Color(rgb: 0xEFE5CB), accent: Color(rgb: 0x2F6B3F), accentText: Color(rgb: 0xFFFFFF), danger: Color(rgb: 0xB42318),
        dangerText: Color(rgb: 0xFFFFFF), chip: Color(rgb: 0xEFE5CB), dark: false)

    // Dark text on the light accent and danger fills: white on them is under 3:1.
    static let darkColors = AppColors(
        bg: Color(rgb: 0x1D1F16), card: Color(rgb: 0x12130D), elevated: Color(rgb: 0x12130D), text: Color(rgb: 0xF6EFDC), secondary: Color(rgb: 0xBDB69D),
        border: Color(rgb: 0x38392A), accent: Color(rgb: 0xA9CF8F), accentText: Color(rgb: 0x12130D), danger: Color(rgb: 0xFF8A7E),
        dangerText: Color(rgb: 0x12130D), chip: Color(rgb: 0x38392A), dark: true, board: Color(rgb: 0x6B5D3C), edge: Color(rgb: 0x12130D))

    static func of(_ scheme: ColorScheme) -> AppColors { scheme == .dark ? darkColors : light }
}

/// A switch that's on where the accent is too pale for its white knob.
let SWITCH_GREEN = Color(rgb: 0x5F9150)

/// A friend's note, and the ink on it: the same yellow in light and dark.
let STICKY = Color(rgb: 0xF3CF72)
let STICKY_INK = Color(rgb: UInt32(INK))

extension Color {
    init(rgb: UInt32, alpha: Double = 1) {
        self.init(
            .sRGB, red: Double((rgb >> 16) & 0xFF) / 255, green: Double((rgb >> 8) & 0xFF) / 255, blue: Double(rgb & 0xFF) / 255, opacity: alpha)
    }

    /// "#RGB", "#RRGGBB" or "#RRGGBBAA" (CSS order); black if it isn't one.
    init(hex: String) {
        self.init(uiColor: UIColor(hex: hex))
    }
}

extension UIColor {
    convenience init(hex: String) {
        var h = hex.hasPrefix("#") ? String(hex.dropFirst()) : hex
        if h.count == 3 || h.count == 4 { h = h.map { "\($0)\($0)" }.joined() }
        let v = UInt64(h, radix: 16) ?? 0
        switch h.count {
        case 6:
            self.init(
                red: CGFloat((v >> 16) & 0xFF) / 255, green: CGFloat((v >> 8) & 0xFF) / 255, blue: CGFloat(v & 0xFF) / 255, alpha: 1)
        case 8:
            self.init(
                red: CGFloat((v >> 24) & 0xFF) / 255, green: CGFloat((v >> 16) & 0xFF) / 255, blue: CGFloat((v >> 8) & 0xFF) / 255,
                alpha: CGFloat(v & 0xFF) / 255)
        default:
            self.init(white: 0, alpha: 1)
        }
    }
}

/// A highlight colour as drawn on a light or dark page.
func highlightSwiftColor(_ color: HighlightColor, dark: Bool) -> Color { Color(hex: color.hex(dark: dark)) }

/// The reader theme's colours, ready to draw with.
struct ThemeColors {
    let bg: Color
    let text: Color
    let muted: Color
    let chrome: Color
    let border: Color
    let accent: Color
    /// The accent faint behind a search hit, and fainter behind a chosen chip.
    let accentHit: Color
    let accentTint: Color
    /// Text on an accent-coloured button.
    let accentText: Color
    let dark: Bool

    init(_ t: Theme) {
        bg = Color(hex: t.bg)
        text = Color(hex: t.text)
        muted = Color(hex: t.muted)
        chrome = Color(hex: t.chrome)
        border = Color(hex: t.border)
        accent = Color(hex: t.accent)
        accentHit = Color(hex: t.accent + "44")
        accentTint = Color(hex: t.accent + "22")
        accentText = t.accent == BARS_PALE_GREEN ? Color(rgb: UInt32(INK)) : .white
        dark = t.dark
    }
}

/// The widest a screen of text and rows gets (book details, highlights & notes, sheets), so that on an
/// iPad or a phone on its side text keeps a readable line length.
let COLUMN_WIDTH: CGFloat = 680

/// Room between books in the grid, and the library's side margin.
let GAP: CGFloat = 16

/// Lines between rows and along bars.
let hairline: CGFloat = 0.5

extension View {
    /// Content kept to COLUMN_WIDTH, centred.
    func readableColumn() -> some View { frame(maxWidth: COLUMN_WIDTH).frame(maxWidth: .infinity) }
}

import Foundation

// Where the text goes in the reader's web view, for a window, its safe-area
// insets, the margin and the text.

public let HEADER = 30.0
public let FOOTER = 30.0
/// The header and footer have a fixed height: their text grows with the phone's text size only this far.
public let META_SCALE = 1.4
/// A finger's reach: the highlight tool's buttons are touched this far up, where the screen has the room.
private let REACH = 44.0

public struct ToolBar: Sendable, Equatable {
    public var height: Double
    public var row: Double
    public var reach: Double
}

/// The highlight tool's bar, across the top of the screen down to `height`,
/// its buttons drawn in a row `row` high at its foot. Page mode: over the
/// header; scroll mode: the text is moved down below the bar.
public func toolBar(_ top: Double, _ mode: ReadMode) -> ToolBar {
    if mode == .scroll { return ToolBar(height: top + REACH, row: REACH, reach: REACH) }
    return ToolBar(height: top + HEADER, row: HEADER, reach: min(top + HEADER, REACH))
}

public struct Insets: Sendable, Equatable {
    public var top: Double
    public var bottom: Double
    public var left: Double
    public var right: Double

    public init(top: Double, bottom: Double, left: Double, right: Double) {
        self.top = top
        self.bottom = bottom
        self.left = left
        self.right = right
    }
}

/// What decides how long a line of the book's text is.
public struct TypeMetrics: Sendable, Equatable {
    public var fontSize: Double
    public var font: String?
    public var letterSpacing: Double?

    public init(fontSize: Double, font: String? = nil, letterSpacing: Double? = nil) {
        self.fontSize = fontSize
        self.font = font
        self.letterSpacing = letterSpacing
    }
}

/// A line holds at most about this many characters, as in a printed book; wider screens get wider margins.
public let MEASURE = 70.0
/// Screens at least this wide are kept to MEASURE.
private let WIDE = 600.0
/// Two pages side by side on a screen held upright only when each line still holds this many.
private let TWO_PAGES = 50.0
/// Characters a line holds per em of its width, by reading font.
private let CHARS_PER_EM: [String: Double] = ["literata": 2.0, "merriweather": 1.98, "lora": 2.05, "opensans": 2.06, "ptserif": 2.16, "garamond": 2.54, "atkinson": 2.18]
private let CHARS_PER_EM_ELSE = 2.2

/// The average width of a character of the book's text, in points.
public func charWidth(_ t: TypeMetrics) -> Double {
    t.fontSize / (CHARS_PER_EM[t.font ?? ""] ?? CHARS_PER_EM_ELSE) + (t.letterSpacing ?? 0)
}

/// Where the text goes in the web view. Page mode: between the header and the
/// footer, one page a screen, or two side by side in landscape (and on an
/// upright screen wide enough for two good lines). Scroll mode: the whole
/// screen. Given the text (`type`), a line on a wide screen is kept to about
/// MEASURE characters: the column is centred, with wider margins.
public func webFrame(width: Double, height: Double, insets: Insets, margin: Double, mode: ReadMode, type: TypeMetrics? = nil) -> PageFrame {
    let safe = width - insets.left - insets.right
    let cw = type != nil && width >= WIDE ? charWidth(type!) : 0
    let cap = cw > 0 ? MEASURE * cw : Double.infinity
    if mode == .scroll {
        let column = min(safe - 2 * margin, cap)
        let side = (safe - column) / 2
        return PageFrame(
            width: width, height: height, left: insets.left + side, right: insets.right + side, top: insets.top + 12, bottom: insets.bottom + 40, column: column,
            gap: 0, spread: false)
    }
    let one = safe - 2 * margin
    let two = safe / 2 - 2 * margin
    let spread = (width > height && width >= 640) || (one > cap && two >= TWO_PAGES * cw)
    let pitch = spread ? safe / 2 : safe
    let column = min(pitch - 2 * margin, cap)
    let side = (pitch - column) / 2
    return PageFrame(
        width: width, height: (height - insets.top - insets.bottom - HEADER - FOOTER).rounded(.down), left: insets.left + side, right: insets.right + side, top: 0,
        bottom: 0, column: column, gap: pitch - column, spread: spread, inset: PageFrame.Inset(left: insets.left, right: insets.right))
}

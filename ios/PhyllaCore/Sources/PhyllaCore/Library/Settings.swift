import Foundation

// Reader settings: global for all books, saved to settings.json. Also the
// colour themes, including user-defined colours and automatic night mode.

public enum ThemeName: String, Codable, Sendable, CaseIterable {
    case light, paper, sepia, mint, gray, night, dark, black, custom
}

public enum ReadMode: String, Codable, Sendable, CaseIterable { case page, scroll }
public enum PageTurn: String, Codable, Sendable, CaseIterable { case slide, fade, none }
public enum Weight: String, Codable, Sendable, CaseIterable { case regular, medium }
public enum TextAlignSetting: String, Codable, Sendable, CaseIterable { case justify, left }
public enum Rotation: String, Codable, Sendable, CaseIterable { case auto, portrait, landscape }
/// How long the screen stays on while reading without turning a page: minutes, 'always', or the phone's own setting.
public enum ScreenAwake: String, Codable, Sendable, CaseIterable {
    case system
    case two = "2"
    case five = "5"
    case ten = "10"
    case always
}

public enum HighlightColor: String, Codable, Sendable, CaseIterable {
    case yellow, green, blue, pink

    /// The colour as drawn on a light or dark page.
    public func hex(dark: Bool) -> String {
        switch self {
        case .yellow: dark ? "#7A6420" : "#FFE58A"
        case .green: dark ? "#3E6B35" : "#B6EBA8"
        case .blue: dark ? "#2F5480" : "#B4D8FF"
        case .pink: dark ? "#7A3550" : "#FFC2D9"
        }
    }

    /// The line that goes with it.
    public func line(dark: Bool) -> String {
        switch self {
        case .yellow: dark ? "#E6C34F" : "#B98A00"
        case .green: dark ? "#86CC74" : "#3F8F2C"
        case .blue: dark ? "#86B7EE" : "#2E74B8"
        case .pink: dark ? "#EF93B9" : "#C43C74"
        }
    }
}

/// A highlight colour as drawn on a light or dark page.
public func highlightColor(_ color: HighlightColor, dark: Bool) -> String { color.hex(dark: dark) }

/// The line under a highlight with something written on it.
public func highlightLine(_ color: HighlightColor, dark: Bool) -> String { color.line(dark: dark) }

public struct ReaderSettings: Codable, Sendable, Equatable {
    public var mode: ReadMode = .page
    public var theme: ThemeName = .light
    public var customBg = "#FAF7F0"
    public var customText = "#2B2A27"
    /// Follow the phone's dark mode by switching to `nightTheme`.
    public var autoNight = true
    public var nightTheme: ThemeName = .dark
    public var font = "serif"
    public var weight: Weight = .regular
    public var fontSize: Double = 19
    public var lineSpacing: Double = 1.5
    /// Extra space between letters, in points.
    public var letterSpacing: Double = 0
    /// Space between paragraphs, in lines.
    public var paraSpacing: Double = 0
    public var margin: Double = 20
    public var align: TextAlignSetting = .justify
    public var indent = true
    /// Break long words at syllables (soft hyphens).
    public var hyphenate = true
    public var pageTurn: PageTurn = .slide
    /// Tapping either side goes forward (swipe to go back).
    public var tapForward = false
    public var rotation: Rotation = .auto
    /// Colour the highlight tool uses (the last one picked).
    public var highlightColor: HighlightColor = .yellow
    /// The tap-zone guide has been shown.
    public var seenTapZones = false
    /// Auto page turn / auto-scroll speed in words per minute; 0 = the reader's measured speed.
    public var autoWpm: Double = 0
    public var screenAwake: ScreenAwake = .ten
    /// The time and battery level at the top of the page while reading.
    public var showClock = true
    /// Language to translate into, from versions that kept one for all books; '' = the phone's language.
    public var translateTo = ""
    /// Language to translate into, by the language of the book ('' when not known).
    public var translateTargets: [String: String] = [:]

    public init() {}

    public init(from decoder: Decoder) throws {
        let v = try JSONValue(from: decoder)
        self = sanitizeSettings(v)
    }
}

public struct Theme: Sendable, Equatable {
    public var bg: String
    public var text: String
    public var muted: String
    public var chrome: String
    public var border: String
    public var accent: String
    public var dark: Bool

    /// The bars and sheets over a page in this theme: the app's cream or olive
    /// around white, paper and dark pages; a tinted page keeps bars in its own tint.
    public var bars: Theme {
        if self == THEMES[.light] || self == THEMES[.paper] {
            return Theme(bg: "#FFFDF7", text: "#23301F", muted: "#5F634D", chrome: "#FBF4E2", border: "#D8C9A0", accent: BARS_GREEN, dark: false)
        }
        if dark && THEMES.values.contains(self) {
            return Theme(bg: "#12130D", text: "#F6EFDC", muted: "#BDB69D", chrome: "#1D1F16", border: "#57543F", accent: BARS_PALE_GREEN, dark: true)
        }
        var t = self
        if self != THEMES[.sepia] && self != THEMES[.mint] { t.accent = dark ? BARS_PALE_GREEN : BARS_GREEN }
        return t
    }
}

private let BARS_GREEN = "#2F6B3F"
/// The bars' accent on dark: what's written on it is ink, not white.
public let BARS_PALE_GREEN = "#A9CF8F"

public let THEMES: [ThemeName: Theme] = [
    .light: Theme(bg: "#FFFFFF", text: "#1B1B1B", muted: "#6E6E73", chrome: "#F2F2F7", border: "#D1D1D6", accent: "#2F6FEB", dark: false),
    .paper: Theme(bg: "#FAF7F0", text: "#2B2A27", muted: "#6E685E", chrome: "#EEE8DA", border: "#D5CCB8", accent: "#3A6FD8", dark: false),
    .sepia: Theme(bg: "#F5EDDC", text: "#4A3B2A", muted: "#715F49", chrome: "#EADCBF", border: "#CFBD98", accent: "#A0522D", dark: false),
    .mint: Theme(bg: "#E9F3EA", text: "#1F3324", muted: "#566B5B", chrome: "#DAE8DD", border: "#B7CEBD", accent: "#2E7D4F", dark: false),
    .gray: Theme(bg: "#3A3A3D", text: "#E6E6E6", muted: "#B6B6BA", chrome: "#48484C", border: "#606066", accent: "#7FB2FF", dark: true),
    .night: Theme(bg: "#0F1A2A", text: "#C9D3E0", muted: "#8696B0", chrome: "#1A2A40", border: "#2C4160", accent: "#6EA8FE", dark: true),
    .dark: Theme(bg: "#1E1E20", text: "#D8D8D8", muted: "#9C9CA1", chrome: "#2C2C2F", border: "#48484C", accent: "#6EA8FE", dark: true),
    .black: Theme(bg: "#000000", text: "#B9B9B9", muted: "#8A8A8F", chrome: "#1C1C1E", border: "#38383A", accent: "#6EA8FE", dark: true),
]

public let BG_SWATCHES = ["#FFFFFF", "#FAF7F0", "#F5EDDC", "#EFE6D2", "#E9F3EA", "#E6EEF7", "#F3E8EE", "#3A3A3D", "#2B2B2E", "#0F1A2A", "#1E2A22", "#000000"]
public let TEXT_SWATCHES = ["#000000", "#1B1B1B", "#333333", "#4A3B2A", "#1F3324", "#1E2B44", "#B9B9B9", "#D8D8D8", "#E8E2D0", "#C9D3E0", "#FFFFFF", "#F2C88A"]

public struct SettingRange: Sendable {
    public let min: Double
    public let max: Double
}

public let FONT_SIZE = SettingRange(min: 12, max: 40)
public let LINE_SPACING = SettingRange(min: 1.0, max: 2.4)
public let LETTER_SPACING = SettingRange(min: -0.5, max: 3)
public let PARA_SPACING = SettingRange(min: 0, max: 1.5)
public let MARGIN = SettingRange(min: 8, max: 56)
private let AUTO_WPM = SettingRange(min: 0, max: 2000)

public let DEFAULT_SETTINGS = ReaderSettings()

/// Bring settings saved by older versions up to date.
private func migrate(_ raw: [String: JSONValue]) -> [String: JSONValue] {
    var s = raw
    if let j = s["justify"]?.boolValue, s["align"] == nil || s["align"] == .string("") || s["align"] == .null {
        s["align"] = .string(j ? "justify" : "left")
    }
    s["justify"] = nil
    s["volumeKeys"] = nil
    // Older versions added half a line between paragraphs when indent was off.
    if s["paraSpacing"] == nil, s["indent"] == .bool(false) { s["paraSpacing"] = .number(0.5) }
    return s
}

private func isColor(_ v: String) -> Bool {
    let u = Array(v.utf8)
    guard u.first == 0x23, u.count == 4 || u.count == 7 else { return false }
    return u.dropFirst().allSatisfy { ($0 >= 0x30 && $0 <= 0x39) || ($0 >= 0x41 && $0 <= 0x46) || ($0 >= 0x61 && $0 <= 0x66) }
}

/// A language code as a translation target or source ("tr", "zh-CN"): /^[a-z]{2,3}(?:-[A-Za-z]{2,4})?$/.
func isLangCode(_ v: String) -> Bool {
    let parts = v.split(separator: "-", maxSplits: 1, omittingEmptySubsequences: false)
    let head = Array(parts[0].utf8)
    guard head.count >= 2 && head.count <= 3 && head.allSatisfy({ $0 >= 0x61 && $0 <= 0x7A }) else { return false }
    if parts.count == 1 { return true }
    let tail = Array(parts[1].utf8)
    return tail.count >= 2 && tail.count <= 4 && tail.allSatisfy { ($0 >= 0x61 && $0 <= 0x7A) || ($0 >= 0x41 && $0 <= 0x5A) }
}

/// Settings from disk, checked field by field: a damaged file, a value from
/// another version or a hand edit falls back to the default instead of
/// reaching the layout code (an unknown theme name would crash the reader).
public func sanitizeSettings(_ raw: JSONValue, defaults d: ReaderSettings = DEFAULT_SETTINGS) -> ReaderSettings {
    guard let r = raw.objectValue else { return d }
    var s = d
    func num(_ key: String, _ range: SettingRange?) -> Double? {
        guard case .number(let n)? = r[key], n.isFinite else { return nil }
        guard let range else { return n }
        return Swift.min(range.max, Swift.max(range.min, n))
    }
    func str(_ key: String) -> String? { if case .string(let v)? = r[key] { v } else { nil } }
    func bool(_ key: String) -> Bool? { if case .bool(let v)? = r[key] { v } else { nil } }
    func choice<E: RawRepresentable>(_ key: String) -> E? where E.RawValue == String { str(key).flatMap(E.init(rawValue:)) }

    if let v: ReadMode = choice("mode") { s.mode = v }
    if let v: ThemeName = choice("theme") { s.theme = v }
    if let v = str("customBg"), isColor(v) { s.customBg = v }
    if let v = str("customText"), isColor(v) { s.customText = v }
    if let v = bool("autoNight") { s.autoNight = v }
    if let v: ThemeName = choice("nightTheme") { s.nightTheme = v }
    if let v = str("font") { s.font = v }
    if let v: Weight = choice("weight") { s.weight = v }
    if let v = num("fontSize", FONT_SIZE) { s.fontSize = v }
    if let v = num("lineSpacing", LINE_SPACING) { s.lineSpacing = v }
    if let v = num("letterSpacing", LETTER_SPACING) { s.letterSpacing = v }
    if let v = num("paraSpacing", PARA_SPACING) { s.paraSpacing = v }
    if let v = num("margin", MARGIN) { s.margin = v }
    if let v: TextAlignSetting = choice("align") { s.align = v }
    if let v = bool("indent") { s.indent = v }
    if let v = bool("hyphenate") { s.hyphenate = v }
    if let v: PageTurn = choice("pageTurn") { s.pageTurn = v }
    if let v = bool("tapForward") { s.tapForward = v }
    if let v: Rotation = choice("rotation") { s.rotation = v }
    if let v: HighlightColor = choice("highlightColor") { s.highlightColor = v }
    if let v = bool("seenTapZones") { s.seenTapZones = v }
    if let v = num("autoWpm", AUTO_WPM) { s.autoWpm = v }
    if let v: ScreenAwake = choice("screenAwake") { s.screenAwake = v }
    if let v = bool("showClock") { s.showClock = v }
    if let v = str("translateTo") { s.translateTo = v }
    if let t = r["translateTargets"]?.objectValue {
        var out: [String: String] = [:]
        for (from, to) in t {
            if (from.isEmpty || isLangCode(from)), case .string(let to) = to, isLangCode(to) { out[from] = to }
        }
        s.translateTargets = out
    }
    return s
}

/// First run: the book text starts as large as the phone's own text size setting asks.
public func firstRunFontSize(_ scale: Double) -> Double {
    jsRound(min(FONT_SIZE.max, max(DEFAULT_SETTINGS.fontSize, DEFAULT_SETTINGS.fontSize * (scale.isFinite ? scale : 1))))
}

/// The settings a first run starts with: a dark theme if the phone is in dark mode, at the phone's text size.
public func firstRunSettings(dark: Bool, fontScale: Double) -> ReaderSettings {
    var s = DEFAULT_SETTINGS
    s.theme = dark ? .dark : .light
    s.fontSize = firstRunFontSize(fontScale)
    return s
}

/// Settings kept in `<root>/settings.json`. The app wraps this in its own observable model.
public final class SettingsStore: @unchecked Sendable {
    public let file: URL
    public private(set) var settings: ReaderSettings
    /// Called after every change.
    public var onChange: ((ReaderSettings) -> Void)?

    /// `firstRun`: the settings when nothing is saved yet (see firstRunSettings).
    public init(storage: Storage, firstRun: ReaderSettings = DEFAULT_SETTINGS) {
        file = storage.file("settings.json")
        if let saved = readJson(file, valid: isRecord), let obj = saved.objectValue {
            settings = sanitizeSettings(.object(migrate(obj)), defaults: DEFAULT_SETTINGS)
        } else {
            settings = firstRun
        }
    }

    public func set(_ change: (inout ReaderSettings) -> Void) {
        change(&settings)
        saveJson(file, encoding: settings)
        onChange?(settings)
    }

    /// Reset text and spacing (not colours or page options).
    public func reset() {
        let d = DEFAULT_SETTINGS
        set {
            $0.font = d.font
            $0.weight = d.weight
            $0.fontSize = d.fontSize
            $0.lineSpacing = d.lineSpacing
            $0.letterSpacing = d.letterSpacing
            $0.paraSpacing = d.paraSpacing
            $0.margin = d.margin
            $0.align = d.align
            $0.indent = d.indent
            $0.hyphenate = d.hyphenate
        }
    }
}

// MARK: - colours

private func rgb(_ hex: String) -> (Int, Int, Int) {
    var h = hex.replacingOccurrences(of: "#", with: "")
    if h.count == 3 { h = h.map { "\($0)\($0)" }.joined() }
    let n = Int(h, radix: 16) ?? 0
    return ((n >> 16) & 255, (n >> 8) & 255, n & 255)
}

private func mix(_ a: String, _ b: String, _ t: Double) -> String {
    let (r1, g1, b1) = rgb(a)
    let (r2, g2, b2) = rgb(b)
    func c(_ x: Int, _ y: Int) -> String {
        let v = Int(jsRound(Double(x) + Double(y - x) * t))
        let s = String(v, radix: 16)
        return s.count < 2 ? "0" + s : s
    }
    return "#\(c(r1, r2))\(c(g1, g2))\(c(b1, b2))"
}

public func isDarkColor(_ hex: String) -> Bool {
    let (r, g, b) = rgb(hex)
    return 0.2126 * Double(r) + 0.7152 * Double(g) + 0.0722 * Double(b) < 128
}

public func customTheme(_ bg: String, _ text: String) -> Theme {
    let dark = isDarkColor(bg)
    return Theme(bg: bg, text: text, muted: mix(text, bg, 0.38), chrome: mix(bg, text, 0.07), border: mix(bg, text, 0.2), accent: dark ? "#6EA8FE" : "#2F6FEB", dark: dark)
}

public func themeOf(_ name: ThemeName, _ s: ReaderSettings) -> Theme {
    name == .custom ? customTheme(s.customBg, s.customText) : THEMES[name]!
}

/// The theme to draw with now, honouring automatic night mode (`systemDark`: the phone is in dark mode).
public func readerTheme(_ s: ReaderSettings, systemDark: Bool) -> Theme {
    let name = s.autoNight && systemDark && !themeOf(s.theme, s).dark ? s.nightTheme : s.theme
    return themeOf(name, s)
}

/// Math.round: halves go up.
@inline(__always) public func jsRound(_ x: Double) -> Double { (x + 0.5).rounded(.down) }

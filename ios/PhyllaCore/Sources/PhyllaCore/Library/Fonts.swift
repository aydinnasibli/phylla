import Foundation

// Reading fonts: two system fonts plus fonts bundled with the app, as files
// in assets/fonts.

public enum FontVariant: String, Sendable, CaseIterable {
    case regular, italic, bold, boldItalic, medium, mediumItalic

    public var weight: Int {
        switch self {
        case .regular, .italic: 400
        case .bold, .boldItalic: 700
        case .medium, .mediumItalic: 500
        }
    }

    public var italic: Bool { self == .italic || self == .boldItalic || self == .mediumItalic }
}

public struct FontDef: Sendable, Equatable {
    public var id: String
    public var label: String
    /// Shown under the name, e.g. missing Cyrillic.
    public var note: String?
    public var serif: Bool
    /// File names in assets/fonts, by variant; empty for system fonts.
    public var files: [FontVariant: String]
}

private func bundled(_ prefix: String, medium: Bool = true) -> [FontVariant: String] {
    var f: [FontVariant: String] = [
        .regular: "\(prefix)_400Regular.ttf", .italic: "\(prefix)_400Regular_Italic.ttf", .bold: "\(prefix)_700Bold.ttf",
        .boldItalic: "\(prefix)_700Bold_Italic.ttf",
    ]
    if medium {
        f[.medium] = "\(prefix)_500Medium.ttf"
        f[.mediumItalic] = "\(prefix)_500Medium_Italic.ttf"
    }
    return f
}

public let FONTS: [FontDef] = [
    FontDef(id: "serif", label: "Georgia", serif: true, files: [:]),
    FontDef(id: "sans", label: "San Francisco", serif: false, files: [:]),
    FontDef(id: "literata", label: "Literata", serif: true, files: bundled("Literata")),
    FontDef(id: "merriweather", label: "Merriweather", serif: true, files: bundled("Merriweather")),
    FontDef(id: "lora", label: "Lora", serif: true, files: bundled("Lora")),
    FontDef(id: "ptserif", label: "PT Serif", serif: true, files: bundled("PTSerif", medium: false)),
    FontDef(id: "garamond", label: "EB Garamond", serif: true, files: bundled("EBGaramond")),
    FontDef(id: "opensans", label: "Open Sans", serif: false, files: bundled("OpenSans")),
    // The "Next" edition: the first one has no capital İ, so Turkish words
    // were drawn with a letter from another font. Same id, so a saved choice
    // of the old one carries over.
    FontDef(id: "atkinson", label: "Atkinson Hyperlegible Next", note: "Latin only", serif: false, files: bundled("AtkinsonHyperlegibleNext")),
]

/// The font with this id; the first (the system serif) for an unknown one.
public func fontDef(_ id: String) -> FontDef {
    FONTS.first { $0.id == id } ?? FONTS[0]
}

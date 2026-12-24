import Foundation

// Reading fonts for the page in the web view: the bundled font files named in
// @font-face rules. The app gives the folder the web view may read them from
// (assets/fonts in the app bundle, or a copy of it).

/// The phone's own fonts, as the native text views name them.
private let SYSTEM_SERIF = "Georgia, serif"
private let SYSTEM_SANS = "-apple-system, system-ui, Roboto, 'Helvetica Neue', sans-serif"
public let MONO_FAMILY = "Menlo, monospace"

public struct WebFont: Sendable, Equatable {
    public struct Face: Sendable, Equatable {
        public var weight: Int
        public var css: String
    }

    /// @font-face rules (empty for the phone's own fonts).
    public var css: String
    /// The same rules one face at a time, so the page is given only the faces its text uses.
    public var faces: [Face]?
    public var family: String
    /// The font has a medium weight (the "medium" text weight uses it).
    public var medium: Bool
}

private let ORDER: [FontVariant] = [.regular, .italic, .bold, .boldItalic, .medium, .mediumItalic]

/// The CSS that makes reading font `id` available in the page, its files in
/// `fontsDir` (faces whose file isn't there are left out).
public func webFont(_ id: String, fontsDir: URL) -> WebFont {
    let def = fontDef(id)
    if def.files.isEmpty { return WebFont(css: "", faces: nil, family: def.serif ? SYSTEM_SERIF : SYSTEM_SANS, medium: true) }
    let family = "phylla-\(id)"
    var faces: [WebFont.Face] = []
    var medium = false
    for v in ORDER {
        guard let name = def.files[v] else { continue }
        let file = fontsDir.appendingPathComponent(name)
        guard fileExists(file) else { continue }
        if v.weight == 500 { medium = true }
        faces.append(
            WebFont.Face(
                weight: v.weight,
                css: "@font-face{font-family:'\(family)';src:url('\(file.absoluteString)');font-weight:\(v.weight);font-style:\(v.italic ? "italic" : "normal");}"))
    }
    return WebFont(css: faces.map(\.css).joined(), faces: faces, family: "'\(family)', \(def.serif ? "serif" : "sans-serif")", medium: medium)
}

import CoreText
import PhyllaCore
import SwiftUI
import UIKit

// The reading fonts for text drawn natively (the Display panel's previews,
// footnotes): the phone's own serif and sans, and the bundled files in
// assets/fonts, registered for this app the first time a face is used.

enum ReadingFonts {
    private static var dir: URL?
    /// Font file name -> its PostScript name, once registered (nil: it couldn't be).
    private static var names: [String: String?] = [:]

    static func registerAll(in fontsDir: URL) { dir = fontsDir }

    private static func postScriptName(_ file: String) -> String? {
        if let known = names[file] { return known }
        guard let dir else { return nil }
        let url = dir.appendingPathComponent(file)
        var name: String?
        if let provider = CGDataProvider(url: url as CFURL), let cg = CGFont(provider) {
            CTFontManagerRegisterFontsForURL(url as CFURL, .process, nil)
            name = cg.postScriptName as String?
        }
        names[file] = .some(name)
        return name
    }

    /// Reading font `id` at `size` points, in a weight and style; the phone's own font when there's no file for it.
    static func uiFont(_ id: String, size: CGFloat, weight: UIFont.Weight = .regular, italic: Bool = false) -> UIFont {
        let def = fontDef(id)
        let variant: FontVariant =
            switch (weight >= .bold, weight >= .medium, italic) {
            case (true, _, false): .bold
            case (true, _, true): .boldItalic
            case (false, true, false): .medium
            case (false, true, true): .mediumItalic
            case (false, false, true): .italic
            default: .regular
            }
        let fallback: [FontVariant: FontVariant] = [.medium: .regular, .mediumItalic: .italic]
        if !def.files.isEmpty, let file = def.files[variant] ?? fallback[variant].flatMap({ def.files[$0] }), let name = postScriptName(file),
            let f = UIFont(name: name, size: size)
        {
            return f
        }
        var base = def.serif ? (UIFont(name: "Georgia", size: size) ?? .systemFont(ofSize: size)) : .systemFont(ofSize: size, weight: weight)
        var traits = base.fontDescriptor.symbolicTraits
        if italic { traits.insert(.traitItalic) }
        if weight >= .bold { traits.insert(.traitBold) }
        if let d = base.fontDescriptor.withSymbolicTraits(traits) { base = UIFont(descriptor: d, size: size) }
        return base
    }

    static func font(_ id: String, size: CGFloat, weight: UIFont.Weight = .regular, italic: Bool = false) -> Font {
        Font(uiFont(id, size: size, weight: weight, italic: italic))
    }
}

import CoreText
import SwiftUI
import UIKit

// The app's own lettering, Gabarito (assets/fonts), for everything around the
// page. Letters it doesn't have come from the phone's font.

enum AppFont {
    private static let FILES: [(UIFont.Weight, String)] = [
        (.regular, "Gabarito-Regular"), (.medium, "Gabarito-Medium"), (.semibold, "Gabarito-SemiBold"), (.bold, "Gabarito-Bold"),
    ]

    static func register(in fontsDir: URL) {
        for (_, name) in FILES {
            let file = name.replacingOccurrences(of: "Gabarito-", with: "")
            let weight = ["Regular": 400, "Medium": 500, "SemiBold": 600, "Bold": 700][file]!
            CTFontManagerRegisterFontsForURL(fontsDir.appendingPathComponent("Gabarito_\(weight)\(file).ttf") as CFURL, .process, nil)
        }
        let bar = UINavigationBar.appearance()
        bar.titleTextAttributes = [.font: uiFont(18, .bold)]
        bar.largeTitleTextAttributes = [.font: uiFont(30, .bold)]
    }

    static func name(_ weight: Font.Weight) -> String {
        switch weight {
        case .medium: "Gabarito-Medium"
        case .semibold: "Gabarito-SemiBold"
        case .bold, .heavy, .black: "Gabarito-Bold"
        default: "Gabarito-Regular"
        }
    }

    static func uiFont(_ size: CGFloat, _ weight: UIFont.Weight = .regular) -> UIFont {
        let name = FILES.last { $0.0 <= weight }?.1 ?? "Gabarito-Regular"
        return UIFont(name: name, size: size) ?? .systemFont(ofSize: size, weight: weight)
    }

    fileprivate static let SIZES: [Font.TextStyle: CGFloat] = [
        .largeTitle: 34, .title: 28, .title2: 22, .title3: 20, .headline: 18, .body: 17, .callout: 16, .subheadline: 15, .footnote: 13, .caption: 12, .caption2: 11,
    ]
}

extension Font {
    static func app(_ size: CGFloat, _ weight: Font.Weight = .regular) -> Font { .custom(AppFont.name(weight), fixedSize: size) }

    /// Grows with the phone's text size, as the text style does.
    static func app(_ style: Font.TextStyle, _ weight: Font.Weight? = nil) -> Font {
        .custom(AppFont.name(weight ?? (style == .headline ? .semibold : .regular)), size: AppFont.SIZES[style] ?? 17, relativeTo: style)
    }

    /// Words from a book.
    static func quote(_ size: CGFloat) -> Font { ReadingFonts.font("literata", size: size) }
}

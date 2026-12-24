import PhyllaCore
import UIKit

// Pictures to share: a quote from a book, and a year of reading. Drawn at a
// fixed size (4:5), so they look the same whatever the phone's text size.
// The Android app draws the same cards.

struct Quote: Identifiable, Equatable {
    let id = UUID()
    let text: String
    let title: String
    let author: String
    /// Decides the "Book" colour, as on its generated cover.
    let bookId: String
    var note: String?

    var plain: String {
        let n = (note ?? "").trimmed
        return shareText(text, title) + (n.isEmpty ? "" : "\n\n\(n)")
    }
}

enum CardStyle: String, CaseIterable {
    case paper, blue, night, book

    var label: String {
        switch self {
        case .paper: "Paper"
        case .blue: "Blue"
        case .night: "Night"
        case .book: "Book"
        }
    }

    func background(_ bookId: String) -> UIColor {
        switch self {
        case .paper: UIColor(hex: "#F6F5F2")
        case .blue: UIColor(hex: "#2568EA")
        case .night: UIColor(hex: "#111113")
        case .book: UIColor(hex: String(format: "#%06X", coverColor(bookId)))
        }
    }

    var ink: UIColor { self == .paper ? UIColor(hex: "#1C1C1E") : UIColor(hex: "#FFFFFF") }
}

enum CardImages {
    static let size = CGSize(width: 1080, height: 1350)
    private static let margin: CGFloat = 108

    private static func image(_ draw: () -> Void) -> UIImage {
        let f = UIGraphicsImageRendererFormat()
        f.scale = 1
        f.opaque = true
        return UIGraphicsImageRenderer(size: size, format: f).image { _ in draw() }
    }

    private static func attributed(_ s: String, _ font: UIFont, _ color: UIColor, line: CGFloat = 1.2, truncates: Bool = false) -> NSAttributedString {
        let p = NSMutableParagraphStyle()
        p.minimumLineHeight = (font.pointSize * line).rounded()
        p.maximumLineHeight = p.minimumLineHeight
        p.lineBreakMode = truncates ? .byTruncatingTail : .byWordWrapping
        return NSAttributedString(string: s, attributes: [.font: font, .foregroundColor: color, .paragraphStyle: p])
    }

    private static func height(_ s: NSAttributedString, _ width: CGFloat) -> CGFloat {
        ceil(s.boundingRect(with: CGSize(width: width, height: .greatestFiniteMagnitude), options: [.usesLineFragmentOrigin, .usesFontLeading], context: nil).height)
    }

    private static func draw(_ s: NSAttributedString, _ r: CGRect) {
        s.draw(with: r, options: [.usesLineFragmentOrigin, .usesFontLeading, .truncatesLastVisibleLine], context: nil)
    }

    static func quote(_ q: Quote, _ style: CardStyle) -> UIImage {
        let ink = style.ink
        let width = size.width - 2 * margin
        // The title and author at the foot, then the quote in the middle of what's left.
        let title = attributed(q.title, .systemFont(ofSize: 36, weight: .semibold), ink, truncates: true)
        let author = attributed(q.author, .systemFont(ofSize: 32), ink.withAlphaComponent(0.72), truncates: true)
        let foot = size.height - margin
        let titleTop = foot - (q.author.isEmpty ? 44 : 88)
        let room = titleTop - 60 - margin
        var text = NSAttributedString()
        var h: CGFloat = 0
        for s in stride(from: 76.0, through: 34.0, by: -2) {
            text = attributed("“\(q.text.trimmed)”", ReadingFonts.uiFont("literata", size: s, weight: .medium), ink, line: 1.38)
            h = height(text, width)
            if h <= room { break }
        }
        return image {
            style.background(q.bookId).setFill()
            UIRectFill(CGRect(origin: .zero, size: size))
            let shown = min(h, room)
            draw(text, CGRect(x: margin, y: margin + (room - shown) / 2, width: width, height: shown))
            ink.withAlphaComponent(0.25).setFill()
            UIRectFill(CGRect(x: margin, y: titleTop - 32, width: 72, height: 3))
            let wide = width - 150
            draw(title, CGRect(x: margin, y: titleTop, width: wide, height: 44))
            draw(author, CGRect(x: margin, y: titleTop + 48, width: wide, height: 40))
            phylla(ink, foot)
        }
    }

    private static func phylla(_ ink: UIColor, _ foot: CGFloat) {
        let s = attributed("Phylla", .systemFont(ofSize: 30, weight: .semibold), ink.withAlphaComponent(0.72))
        s.draw(at: CGPoint(x: size.width - margin - s.size().width, y: foot - 38))
    }

    static func year(_ r: YearReview, titles: [String], _ style: CardStyle) -> UIImage {
        let ink = style.ink
        let faint = ink.withAlphaComponent(0.72)
        let width = size.width - 2 * margin
        return image {
            style.background("").setFill()
            UIRectFill(CGRect(origin: .zero, size: size))
            draw(attributed("My \(r.year) in books", .systemFont(ofSize: 44, weight: .semibold), faint), CGRect(x: margin, y: margin, width: width, height: 60))
            draw(attributed(yearTime(r.ms), .systemFont(ofSize: 132, weight: .bold), ink, line: 1.1, truncates: true), CGRect(x: margin, y: margin + 76, width: width, height: 150))
            draw(attributed("of reading on \(plural(r.daysRead, "day", "days"))", .systemFont(ofSize: 40), faint), CGRect(x: margin, y: margin + 236, width: width, height: 52))
            // The months, as on the screen.
            let top = margin + 350
            let barH: CGFloat = 190
            let step = width / 12
            let most = max(r.months.max() ?? 0, 1)
            for (i, ms) in r.months.enumerated() {
                let x = margin + CGFloat(i) * step + (step - 34) / 2
                let h = max(6, barH * ms / most)
                (ms > 0 ? ink : ink.withAlphaComponent(0.25)).setFill()
                UIBezierPath(roundedRect: CGRect(x: x, y: top + barH - h, width: 34, height: h), cornerRadius: min(17, h / 2)).fill()
            }
            var y = top + barH + 70
            if !titles.isEmpty {
                draw(attributed("\(plural(titles.count, "book", "books")) finished", .systemFont(ofSize: 40, weight: .semibold), ink), CGRect(x: margin, y: y, width: width, height: 52))
                y += 68
                let fit = Int((size.height - margin - 70 - y) / 56)
                let list = titles.count > fit ? Array(titles.prefix(fit - 1)) + ["and \(titles.count - fit + 1) more"] : titles
                for t in list {
                    draw(attributed(t, ReadingFonts.uiFont("literata", size: 36), faint, truncates: true), CGRect(x: margin, y: y, width: width, height: 48))
                    y += 56
                }
            }
            phylla(ink, size.height - margin)
        }
    }

    /// The share sheet for a card, as a PNG file with a name.
    static func share(_ image: UIImage, _ name: String) {
        let dir = FileManager.default.temporaryDirectory.appendingPathComponent("shared", isDirectory: true)
        try? FileManager.default.createDirectory(at: dir, withIntermediateDirectories: true)
        let url = dir.appendingPathComponent(name)
        guard let data = image.pngData(), (try? data.write(to: url, options: .atomic)) != nil else {
            Alerts.alert("Couldn’t make the picture", "If the phone is nearly full, free some space first.")
            return
        }
        Alerts.share([url])
    }
}

/// A year's reading time: whole hours once there are any.
func yearTime(_ ms: Double) -> String {
    let h = Int(jsRound(ms / 3_600_000))
    return h >= 1 ? plural(h, "hour", "hours") : formatMinutes(ms / 60_000)
}

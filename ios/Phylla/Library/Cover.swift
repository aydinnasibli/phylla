import PhyllaCore
import ImageIO
import SwiftUI
import UIKit

// A book's cover, or a generated one with the title when the book has none.

private let PALETTE: [UInt32] = [0x1B4F8F, 0xC4371F, 0x0E7C86, 0x2F6B4F, 0x6A2F74, 0xA92C50, 0xB4581A, 0x3A3644]
private let AUTHOR_LINE: CGFloat = 15
/// How far a generated cover's text sits in from its padding, clear of the spine.
private let TEXT_INSET: CGFloat = 4
/// About how wide a bold letter is, in ems.
private let LETTER_EM: CGFloat = 0.6

/// A word's length in usual letters: m and w take the room of one and a half.
private func letterWidths(_ word: Substring) -> CGFloat {
    word.reduce(0) { $0 + ("mwMW".contains($1) ? 1.5 : 1) }
}

/// The same colour for a book as the other app picks.
private func paletteIndex(_ s: String) -> Int {
    stableHash(s) % PALETTE.count
}

/// A generated cover's colour for a book, as 0xRRGGBB.
func coverColor(_ key: String) -> UInt32 { PALETTE[paletteIndex(key)] }

/// A title as a generated cover draws it. Titles made from file names are long words joined by
/// "-", "." or "_": lines may break after those marks, and the size comes down until the longest
/// word fits on a line (not below `minSize`).
func coverTitle(_ title: String, boxWidth: CGFloat, size: CGFloat, minSize: CGFloat) -> (String, CGFloat) {
    var out = ""
    let chars = Array(title)
    for (i, ch) in chars.enumerated() {
        out.append(ch)
        if "-._".contains(ch), i + 1 < chars.count, !chars[i + 1].isWhitespace { out.append("\u{200B}") }
    }
    let longest = max(1, out.split { $0.isWhitespace || $0 == "\u{200B}" }.map(letterWidths).max() ?? 1)
    return (out, max(minSize, min(size, (boxWidth / (longest * LETTER_EM)).rounded(.down))))
}

/// Decoded covers, by file and width, so lists don't decode them again while scrolling.
private let coverCache: NSCache<NSString, UIImage> = {
    let c = NSCache<NSString, UIImage>()
    c.totalCostLimit = 24 * 1024 * 1024
    return c
}()

nonisolated private func decodeCover(_ url: URL, _ pixels: CGFloat) -> UIImage? {
    guard let src = CGImageSourceCreateWithURL(url as CFURL, nil) else { return nil }
    let opts: [CFString: Any] = [
        kCGImageSourceCreateThumbnailFromImageAlways: true, kCGImageSourceThumbnailMaxPixelSize: pixels * 1.5,
        kCGImageSourceCreateThumbnailWithTransform: true,
    ]
    guard let cg = CGImageSourceCreateThumbnailAtIndex(src, 0, opts as CFDictionary) else { return nil }
    return UIImage(cgImage: cg)
}

struct CoverView: View {
    let book: BookEntry
    let width: CGFloat
    var radius: CGFloat = 3
    @Environment(\.displayScale) private var scale
    @State private var image: UIImage?

    private var file: URL? { AppModel.shared.library.store.coverURL(book) }

    var body: some View {
        let key = file.map { "\($0.path)@\(Int(width * scale))" }
        CoverBox(key: book.id, title: book.title, author: book.author, width: width, radius: radius, generated: file == nil) {
            if let img = image ?? key.flatMap({ coverCache.object(forKey: $0 as NSString) }) {
                Image(uiImage: img).resizable().scaledToFill()
            }
        }
        .task(id: key) {
            guard let key, let url = file, coverCache.object(forKey: key as NSString) == nil else { return }
            let px = width * scale
            let img = await Task.detached(priority: .utility) { decodeCover(url, px) }.value
            if let img {
                coverCache.setObject(img, forKey: key as NSString, cost: Int(img.size.width * img.size.height * img.scale * img.scale * 4))
                image = img
            }
        }
    }
}

/// A cover's shape and colour (`key` decides which), the generated cover, and the picture over it once there is one.
struct CoverBox<Picture: View>: View {
    let key: String
    let title: String
    let author: String
    let width: CGFloat
    let radius: CGFloat
    var generated = true
    @ViewBuilder let picture: () -> Picture

    var body: some View {
        let height = (width * 1.5).rounded()
        ZStack(alignment: .topLeading) {
            Color(rgb: PALETTE[paletteIndex(key)])
            if generated { Generated(title: title, by: author, width: width, height: height) }
            picture().frame(width: width, height: height).clipped()
        }
        .frame(width: width, height: height)
        .clipShape(RoundedRectangle(cornerRadius: radius))
        .bookEdge(radius)
        .accessibilityHidden(true)
    }
}

/// A picture of the title, not text to read out: the title is beside it.
private struct Generated: View {
    let title: String
    let by: String
    let width: CGFloat
    let height: CGFloat

    var body: some View {
        let small = width < 70
        let pad: CGFloat = small ? 5 : 10
        let (text, titleSize) = coverTitle(title, boxWidth: width - 2 * pad - TEXT_INSET, size: small ? 9 : 14, minSize: small ? 6 : 8)
        let titleLine = (titleSize * 1.25).rounded()
        let author = !small && !by.isEmpty
        let authorLines = author ? 2 : 0
        let titleLines = max(1, min(small ? 4 : 6, Int(((height - 2 * pad - CGFloat(authorLines) * AUTHOR_LINE - 4) / titleLine).rounded(.down))))
        ZStack(alignment: .leading) {
            Color.black.opacity(0.15).frame(width: 4)
            VStack(alignment: .leading) {
                Text(text)
                    .font(.app(titleSize, .bold))
                    .lineSpacing(titleLine - titleSize * 1.2)
                    .foregroundStyle(.white)
                    .lineLimit(titleLines)
                Spacer(minLength: 0)
                if author {
                    Text(by)
                        .font(.app(12))
                        .foregroundStyle(.white.opacity(0.8))
                        .lineLimit(authorLines)
                }
            }
            .padding(.leading, TEXT_INSET)
            .padding(pad)
            .frame(maxWidth: .infinity, maxHeight: .infinity, alignment: .topLeading)
        }
        .dynamicTypeSize(.large)
    }
}

import ImageIO
import Observation
import PhyllaCore
import UIKit

// What a book needs to stand on a shelf and the library doesn't keep: how
// long it is (its manifest says) and its cover's colour. Worked out once in
// the background and kept in the caches folder; until then a spine is of
// middling width, in the colour of its generated cover.

@MainActor @Observable final class ShelfFacts {
    static let shared = ShelfFacts()

    struct Fact: Codable, Sendable, Equatable {
        var chars: Int?
        var color: Int?
        /// The conversion and cover it was worked out from.
        var engine: Int?
        var cover: String?
    }

    private var facts: [String: Fact]
    @ObservationIgnored private var working = false
    @ObservationIgnored private let file = FileManager.default.urls(for: .cachesDirectory, in: .userDomainMask)[0].appendingPathComponent("shelf.json")

    private init() {
        facts = (try? JSONDecoder().decode([String: Fact].self, from: Data(contentsOf: file))) ?? [:]
    }

    func width(_ b: BookEntry) -> CGFloat { spineWidth(facts[b.id]?.chars, b.title) }

    func color(_ b: BookEntry) -> Int { facts[b.id]?.color ?? Int(coverColor(b.id)) }

    func chars(_ id: String) -> Int? { facts[id]?.chars }

    /// Work out what isn't known yet.
    func look(_ books: [BookEntry]) {
        guard !working else { return }
        let store = AppModel.shared.library.store
        let todo = books.filter { b in
            guard b.status == .ready else { return false }
            guard let f = facts[b.id] else { return true }
            return f.engine != b.engine || f.cover != b.coverFile
        }
        .map { b in (b.id, b.engine, b.coverFile, store.storage.manifestFile(b.id), store.coverURL(b)) }
        guard !todo.isEmpty else { return }
        working = true
        Task {
            for (id, engine, cover, manifest, picture) in todo {
                facts[id] = await Task.detached(priority: .utility) {
                    let m = try? JSONDecoder().decode(Length.self, from: Data(contentsOf: manifest))
                    return Fact(chars: m?.totalChars, color: picture.flatMap(coverPixels).flatMap(spineColor), engine: engine, cover: cover)
                }.value
            }
            let kept = Set(AppModel.shared.books.map(\.id))
            facts = facts.filter { kept.contains($0.key) }
            try? JSONEncoder().encode(facts).write(to: file, options: .atomic)
            working = false
            // Books that came meanwhile.
            look(AppModel.shared.books)
        }
    }
}

/// All a manifest is read for here.
nonisolated private struct Length: Decodable, Sendable { var totalChars: Int }

/// A cover drawn very small, as 0xRRGGBB.
nonisolated private func coverPixels(_ url: URL) -> [Int]? {
    let opts: [CFString: Any] = [kCGImageSourceCreateThumbnailFromImageAlways: true, kCGImageSourceThumbnailMaxPixelSize: 36]
    guard let src = CGImageSourceCreateWithURL(url as CFURL, nil), let img = CGImageSourceCreateThumbnailAtIndex(src, 0, opts as CFDictionary) else { return nil }
    let (w, h) = (img.width, img.height)
    var data = [UInt8](repeating: 0, count: w * h * 4)
    let drawn = data.withUnsafeMutableBytes { buf in
        guard
            let ctx = CGContext(
                data: buf.baseAddress, width: w, height: h, bitsPerComponent: 8, bytesPerRow: w * 4, space: CGColorSpace(name: CGColorSpace.sRGB)!,
                bitmapInfo: CGImageAlphaInfo.noneSkipLast.rawValue)
        else { return false }
        ctx.draw(img, in: CGRect(x: 0, y: 0, width: w, height: h))
        return true
    }
    guard drawn else { return nil }
    return stride(from: 0, to: data.count, by: 4).map { Int(data[$0]) << 16 | Int(data[$0 + 1]) << 8 | Int(data[$0 + 2]) }
}

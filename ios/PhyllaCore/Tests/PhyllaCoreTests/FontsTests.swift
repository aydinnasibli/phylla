import Foundation
import Testing
@testable import PhyllaCore

// Every reading font bundled with the app draws all the Turkish letters
// itself: a missing one (the first Atkinson Hyperlegible has no capital İ) is
// drawn by another font, mid-word. Reads each font file FONTS names and looks
// the letters up in its character map.

private let TURKISH = "çÇğĞıİöÖşŞüÜâÂîÎûÛ"

/// The font files FONTS names.
private let bundledFonts: [String] = FONTS.flatMap { $0.files.values }.sorted()

/// The characters a TrueType/OpenType font has glyphs for (cmap formats 4 and 12).
private func characters(_ url: URL) throws -> Set<UInt32> {
    let d = [UInt8](try Data(contentsOf: url))
    func u16(_ o: Int) -> Int { Int(d[o]) << 8 | Int(d[o + 1]) }
    func i16(_ o: Int) -> Int { Int(Int16(bitPattern: UInt16(u16(o)))) }
    func u32(_ o: Int) -> Int { u16(o) << 16 | u16(o + 2) }
    let tables = u16(4)
    var cmap = -1
    for i in 0..<tables where d[(12 + 16 * i)..<(16 + 16 * i)].elementsEqual("cmap".utf8) { cmap = u32(20 + 16 * i) }
    var chars = Set<UInt32>()
    let subtables = u16(cmap + 2)
    for i in 0..<subtables {
        let at = cmap + u32(cmap + 8 + 8 * i)
        let format = u16(at)
        if format == 4 {
            let segs = u16(at + 6) / 2
            let ends = at + 14
            let starts = ends + 2 * segs + 2
            let deltas = starts + 2 * segs
            let ranges = deltas + 2 * segs
            for s in 0..<segs {
                let start = u16(starts + 2 * s)
                let end = u16(ends + 2 * s)
                let delta = i16(deltas + 2 * s)
                let range = u16(ranges + 2 * s)
                var c = start
                while c <= end && c != 0xFFFF {
                    let glyph = range != 0 ? u16(ranges + 2 * s + range + 2 * (c - start)) : c
                    if glyph != 0 && (glyph + delta) & 0xFFFF != 0 { chars.insert(UInt32(c)) }
                    c += 1
                }
            }
        } else if format == 12 {
            let groups = u32(at + 12)
            for g in 0..<groups {
                for c in u32(at + 16 + 12 * g)...u32(at + 20 + 12 * g) { chars.insert(UInt32(c)) }
            }
        }
    }
    return chars
}

@Suite struct BundledReadingFontsTests {
    @Test func areNamedInFonts() {
        #expect(bundledFonts.count > 20)
    }

    @Test(arguments: bundledFonts) func hasEveryTurkishLetter(_ file: String) throws {
        let chars = try characters(assetsDir.appendingPathComponent("fonts").appendingPathComponent(file))
        #expect(String(String.UnicodeScalarView(TURKISH.unicodeScalars.filter { !chars.contains($0.value) })) == "")
    }

    @Test func atkinsonIsTheNextEditionWithAMediumWeight() {
        let atkinson = bundledFonts.filter { $0.lowercased().contains("atkinson") }
        #expect(atkinson.count == 6)
        #expect(atkinson.allSatisfy { $0.hasPrefix("AtkinsonHyperlegibleNext_") })
        #expect(fontDef("atkinson").files[.medium] != nil)
    }
}

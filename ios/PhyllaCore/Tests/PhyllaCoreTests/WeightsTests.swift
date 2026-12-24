import Testing

@testable import PhyllaCore

// Chunk weights: how much page space each chunk takes, in lines, so that page
// numbers estimated from them barely drift between chunks of different kinds.

/// A JPEG header saying the picture is w × h.
private func jpegOf(_ w: Int, _ h: Int) -> [UInt8] {
    var b = [UInt8](repeating: 0, count: 400)
    b.replaceSubrange(0..<20, with: [0xFF, 0xD8, 0xFF, 0xE0, 0x00, 0x10, 0x4A, 0x46, 0x49, 0x46, 0, 1, 1, 0, 0, 1, 0, 1, 0, 0])
    b.replaceSubrange(20..<30, with: [0xFF, 0xC0, 0x00, 0x11, 0x08, UInt8(h >> 8), UInt8(h & 255), UInt8(w >> 8), UInt8(w & 255), 3])
    return b
}

/// A source that counts the bytes read since the converter last paused.
private final class CountingSource: ByteSource {
    let src: MemoryByteSource
    var since = 0
    var most = 0
    init(_ bytes: [UInt8]) { src = MemoryByteSource(bytes) }
    var size: Int { src.size }
    func read(_ offset: Int, _ length: Int) -> [UInt8] {
        let b = src.read(offset, length)
        since += b.count
        most = max(most, since)
        return b
    }
}

@Suite struct ChunkWeightTests {
    @Test func onePerChunkTheSameWhileConvertingAsInTheManifestForEveryFormat() throws {
        let prose = (0..<400).map { "<p>Paragraph \($0) of a book, with enough words in it to fill a line or two of a phone screen.</p>" }.joined()
        let books = [
            try ingestBytes(makeEpub(EpubParts(chapters: [("a.xhtml", xhtml(prose)), ("b.xhtml", xhtml(prose))])), "x.epub"),
            try ingestBytes(enc((0..<2000).map { "Line \($0) of a plain text book, one paragraph a line." }.joined(separator: "\n")), "x.txt"),
            try ingestBytes(
                enc(
                    "<?xml version=\"1.0\" encoding=\"utf-8\"?><FictionBook><body><section>\("<p>Text of a paragraph here.</p>".repeated(3000))</section></body></FictionBook>"
                ), "x.fb2"),
            try ingestBytes(buildMobi(MobiOptions(html: "<html><body>\(prose)</body></html>", title: "M")), "x.mobi"),
        ]
        for r in books {
            let weights = try #require(r.manifest.weights)
            #expect(weights.count == r.manifest.chunks.count)
            #expect(r.sink.infos.keys.sorted().map { r.sink.infos[$0]!.weight } == weights.map { Optional($0) })
            #expect(weights.allSatisfy { $0 >= 1 })
        }
    }

    @Test func aContentsListOfShortLinesWeighsFarMorePerCharacterThanProse() throws {
        let list = (0..<300).map { "<p><a href=\"b.xhtml\">Chapter \($0 + 1)</a></p>" }.joined()
        let prose = "<p>\("All happy families are alike; each unhappy family is unhappy in its own way. ".repeated(50))</p>"
        let r = try ingestBytes(makeEpub(EpubParts(chapters: [("toc.xhtml", xhtml(list)), ("b.xhtml", xhtml(prose))])), "x.epub")
        let w = try #require(r.manifest.weights)
        let m = r.manifest
        func chars(_ c: Int) -> Double { Double((c + 1 < m.chunks.count ? m.chunks[c + 1][1] : m.totalChars) - m.chunks[c][1]) }
        // Every entry takes a line of its own; the prose fills its lines.
        #expect(w[0] >= 300)
        #expect(Double(w[0]) / chars(0) > 2.5 * Double(w[1]) / chars(1))
    }

    @Test func headingsEmptyLinesAndSeparatorsTakeTheirRoom() {
        #expect(blockWeight(Block(k: .h, r: [Run("Chapter One")], l: 1)) > 3)
        #expect(blockWeight(Block(k: .sp)) == 1)
        #expect(blockWeight(Block(k: .hr)) == 1)
        #expect(blockWeight(Block(k: .p, r: [Run("x".repeated(360))])) == 10)
        // Verse: every line counts, however short.
        #expect(blockWeight(Block(k: .v, r: [Run("One\nTwo\nThree")])) == 3)
    }

    @Test func aPictureWeighsWhatItCovers() throws {
        let s = pictureSize(jpegOf(1200, 1800))
        #expect(s?.width == 1200 && s?.height == 1800)
        #expect(pictureSize(fakeJpeg(1)) == nil)
        // Shown a column (340 px) wide, at most a page (680 px) high, in lines of 29 px.
        #expect(abs(pictureLines(1200, 1800) - 510.0 / 29) < 0.005)
        #expect(abs(pictureLines(1000, 3000) - 680.0 / 29) < 0.005)
        #expect(pictureLines(100, 40) < 2)
        let r = try ingestBytes(
            makeEpub(
                EpubParts(
                    chapterBytes: [
                        ("a.xhtml", enc(xhtml("<p><img src=\"plate.jpg\"/></p>"))), ("b.xhtml", enc(xhtml("<p><img src=\"dot.jpg\"/></p>"))),
                        ("c.xhtml", enc(xhtml("<p><img src=\"unknown.jpg\"/></p>"))),
                    ],
                    fileBytes: [("OEBPS/plate.jpg", jpegOf(1200, 1800)), ("OEBPS/dot.jpg", jpegOf(100, 40)), ("OEBPS/unknown.jpg", fakeJpeg(2))])),
            "x.epub")
        #expect(r.manifest.weights == [18, 1, 12])
    }
}

@Suite struct PictureSizeReadingTests {
    @Test func onlySoMuchIsReadBetweenTwoPausesAChapterOf100Photos() throws {
        // A JPEG whose size (SOF0, 800×600) comes after 30 KB of metadata, as with EXIF thumbnails or XMP.
        var s: Int64 = 1
        func noise(_ n: Int) -> [UInt8] {
            (0..<n).map { _ in
                s = (s &* 1_103_515_245 &+ 12345) & 0x7FFF_FFFF
                return UInt8((s >> 16) & 0xFF)
            }
        }
        func jpeg() -> [UInt8] {
            let app = 30_000
            return [0xFF, 0xD8, 0xFF, 0xE1, UInt8(((app + 2) >> 8) & 0xFF), UInt8((app + 2) & 0xFF)] + noise(app)
                + [0xFF, 0xC0, 0, 17, 8, 2, 0x58, 3, 0x20, 3, 1, 0x22, 0, 2, 0x11, 1, 3, 0x11, 1] + noise(20_000) + [0xFF, 0xD9]
        }
        let files = (0..<100).map { ("OEBPS/i\($0).jpg", jpeg()) }
        let body = (0..<100).map { "<p><img src=\"i\($0).jpg\" alt=\"\"/></p>" }.joined()
        let src = CountingSource(makeEpub(EpubParts(chapterBytes: [("c.xhtml", enc(xhtml(body)))], fileBytes: files)))
        let m = try ingestBook(IngestContext(src: src, sink: MemorySink(), fallbackTitle: "b", checkpoint: { src.since = 0 }), "b.epub")
        // (It was 2.2 MB, 6.6 MB inflated, with no pause: under Hermes 300 such photos froze the app for 2.4 s.)
        #expect(src.most < 256 * 1024)
        #expect(m.totalBlocks == 100)
    }
}

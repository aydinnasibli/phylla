import Testing

@testable import PhyllaCore

// ZIP files as tools really write them: an archive comment holding what looks
// like the end record, entries packed in ways the app can't unpack, Windows
// folder separators, an entry claiming to run past the end of the file; and
// compressed chapters read in slices small enough to keep the app responsive.

private func epubEntries(method: Int = 8, flags: Int = 0, claims: Int? = nil, sep: String = "/") -> [ZipFile] {
    [
        ZipFile("mimetype", "application/epub+zip", method: 0),
        ZipFile("META-INF\(sep)container.xml", "<container><rootfiles><rootfile full-path=\"OEBPS/content.opf\"/></rootfiles></container>"),
        ZipFile(
            "OEBPS\(sep)content.opf",
            "<package><metadata><dc:title>Z</dc:title></metadata><manifest><item id=\"c\" href=\"c.xhtml\" media-type=\"application/xhtml+xml\"/></manifest><spine><itemref idref=\"c\"/></spine></package>"
        ),
        ZipFile("OEBPS\(sep)c.xhtml", Array("<html><body><p>Hello zip world.</p></body></html>".utf8), method: method, flags: flags, claims: claims),
    ]
}

private func textOf(_ z: [UInt8]) throws -> [String] { try ingestBytes(z, "z.epub").blocks.map(\.text) }

/// Counts the reads made of a book.
private final class CountingReads: ByteSource {
    let file: MemoryByteSource
    var reads = 0
    init(_ bytes: [UInt8]) { file = MemoryByteSource(bytes) }
    var size: Int { file.size }
    func read(_ offset: Int, _ length: Int) -> [UInt8] {
        reads += 1
        return file.read(offset, length)
    }
}

@Suite struct ZipEdgeTests {
    @Test func anArchiveCommentThatContainsTheEndRecordsSignature() throws {
        let comment: [UInt8] = [0x50, 0x4B, 0x05, 0x06] + [UInt8](repeating: 0x41, count: 30)
        #expect(try textOf(zip(epubEntries(), comment: comment)) == ["Hello zip world."])
    }

    @Test func foldersSeparatedByBackslashes() throws {
        #expect(try textOf(zip(epubEntries(sep: "\\"))) == ["Hello zip world."])
    }

    @Test func entriesTheAppCantUnpackSayWhy() {
        func why(method: Int = 8, flags: Int = 0) -> String {
            let e = ingestFailure(zip(epubEntries(method: method, flags: flags)), "z.epub")
            #expect(e is BookError)
            return e.map(errorText) ?? ""
        }
        #expect(why(flags: 1).contains("locked with a password"))
        #expect(why(method: 99).contains("locked with a password"))
        #expect(why(method: 9).contains("Deflate64"))
        #expect(why(method: 14).contains("LZMA"))
    }

    @Test func compressedChaptersAreInflatedAQuarterSliceAtATime() throws {
        var seed: Int64 = 3
        func rnd() -> Double {
            seed = (seed * 48271) % 2_147_483_647
            return Double(seed) / 2_147_483_647
        }
        var words: [String] = []
        words.reserveCapacity(400_000)
        for _ in 0..<400_000 {
            let c = String(UnicodeScalar(UInt8(97 + Int((rnd() * 26).rounded(.down)))))
            words.append(c.repeated(1 + Int((rnd() * 8).rounded(.down))))
        }
        let z = try ZipArchive.open(MemoryByteSource(zipSync([("a.txt", Array(words.joined(separator: " ").utf8))])))
        let e = try #require(z.find("a.txt"))
        var slices = 0
        var biggest = 0
        try z.stream(e, { biggest = max(biggest, $0.count) }, between: { _ in slices += 1 })
        #expect(slices == (e.compressedSize + 16 * 1024 - 1) / (16 * 1024))
        #expect(biggest < 160 * 1024)
    }

    @Test func anEntryClaimingToRun2GBPastTheEndIsReadToWhereTheFileEnds() throws {
        for method in [0, 8] {
            let src = CountingReads(zip(epubEntries(method: method, claims: 0x7FFF_FFF0)))
            let sink = MemorySink()
            let manifest = try ingestBook(IngestContext(src: src, sink: sink, fallbackTitle: "z"), "z.epub")
            // The book still converts, from what is there.
            #expect(manifest.totalBlocks > 0)
            #expect(sink.blocks().first?.text == "Hello zip world.")
            // Read on to the 2 GB it claims, it took 33,000 reads of nothing (130,000 compressed), with a pause after each.
            #expect(src.reads < 50, "method \(method)")
        }
    }

    @Test func readsJustTheStartOfAnEntry() throws {
        let z = try ZipArchive.open(
            MemoryByteSource(
                zip([ZipFile("big.bin", [UInt8](repeating: 7, count: 1_000_000)), ZipFile("stored.bin", [UInt8](repeating: 9, count: 50_000), method: 0)])))
        #expect(try z.head(try #require(z.find("big.bin")), 1000) == [UInt8](repeating: 7, count: 1000))
        #expect(try z.head(try #require(z.find("stored.bin")), 10) == [UInt8](repeating: 9, count: 10))
    }
}

import Foundation
import Testing

@testable import PhyllaCore

// Damaged files: every byte-level corruption of a book must end in a manifest
// or an error, quickly. Never a hang, a crash of the test runner, or a buffer
// sized by a lie in the file (a ZIP entry claiming to be 4 GB).
//
// "Quickly" is counted, not timed: the reads of the file, the pauses between
// slices of work and the output stay within a small multiple of what the book
// itself takes.

/// Small deterministic PRNG (mulberry32), so failures reproduce.
private final class Mulberry32 {
    var seed: UInt32
    init(_ seed: Int) { self.seed = UInt32(truncatingIfNeeded: seed) }
    func next() -> Double {
        seed = seed &+ 0x6D2B_79F5
        var t = (seed ^ (seed >> 15)) &* (1 | seed)
        t = (t &+ ((t ^ (t >> 7)) &* (61 | t))) ^ t
        return Double(t ^ (t >> 14)) / 4_294_967_296
    }
}

private func corruptEpub() -> [UInt8] {
    zipSync(texts: [
        ("mimetype", "application/epub+zip"),
        ("META-INF/container.xml", "<container><rootfiles><rootfile full-path=\"OEBPS/content.opf\"/></rootfiles></container>"),
        (
            "OEBPS/content.opf",
            "<package><metadata><dc:title>T</dc:title></metadata><manifest>"
                + "<item id=\"a\" href=\"a.xhtml\" media-type=\"application/xhtml+xml\"/><item id=\"n\" href=\"nav.xhtml\" properties=\"nav\" media-type=\"application/xhtml+xml\"/>"
                + "</manifest><spine><itemref idref=\"a\"/></spine></package>"
        ),
        ("OEBPS/nav.xhtml", "<nav epub:type=\"toc\"><ol><li><a href=\"a.xhtml#x\">One</a></li></ol></nav>"),
        ("OEBPS/a.xhtml", "<html><body><h1 id=\"x\">One</h1>\("<p>Some text of the chapter, and more.</p>".repeated(200))</body></html>"),
    ])
}

private func corruptFb2() -> [UInt8] {
    enc(
        "<?xml version=\"1.0\" encoding=\"utf-8\"?><FictionBook><description><title-info><book-title>T</book-title></title-info></description>"
            + "<body><section><title><p>One</p></title>\("<p>Text <emphasis>here</emphasis>.</p>".repeated(200))</section></body></FictionBook>")
}

private func corruptMobi() -> [UInt8] {
    buildMobi(MobiOptions(html: "<html><body>\("<p>Paragraph of text.</p>".repeated(300))</body></html>", title: "T"))
}

private func mutate(_ bytes: [UInt8], _ r: Mulberry32) -> [UInt8] {
    var out = bytes
    let kind = r.next()
    func pick(_ n: Int) -> Int { Int((r.next() * Double(n)).rounded(.down)) }
    if kind < 0.6 {
        // Flip a few bytes.
        var n = 1 + pick(8)
        while n > 0 {
            let at = pick(out.count)
            out[at] = UInt8(pick(256))
            n -= 1
        }
        return out
    }
    // A download cut short.
    if kind < 0.8 { return Array(out[0..<pick(out.count)]) }
    // A run of 0xFF: maxes out sizes and offsets.
    let at = pick(out.count)
    let end = min(out.count, at + 4 + pick(8))
    for i in at..<end { out[i] = 0xFF }
    return out
}

private struct Work {
    var reads = 0
    var read = 0
    var pauses = 0
    var written = 0
}

private final class CountingWork: ByteSource {
    let file: MemoryByteSource
    var work = Work()
    init(_ bytes: [UInt8]) { file = MemoryByteSource(bytes) }
    var size: Int { file.size }
    func read(_ offset: Int, _ length: Int) -> [UInt8] {
        let b = file.read(offset, length)
        work.reads += 1
        work.read += b.count
        return b
    }
}

/// Convert `bytes`, counting the work: reads of the file (and bytes read), pauses, and bytes written.
private func counted(_ bytes: [UInt8], _ name: String) -> Work {
    let src = CountingWork(bytes)
    let sink = MemorySink()
    _ = try? ingestBook(IngestContext(src: src, sink: sink, fallbackTitle: name, checkpoint: { src.work.pauses += 1 }), name)
    var work = src.work
    work.written = sink.bytesWritten + sink.images.values.reduce(0) { $0 + $1.count }
    return work
}

private let CASES = 150

@Suite struct CorruptedBookTests {
    @Test(arguments: [("epub", "x.epub"), ("fb2", "x.fb2"), ("mobi", "x.mobi")])
    func randomCorruptionsAllEndInABookOrAnErrorWithLittleMoreWork(_ kind: String, _ name: String) {
        let good = kind == "epub" ? corruptEpub() : kind == "fb2" ? corruptFb2() : corruptMobi()
        let whole = counted(good, name)
        // Fifty times the book's own: a corruption takes a few times that at most, a loop over a lying size thousands.
        let most = Work(
            reads: 50 * whole.reads, read: 50 * good.count, pauses: 50 * max(1, whole.pauses), written: 50 * max(whole.written, good.count))
        let r = Mulberry32(name.utf16.count * 7919)
        for i in 0..<CASES {
            let work = counted(mutate(good, r), name)
            #expect(work.reads <= most.reads, "case \(i): reads")
            #expect(work.read <= most.read, "case \(i): read")
            #expect(work.pauses <= most.pauses, "case \(i): pauses")
            #expect(work.written <= most.written, "case \(i): written")
        }
    }
}

private func cuts(_ bytes: [UInt8], _ at: [Double] = [0.2, 0.5, 0.9, 0.99]) -> [[UInt8]] {
    at.map { Array(bytes[0..<Int((Double(bytes.count) * $0).rounded(.down))]) }
}

@Suite struct CutShortTests {
    @Test func anEpubOrAZippedFb2IsStillKnownAndSaidToBeDamaged() {
        for (b, format) in [(corruptEpub(), SniffedFormat.epub), (zipSync([("book.fb2", corruptFb2())]), SniffedFormat.fb2Zip)] {
            for cut in cuts(b) {
                #expect(sniff(cut) == format)
                // Shared without a name, or picked by its name.
                #expect(ingestFailureText(cut, "document").contains(CUT_SHORT))
                #expect(ingestFailureText(cut, "x.\(format.rawValue)").contains(CUT_SHORT))
            }
        }
        // Any other ZIP cut short still isn't a book.
        let docx = zipSync(texts: [("[Content_Types].xml", "<Types/>".repeated(50)), ("word/document.xml", "<w:document/>".repeated(200))])
        for cut in cuts(docx) { #expect(sniff(cut) == nil) }
    }

    @Test func anFb2CutInItsTextIsDamagedCutInThePicturesAllItsTextIsThere() throws {
        let xml = String(decoding: corruptFb2(), as: UTF8.self).replacingOccurrences(
            of: "</FictionBook>", with: "<binary id=\"p.jpg\" content-type=\"image/jpeg\">\("QUJD".repeated(4000))</binary></FictionBook>")
        let whole = try ingestBytes(enc(xml), "x.fb2")
        for at in [xml.jsIndexOf("<body>") - 20, xml.jsIndexOf("<body>") + 500, xml.jsIndexOf("</body>") - 3] {
            let cut = enc(xml.jsSlice(0, at))
            #expect(sniff(cut) == .fb2)
            #expect(ingestFailureText(cut, "document").contains(CUT_SHORT))
        }
        let inPicture = try ingestBytes(enc(xml.jsSlice(0, xml.jsIndexOf("<binary") + 3000)), "x.fb2")
        #expect(inPicture.blocks == whole.blocks)
    }

    @Test func aMobiOrAzw3WhoseTextIsCutShortIsStillAKindleBookAndDamaged() throws {
        let html = "<html><body>\("<p>Paragraph of text.</p>".repeated(600))</body></html>"
        for (b, format) in [
            (buildMobi(MobiOptions(html: html, title: "T")), SniffedFormat.mobi), (buildMobi(MobiOptions(html: html, title: "T", kf8: true)), SniffedFormat.azw3),
        ] {
            #expect(try ingestBytes(b, "x").manifest.format.rawValue == format.rawValue)
            for cut in cuts(b) {
                #expect(sniff(cut) == format)
                #expect(ingestFailureText(cut, "document").contains(CUT_SHORT))
            }
            // Cut before its list of records ends.
            let head = Array(b[0..<70])
            #expect(sniff(head) == .mobi || sniff(head) == .azw3)
            #expect(ingestFailureText(head, "x.\(format.rawValue)").contains(CUT_SHORT))
        }
    }
}

/// Patch the central-directory size fields of one entry.
private func lieAboutSize(_ z: [UInt8], _ entry: String, _ size: UInt32) -> [UInt8] {
    var out = z
    let name = enc(entry)
    var p = 0
    while p + 46 < out.count {
        defer { p += 1 }
        if out[p] != 0x50 || out[p + 1] != 0x4B || out[p + 2] != 1 || out[p + 3] != 2 { continue }
        let len = Int(out[p + 28]) | Int(out[p + 29]) << 8
        if len == name.count && Array(out[(p + 46)..<(p + 46 + len)]) == name {
            for k in 0..<4 { out[p + 24 + k] = UInt8((size >> (8 * UInt32(k))) & 255) }
            return out
        }
    }
    Issue.record("entry not found")
    return out
}

@Suite struct LyingZipEntryTests {
    @Test func aPackageFileClaimingToBe4GBIsRefusedNotAllocated() throws {
        let bad = lieAboutSize(corruptEpub(), "OEBPS/content.opf", 0xFFFF_FFF0)
        let z = try ZipArchive.open(MemoryByteSource(bad))
        let e = try #require(z.find("OEBPS/content.opf"))
        #expect(throws: BookError.self) { try z.read(e) }
        #expect(ingestFailure(bad, "x.epub") is BookError)
    }

    @Test func aChapterThatInflatesFarPastItsDeclaredSizeIsStopped() {
        let bomb = zipSync([
            ("mimetype", enc("application/epub+zip")),
            ("META-INF/container.xml", enc("<container><rootfiles><rootfile full-path=\"c.opf\"/></rootfiles></container>")),
            (
                "c.opf",
                enc(
                    "<package><manifest><item id=\"a\" href=\"a.xhtml\" media-type=\"application/xhtml+xml\"/></manifest><spine><itemref idref=\"a\"/></spine></package>"
                )
            ),
            ("a.xhtml", [UInt8](repeating: 0x20, count: 8 * 1024 * 1024)),
        ])
        // Declared as 1 KB, really 8 MB.
        let bad = lieAboutSize(bomb, "a.xhtml", 1024)
        #expect(ingestFailure(bad, "x.epub") is BookError)
    }

    @Test func realEntriesUpToTheLimitStillRead() throws {
        #expect(MAX_ENTRY_BYTES >= 512 * 1024 * 1024)
        let z = try ZipArchive.open(MemoryByteSource(corruptEpub()))
        #expect(String(decoding: try z.read(try #require(z.find("mimetype"))), as: UTF8.self) == "application/epub+zip")
    }
}

private func isSafeName(_ f: String) -> Bool {
    !f.isEmpty && f.unicodeScalars.allSatisfy { ("A"..."Z").contains($0) || ("a"..."z").contains($0) || ("0"..."9").contains($0) || "._-".unicodeScalars.contains($0) }
}

@Suite struct ZipSlipTests {
    @Test func imagesAndCoversAreWrittenUnderSafeNamesOnly() throws {
        let evil = "../../../library.json"
        let book = zipSync([
            ("mimetype", enc("application/epub+zip")),
            ("META-INF/container.xml", enc("<container><rootfiles><rootfile full-path=\"c.opf\"/></rootfiles></container>")),
            (
                "c.opf",
                enc(
                    "<package><metadata><meta name=\"cover\" content=\"cv\"/></metadata><manifest><item id=\"cv\" href=\"\(evil)\" media-type=\"image/png\"/>"
                        + "<item id=\"a\" href=\"a.xhtml\" media-type=\"application/xhtml+xml\"/></manifest><spine><itemref idref=\"a\"/></spine></package>")
            ),
            ("a.xhtml", enc("<p>x<img src=\"\(evil)\"/><img src=\"/etc/passwd\"/></p>")),
            ("library.json", [137, 80, 78, 71]),
        ])
        let r = try ingestBytes(book, "x.epub")
        for n in r.sink.images.keys { #expect(isSafeName(n), "\(n)") }
        for ref in r.manifest.images.values { if case .file(let f) = ref { #expect(isSafeName(f), "\(f)") } }

        let fb = enc(
            "<FictionBook><body><section><p>x<image l:href=\"#../../evil\"/></p></section></body>"
                + "<binary id=\"../../evil\" content-type=\"image/png\">iVBORw0KGgo=</binary></FictionBook>")
        let f = try ingestBytes(fb, "x.fb2")
        #expect(f.sink.images.count > 0)
        for n in f.sink.images.keys { #expect(isSafeName(n), "\(n)") }
    }
}

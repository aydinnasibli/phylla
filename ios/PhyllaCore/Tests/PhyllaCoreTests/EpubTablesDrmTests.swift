import Foundation
import Testing

@testable import PhyllaCore

// EPUB tables (one paragraph per row) and copy-protected EPUBs (refused with a clear message).

/// A minimal EPUB: chapters (file name -> XHTML) under OEBPS/, plus extra files at the given paths.
private func epub(_ chapters: [(String, String)], _ extra: [(String, String)] = []) -> [UInt8] {
    let items = chapters.enumerated().map { "<item id=\"c\($0.offset)\" href=\"\($0.element.0)\" media-type=\"application/xhtml+xml\"/>" }.joined()
    let spine = chapters.indices.map { "<itemref idref=\"c\($0)\"/>" }.joined()
    var f: [(String, String)] = [
        ("mimetype", "application/epub+zip"),
        ("META-INF/container.xml", "<container><rootfiles><rootfile full-path=\"OEBPS/content.opf\"/></rootfiles></container>"),
        ("OEBPS/content.opf", "<package><metadata><dc:title>T</dc:title></metadata><manifest>\(items)</manifest><spine>\(spine)</spine></package>"),
    ]
    f += chapters.map { ("OEBPS/\($0.0)", $0.1) }
    f += extra
    return zipSync(texts: f)
}

private func chapter(_ body: String) -> [UInt8] { epub([("a.xhtml", "<html><body>\(body)</body></html>")]) }

private func boldText(_ b: Block) -> String { (b.r ?? []).filter { $0.style & Style.bold != 0 }.map(\.text).joined() }

@Suite struct EpubTableTests {
    @Test func aRowIsOneParagraphCellsJoinedHeaderCellsBold() throws {
        let blocks = try ingestBytes(
            chapter(
                "<p>Before</p><table><caption>Kings</caption><thead><tr><th>Name</th><th>Reign</th></tr></thead>"
                    + "<tbody><tr><td>Alfred</td><td>871–899</td></tr><tr><td><p>Edward</p><p>the Elder</p></td><td>899–924</td></tr></tbody></table><p>After</p>"),
            "k.epub"
        ).blocks
        #expect(texts(blocks) == ["Before", "Kings", "Name · Reign", "Alfred · 871–899", "Edward the Elder · 899–924", "After"])
        #expect(boldText(blocks[2]).filter { !$0.isWhitespace } == "NameReign")
        #expect(boldText(blocks[3]) == "")
    }

    @Test func unclosedCellsAndRowsAndEmptyCells() throws {
        let blocks = try ingestBytes(chapter("<table><tr><td>a<td><td>c<tr><td>d<td>e</table><p>x</p>"), "t.epub").blocks
        #expect(texts(blocks) == ["a · c", "d · e", "x"])
    }

    @Test func aNestedTableGetsRowsOfItsOwnTheOuterRowGoesOnAroundIt() throws {
        let blocks = try ingestBytes(
            chapter("<table><tr><td>outer 1</td><td><table><tr><td>in a</td><td>in b</td></tr></table></td><td>outer 3</td></tr><tr><td>last</td></tr></table>"),
            "n.epub"
        ).blocks
        #expect(texts(blocks) == ["outer 1", "in a · in b", "outer 3", "last"])
    }

    @Test func lineBreaksHeadingsAndListsInsideACellStayInTheRow() throws {
        let blocks = try ingestBytes(chapter("<table><tr><td>one<br/>two</td><td><h3>Head</h3><ul><li>x</li><li>y</li></ul></td></tr></table>"), "c.epub").blocks
        #expect(texts(blocks) == ["one two · Head x y"])
        #expect(boldText(blocks[0]).jsTrimmed == "Head")
    }

    @Test func aHugeTableConvertsInTimeLinearInItsRowsOneBlockPerRow() throws {
        func table(_ n: Int) -> [UInt8] {
            chapter("<table>\((0..<n).map { "<tr><td>r\($0)</td><td>v\($0)</td><td>w\($0)</td></tr>" }.joined(separator: "\n"))</table>")
        }
        let small = table(1500)
        let big = table(6000)
        func time(_ bytes: [UInt8]) throws -> Double {
            let t0 = ContinuousClock.now
            _ = try ingestBytes(bytes, "h.epub")
            let d = ContinuousClock.now - t0
            return Double(d.components.seconds) * 1000 + Double(d.components.attoseconds) / 1e15
        }
        let blocks = try ingestBytes(big, "h.epub").blocks
        #expect(blocks.count == 6000)
        #expect(blocks[5999].text == "r5999 · v5999 · w5999")
        // (Compared, not timed against a clock: taken in turns, best of three, so a busy machine slows both alike.)
        var s = Double.infinity
        var b = Double.infinity
        for _ in 0..<3 {
            s = min(s, try time(small))
            b = min(b, try time(big))
        }
        // Linear (×4), not quadratic (×16).
        #expect(b / max(s, 1) < 10)
    }
}

private func ENC(_ algorithm: String, _ uri: String) -> String {
    "<encryption xmlns=\"urn:oasis:names:tc:opendocument:xmlns:container\"><EncryptedData xmlns=\"http://www.w3.org/2001/04/xmlenc#\">"
        + "<EncryptionMethod Algorithm=\"\(algorithm)\"/><KeyInfo xmlns=\"http://www.w3.org/2000/09/xmldsig#\"><resource xmlns=\"http://ns.adobe.com/adept\"/></KeyInfo>"
        + "<CipherData><CipherReference URI=\"\(uri)\"/></CipherData></EncryptedData></encryption>"
}
private let AES = "http://www.w3.org/2001/04/xmlenc#aes128-cbc"
private let drmBook = [("a.xhtml", "<html><body><p>Readable</p></body></html>")]

@Suite struct CopyProtectedEpubTests {
    @Test func refusesEncryptedChaptersAdobeAdeptWithAClearMessage() throws {
        let file = epub(drmBook, [("META-INF/encryption.xml", ENC(AES, "OEBPS/a.xhtml")), ("META-INF/rights.xml", "<rights/>")])
        let err = try #require(ingestFailure(file, "x.epub"))
        let book = try #require(err as? BookError)
        #expect(book.message.hasPrefix("This book is copy-protected (DRM)"))
        #expect(book.message.hasSuffix(" It uses Adobe DRM."))
    }

    @Test func refusesEncryptedContentWithoutRightsXmlAndAChapterWithoutAnExtension() {
        #expect(ingestFailureText(epub(drmBook, [("META-INF/encryption.xml", ENC(AES, "OEBPS/a.xhtml"))]), "x.epub").contains("DRM"))
        let noExt = epub([("chapter1", "<html><body><p>x</p></body></html>")], [("META-INF/encryption.xml", ENC(AES, "OEBPS/chapter1"))])
        #expect(ingestFailureText(noExt, "x.epub").contains("DRM"))
    }

    @Test func refusesAppleFairPlayAndReadiumLcpBooksNamingTheKindOfDrm() {
        let encrypted = [("META-INF/encryption.xml", ENC(AES, "OEBPS/a.xhtml"))]
        #expect(
            ingestFailureText(epub(drmBook, encrypted + [("META-INF/sinf.xml", "<fairplay:sinf/>")]), "x.epub").contains(
                "This book is copy-protected (DRM), so it can only be read in the app of the store it came from. It uses Apple FairPlay."))
        #expect(ingestFailureText(epub(drmBook, encrypted + [("META-INF/license.lcpl", "{}")]), "x.epub").hasSuffix("It uses Readium LCP."))
    }

    @Test(arguments: ["META-INF/rights.xml", "META-INF/sinf.xml", "META-INF/license.lcpl"])
    func acceptsBooksThatOnlyCarryADrmFileOverUnencryptedText(marker: String) throws {
        #expect(texts(try ingestBytes(epub(drmBook, [(marker, "<rights/>")]), "x.epub").blocks) == ["Readable"])
    }

    @Test func acceptsBooksWhoseFontsAreOnlyObfuscated() throws {
        let enc =
            "<encryption>"
            + ["http://www.idpf.org/2008/embedding", "http://ns.adobe.com/pdf/enc#RC"].enumerated().map {
                "<EncryptedData><EncryptionMethod Algorithm=\"\($0.element)\"/><CipherData><CipherReference URI=\"OEBPS/fonts/f\($0.offset).otf\"/></CipherData></EncryptedData>"
            }.joined() + "</encryption>"
        #expect(texts(try ingestBytes(epub(drmBook, [("META-INF/encryption.xml", enc)]), "x.epub").blocks) == ["Readable"])
    }

    @Test func aReallyEncryptedFontAloneDoesNotBlockTheText() throws {
        #expect(texts(try ingestBytes(epub(drmBook, [("META-INF/encryption.xml", ENC(AES, "OEBPS/fonts/f.otf"))]), "x.epub").blocks) == ["Readable"])
    }
}

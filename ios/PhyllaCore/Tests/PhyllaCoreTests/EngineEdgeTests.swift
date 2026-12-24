import Foundation
import Testing

@testable import PhyllaCore

// Edge cases found in the pre-release audit; each failed before its fix.

/// A minimal EPUB's files with the given chapters (file name -> XHTML) and nav entries.
private func edgeEpub(_ chapters: [(String, String)], _ navLis: String = "") -> [(String, [UInt8])] {
    let items = chapters.enumerated().map {
        "<item id=\"c\($0.offset)\" href=\"\($0.element.0.addingPercentEncoding(withAllowedCharacters: .urlPathAllowed)!)\" media-type=\"application/xhtml+xml\"/>"
    }.joined()
    let spine = chapters.indices.map { "<itemref idref=\"c\($0)\"/>" }.joined()
    var f: [(String, [UInt8])] = [
        ("mimetype", enc("application/epub+zip")),
        ("META-INF/container.xml", enc("<container><rootfiles><rootfile full-path=\"OEBPS/content.opf\"/></rootfiles></container>")),
        (
            "OEBPS/content.opf",
            enc(
                "<package><metadata><dc:title>T</dc:title></metadata><manifest>\(items)<item id=\"nav\" href=\"nav.xhtml\" media-type=\"application/xhtml+xml\" properties=\"nav\"/></manifest><spine>\(spine)</spine></package>"
            )
        ),
        ("OEBPS/nav.xhtml", enc("<html><body><nav epub:type=\"toc\"><ol>\(navLis)</ol></nav></body></html>")),
    ]
    for (n, html) in chapters { f.append(("OEBPS/\(n)", enc(html))) }
    return f
}

private func storedZip(_ files: [(String, [UInt8])]) -> [UInt8] { zip(files.map { ZipFile($0.0, $0.1, method: 0) }) }

@Suite struct EpubEdgeTests {
    @Test func aTurkishIBeforeAStyleDoesNotSwallowTheChapter() throws {
        let r = try ingestBytes(
            zipSync(edgeEpub([("a.xhtml", "<html><head><title>İlk</title><style>p{}</style></head><body><p>Salam dünya</p></body></html>")])), "x.epub")
        #expect(texts(r.blocks) == ["Salam dünya"])
    }

    @Test func aNamespacedSvgStyleEndsWhereItShould() throws {
        let r = try ingestBytes(
            zipSync(edgeEpub([("a.xhtml", "<html><body><p>Before</p><svg:svg><svg:style>.a{}</svg:style></svg:svg><p>After</p></body></html>")])), "x.epub")
        #expect(texts(r.blocks) == ["Before", "After"])
    }

    @Test func aHugeDataUriImageIsSkippedNotTurnedIntoText() throws {
        let big = "A".repeated(200_000)
        let r = try ingestBytes(
            storedZip(edgeEpub([("a.xhtml", "<html><body><p>Before</p><p><img alt=\"x\" src=\"data:image/png;base64,\(big)\"/></p><p>After</p></body></html>")])),
            "x.epub")
        #expect(texts(r.blocks) == ["Before", "After"])
    }

    @Test func readsUtf8FileNamesWrittenWithoutTheUtf8Flag() throws {
        var z = zipSync(edgeEpub([("Глава.xhtml", "<p>Привет</p>")]))
        var i = 0
        while i + 10 < z.count {
            if z[i] == 0x50 && z[i + 1] == 0x4B && z[i + 2] == 3 && z[i + 3] == 4 { z[i + 7] &= ~0x08 }
            if z[i] == 0x50 && z[i + 1] == 0x4B && z[i + 2] == 1 && z[i + 3] == 2 { z[i + 9] &= ~0x08 }
            i += 1
        }
        #expect(texts(try ingestBytes(z, "x.epub").blocks) == ["Привет"])
    }

    @Test func aTocAnchorOnAHeadingAfterLooseTextPointsAtTheHeading() throws {
        let r = try ingestBytes(
            zipSync(
                edgeEpub(
                    [("a.xhtml", "<html><body><div>Loose intro text<h2 id=\"c2\">Chapter Two</h2><p>Body</p></div></body></html>")],
                    "<li><a href=\"a.xhtml#c2\">Chapter Two</a></li>")), "x.epub")
        let b = try #require(r.manifest.toc.first { $0.t == "Chapter Two" }).b
        #expect(r.blocks[b].text == "Chapter Two")
    }

    @Test func percentEncodedFragmentsFindTheirIds() throws {
        let r = try ingestBytes(
            zipSync(
                edgeEpub(
                    [("a.xhtml", "<html><body><p>One</p><p>Two</p><h2 id=\"гл1\">Глава</h2><p>Text</p></body></html>")],
                    "<li><a href=\"a.xhtml#%D0%B3%D0%BB1\">Глава</a></li>")), "x.epub")
        let b = try #require(r.manifest.toc.first { $0.t == "Глава" }).b
        #expect(r.blocks[b].text == "Глава")
    }
}

@Suite struct Fb2NotesEdgeTests {
    @Test func footnotesAreNeitherTocEntriesNorSeparateChapters() throws {
        let notes = (1...5).map { "<section id=\"n\($0)\"><title><p>\($0)</p></title><p>Note \($0)</p></section>" }.joined()
        let xml =
            "<?xml version=\"1.0\" encoding=\"utf-8\"?><FictionBook><body><section><title><p>Chapter</p></title><p>Text<a l:href=\"#n1\" type=\"note\">1</a></p></section></body><body name=\"notes\"><title><p>Notes</p></title>\(notes)</body></FictionBook>"
        let r = try ingestBytes(enc(xml), "b.fb2")
        #expect(r.manifest.toc.map(\.t) == ["Chapter", "Notes"])
        #expect(r.manifest.chunks.count <= 2)
        #expect(r.manifest.notes?["#n1"] != nil)
    }
}

@Suite struct Fb2PicturesEdgeTests {
    @Test func aBigPictureComesThroughWholeCleanedOfLineBreaks() throws {
        let line = "QUJDREVGR0hJSktMTU5PUFFSU1RVVldYWVphYmNkZWZnaGlqa2xtbm9wcXJzdHV2\n"
        // ~20 MB
        let b64 = line.repeated(300_000)
        let xml = enc(
            "<?xml version=\"1.0\" encoding=\"utf-8\"?><FictionBook><body><section><p>Text.</p></section></body><binary id=\"big\" content-type=\"image/jpeg\">\(b64)</binary></FictionBook>"
        )
        let sink = MemorySink()
        _ = try ingestBook(IngestContext(src: MemoryByteSource(xml), sink: sink, fallbackTitle: "b"), "b.fb2")
        let clean = b64.replacingOccurrences(of: "\n", with: "")
        if let s = sink.imagesBase64["b_big.jpg"] {
            #expect(s == clean)
        } else {
            #expect(sink.images["b_big.jpg"] == Data(base64Encoded: clean))
        }
    }
}

@Suite struct TxtHeadingEdgeTests {
    @Test func sentencesStartingWithPartOrBookStayParagraphs() throws {
        let txt = "He was tired.\nPart of me wanted to stay.\nBook me a flight, she said.\nChapter 12\nThe end came.\nPart II: The Return\nГлава первая\n"
        let r = try ingestBytes(enc(txt), "a.txt")
        #expect(r.manifest.toc.map(\.t) == ["Chapter 12", "Part II: The Return", "Глава первая"])
    }

    @Test func aTextWithNoNameIsTitledByItsFirstLine() throws {
        let r = try ingestBytes(enc("\n  The Old Man and the Sea  \n\nHe was an old man who fished alone.\n"), "Untitled")
        #expect(r.manifest.title == "The Old Man and the Sea")
        let long = try ingestBytes(
            enc("It was the best of times, it was the worst of times, it was the age of wisdom, it was the age of foolishness.\n"), "Untitled")
        #expect(long.manifest.title == "It was the best of times, it was the worst of times, it was…")
        // A real name is kept.
        #expect(try ingestBytes(enc("First line.\n"), "Notes from Underground").manifest.title == "Notes from Underground")
    }

    @Test func aLongRunWithoutSpacesNeverSplitsAnEmojiInHalf() throws {
        let r = try ingestBytes(enc("a" + "😀".repeated(5000)), "e.txt")
        // (A Swift string can't hold half a pair: a split one would show as U+FFFD.)
        for t in texts(r.blocks) { #expect(!t.unicodeScalars.contains("\u{FFFD}")) }
        #expect(texts(r.blocks).joined() == "a" + "😀".repeated(5000))
    }
}

@Suite struct PalmDocEdgeTests {
    @Test func keepsParagraphBreaksAndTreatsLessThanAndAmpersandAsText() throws {
        var book = buildMobi(MobiOptions(html: "Line one & more\nLine two <b>\n\nSecond para here.", title: "Plain", compression: 1))
        // Make it a plain PalmDOC file: type TEXtREAd, no MOBI header.
        book.replaceSubrange(60..<68, with: enc("TEXtREAd"))
        let rec0 = Int(book[78]) << 24 | Int(book[79]) << 16 | Int(book[80]) << 8 | Int(book[81])
        book.replaceSubrange((rec0 + 16)..<(rec0 + 20), with: enc("XXXX"))
        let r = try ingestBytes(book, "plain.pdb")
        #expect(texts(r.blocks) == ["Line one & more", "Line two <b>", "Second para here."])
    }
}

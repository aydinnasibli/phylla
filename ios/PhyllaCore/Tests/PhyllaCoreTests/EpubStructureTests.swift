import Foundation
import Testing

@testable import PhyllaCore

// EPUB structure the converter used to get wrong: what's in the spine, how
// contents and covers are found, links back from notes, file names written
// by macOS, and books with nothing in them.

private func jpeg(_ n: Int = 3000) -> [UInt8] {
    var b = bytes(n) { UInt8(($0 &* 7919) & 0xFF) }
    b.replaceSubrange(0..<4, with: [0xFF, 0xD8, 0xFF, 0xE0])
    return b
}

private func shown(_ r: Ingested) -> [String] { r.blocks.map { $0.k == .img ? "[img \($0.s ?? "")]" : $0.text } }

@Suite struct EpubSpineTests {
    @Test func aPictureInTheSpineIsAPicturePage() throws {
        let r = try ingestBytes(
            makeEpub(
                EpubParts(
                    chapterBytes: [("c1.xhtml", enc(xhtml("<p>Text page</p>")))], items: "<item id=\"pg\" href=\"images/p1.jpg\" media-type=\"image/jpeg\"/>",
                    spine: ["c0", "pg"], fileBytes: [("OEBPS/images/p1.jpg", jpeg())])), "x.epub")
        #expect(shown(r) == ["Text page", "[img OEBPS/images/p1.jpg]"])
    }

    @Test func anSvgPageShowsItsPictureAStylesheetInTheSpineShowsNothing() throws {
        let svg =
            "<?xml version=\"1.0\"?><svg xmlns=\"http://www.w3.org/2000/svg\" xmlns:xlink=\"http://www.w3.org/1999/xlink\"><title>Cover</title><desc>A drawing of a ship</desc><image width=\"600\" height=\"800\" xlink:href=\"images/cover.jpg\"/></svg>"
        let r = try ingestBytes(
            makeEpub(
                EpubParts(
                    chapterBytes: [("c1.xhtml", enc(xhtml("<p>Text</p>")))],
                    items: "<item id=\"sv\" href=\"cover.svg\" media-type=\"image/svg+xml\"/><item id=\"st\" href=\"style.css\" media-type=\"text/css\"/>",
                    spine: ["sv", "st", "c0"],
                    fileBytes: [("OEBPS/cover.svg", enc(svg)), ("OEBPS/images/cover.jpg", jpeg()), ("OEBPS/style.css", enc("p { color: red }"))])), "x.epub")
        #expect(shown(r) == ["[img OEBPS/images/cover.jpg]", "Text"])
    }

    @Test func aBookWithNothingToShowIsRefusedWithAClearMessage() {
        let empty = zipSync(texts: [
            ("mimetype", "application/epub+zip"),
            ("META-INF/container.xml", "<container><rootfiles><rootfile full-path=\"c.opf\"/></rootfiles></container>"),
            ("c.opf", "<package><metadata><dc:title>Empty</dc:title></metadata><manifest/><spine/></package>"),
        ])
        #expect(ingestFailureText(empty, "x.epub").contains("empty"))
    }
}

@Suite struct EpubContentsTests {
    @Test func entriesWhoseLinkDiffersOnlyInCaseOrUsesDotSegments() throws {
        let r = try ingestBytes(
            makeEpub(
                EpubParts(
                    chapters: [
                        ("Text/Chapter1.xhtml", xhtml("<h1>One</h1><p>a</p>")), ("Text/ch2.xhtml", xhtml("<h1>Two</h1><p>b</p>")),
                        ("Text/ch3.xhtml", xhtml("<h1>Three</h1>")),
                    ],
                    nav:
                        "<nav epub:type=\"toc\"><ol><li><a href=\"text/chapter1.xhtml\">One</a></li><li><a href=\"Text/CH2.xhtml\">Two</a></li><li><a href=\"./Text/../Text/ch3.xhtml\">Three</a></li></ol></nav>"
                )), "x.epub")
        #expect(r.manifest.toc == [TocEntry(t: "One", l: 0, b: 0), TocEntry(t: "Two", l: 0, b: 2), TocEntry(t: "Three", l: 0, b: 4)])
    }

    @Test(arguments: ["<nav xmlns:ops=\"http://www.idpf.org/2007/ops\" ops:type=\"toc\">", "<nav role=\"doc-toc\">"])
    func aNavWithAnotherPrefixOrADocTocRole(nav: String) throws {
        let r = try ingestBytes(
            makeEpub(
                EpubParts(
                    chapters: [("a.xhtml", xhtml("<h2>Part A</h2><p>x</p>")), ("b.xhtml", xhtml("<h2>Part B</h2>"))],
                    nav: "\(nav)<ol><li><a href=\"a.xhtml\">Real title A</a></li><li><a href=\"b.xhtml\">Real title B</a></li></ol></nav>")), "x.epub")
        #expect(r.manifest.toc.map(\.t) == ["Real title A", "Real title B"])
    }
}

struct CoverCase: CustomTestStringConvertible, Sendable {
    let label: String
    let metadata: String
    let items: String
    var guide: String?
    var testDescription: String { "found from \(label)" }
}

@Suite struct EpubCoverTests {
    static let cases: [CoverCase] = [
        CoverCase(
            label: "the metadata naming the picture by its path", metadata: "<dc:title>T</dc:title><meta name=\"cover\" content=\"images/cover.jpg\"/>",
            items: "<item id=\"img1\" href=\"images/cover.jpg\" media-type=\"image/jpeg\" properties=\"cover-image\"/>"),
        CoverCase(
            label: "the metadata naming an id that isn’t there", metadata: "<dc:title>T</dc:title><meta name=\"cover\" content=\"missing\"/>",
            items: "<item id=\"ci\" href=\"images/cover.jpg\" media-type=\"image/jpeg\" properties=\"cover-image\"/>"),
        CoverCase(
            label: "the metadata naming the cover page", metadata: "<dc:title>T</dc:title><meta name=\"cover\" content=\"cp\"/>",
            items: "<item id=\"cp\" href=\"cover.xhtml\" media-type=\"application/xhtml+xml\"/>"),
        CoverCase(
            label: "only the guide", metadata: "<dc:title>T</dc:title>", items: "<item id=\"cp\" href=\"cover.xhtml\" media-type=\"application/xhtml+xml\"/>",
            guide: "<reference type=\"cover\" href=\"cover.xhtml\" title=\"Cover\"/>"),
        CoverCase(
            label: "only a picture called cover", metadata: "<dc:title>T</dc:title>",
            items: "<item id=\"pic\" href=\"images/cover.jpg\" media-type=\"image/jpeg\"/>"),
    ]

    @Test(arguments: cases)
    func found(_ c: CoverCase) throws {
        let r = try ingestBytes(
            makeEpub(
                EpubParts(
                    chapterBytes: [("a.xhtml", enc(xhtml("<p>x</p>")))], metadata: c.metadata, items: c.items,
                    fileBytes: [("OEBPS/images/cover.jpg", jpeg()), ("OEBPS/cover.xhtml", enc(xhtml("<div><img src=\"images/cover.jpg\" alt=\"Cover\"/></div>")))],
                    guide: c.guide)), "x.epub")
        #expect(r.manifest.cover == "__cover")
        #expect(r.sink.images["cover.jpg"] != nil || r.sink.imagesBase64["cover.jpg"] != nil)
    }

    @Test func elseThePictureOnAFirstPageThatIsLittleMoreThanThatPicture() throws {
        let r = try ingestBytes(
            makeEpub(
                EpubParts(
                    chapterBytes: [("cover.xhtml", enc(xhtml("<p><img src=\"art.png\"/></p>"))), ("a.xhtml", enc(xhtml("<p>Text</p>")))],
                    fileBytes: [("OEBPS/art.png", [0x89, 0x50, 0x4E, 0x47, 0x0D, 0x0A, 0x1A, 0x0A])])), "x.epub")
        #expect(r.manifest.cover == "__cover")
        let chapterFirst = try ingestBytes(
            makeEpub(
                EpubParts(
                    chapterBytes: [("a.xhtml", enc(xhtml("<p>\("Chapter text. ".repeated(40))<img src=\"art.png\"/></p>")))],
                    fileBytes: [("OEBPS/art.png", [0x89, 0x50, 0x4E, 0x47])])), "x.epub")
        #expect(chapterFirst.manifest.cover == nil)
    }
}

@Suite struct EpubAuthorTests {
    private func author(_ metadata: String) throws -> String {
        try ingestBytes(makeEpub(EpubParts(chapters: [("a.xhtml", xhtml("<p>x</p>"))], metadata: "<dc:title>T</dc:title>\(metadata)")), "x.epub").manifest.author
    }

    @Test func aTranslatorOrIllustratorListedAsACreatorIsntAnAuthor() throws {
        #expect(
            try author(
                "<dc:creator opf:role=\"aut\">Fyodor Dostoyevski</dc:creator><dc:creator opf:role=\"trl\">Mehmet Özgül</dc:creator><dc:creator opf:role=\"ill\">Ayşe Kaya</dc:creator>"
            ) == "Fyodor Dostoyevski")
    }

    @Test func norWhenTheRolesAreGivenApartByIdACreatorGivenNoRoleStays() throws {
        let metadata =
            "<dc:creator id=\"c1\">Orhan Pamuk</dc:creator><dc:creator id=\"c2\">Maureen Freely</dc:creator><dc:creator>Second Author</dc:creator>"
            + "<meta refines=\"#c1\" property=\"role\" scheme=\"marc:relators\">aut</meta><meta refines=\"#c2\" property=\"role\" scheme=\"marc:relators\">trl</meta>"
        #expect(try author(metadata) == "Orhan Pamuk, Second Author")
    }

    @Test func whenNoCreatorIsNamedAnAuthorAllOfThemAreListed() throws {
        #expect(try author("<dc:creator>A. Writer</dc:creator><dc:creator opf:role=\"edt\">B. Editor</dc:creator>") == "A. Writer, B. Editor")
    }
}

@Suite struct EpubLinkTests {
    @Test func aNotesLinkBackToItsReferenceGoesToTheReference() throws {
        let r = try ingestBytes(
            makeEpub(
                EpubParts(chapters: [
                    ("a.xhtml", xhtml("<p>Before.</p><p id=\"ref1\">Text<a href=\"notes.xhtml#fn1\">1</a> goes on.</p>")),
                    ("notes.xhtml", xhtml("<p id=\"fn1\"><a href=\"a.xhtml#ref1\">1.</a> The note.</p>")),
                ])), "x.epub")
        #expect(r.manifest.notes?["OEBPS/notes.xhtml#fn1"] != nil)
        #expect(r.manifest.anchors?["OEBPS/a.xhtml#ref1"] == 1)
        // (At the start of its block: not listed among the offsets.)
        #expect(r.manifest.anchorOffsets == [:])
        #expect(r.manifest.notes?["OEBPS/a.xhtml#ref1"] == nil)
    }

    @Test func aLinkBackToANotesMarkInsideAParagraphLandsOnTheMark() throws {
        let page =
            "<p>Text<a id=\"r1\" href=\"notes.xhtml#n1\">1</a> goes on.</p>" + "<p>Many words, <a id=\"r2\" href=\"notes.xhtml#n2\"><sup>2</sup></a> and on.</p>"
            // Past where this long paragraph is split for speed (the mark comes before the split is made).
            + "<p>\("word ".repeated(560))there<a id=\"r3\" href=\"notes.xhtml#n3\">3</a> \("more ".repeated(200))at last.</p>"
            + "<p>Old style<a name=\"r4\"></a> <a href=\"notes.xhtml#n4\">[4]</a> here.</p>" + "<pre>\n   code<a id=\"r5\" href=\"notes.xhtml#n5\">5</a></pre>"
            + "<p id=\"r6\">Whole paragraph<a href=\"notes.xhtml#n6\">6</a>.</p>"
        let notes = (1...6).map { "<p id=\"n\($0)\"><a href=\"a.xhtml#r\($0)\">\($0).</a> Note \($0).</p>" }.joined()
        let r = try ingestBytes(makeEpub(EpubParts(chapters: [("a.xhtml", xhtml(page)), ("notes.xhtml", xhtml(notes))])), "x.epub")
        let anchors = r.manifest.anchors ?? [:]
        let anchorOffsets = r.manifest.anchorOffsets ?? [:]
        func from(_ id: String) -> String {
            guard let b = anchors["OEBPS/a.xhtml#\(id)"] else { return "(no anchor)" }
            return r.blocks[b].text.jsSlice(anchorOffsets["OEBPS/a.xhtml#\(id)"] ?? 0)
        }
        #expect(from("r1") == "1 goes on.")
        #expect(from("r2") == "2 and on.")
        #expect(from("r3").hasPrefix("3 more more "))
        #expect(r.blocks[anchors["OEBPS/a.xhtml#r3"] ?? 0].c == 1)
        #expect(from("r4") == "[4] here.")
        #expect(from("r5") == "5")
        // At the start of its block: not listed (0).
        #expect(from("r6") == "Whole paragraph6.")
        #expect(anchorOffsets.keys.sorted() == ["r1", "r2", "r3", "r4", "r5"].map { "OEBPS/a.xhtml#\($0)" })
    }

    @Test func aContentsPagesLinksGoToTheirChaptersANotesMarkOpensTheNote() throws {
        let r = try ingestBytes(
            makeEpub(
                EpubParts(chapters: [
                    ("toc.xhtml", xhtml("<p><a href=\"c1.xhtml#ch1\">CHAPTER I</a></p><p><a href=\"c1.xhtml#ch2\">CHAPTER II</a></p>")),
                    (
                        "c1.xhtml",
                        xhtml(
                            "<h2 id=\"ch1\">CHAPTER I</h2><p>Text<a href=\"#fn1\">[1]</a>, more<a href=\"#fn2\"><sup>2</sup></a>, and<a href=\"#gl\">a word</a>.</p><h2 id=\"ch2\">CHAPTER II</h2>"
                                + "<p id=\"fn1\">[1] First.</p><p id=\"fn2\">2. Second.</p><aside epub:type=\"footnote\" id=\"gl\"><p>A word explained.</p></aside>")
                    ),
                ])), "x.epub")
        #expect(r.manifest.anchors?["OEBPS/c1.xhtml#ch1"] == 2)
        #expect(r.manifest.anchors?["OEBPS/c1.xhtml#ch2"] == 4)
        #expect((r.manifest.notes ?? [:]).keys.sorted() == ["OEBPS/c1.xhtml#fn1", "OEBPS/c1.xhtml#fn2", "OEBPS/c1.xhtml#gl"])
    }

    @Test func aLinkToAWholeChapterIsAPlaceToGoToToAShortFileOfItsOwnANote() throws {
        let chapter = (0..<20).map { "<p>Paragraph \($0).</p>" }.joined()
        let r = try ingestBytes(
            makeEpub(
                EpubParts(chapters: [
                    ("a.xhtml", xhtml("<p>See <a href=\"b.xhtml\">chapter two</a> and <a href=\"n1.xhtml\">this</a>.</p>")), ("b.xhtml", xhtml(chapter)),
                    ("n1.xhtml", xhtml("<p>A note file.</p>")),
                ])), "x.epub")
        #expect(r.manifest.anchors?["OEBPS/b.xhtml"] == 1)
        #expect(r.manifest.anchorOffsets?["OEBPS/b.xhtml"] == nil)
        #expect(r.manifest.notes?["OEBPS/n1.xhtml"] == [21, 22])
    }

    @Test func fb2ALinkBackFromTheNotesGoesToItsPlace() throws {
        let xml =
            "<?xml version=\"1.0\" encoding=\"utf-8\"?><FictionBook xmlns:l=\"http://www.w3.org/1999/xlink\"><body><section><p>One.</p><p id=\"r1\">Word<a l:href=\"#n1\" type=\"note\">1</a>.</p></section></body>"
            + "<body name=\"notes\"><section id=\"n1\"><title><p>1</p></title><p>The note. <a l:href=\"#r1\">Back</a></p></section></body></FictionBook>"
        let r = try ingestBytes(enc(xml), "b.fb2")
        #expect(r.manifest.notes?["#n1"] != nil)
        #expect(r.manifest.anchors?["#r1"] == 1)
        #expect(r.manifest.anchorOffsets == [:])
    }

    @Test func fb2ALinkBackToAMarkInsideAParagraphLandsOnTheMark() throws {
        let xml =
            "<?xml version=\"1.0\" encoding=\"utf-8\"?><FictionBook xmlns:l=\"http://www.w3.org/1999/xlink\"><body><section><p>One.</p><p>A long sentence <a l:href=\"#n1\" type=\"note\" id=\"r1\">[1]</a> goes on.</p></section></body>"
            + "<body name=\"notes\"><section id=\"n1\"><title><p>1</p></title><p>The note. <a l:href=\"#r1\">Back</a></p></section></body></FictionBook>"
        let r = try ingestBytes(enc(xml), "b.fb2")
        #expect(r.manifest.anchors?["#r1"] == 1)
        let at = try #require(r.manifest.anchorOffsets?["#r1"])
        #expect(r.blocks[1].text.jsSlice(at) == "[1] goes on.")
    }
}

@Suite struct EpubFileNameTests {
    @Test func namesWrittenDecomposedFindTheChaptersAndPicturesThePackageNamesComposed() throws {
        let opf =
            "<package><metadata><dc:title>Kitap</dc:title><dc:language>tr</dc:language></metadata><manifest><item id=\"a\" href=\"B%C3%B6l%C3%BCm%201.xhtml\" media-type=\"application/xhtml+xml\"/></manifest><spine><itemref idref=\"a\"/></spine></package>"
        let z = zipSync([
            ("mimetype", enc("application/epub+zip")),
            ("META-INF/container.xml", enc("<container><rootfiles><rootfile full-path=\"OEBPS/content.opf\"/></rootfiles></container>")),
            ("OEBPS/content.opf", enc(opf)),
            (
                "OEBPS/Bölüm 1.xhtml".decomposedStringWithCanonicalMapping,
                enc("<html><body><p>Birinci bölümün metni.</p><img src=\"Resimler/Çizim 1.png\"/></body></html>")
            ),
            ("OEBPS/Resimler/Çizim 1.png".decomposedStringWithCanonicalMapping, [0x89, 0x50, 0x4E, 0x47]),
        ])
        let r = try ingestBytes(z, "x.epub")
        #expect(shown(r).map { Array($0.utf16) } == ["Birinci bölümün metni.", "[img OEBPS/Resimler/Çizim 1.png]"].map { Array($0.utf16) })
        #expect(r.manifest.lang == "tr")
    }
}

@Suite struct ShortLinksToHeadingsTests {
    @Test func aContentsEntryOfAFewLettersGoesToItsChapterNotToAPopUpNote() throws {
        let r = try ingestBytes(
            makeEpub(
                EpubParts(chapters: [
                    ("toc.xhtml", xhtml("<p><a href=\"c1.xhtml#h1\">Tears</a></p><p><a href=\"c1.xhtml#ch2\">II.,</a></p>")),
                    ("c1.xhtml", xhtml("<h4 id=\"h1\">Tears</h4><p>Tears! tears! tears!</p><h2><a id=\"ch2\"/>Chapter II</h2>\("<p>Text.</p>".repeated(3))")),
                ])), "x.epub")
        #expect(r.manifest.notes == [:])
        #expect(r.manifest.anchors == ["OEBPS/c1.xhtml#h1": 2, "OEBPS/c1.xhtml#ch2": 4])
    }

    @Test func aLinkToAWholeSectionIsAPlaceToGoToHoweverShortItsText() throws {
        let r = try ingestBytes(
            makeEpub(
                EpubParts(chapters: [("a.xhtml", xhtml("<p>See <a href=\"#s2\">2</a>.</p><div id=\"s2\">\("<p>Long section text.</p>".repeated(30))</div>"))])),
            "x.epub")
        #expect(r.manifest.anchors?["OEBPS/a.xhtml#s2"] == 1)
        #expect(r.manifest.notes?["OEBPS/a.xhtml#s2"] == nil)
    }
}

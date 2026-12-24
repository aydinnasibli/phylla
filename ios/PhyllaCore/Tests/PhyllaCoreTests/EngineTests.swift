import Foundation
import Testing

@testable import PhyllaCore

// test/engine.test.ts

private func encodeLegacy(_ s: String, _ encoding: TextEncoding) -> [UInt8] {
    // Build the reverse table from our own decoder.
    let d = createDecoder(encoding, false)
    var rev = [String: UInt8]()
    for b in 0..<256 { rev[d.decode([UInt8(b)])] = UInt8(b) }
    return s.map { rev[String($0)] ?? 63 }
}

private func kv(_ b: Block) -> [String] {
    [b.k.rawValue, b.k == .img ? (b.s ?? "") : b.text]
}

@Suite struct Decoders {
    @Test func decodesUtf8SplitAtEveryByteBoundary() {
        let text = "Hello — Привет — 你好 — 😀 end"
        let bytes = enc(text)
        for cut in 0...bytes.count {
            let d = Utf8Decoder()
            #expect(d.decode(Array(bytes[0..<cut])) + d.decode(Array(bytes[cut...])) + d.end() == text)
        }
    }

    @Test(arguments: [TextEncoding.windows1251, .koi8r])
    func matchesFoundation(_ e: TextEncoding) {
        // (Foundation's KOI8-R has a bullet at 0x95 where browsers, Node and this decoder have U+2219.)
        let all = (128..<256).map { UInt8($0) }.filter { !(e == .windows1251 && $0 == 0x98) && !(e == .koi8r && $0 == 0x95) }
        let ns: String.Encoding =
            e == .windows1251 ? .windowsCP1251 : String.Encoding(rawValue: CFStringConvertEncodingToNSStringEncoding(CFStringEncoding(CFStringEncodings.KOI8_R.rawValue)))
        #expect(createDecoder(e, false).decode(all) == String(data: Data(all), encoding: ns))
    }

    @Test func sniffsEncodings() {
        let ru = "Война и мир. Глава первая. Ну что, князь, Генуя и Лукка стали не больше как поместья фамилии Бонапарте."
        #expect(sniffEncoding(enc(ru)) == .utf8)
        #expect(sniffEncoding(encodeLegacy(ru, .windows1251)) == .windows1251)
        #expect(sniffEncoding(encodeLegacy(ru, .koi8r)) == .koi8r)
        #expect(sniffEncoding([0x63, 0x61, 0x66, 0xE9, 0x20, 0x6F, 0x6B]) == .windows1252)
    }
}

/// Tokenizer events as strings, adjacent text merged so different slicing gives comparable output.
final class EventRecorder: MarkupHandler {
    var out: [(tag: Bool, v: String)] = []
    func open(_ name: String, _ attrs: [String: String], _ selfClosing: Bool) {
        // (Attributes in name order: a dictionary has none of its own.)
        out.append((true, "<\(name)\(attrs.keys.sorted().map { " \($0)=\(attrs[$0]!)" }.joined())>"))
    }
    func close(_ name: String) { out.append((true, "</\(name)>")) }
    func text(_ text: String) {
        if let last = out.last, !last.tag {
            out[out.count - 1].v += text
        } else {
            out.append((false, text))
        }
    }
}

func tokenEvents(_ input: String, _ cuts: [Int] = []) -> [String] {
    let h = EventRecorder()
    let t = MarkupTokenizer(h)
    var prev = 0
    for c in cuts + [input.utf16.count] {
        t.feed(input.jsSlice(prev, c))
        prev = c
    }
    t.end()
    return h.out.map(\.v)
}

@Suite struct Tokenizer {
    let doc =
        "<?xml version=\"1.0\"?><!DOCTYPE html><html><head><style>p { x: \"<b>\" }</style></head>"
        + "<body><p class=\"a\" title='x > y'>Tom &amp; Jerry &mdash; &#x41;&#66; <i>it</i>"
        + "<br/>a < b</p><!-- c <p> --><![CDATA[<raw>]]><svg:image xlink:href=\"i.png\"/></body></html>"

    @Test func parsesTagsAttributesEntitiesCommentsAndCdata() {
        #expect(
            tokenEvents(doc) == [
                "<html>", "<head>", "<style>", "</style>", "</head>", "<body>",
                "<p class=a title=x > y>", "Tom & Jerry — AB ", "<i>", "it", "</i>", "<br>", "</br>",
                "a < b", "</p>", "<raw>", "<image xlink:href=i.png>", "</image>", "</body>", "</html>",
            ])
    }

    @Test func identicalHoweverTheInputIsSliced() {
        let whole = tokenEvents(doc)
        for c in 1..<doc.utf16.count { #expect(tokenEvents(doc, [c]) == whole) }
    }
}

@Suite struct Runs {
    @Test func slicesStyledRuns() {
        #expect(sliceRuns([Run("ab"), Run("cd", Style.bold), Run("ef")], 1, 5) == [Run("b"), Run("cd", Style.bold), Run("e")])
    }

    @Test func runsRoundTripThroughJson() throws {
        let blocks = [Block(k: .p, r: [Run("a"), Run("b", Style.bold), Run.make("c", Style.sup, "#n")], c: 1, a: .center), Block(k: .img, s: "x.png")]
        let json = String(decoding: ChunkJSON.encode(blocks), as: UTF8.self)
        #expect(json == ##"{"b":[{"k":"p","r":["a",["b",1],["c",40,"#n"]],"c":1,"a":"c"},{"k":"img","s":"x.png"}]}"##)
        #expect(try ChunkJSON.decode(Data(json.utf8)) == blocks)
    }
}

@Suite struct Txt {
    @Test func joinsHardWrappedLinesIntoParagraphsSeparatedByBlankLines() throws {
        let txt = "Chapter 1\r\n\r\nIt was a dark\r\nand stormy night.\r\n\r\nThe end\r\ncame.\r\n\r\nChapter 2\r\n\r\nMore."
        let r = try ingestBytes(enc(txt), "book.txt")
        #expect(r.blocks.map(kv) == [["h", "Chapter 1"], ["p", "It was a dark and stormy night."], ["p", "The end came."], ["h", "Chapter 2"], ["p", "More."]])
        #expect(r.manifest.toc.map(\.t) == ["Chapter 1", "Chapter 2"])
    }

    @Test func everyLineIsAParagraphWithoutBlankLines() throws {
        let r = try ingestBytes(enc("One line.\nTwo line.\nThree line.\nFour.\n"), "b.txt")
        #expect(texts(r.blocks) == ["One line.", "Two line.", "Three line.", "Four."])
    }

    @Test func cp1251TextAndHugeLinesWithoutLineBreaks() throws {
        let line = "слово ".repeated(60_000)
        let bytes = encodeLegacy(line + "\n" + "Конец.", .windows1251)
        let r = try ingestBytes(bytes, "big.txt")
        let text = texts(r.blocks)
        #expect(text.last == "Конец.")
        #expect(text.map(\.utf16.count).max()! <= MAX_BLOCK + MAX_BLOCK / 2)
        #expect(text.dropLast().joined() == line.jsTrimmed)
        #expect(r.blocks.dropFirst().dropLast().allSatisfy { $0.c == 1 })
        #expect(r.manifest.chunks.count > 5)
    }

    @Test func detectsNonLatinChapterHeadings() throws {
        let r = try ingestBytes(enc("Глава 1\nТекст.\nГлава вторая\nЕщё текст.\nFəsil 3\nSon.\n"), "r.txt")
        #expect(r.manifest.toc.map(\.t) == ["Глава 1", "Глава вторая", "Fəsil 3"])
    }
}

private func engineEpub(_ chapters: [(String, String)], _ extra: [ZipFile] = []) -> [UInt8] {
    let items = chapters.enumerated().map { "<item id=\"c\($0.offset)\" href=\"text/\($0.element.0)\" media-type=\"application/xhtml+xml\"/>" }.joined()
    let spine = chapters.indices.map { "<itemref idref=\"c\($0)\"/>" }.joined()
    var files: [ZipFile] = [
        ZipFile("mimetype", "application/epub+zip"),
        ZipFile("META-INF/container.xml", "<?xml version=\"1.0\"?><container><rootfiles><rootfile full-path=\"OEBPS/content.opf\"/></rootfiles></container>"),
        ZipFile(
            "OEBPS/content.opf",
            "<?xml version=\"1.0\"?><package><metadata><dc:title>Test &amp; Book</dc:title><dc:creator>A. Author</dc:creator>"
                + "<meta name=\"cover\" content=\"cov\"/></metadata><manifest>\(items)"
                + "<item id=\"nav\" href=\"nav.xhtml\" media-type=\"application/xhtml+xml\" properties=\"nav\"/>"
                + "<item id=\"cov\" href=\"img/cover.jpg\" media-type=\"image/jpeg\"/></manifest><spine>\(spine)</spine></package>"),
        ZipFile(
            "OEBPS/nav.xhtml",
            "<html><body><nav epub:type=\"toc\"><ol><li><a href=\"text/one.xhtml\">One</a><ol>"
                + "<li><a href=\"text/one.xhtml#deep\">Deep part</a></li></ol></li>"
                + "<li><a href=\"text/two%20b.xhtml\">Two</a></li></ol></nav></body></html>"),
        ZipFile("OEBPS/img/cover.jpg", [0xFF, 0xD8, 0xFF, 1, 2, 3]),
    ]
    files += extra
    for (n, html) in chapters { files.append(ZipFile("OEBPS/text/\(n)", html)) }
    return zip(files)
}

@Suite struct Epub {
    @Test func extractsMetadataTextStylesImagesAndResolvesTheToc() throws {
        let epub = engineEpub(
            [
                (
                    "one.xhtml",
                    "<html><head><title>x</title></head><body><h1>Chapter <em>One</em></h1><p>First <b>bold</b> para.</p>"
                        + "<div><p>Nested</p> tail text</div><p><img src=\"../img/pic.png\"/></p><p id=\"deep\">Deep para<sup>1</sup></p></body></html>"
                ),
                ("two b.xhtml", "<html><body><blockquote><p>Quote</p></blockquote><ul><li>a</li><li>b</li></ul></body></html>"),
            ], [ZipFile("OEBPS/img/pic.png", [137, 80, 78, 71])])
        let r = try ingestBytes(epub, "x.epub")
        #expect(r.manifest.title == "Test & Book")
        #expect(r.manifest.author == "A. Author")
        #expect(
            r.blocks.map(kv) == [
                ["h", "Chapter One"], ["p", "First bold para."], ["p", "Nested"], ["p", "tail text"], ["img", "OEBPS/img/pic.png"],
                ["p", "Deep para1"], ["q", "Quote"], ["p", "• a"], ["p", "• b"],
            ])
        #expect(r.blocks[0].r == [Run("Chapter "), Run("One", Style.italic)])
        #expect(r.blocks[1].r == [Run("First "), Run("bold ", Style.bold), Run("para.")])
        #expect(r.blocks[5].r == [Run("Deep para"), Run("1", Style.sup)])
        #expect(r.manifest.toc == [TocEntry(t: "One", l: 0, b: 0), TocEntry(t: "Deep part", l: 1, b: 5), TocEntry(t: "Two", l: 0, b: 6)])
        if case .zip(_, _, _, _, let ext)? = r.manifest.images["OEBPS/img/pic.png"] { #expect(ext == "png") } else { Issue.record("no picture") }
        #expect(r.manifest.cover == "__cover")
        #expect(r.sink.images["cover.jpg"] != nil)
    }

    @Test func startsEachChapterInANewChunk() throws {
        let r = try ingestBytes(engineEpub([("one.xhtml", "<p>a</p>"), ("two b.xhtml", "<p>b</p>")]), "x.epub")
        #expect(r.manifest.chunks == [[0, 0], [1, 1]])
    }

    @Test func saysWhichChunksStartAChapter() throws {
        // Chapter one fills its chunk to the character limit with its last paragraph; chapter two is long enough to be cut for size.
        func para(_ c: String) -> String { "<p>\(c.repeated(1999)).</p>" }
        let epub = engineEpub([
            ("one.xhtml", "<html><body>\(para("a").repeated(CHUNK_CHARS / 2000))</body></html>"),
            ("two b.xhtml", "<html><body>\(para("b").repeated(20))</body></html>"),
        ])
        let r = try ingestBytes(epub, "x.epub")
        #expect(r.manifest.chunks.map { $0[0] } == [0, 15, 30])
        // Chunk 1 starts chapter two (though chunk 0 was cut for size right before it); chunk 2 is cut for size.
        #expect(r.manifest.opens == [1])
        #expect(r.sink.infos.keys.sorted().map { r.sink.infos[$0]!.opens } == [false, true, false])
        // The same with a chunk full of blocks.
        let many = engineEpub([("one.xhtml", "<html><body>\("<p>x</p>".repeated(600))</body></html>"), ("two b.xhtml", "<p>b</p>")])
        #expect(try ingestBytes(many, "x.epub").manifest.opens == [1])
    }
}

@Suite struct Fb2 {
    @Test func parsesAWindows1251Fb2WithSectionsPoemsNotesAndImages() throws {
        let xml =
            "<?xml version=\"1.0\" encoding=\"windows-1251\"?><FictionBook xmlns:l=\"http://www.w3.org/1999/xlink\"><description><title-info>"
            + "<author><first-name>Лев</first-name><last-name>Толстой</last-name></author><book-title>Война и мир</book-title>"
            + "<lang>ru</lang><coverpage><image l:href=\"#cover.jpg\"/></coverpage></title-info></description>"
            + "<body><title><p>Война и мир</p></title><section><title><p>Часть первая</p></title>"
            + "<section><title><p>I</p></title><p>Ну, <emphasis>князь</emphasis>.<a l:href=\"#n1\" type=\"note\">1</a></p>"
            + "<empty-line/><poem><stanza><v>Строка один</v><v>Строка два</v></stanza></poem><image l:href=\"#pic\"/></section></section></body>"
            + "<binary id=\"cover.jpg\" content-type=\"image/jpeg\">/9j/AAEC</binary><binary id=\"pic\" content-type=\"image/png\">iVBORw==</binary></FictionBook>"
        let r = try ingestBytes(encodeLegacy(xml, .windows1251), "w.fb2")
        #expect(r.manifest.title == "Война и мир")
        #expect(r.manifest.author == "Лев Толстой")
        #expect(
            r.blocks.map(kv) == [
                ["h", "Война и мир"], ["h", "Часть первая"], ["h", "I"], ["p", "Ну, князь.1"], ["sp", ""], ["v", "Строка один"], ["v", "Строка два"],
                ["sp", ""], ["img", "pic"],
            ])
        #expect(r.blocks[3].r == [Run("Ну, "), Run("князь", Style.italic), Run("."), Run("1", Style.sup | Style.link, "#n1")])
        #expect(r.manifest.toc == [TocEntry(t: "Часть первая", l: 0, b: 1), TocEntry(t: "I", l: 1, b: 2)])
        #expect(r.manifest.cover == "cover.jpg")
        #expect(r.sink.imagesBase64["b_pic.png"] == "iVBORw==")
    }

    @Test func readsAnFb2InsideAZip() throws {
        let xml = "<?xml version=\"1.0\" encoding=\"utf-8\"?><FictionBook><body><section><p>Hi</p></section></body></FictionBook>"
        let r = try ingestBytes(zipTexts([("book.fb2", xml)]), "book.fb2.zip")
        #expect(r.manifest.format == .fb2)
        #expect(texts(r.blocks) == ["Hi"])
    }
}

@Suite struct Footnotes {
    @Test func linksEpubNoteReferencesToTheNoteBlocks() throws {
        let epub = engineEpub([
            ("one.xhtml", "<p>Text<a href=\"two%20b.xhtml#n1\"><sup>1</sup></a> more <a href=\"http://x.org\">web</a>.</p>"),
            ("two b.xhtml", "<h2>Notes</h2><aside id=\"n1\"><p>First note.</p><p>Second para.</p></aside><p id=\"n2\">Other</p>"),
        ])
        let r = try ingestBytes(epub, "x.epub")
        #expect(r.blocks[0].r == [Run("Text"), Run("1", Style.sup | Style.link, "OEBPS/text/two b.xhtml#n1"), Run(" more web.")])
        #expect(r.manifest.notes?["OEBPS/text/two b.xhtml#n1"] == [2, 4])
        #expect(r.manifest.notes?["OEBPS/text/two b.xhtml#n2"] == nil)
    }

    @Test func linksFb2NoteReferencesToNoteSections() throws {
        let xml =
            "<?xml version=\"1.0\" encoding=\"utf-8\"?><FictionBook xmlns:l=\"http://www.w3.org/1999/xlink\"><body><section><p>Word<a l:href=\"#n1\" type=\"note\">[1]</a>.</p></section></body>"
            + "<body name=\"notes\"><section id=\"n1\"><title><p>1</p></title><p>The note.</p></section></body></FictionBook>"
        let r = try ingestBytes(enc(xml), "n.fb2")
        #expect(r.blocks[0].r == [Run("Word"), Run("[1]", Style.sup | Style.link, "#n1"), Run(".")])
        #expect(r.manifest.notes?["#n1"] == [1, 3])
        #expect(texts(Array(r.blocks[1..<3])) == ["1", "The note."])
    }
}

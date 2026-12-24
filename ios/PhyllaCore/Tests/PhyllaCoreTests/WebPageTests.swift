import Foundation
import Testing
@testable import PhyllaCore

// What the screen sends the reader page in the web view: each block as HTML
// whose text is exactly its drawn text (so offsets on the page are drawn
// offsets), the look as CSS with the same values as the native text, and a
// frame whose columns land one page apart.

private let settings: ReaderSettings = sanitizeSettings(
    .object(["hyphenate": .bool(true), "indent": .bool(true), "fontSize": .number(20), "lineSpacing": .number(1.5)]))
private let upright = Insets(top: 47, bottom: 34, left: 0, right: 0)

private func phoneFrame(_ mode: ReadMode, _ type: TypeMetrics? = nil) -> PageFrame {
    webFrame(width: 393, height: 852, insets: upright, margin: 20, mode: mode, type: type)
}

private func noSoft(_ s: String) -> String { s.replacingOccurrences(of: "\u{AD}", with: "") }

private let pageBlocks: [Block] = [
    Block(k: .h, r: [Run("Chapter <One> & \"Two\"")], l: 2),
    Block(k: .p, r: [Run("Call me "), Run("Ishmael", 2), Run("¹", 8 | 32, "n1"), Run(" unquestionably.")]),
    Block(k: .p, r: [Run("a continued paragraph")], c: 1),
    Block(k: .sp),
    Block(k: .hr),
    Block(k: .img, s: "cover.png"),
]
private let pageImages = ["cover.png": ImageInfo(uri: "file:///img/c.png", width: 300, height: 400)]
private let pageHtml = chunkHtml(pageBlocks, 100, settings, "en", images: pageImages, hyphenation: testHyphenation)

@Suite struct BlocksAsHtmlTests {
    @Test func eachBlocksTextIsExactlyItsDrawnText() {
        let parsed = parseChunk(pageHtml)
        #expect(parsed.map(\.b) == [100, 101, 102, 103, 104, 105])
        for (k, blk) in pageBlocks.enumerated() where blk.r != nil {
            #expect(parsed[k].text == drawn(blk, lookOf(blk, settings, "en"), testHyphenation).text)
        }
        // The indent: an em space and an en space (Look).
        #expect(parsed[1].text.hasPrefix("\u{2003}\u{2002}"))
        #expect(parsed[1].text.contains("\u{AD}"))
    }

    @Test func marksUpHeadingsStylesAndFootnoteLinksEscapesTheText() {
        let plain = noSoft(pageHtml)
        #expect(plain.contains("<h2 data-b=\"100\" class=\"h2\">Chapter &lt;One&gt; &amp; &quot;Two&quot;</h2>"))
        // (The note mark straight after the word stays on the line with its last letter.)
        #expect(plain.contains("<span class=\"i\">Ishmae</span><span class=\"nw\"><span class=\"i\">l</span><span class=\"sup a\" data-link=\"n1\">¹</span></span>"))
    }

    @Test func aParagraphStoredInSeveralBlocksIsOneParagraph() {
        // (Each block used to be a paragraph of its own: the line before each joint ended short.)
        #expect(
            matches(
                noSoft(pageHtml),
                #"^<h2[^>]*>.*</h2><div data-w class="p"><p data-b="101">.*</p><p data-b="102">a continued paragraph</p></div><div data-b="103""#))
    }

    @Test func theRestOfAParagraphStartingAChunkGoesOnFromTheChunkBefore() {
        let rest = chunkHtml([Block(k: .p, r: [Run("rest of it")], c: 1), Block(k: .p, r: [Run("Next.")])], 7, settings, "en", images: [:], hyphenation: testHyphenation)
        #expect(matches(rest, #"^<div data-w class="p c"><p data-b="7">rest of it</p></div><p data-b="8" class="p">"#))
    }

    @Test func theBooksOwnAlignmentAndSmallCapitals() {
        let styled = chunkHtml(
            [Block(k: .p, r: [Run("* * *")], a: .center), Block(k: .p, r: [Run("Signed", Style.smallCaps)], a: .right)], 0, settings, "en", images: [:],
            hyphenation: testHyphenation)
        #expect(styled.contains("<p data-b=\"0\" class=\"p ac\">* * *</p>"))
        #expect(styled.contains("<p data-b=\"1\" class=\"p ar\"><span class=\"sc\">Signed</span></p>"))
        // No indent on a centred or right-aligned paragraph, on the page as in the native previews.
        let centred = lookOf(Block(k: .p, r: [Run("x")], a: .center), settings)
        #expect(centred.textAlign == .center && centred.prefix == "")
        #expect(lookOf(Block(k: .v, r: [Run("x")], a: .right), settings).textAlign == .right)
    }

    @Test func aNulOrACarriageReturnStaysOneCharacter() {
        #expect(escapeHtml("a\u{0000}b\r\nc<d") == "a\u{FFFD}b \nc&lt;d")
        let blk = Block(k: .p, r: [Run("x\u{0000}y")])
        let p = parseChunk(blockHtml(blk, 3, settings, "en", hyphenation: testHyphenation))[0]
        #expect(p.text.utf16.count == drawn(blk, lookOf(blk, settings, "en"), testHyphenation).text.utf16.count)
    }

    @Test func picturesKeepTheirSizeAndShape() {
        #expect(pageHtml.contains("<img src=\"file:///img/c.png\" width=\"300\" height=\"400\" style=\"width:min(100%,600px,calc(var(--page-h) * 0.75));height:auto\""))
        #expect(blockHtml(Block(k: .img, s: "x"), 7, settings, "en", image: nil, hyphenation: testHyphenation) == "<div data-b=\"7\" class=\"img\"></div>")
    }

    @Test func aFootnoteMarkNeverStartsALine() {
        var plain = settings
        plain.hyphenate = false
        plain.indent = false
        func note(_ r: [Run]) -> String { blockHtml(Block(k: .p, r: r), 0, plain, "en", hyphenation: testHyphenation) }
        // EPUB: a link; FB2: a superscript link. A space before it: drawn as one that doesn't break, one character for one.
        let spaced = [Run("as the sea "), Run("[12]", 32, "n12"), Run(" went on")]
        #expect(note(spaced) == "<p data-b=\"0\" class=\"p\">as the sea\u{00A0}<span class=\"a\" data-link=\"n12\">[12]</span> went on</p>")
        #expect(parseChunk(note(spaced))[0].text.utf16.count == "as the sea [12] went on".utf16.count)
        #expect(note([Run("the end "), Run("3", 8)]).contains("end\u{00A0}<span class=\"sup\">3</span>"))
        // Straight after a word (and its full stop): the stop and the mark on one line.
        #expect(
            note([Run("the end."), Run("¹", 8 | 32, "n1"), Run(" Then")])
                == "<p data-b=\"0\" class=\"p\">the end<span class=\"nw\">.<span class=\"sup a\" data-link=\"n1\">¹</span></span> Then</p>")
        #expect(
            note([Run("Ishmael", 2), Run("²", 8 | 32, "n2")])
                == "<p data-b=\"0\" class=\"p\"><span class=\"i\">Ishmae</span><span class=\"nw\"><span class=\"i\">l</span><span class=\"sup a\" data-link=\"n2\">²</span></span></p>")
        // Not a mark: a long link, or an ordinary run, are left as they are.
        #expect(note([Run("see "), Run("the next chapter", 32, "ch2")]) == "<p data-b=\"0\" class=\"p\">see <span class=\"a\" data-link=\"ch2\">the next chapter</span></p>")
        #expect(note([Run("plain text")]) == "<p data-b=\"0\" class=\"p\">plain text</p>")
    }

    @Test func aChunkCanBeMadeAParagraphAtATimeWithAPauseBetween() {
        var pauses = 0
        let sliced = chunkHtml(pageBlocks, 100, settings, "en", images: pageImages, hyphenation: testHyphenation, between: { pauses += 1 })
        #expect(sliced == pageHtml)
        // The heading, the paragraph in two parts, the empty line, the rule, the picture.
        #expect(pauses == 5)
    }
}

@Suite struct ChunkJoinsTests {
    // Chunk 0 a chapter; chunks 1-5 a chapter cut into five for size; 6-7 a chapter cut in two (6 at 600 blocks).
    let chars = [9_000, CHUNK_CHARS, CHUNK_CHARS + 120, CHUNK_CHARS, CHUNK_CHARS + 900, 12_000, 4_000, 3_000]
    func blocks(_ x: Int) -> Int { x == 6 ? 600 : 300 }

    @Test func inPairsFromAChaptersFirstChunk() {
        #expect((0...7).map { joinsBefore($0, chars: { chars[$0] }, blocks: blocks, opens: nil) } == [false, false, true, false, true, false, false, true])
    }

    @Test func aChunkEndingAtAChapterNeverJoinsTheNext() {
        #expect(!joinsBefore(1, chars: { _ in 29_000 }, blocks: { _ in 100 }, opens: nil))
        // ...unless it was cut for its blocks (600) rather than characters.
        #expect(joinsBefore(1, chars: { _ in 9_000 }, blocks: { _ in 600 }, opens: nil))
    }

    @Test func aChapterStartsAPageOfItsOwnEvenWhenTheOneBeforeEndedAtTheSizeLimit() throws {
        let sink = MemorySink()
        let w = BookWriter(sink)
        func chapter(_ title: String, _ paragraphs: Int) throws {
            w.chapterBreak()
            w.setKind(.h, 1)
            w.text(title)
            w.endBlock()
            for _ in 0..<paragraphs {
                w.setKind(.p)
                w.text("\("x".repeated(999)).")
                w.endBlock()
            }
        }
        // Chapter one's 30 paragraphs of 1,000 characters fill its chunk exactly; chapter two takes two chunks.
        try chapter("Chapter One", 30)
        try chapter("Chapter Two", 35)
        try w.finish()
        let infos = sink.infos.keys.sorted().map { sink.infos[$0]! }
        let opens = infos.enumerated().compactMap { $1.opens ? $0 : nil }
        let chars = { (x: Int) in infos[x].chars }
        let blocks = { (x: Int) in infos[x].blocks }
        let first = try ChunkJSON.decode(sink.chunks[1]!)[0]
        #expect(first.k == .h && first.r == [Run("Chapter Two")])
        #expect(opens == [1])
        // Told by size alone (a book converted before chapters were told), chapter two would go on from chapter one.
        #expect(joinsBefore(1, chars: chars, blocks: blocks, opens: nil))
        #expect(!joinsBefore(1, chars: chars, blocks: blocks, opens: opens))
        // Chapter two's second chunk, cut for size, goes on from its first.
        #expect(joinsBefore(2, chars: chars, blocks: blocks, opens: opens))
    }
}

@Suite struct LookAsCssTests {
    let frame = phoneFrame(.page)
    let font = WebFont(css: "@font-face{x}", faces: nil, family: "'phylla-lora', serif", medium: true)
    var css: String { bookCss(settings, THEMES[.sepia]!, frame, font, .page) }

    @Test func usesTheSameValuesAsTheNativeText() {
        let css = self.css
        let p = lookOf(Block(k: .p, r: [Run("")]), settings)
        #expect(css.contains(".p{font-size:\(jsNumberString(p.fontSize))px;line-height:\(jsNumberString(p.lineHeight))px;"))
        #expect(css.contains("text-align:\(p.textAlign.rawValue);margin-top:\(jsNumberString(p.marginTop))px;"))
        let h1 = lookOf(Block(k: .h, r: [Run("")], l: 1), settings)
        #expect(css.contains(".h1{font-size:\(jsNumberString(h1.fontSize))px;"))
        #expect(css.contains("font-weight:700"))
        // The book's own alignment wins over the kind's (it comes after).
        #expect(css.jsIndexOf(".ac{text-align:center;}") > css.jsIndexOf(".p{"))
        #expect(css.contains(".sc{font-variant-caps:small-caps;}"))
    }

    @Test func theThemeTheFontAndThePageColumns() {
        let css = self.css
        let sepia = THEMES[.sepia]!
        #expect(css.contains("html,body{background:\(sepia.bg);color:\(sepia.text);}"))
        #expect(css.hasPrefix("@font-face{x}"))
        let n = jsNumberString
        #expect(
            css.contains(
                "#strip>.chunk{width:\(n(frame.width))px;height:\(n(frame.height))px;padding:0 \(n(frame.right))px 0 \(n(frame.left))px;column-width:\(n(frame.column))px;column-gap:\(n(frame.gap))px;}"
            ))
        let p = lookOf(Block(k: .p, r: [Run("")]), settings)
        #expect(css.contains(":root{--page-h:\(n(frame.height))px;--line:\(n(p.lineHeight))px;--gap:\(n(p.marginTop))px;}"))
    }

    @Test func onlyTheFontFacesTheTextUses() {
        func face(_ weight: Int, _ style: String) -> WebFont.Face { WebFont.Face(weight: weight, css: "@font-face{w:\(weight);s:\(style)}") }
        let faces = [face(400, "normal"), face(400, "italic"), face(700, "normal"), face(700, "italic"), face(500, "normal"), face(500, "italic")]
        let withFaces = WebFont(css: faces.map(\.css).joined(), faces: faces, family: font.family, medium: true)
        let regular = bookCss(settings, THEMES[.light]!, frame, withFaces, .page)
        #expect(
            allMatches(regular, #"@font-face\{[^}]*\}"#) == [
                "@font-face{w:400;s:normal}", "@font-face{w:400;s:italic}", "@font-face{w:700;s:normal}", "@font-face{w:700;s:italic}",
            ])
        var heavier = settings
        heavier.weight = .medium
        let medium = bookCss(heavier, THEMES[.light]!, frame, withFaces, .page)
        #expect(allMatches(medium, #"w:(\d+)"#) == ["w:700", "w:700", "w:500", "w:500"])
    }

    @Test func aHeadingKeepsRoomUnderIt() {
        let h3 = lookOf(Block(k: .h, r: [Run("")], l: 3), settings)
        let p = lookOf(Block(k: .p, r: [Run("")]), settings)
        let keep = "var(--keep,\(jsNumberString(max(h3.marginBottom, p.marginTop) + 3 * p.lineHeight + 1))px)"
        #expect(css.contains(".h3::after{height:\(keep);margin-bottom:calc(\(keep) * -1);}"))
    }

    @Test func landscapePagesDrawnBetweenTheNotchAndTheCamera() {
        let f = webFrame(width: 852, height: 393, insets: Insets(top: 0, bottom: 21, left: 59, right: 59), margin: 20, mode: .page)
        let land = bookCss(settings, THEMES[.light]!, f, font, .page)
        #expect(land.contains("html[data-mode='page'] #viewport{left:59px;width:734px;right:auto;}"))
        #expect(land.contains("#strip>.chunk{width:734px;height:\(jsNumberString(f.height))px;padding:0 20px 0 20px;"))
    }
}

@Suite struct WhereTheTextGoesTests {
    @Test func aPhoneOneColumnAScreenBetweenTheHeaderAndTheFooter() {
        let f = phoneFrame(.page)
        #expect(f.width == 393 && f.height == 852 - 47 - 34 - 60 && f.left == 20 && f.right == 20 && !f.spread)
        // One column and its gap make exactly a screen: page n is n screens along.
        #expect(f.column + f.gap == 393)
    }

    @Test func aPhoneHeldUprightIsTheSameWithTheTextGiven() {
        for fontSize in [12.0, 19, 40] {
            #expect(phoneFrame(.page, TypeMetrics(fontSize: fontSize, font: "literata")) == phoneFrame(.page))
            #expect(
                webFrame(width: 430, height: 932, insets: upright, margin: 20, mode: .scroll, type: TypeMetrics(fontSize: fontSize, font: "garamond"))
                    == webFrame(width: 430, height: 932, insets: upright, margin: 20, mode: .scroll))
        }
    }

    @Test func landscapeOnAWideScreenTwoPagesAScreen() {
        let f = webFrame(width: 852, height: 393, insets: Insets(top: 0, bottom: 21, left: 47, right: 47), margin: 20, mode: .page)
        #expect(f.spread)
        // Two pages make the screen between the insets: (852 - 94) / 2 each.
        #expect(f.column + f.gap == (852 - 94) / 2)
        #expect(f.left == 67)
        #expect(f.right == 67)
        // The middle of the spread: the right margin of one page and the left of the next.
        #expect(f.gap == 40)
        #expect(f.inset == PageFrame.Inset(left: 47, right: 47))
    }

    @Test func theCameraOnOneSideOnly() {
        let f = webFrame(width: 914, height: 411, insets: Insets(top: 0, bottom: 16, left: 0, right: 48), margin: 20, mode: .page)
        #expect(f.left == 20 && f.right == 68 && f.gap == 40 && f.spread && f.inset == PageFrame.Inset(left: 0, right: 48))
        #expect(2 * (f.column + f.gap) == 914 - 48)
    }

    @Test func wideScreensALineHoldsAbout70Characters() {
        let type = TypeMetrics(fontSize: 19, font: "serif")
        let cap = MEASURE * charWidth(type)
        let near = { (a: Double, b: Double) in abs(a - b) < 5e-6 }
        let top = Insets(top: 24, bottom: 20, left: 0, right: 0)
        // A tablet upright: one page, centred, margins wider.
        let tablet = webFrame(width: 820, height: 1180, insets: top, margin: 20, mode: .page, type: type)
        #expect(!tablet.spread)
        #expect(near(tablet.column, cap))
        #expect(near(tablet.left, (820 - cap) / 2))
        #expect(tablet.column + tablet.gap == 820)
        // A big tablet upright: two pages, each line still long.
        let big = webFrame(width: 1024, height: 1366, insets: top, margin: 20, mode: .page, type: type)
        #expect(big.spread)
        #expect(big.column == 1024 / 2 - 40)
        // Landscape on a big tablet: two pages, capped.
        let land = webFrame(width: 1376, height: 1032, insets: top, margin: 20, mode: .page, type: type)
        #expect(land.spread)
        #expect(near(land.column, cap))
        #expect(2 * (land.column + land.gap) == 1376)
        // Scroll mode: a centred column.
        let scroll = webFrame(width: 852, height: 393, insets: Insets(top: 0, bottom: 21, left: 59, right: 59), margin: 20, mode: .scroll, type: type)
        #expect(near(scroll.column, cap))
        #expect(near(scroll.left, scroll.right))
        // A bigger text size: the column grows with it.
        #expect(near(webFrame(width: 820, height: 1180, insets: upright, margin: 20, mode: .page, type: TypeMetrics(fontSize: 24)).column, MEASURE * charWidth(TypeMetrics(fontSize: 24))))
    }

    @Test func scrollModeTheWholeScreen() {
        let f = phoneFrame(.scroll)
        #expect(f.width == 393 && f.height == 852 && f.top == 59 && f.bottom == 74 && f.column == 353)
    }

    @Test func theHighlightToolsBar() {
        // Upright: the header's row, touched from 44 up.
        #expect(toolBar(59, .page) == ToolBar(height: 59 + HEADER, row: HEADER, reach: 44))
        // Landscape, no room above: up to the screen's edge.
        #expect(toolBar(0, .page) == ToolBar(height: HEADER, row: HEADER, reach: HEADER))
        #expect(toolBar(59, .scroll) == ToolBar(height: 59 + 44, row: 44, reach: 44))
    }
}

/// The app reads the fonts from its own bundle (no copies, unlike the
/// TypeScript app), so this checks the @font-face rules point at the files.
@Suite struct ReadingFontsForThePageTests {
    @Test func bundledFontFacesPointAtTheirFiles() {
        let fonts = assetsDir.appendingPathComponent("fonts")
        let atkinson = webFont("atkinson", fontsDir: fonts)
        #expect(atkinson.faces?.map(\.weight) == [400, 400, 700, 700, 500, 500])
        #expect(atkinson.medium)
        #expect(atkinson.family == "'phylla-atkinson', sans-serif")
        #expect(atkinson.css.contains("src:url('\(fonts.appendingPathComponent("AtkinsonHyperlegibleNext_400Regular.ttf").absoluteString)')"))
        // PT Serif has no medium weight: the medium text weight is drawn regular.
        #expect(!webFont("ptserif", fontsDir: fonts).medium)
        // A face whose file isn't there is left out.
        #expect(webFont("lora", fontsDir: fonts.appendingPathComponent("missing")).faces == [])
        // The phone's own fonts need no rules.
        #expect(webFont("serif", fontsDir: fonts).css == "")
    }
}

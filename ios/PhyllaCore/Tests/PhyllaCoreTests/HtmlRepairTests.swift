import Foundation
import Testing

@testable import PhyllaCore

// Sloppy and unusual (X)HTML in books: implied end tags, stray end tags,
// list numbering, entities, MathML, printed page numbers, line breaks, and
// markup that never ends. Each was wrong (or froze) before its fix.

/// Blocks of an HTML snippet run through the converter directly.
private func convert(_ html: String) throws -> [Block] {
    let sink = MemorySink()
    let w = BookWriter(sink)
    let h = HtmlToBlocks(w, HtmlOptions(image: { _ in nil }))
    let t = MarkupTokenizer(h)
    t.feed(html)
    t.end()
    h.finish()
    try w.finish()
    return sink.blocks()
}

private func kindsAndText(_ html: String) throws -> [String] {
    try convert(html).map { "\($0.k.rawValue)\($0.l.map(String.init) ?? ""):\($0.text)" }
}

private func millis(_ f: () throws -> Void) rethrows -> Double {
    let t0 = ContinuousClock.now
    try f()
    let d = ContinuousClock.now - t0
    return Double(d.components.seconds) * 1000 + Double(d.components.attoseconds) / 1e15
}

private final class NullHandler: MarkupHandler {
    func open(_ name: String, _ attrs: [String: String], _ selfClosing: Bool) {}
    func close(_ name: String) {}
    func text(_ text: String) {}
}

@Suite struct ImpliedEndTagTests {
    @Test func aHeadingClosedWithTheWrongLevelEndsTheHeading() throws {
        #expect(
            try kindsAndText("<h2>Chapter One</h1><p>It was a quiet morning.</p><p>Nobody came.</p>") == [
                "h2:Chapter One", "p:It was a quiet morning.", "p:Nobody came.",
            ])
    }

    @Test func aNewParagraphListItemOrHeadingEndsAnOpenOne() throws {
        #expect(
            try kindsAndText("<p>One<p>Two<div>Three</div><ul><li>a<li>b<ul><li>b1</ul><li>c</ul><dl><dt>t<dd>d<dt>u</dl><h3>H<h4>I</h4>") == [
                "p:One", "p:Two", "p:Three", "p:• a", "p:• b", "p:• b1", "p:• c", "p:t", "p:d", "p:u", "h3:H", "h4:I",
            ])
    }

    @Test func aParagraphOutsideATableStaysOpenInsideItsCells() throws {
        #expect(try kindsAndText("<table><tr><td><p>a<p>b</td><td>c</td></tr></table>") == ["p:a b · c"])
    }

    @Test func theBodyEndsAHeadLeftOpen() throws {
        #expect(try kindsAndText("<html><head><title>T</title><body><h1>Bir</h1><p>Metin burada.</p></body></html>") == ["h1:Bir", "p:Metin burada."])
    }

    @Test func strayEndTagsAreDroppedAtOnce() throws {
        func time(_ n: Int) throws -> Double {
            var s = "<body>"
            for i in 0..<n { s += "<p>Para \(i) text</font>" }
            var blocks: [Block] = []
            let ms = try millis { blocks = try convert(s + "</body>") }
            #expect(blocks.count == n)
            return ms
        }
        _ = try time(2000)
        // (Taken in turns, best of three: a busy machine slows both alike.)
        var small = Double.infinity
        var big = Double.infinity
        for _ in 0..<3 {
            small = min(small, try time(10_000))
            big = min(big, try time(40_000))
        }
        // Linear (×4), not quadratic (×16).
        #expect(big / max(small, 1) < 9)
    }
}

@Suite struct HtmlListTests {
    @Test func startTypeReversedAndValue() throws {
        #expect(
            try convert(
                "<ol start=\"4\"><li>Fourth</li><li>Fifth</li></ol><ol type=\"a\"><li>alpha</li><li value=\"5\">echo</li></ol><ol type=\"I\"><li>one</li><li>two</li></ol><ol reversed=\"\" start=\"3\"><li>c</li><li>b</li></ol>"
            ).map(\.text) == ["4. Fourth", "5. Fifth", "a. alpha", "e. echo", "I. one", "II. two", "3. c", "2. b"])
    }

    @Test func noSecondNumberOrBulletWhenTheTextHasItsOwn() throws {
        #expect(
            try convert(
                "<ol><li>1. Wash</li><li>2) Dry</li><li>(c) Fold</li></ol><ul><li>• Already</li><li>- Dash</li></ul><ol style=\"list-style-type:none\"><li>Plain</li></ol>"
            ).map(\.text) == ["1. Wash", "2) Dry", "(c) Fold", "• Already", "- Dash", "Plain"])
    }
}

@Suite struct HtmlEntityTests {
    @Test func theHtml4NamesCaseSensitive() {
        #expect(
            decodeEntities("&Omega;&omega; &Sigma;&Delta; &lsaquo;fr&rsaquo; &thorn;&ETH; &hearts; &rArr; &le;&ge;&ne;&infin; &oline; &image; &OMEGA;")
                == "Ωω ΣΔ ‹fr› þÐ ♥ ⇒ ≤≥≠∞ ‾ ℑ &OMEGA;")
    }

    @Test func numbers128To159AreTheWindows1252Characters() {
        #expect(decodeEntities("&#150;x&#151; it&#146;s &#147;q&#148; &#128;5 &#x99;") == "–x— it’s “q” €5 ™")
        #expect(decodeEntities("&#0;&#xD800;&#x110000;") == "\u{FFFD}\u{FFFD}\u{FFFD}")
    }

    @Test func aNameEveryObjectHasIsNoEntity() {
        #expect(decodeEntities("a &constructor; b &toString; c") == "a &constructor; b &toString; c")
    }
}

@Suite struct NotTextTests {
    @Test func mathMlAnnotationsAndSvgTitlesAreDropped() throws {
        #expect(
            try convert(
                "<p>Area <math><semantics><mrow><mi>π</mi><msup><mi>r</mi><mn>2</mn></msup></mrow><annotation encoding=\"application/x-tex\">\\pi r^2</annotation></semantics></math> here.</p><svg><title>Cover</title><desc>A ship</desc></svg>"
            ).map(\.text) == ["Area πr2 here."])
    }

    @Test func printedPageNumbersDontShowInTheMiddleOfASentence() throws {
        #expect(
            try convert("<p>end of a sen<span epub:type=\"pagebreak\" role=\"doc-pagebreak\" id=\"p12\" title=\"12\">12</span>tence</p>").map(\.text) == [
                "end of a sentence"
            ])
    }

    @Test func afterABrTheSourceFilesIndentationIsNotASpace() throws {
        #expect(try convert("<p>Line one,<br/>\n    line two,<br />\n\t<i>line three</i></p>")[0].r == [Run("Line one,\nline two,\n"), Run("line three", 2)])
    }
}

@Suite struct EndlessMarkupTests {
    @Test func anUnterminatedCommentIsReadPastOnce() {
        let p = "<p>Some ordinary words in a paragraph of a book, nothing special here at all.</p>\n"
        func time(_ n: Int) -> Double {
            let h = NullHandler()
            let t = MarkupTokenizer(h)
            let html = Array(("<p>Intro</p><!-- a comment that never ends " + p.repeated(n)).utf16)
            return millis {
                var i = 0
                while i < html.count {
                    t.feed(String(decoding: html[i..<min(html.count, i + 16_384)], as: UTF16.self))
                    i += 16_384
                }
                t.end()
            }
        }
        _ = time(1000)
        var small = Double.infinity
        var big = Double.infinity
        for _ in 0..<3 {
            small = min(small, time(5000))
            big = min(big, time(40_000))
        }
        #expect(big / max(small, 1) < 20)
    }

    @Test func aHeadingHoldingAWholeChapterIsSplitLikeAParagraph() throws {
        let line = "Words of a whole chapter written inside a heading by mistake.<br/>\n"
        let r = try ingestBytes(makeEpub(EpubParts(chapters: [("a.xhtml", xhtml("<h3>\(line.repeated(2000))</h3><p>After</p>"))])), "x.epub")
        #expect((r.blocks.map { $0.text.utf16.count }.max() ?? 0) < 4000)
        #expect(r.blocks.last?.text == "After")
    }
}

@Suite struct StoredTextTests {
    @Test func composedNfc() throws {
        let nfd = "Bölüm Şeker İstanbul café".decomposedStringWithCanonicalMapping
        let r = try ingestBytes(
            makeEpub(EpubParts(chapters: [("a.xhtml", xhtml("<h1>\(nfd)</h1><p>\(nfd)</p>"))], metadata: "<dc:title>\(nfd)</dc:title>")), "x.epub")
        // (Compared as UTF-16: Swift's == would call the two forms equal anyway.)
        #expect(r.blocks.map { Array($0.text.utf16) } == [Array("Bölüm Şeker İstanbul café".utf16), Array("Bölüm Şeker İstanbul café".utf16)])
        #expect(Array(r.manifest.title.utf16) == Array("Bölüm Şeker İstanbul café".utf16))
    }

    @Test func withoutNulCharacters() throws {
        let r = try ingestBytes(enc("Before\u{0000}after the nul.\n"), "n.txt")
        #expect(texts(r.blocks) == ["Before\u{FFFD}after the nul."])
    }
}

@Suite struct PrintedPageNumberTests {
    @Test func aSelfClosedPageBreakDoesntEndTheSpanDivOrNoteItSitsIn() throws {
        let italic = try ingestBytes(
            makeEpub(
                EpubParts(chapters: [
                    ("c.xhtml", xhtml("<p><span style=\"font-style:italic\">one <span epub:type=\"pagebreak\" id=\"p5\" title=\"5\"/> two</span> three</p>"))
                ])), "b.epub")
        #expect(italic.blocks[0].r == [Run("one two ", 2), Run("three")])
        let centred = try ingestBytes(
            makeEpub(
                EpubParts(chapters: [
                    (
                        "c.xhtml",
                        xhtml("<div style=\"text-align:center\"><p>one</p><div epub:type=\"pagebreak\" id=\"p5\" title=\"5\"/><p>two</p></div><p>three</p>")
                    )
                ])), "b.epub")
        #expect(centred.blocks.map(\.a) == [.center, .center, nil])
        let note = try ingestBytes(
            makeEpub(
                EpubParts(chapters: [
                    ("c.xhtml", xhtml("<p>Text<a href=\"n.xhtml#n1\"><sup>1</sup></a> more.</p>")),
                    (
                        "n.xhtml",
                        xhtml(
                            "<div class=\"footnote\" id=\"n1\"><p>Part one of the note.</p><div epub:type=\"pagebreak\" id=\"page9\" title=\"9\"/><p>Part two of the note.</p></div><p>After the note.</p>"
                        )
                    ),
                ])), "b.epub")
        let range = try #require(note.manifest.notes?["OEBPS/n.xhtml#n1"])
        #expect(texts(Array(note.blocks[range[0]..<range[1]])) == ["Part one of the note.", "Part two of the note."])
    }

    @Test func ebookmakersPageNumbersAreDroppedAndArePlacesToLinkTo() throws {
        let r = try ingestBytes(
            makeEpub(
                EpubParts(chapters: [
                    (
                        "c.xhtml",
                        xhtml(
                            "<p>See page <a href=\"#page_2\">2</a>.</p><p>One<span class=\"x-ebookmaker-pageno\" title=\"{2}\" id=\"pg2\"><a id=\"page_2\" title=\"{2}\"></a>[Pg 2]</span> two.</p>"
                        )
                    )
                ])), "b.epub")
        #expect(texts(r.blocks) == ["See page 2.", "One two."])
        #expect(r.manifest.anchors?["OEBPS/c.xhtml#page_2"] == 1)
        #expect(r.manifest.notes?["OEBPS/c.xhtml#page_2"] == nil)
    }
}

@Suite struct StrayParagraphEndTests {
    @Test func afterAnImpliedEndItStillEndsAParagraph() throws {
        let r = try ingestBytes(makeEpub(EpubParts(chapters: [("c.xhtml", xhtml("<div><p>a<div>b</div>c</p>d</div>"))])), "b.epub")
        #expect(texts(r.blocks) == ["a", "b", "c", "d"])
    }
}

@Suite struct SliceCutTextTests {
    @Test func aDecomposedESplitBetweenTwo64KBSlicesIsComposed() throws {
        let head =
            "<?xml version=\"1.0\" encoding=\"utf-8\"?><html xmlns=\"http://www.w3.org/1999/xhtml\"><head><title>x</title></head><body><p>"
        let pad = 65535 - head.utf8.count
        // "e" is the last byte of the first slice, U+0301 the first of the next.
        let page = enc(head + "a".repeated(pad - 1) + " e\u{0301}te</p></body></html>")
        let book = zip([
            ZipFile("mimetype", enc("application/epub+zip"), method: 0),
            ZipFile("META-INF/container.xml", enc("<container><rootfiles><rootfile full-path=\"c.opf\"/></rootfiles></container>"), method: 0),
            ZipFile(
                "c.opf",
                enc(
                    "<package><metadata><dc:title>T</dc:title></metadata><manifest><item id=\"c\" href=\"c.xhtml\" media-type=\"application/xhtml+xml\"/></manifest><spine><itemref idref=\"c\"/></spine></package>"
                ), method: 0),
            ZipFile("c.xhtml", page, method: 0),
        ])
        let r = try ingestBytes(book, "b.epub")
        #expect(Array(texts(r.blocks).joined().utf16).suffix(4) == Array(" \u{00E9}te".utf16))
    }
}

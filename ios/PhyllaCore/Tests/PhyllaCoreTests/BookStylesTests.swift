import Testing

@testable import PhyllaCore

// The basics of a book's own CSS: italic, bold, small capitals, raised and
// lowered text, centred and right-aligned text, hidden text. From linked
// style sheets, <style> and style="". Fonts, sizes, colours and margins stay
// the reader's.

private let B = Style.bold
private let I = Style.italic
private let SC = Style.smallCaps

private func blocksOf(_ body: String, _ sheet: String = "", head: String? = nil) throws -> [Block] {
    let parts = EpubParts(
        chapters: [("a.xhtml", xhtml(body, head: head ?? "<title>x</title><link rel=\"stylesheet\" type=\"text/css\" href=\"style.css\"/>"))],
        items: "<item id=\"css\" href=\"style.css\" media-type=\"text/css\"/>", files: [("OEBPS/style.css", sheet)])
    return try ingestBytes(makeEpub(parts), "x.epub").blocks
}

@Suite struct StyleSheetTests {
    @Test func calibreStyleClassesMakeItalicAndBoldText() throws {
        let b = try blocksOf(
            "<p class=\"calibre1\">He said <span class=\"italic\">never</span> and left.</p><p class=\"calibre1\">The <span class=\"calibre5\">Times</span> wrote it.</p>",
            ".italic { font-style: italic } .calibre5 { font-style: italic; font-weight: bold } .calibre1 { display: block; text-indent: 1.2em }")
        #expect(b[0].r == [Run("He said "), Run("never ", I), Run("and left.")])
        #expect(b[1].r == [Run("The "), Run("Times ", I | B), Run("wrote it.")])
    }

    @Test func elementClassIdsDescendantsAndChildren() throws {
        let b = try blocksOf(
            "<p class=\"a b\">both</p><p class=\"a\">one</p><div class=\"poem\"><p>in poem</p></div><blockquote><p>quoted</p></blockquote><p id=\"x\">by id</p><p><em class=\"plain\">not italic</em></p>",
            ".a.b { font-weight: bold } p.a { font-style: italic } .poem p { font-style: italic } blockquote > p { font-variant: small-caps } #x { font-weight: 700 } em.plain { font-style: normal }"
        )
        #expect(
            b.map(\.r) == [
                [Run("both", B | I)], [Run("one", I)], [Run("in poem", I)], [Run("quoted", SC)], [Run("by id", B)], [Run("not italic")],
            ])
    }

    @Test func normalUndoesInheritedStylingInsideAnElement() throws {
        let b = try blocksOf(
            "<p class=\"it\">Italic <span class=\"up\">upright</span> again</p><h2>Head <span class=\"light\">light</span></h2><p><b>bold <span style=\"font-weight:normal\">not</span></b></p>",
            ".it { font-style: italic } .up { font-style: normal }")
        #expect(b[0].r == [Run("Italic ", I), Run("upright "), Run("again", I)])
        #expect(b[2].r == [Run("bold ", B), Run("not")])
    }

    @Test func centredAndRightAlignedBlocksInheritedAndUndone() throws {
        let b = try blocksOf(
            "<p class=\"c\">Centred</p><div class=\"r\"><p>Right</p><p class=\"l\">Left</p></div><center>Old centre</center><p align=\"right\">Old right</p><p>Plain</p>",
            ".c { text-align: center } .r { text-align: right } .l { text-align: justify }")
        #expect(b.map(\.text) == ["Centred", "Right", "Left", "Old centre", "Old right", "Plain"])
        #expect(b.map(\.a) == [.center, .right, nil, .center, .right, nil])
    }

    @Test func displayNoneAndHiddenDropTextAHiddenNoteSomeoneLinksToStays() throws {
        let b = try blocksOf(
            "<p>Seen<a href=\"#n1\">1</a></p><p class=\"gone\">Hidden <span>away</span></p><div hidden=\"hidden\"><p>Also hidden</p><div>nested</div></div><p>After</p><aside class=\"gone\" id=\"n1\"><p>The note.</p></aside>",
            ".gone { display: none }")
        #expect(b.map(\.text) == ["Seen1", "After", "The note."])
    }

    @Test func styleInTheHeadStyleAttributeWinsSmallCaps() throws {
        let b = try blocksOf(
            "<p class=\"sc\">Small caps</p><p class=\"sc\" style=\"font-variant: normal\">Not</p><p style=\"font: italic bold 1em serif\">Short</p>", "",
            head: "<title>x</title><style>.sc { font-variant: small-caps }</style>")
        #expect(b.map(\.r) == [[Run("Small caps", SC)], [Run("Not")], [Run("Short", I | B)]])
    }

    @Test func classAndIdNamesInAnyAlphabetAndEscapedOnes() throws {
        let b = try blocksOf(
            "<p class=\"başlık\">Kalın</p><p><span class=\"İtalik\">eğik</span> düz</p><p id=\"bölüm1\">Orta</p><p class=\"a.b\">küçük</p><p class=\"10\">on</p>",
            ".başlık { font-weight: bold } .İtalik { font-style: italic } #bölüm1 { text-align: center } .a\\.b { font-variant: small-caps } .\\31 0 { font-style: italic }"
        )
        #expect(b.map(\.r) == [[Run("Kalın", B)], [Run("eğik ", I), Run("düz")], [Run("Orta")], [Run("küçük", SC)], [Run("on", I)]])
        #expect(b.map(\.a) == [nil, nil, .center, nil, nil])
    }

    @Test func verticalAlignRaisesAndLowersTextBaselineUndoesSup() throws {
        let b = try blocksOf(
            "<p>x<span class=\"up\">2</span> H<span class=\"low\">2</span>O <sup><span class=\"flat\">not raised</span></sup></p><p>Word<a href=\"#n\" class=\"fn\">1</a></p><p id=\"n\">Note.</p>",
            ".up { vertical-align: super } .low { vertical-align: sub } .flat { vertical-align: baseline } .fn { vertical-align: top }")
        #expect(b[0].r == [Run("x"), Run("2", Style.sup), Run(" H"), Run("2", Style.sub), Run("O not raised")])
        #expect(b[1].r == [Run("Word"), Run("1", Style.sup | Style.link, "OEBPS/a.xhtml#n")])
    }

    @Test func mediaQueriesFontFacesAndUnmatchableSelectorsAreLeftOut() throws {
        let b = try blocksOf(
            "<p class=\"k\">Kindle only hides this</p><p class=\"first\">First</p><p>x</p>",
            "@font-face { font-family: X; src: url(x.ttf) } @media amzn-kf8 { .k { display: none } } p:first-child { font-style: italic } p[class] { font-weight: bold } .first::first-letter { font-weight: bold }"
        )
        #expect(b.map(\.r) == [[Run("Kindle only hides this")], [Run("First")], [Run("x")]])
    }
}

@Suite struct CascadeTests {
    @Test func moreSpecificRulesWinLaterOnesAmongEqualsStyleAttributeOverAll() {
        let s = StyleSheet()
        s.add("p { font-style: italic } .x { font-style: normal } p { font-weight: bold } p { font-weight: normal }")
        let e = StyledElement(name: "p", classes: ["x"])
        let d = styleOf([s], e, [], nil)
        #expect(d.setBits == 0 && d.clearBits == I | B)
        #expect(styleOf([s], e, [], "font-style: oblique").setBits == I)
        let p = parseDeclarations("font-weight: 600; text-align: right; display: none")
        #expect(p.setBits == B && p.align == .right && p.hidden == true)
    }
}

@Suite struct UndoingInheritedStyleTests {
    @Test func displayNoneIsUndoneByAMoreSpecificRuleOrStyleAttribute() throws {
        let head =
            "<title>x</title><style>.a { display: none } .a.b { display: block } h1 span { display: none } h1 span.title { display: inline }</style>"
        let page = xhtml(
            "<h1><span class=\"num\">1</span> <span class=\"title\">The Start</span></h1><p class=\"a\">one</p><p class=\"a b\">two</p><p class=\"a\" style=\"display:block\">three</p><p>four</p>",
            head: head)
        #expect(texts(try ingestBytes(makeEpub(EpubParts(chapters: [("c.xhtml", page)])), "x.epub").blocks) == ["The Start", "two", "three", "four"])
    }

    @Test func textAlignInheritKeepsTheCentreTheFontShorthandResets() throws {
        let b = try blocksOf(
            "<div class=\"c\"><p class=\"i\">Centred</p></div><p class=\"it\">Italic <span class=\"f\">upright</span></p>",
            ".c { text-align: center } .i { text-align: inherit } .it { font-style: italic } .f { font: 1em serif }")
        #expect(b[0].a == .center)
        #expect(b[1].r == [Run("Italic ", I), Run("upright")])
    }
}

private let manyRules: String = (0..<200).map { ".c\($0) span { font-style: italic } div.x\($0) p span.y { font-weight: bold }\n" }.joined()

@Suite struct SloppyMarkupStyleTests {
    // The TypeScript counts the ancestors looked at through a Proxy on the
    // path; a Swift array can't be watched, so the matching is run the same
    // way and checked for its result only.
    @Test func hundredsOfUnclosedElementsAndDescendantRules() {
        let sheet = StyleSheet()
        sheet.add(manyRules)
        let index = PathIndex()
        var path: [StyledElement] = []
        for _ in 0..<1000 {
            let e = StyledElement(name: "span", classes: ["s"])
            #expect(styleOf([sheet], e, path, nil, index) == .empty)
            path.append(e)
            index.add(e, 1)
        }
    }

    // (The TypeScript also spies on StyleSheet.collect to see it gets the
    // PathIndex; there is no spying on a Swift method, so only the output is checked.)
    @Test func theConverterTellsTheMatchingWhatTheOpenElementsHave() throws {
        let b = try blocksOf("<p>\((0..<1000).map { "<span class=\"s\">word\($0) " }.joined())</p>", manyRules)
        #expect(b[0].text.hasPrefix("word0 word1 "))
    }
}

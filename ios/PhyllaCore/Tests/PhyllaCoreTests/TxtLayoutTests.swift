import Foundation
import Testing

@testable import PhyllaCore

// How a TXT file's lines become paragraphs: hard-wrapped text (Project
// Gutenberg wraps at about 70 characters) is joined back into paragraphs,
// verse keeps its line breaks, and chapter headings are found, Turkish ones
// too, but not in a list of contents.

private let WORDS =
    "the morning was cold and grey when he left the house and walked along the river towards the town where his sister lived with her husband and their children who had not seen him for many years"
    .split(separator: " ").map(String.init)

/// The TypeScript's Park–Miller generator, from seed 1.
private final class Rnd {
    var seed: Int64 = 1
    func next() -> Double {
        seed = (seed * 16807) % 2_147_483_647
        return Double(seed) / 2_147_483_647
    }
    func pick(_ n: Int) -> Int { Int((next() * Double(n)).rounded(.down)) }
}

/// A paragraph of a few sentences.
private func paragraph(_ sentences: Int, _ r: Rnd) -> String {
    var out: [String] = []
    for _ in 0..<sentences {
        let n = 6 + r.pick(14)
        var w = (0..<n).map { _ in WORDS[r.pick(WORDS.count)] }
        w[0] = w[0].prefix(1).uppercased() + w[0].dropFirst()
        out.append(w.joined(separator: " ") + (r.next() < 0.2 ? "?" : "."))
    }
    return out.joined(separator: " ")
}

/// Greedy wrapping at `width`, as tools that hard-wrap text do; `indent` starts the first line.
private func wrap(_ p: String, _ width: Int, _ indent: String = "") -> [String] {
    var lines: [String] = []
    var line = indent
    for w in p.split(separator: " ", omittingEmptySubsequences: false).map(String.init) {
        if !line.jsTrimmed.isEmpty && line.utf16.count + 1 + w.utf16.count > width {
            lines.append(line)
            line = w
        } else {
            line = line.jsTrimmed.isEmpty ? line + w : line + " " + w
        }
    }
    if !line.isEmpty { lines.append(line) }
    return lines
}

private func book(_ paras: Int = 60) -> [String] {
    let r = Rnd()
    return (0..<paras).map { _ in paragraph(3 + r.pick(6), r) }
}

private func txtTexts(_ s: String, _ name: String = "b.txt") throws -> [String] { texts(try ingestBytes(enc(s), name).blocks) }

@Suite struct HardWrappedTextTests {
    let paras = book()

    @Test func blankLinesBetweenLongParagraphs() throws {
        let txt = paras.map { wrap($0, 70).joined(separator: "\r\n") }.joined(separator: "\r\n\r\n")
        let layout = detectLayout([txt.components(separatedBy: "\r\n")])
        #expect(layout.wrap == 70 && layout.blank)
        #expect(try txtTexts(txt) == paras)
    }

    @Test func noBlankLinesEachParagraphStartingWithAnIndent() throws {
        let txt = paras.map { wrap($0, 72, "    ").joined(separator: "\n") }.joined(separator: "\n")
        #expect(try txtTexts(txt) == paras)
    }

    @Test func noBlankLinesAndNoIndent() throws {
        let txt = paras.map { wrap($0, 72).joined(separator: "\n") }.joined(separator: "\n")
        let r = try ingestBytes(enc(txt), "b.txt")
        // Only a paragraph whose last line happens to be full can't be told from the next one.
        let full = paras.indices.filter { i in
            i + 1 < paras.count && wrap(paras[i], 72).last!.utf16.count + 1 + paras[i + 1].jsIndexOf(" ") > 72
        }.count
        #expect(r.blocks.count >= paras.count - full)
        #expect(texts(r.blocks)[0].hasPrefix(paras[0]))
    }

    @Test func chapterHeadingsInWrappedText() throws {
        func chapter(_ n: Int) -> String { "CHAPTER \(["I", "II", "III"][n])." }
        let blank = (0..<3).map { n in
            "\(chapter(n))\n\n" + paras[(n * 5)..<(n * 5 + 5)].map { wrap($0, 70).joined(separator: "\n") }.joined(separator: "\n\n")
        }.joined(separator: "\n\n\n")
        let tight = (0..<3).map { n in
            "\(chapter(n))\n" + paras[(n * 5)..<(n * 5 + 5)].map { wrap($0, 70).joined(separator: "\n") }.joined(separator: "\n")
        }.joined(separator: "\n")
        for txt in [blank, tight] {
            #expect(try ingestBytes(enc(txt), "b.txt").manifest.toc.map(\.t) == ["CHAPTER I.", "CHAPTER II.", "CHAPTER III."])
        }
    }

    @Test func shortLinesInsideWrappedTextKeepTheirLineBreaks() throws {
        func prose(_ ps: ArraySlice<String>) -> String { ps.map { wrap($0, 70).joined(separator: "\n") }.joined(separator: "\n\n") }
        let txt =
            prose(paras[0..<8]) + "\n\nTitle: Metamorphosis\nAuthor: Franz Kafka\nTranslator: David Wyllie\n\n"
            + "    The woods are lovely, dark and deep,\n    But I have promises to keep,\n    And miles to go before I sleep.\n\n" + prose(paras[8..<16])
        #expect(
            try txtTexts(txt)
                == Array(paras[0..<8]) + [
                    "Title: Metamorphosis\nAuthor: Franz Kafka\nTranslator: David Wyllie",
                    "The woods are lovely, dark and deep,\nBut I have promises to keep,\nAnd miles to go before I sleep.",
                ] + Array(paras[8..<16]))
    }
}

@Suite struct TxtVerseTests {
    let stanza1 = ["Two roads diverged in a yellow wood,", "And sorry I could not travel both", "And be one traveler, long I stood"]
    let stanza2 = ["Then took the other, as just as fair,", "And having perhaps the better claim,", "Because it was grassy and wanted wear;"]

    @Test func stanzasKeepTheirLinesWithAGapBetweenThem() throws {
        let txt = "\(stanza1.joined(separator: "\n"))\n\n\(stanza2.joined(separator: "\n"))\n\n".repeated(12)
        let r = try ingestBytes(enc(txt), "p.txt")
        #expect(r.blocks[0].k == .v)
        #expect(Array(texts(r.blocks).prefix(3)) == [stanza1.joined(separator: "\n"), "", stanza2.joined(separator: "\n")])
        #expect(r.blocks[1].k == .sp)
    }

    @Test func shortProseLinesBrokenAnywhereAreStillJoined() throws {
        #expect(try txtTexts("It was a dark\nand stormy night.\n\nThe end\ncame.\n") == ["It was a dark and stormy night.", "The end came."])
    }
}

@Suite struct TxtChapterHeadingTests {
    @Test func turkishHeadingsWhateverTheirCapitals() {
        for h in [
            "Birinci Bölüm", "BİRİNCİ BÖLÜM…", "On İkinci Bölüm", "Son Bölüm", "1. Bölüm", "6. BÖLÜM", "IV. KISIM", "Bölüm 3", "BÖLÜM III", "KISIM 2", "Kısım 2",
            "ÖNSÖZ", "Önsöz", "GİRİŞ", "SONSÖZ", "İÇİNDEKİLER", "Bölüm: Yeni Başlangıç",
        ] {
            #expect(isHeadingLine(h), "\(h)")
        }
        for s in ["Giriş kapısı açıktı.", "Birinci bölüm bitti, ikincisi başladı ve herkes sustu.", "1. bölümde anlatıldığı gibi", "Bölümün sonunda herkes ağladı."] {
            #expect(!isHeadingLine(s), "\(s)")
        }
    }

    @Test func englishOnesAsBeforeAndNotACaptionsEnd() {
        for h in ["Chapter 12", "CHAPTER I.", "Part II: The Return", "Letter 4", "Prologue", "Глава первая", "XIV"] { #expect(isHeadingLine(h), "\(h)") }
        for s in ["Part of me wanted to stay.", "Book me a flight, she said.", "Chapter I.]", "chapter and verse"] { #expect(!isHeadingLine(s), "\(s)") }
    }

    @Test func aTurkishTxtGetsItsContents() throws {
        let body = book(6).joined(separator: "\n\n")
        let txt = ["ÖNSÖZ", body, "BİRİNCİ BÖLÜM", body, "2. Bölüm", body, "SONSÖZ", body].joined(separator: "\n\n")
        #expect(try ingestBytes(enc(txt), "kitap.txt").manifest.toc.map(\.t) == ["ÖNSÖZ", "BİRİNCİ BÖLÜM", "2. Bölüm", "SONSÖZ"])
    }

    @Test func aListOfContentsIsAListNotARunOfChapters() throws {
        let chapters = ["Chapter I.", "Chapter II.", "Chapter III.", "Chapter IV."]
        let body = book(3).map { wrap($0, 70).joined(separator: "\n") }.joined(separator: "\n\n")
        for list in [chapters.joined(separator: "\n"), chapters.joined(separator: "\n\n")] {
            let txt = "Contents\n\n\(list)\n\n\n\(chapters.map { "\($0)\n\n\(body)" }.joined(separator: "\n\n\n"))"
            let r = try ingestBytes(enc(txt), "b.txt")
            let toc = r.manifest.toc.map(\.t)
            #expect(Array(toc.suffix(4)) == chapters)
            #expect(toc.count <= 5)
            // The listed entries are plain text before the first chapter.
            let first = try #require(r.manifest.toc.first { $0.t == "Chapter I." }).b
            #expect(texts(Array(r.blocks[0..<first])).joined(separator: "\n").contains("Chapter IV."))
        }
    }
}

private let KARAMAZOV =
    "Alexey Fyodorovitch Karamazov was the third son of Fyodor Pavlovitch\nKaramazov, a land owner well known in our district in his own day, and\nstill remembered among us owing to his gloomy and tragic death, which\nhappened thirteen years ago, and which I shall describe in its proper\nplace."

@Suite struct HeadingsInARowTests {
    let body = KARAMAZOV

    @Test func partBookChapterInARowAreHeadings() throws {
        func part(_ p: String, _ b: String) -> String {
            "\(p)\n\n\n\n\(b)\n\n\n\nChapter I.\n\n\n\(body)\n\n\(body)\n\n\nChapter II.\n\n\n\(body)\n\n\(body)\n\n\n"
        }
        let r = try ingestBytes(enc(part("PART I", "Book I. The History Of A Family") + part("PART II", "Book IV. Lacerations")), "b.txt")
        #expect(
            r.manifest.toc.map(\.t) == [
                "PART I", "Book I. The History Of A Family", "Chapter I.", "Chapter II.", "PART II", "Book IV. Lacerations", "Chapter I.", "Chapter II.",
            ])
    }

    @Test func aListOfContentsEndingWithTheTextsOwnBookOne() throws {
        let list = ["BOOK ONE: 1805", "CHAPTER I", "CHAPTER II", "BOOK TWO: 1805", "CHAPTER I", "CHAPTER II"]
        let txt =
            "CONTENTS\n\n\(list.map { "    " + $0 }.joined(separator: "\n\n"))\n\n\n\nBOOK ONE: 1805\n\n\nCHAPTER I\n\n\(body)\n\n\nCHAPTER II\n\n\(body)\n"
        #expect(try ingestBytes(enc(txt), "b.txt").manifest.toc.map(\.t) == ["CONTENTS", "BOOK ONE: 1805", "CHAPTER I", "CHAPTER II"])
    }

    @Test func aHeadingWrappedOntoASecondLineReadsAsOneLine() throws {
        let prose = Array(repeating: body, count: 12).joined(separator: "\n\n")
        let txt =
            "BOOK FOURTH—SUCCOR FROM BELOW MAY TURN OUT TO BE SUCCOR FROM ON HIGH\n\n\(prose)\n\nCHAPTER II—MOTHER PLUTARQUE FINDS NO DIFFICULTY IN EXPLAINING A\nPHENOMENON\n\n\(prose)"
        let r = try ingestBytes(enc(txt), "b.txt")
        #expect(
            r.manifest.toc.map(\.t) == [
                "BOOK FOURTH—SUCCOR FROM BELOW MAY TURN OUT TO BE SUCCOR FROM ON HIGH",
                "CHAPTER II—MOTHER PLUTARQUE FINDS NO DIFFICULTY IN EXPLAINING A PHENOMENON",
            ])
        #expect(!r.blocks.filter { $0.k == .h }.map(\.text)[1].contains("\n"))
    }

    @Test func aTwoLineParagraphStartingPart2OfIsNotAHeading() throws {
        let re = try NSRegularExpression(pattern: "(.{1,68})(\\s|$)")
        func p(_ s: String) -> String {
            re.stringByReplacingMatches(in: s, range: NSRange(s.startIndex..., in: s), withTemplate: "$1\n").jsTrimmed
        }
        var prose = Array(repeating: p(body.replacingOccurrences(of: "\n", with: " ")), count: 30)
        prose[10] = "Part 2 of the agreement says that the farmers keep the land along the\nriver and the mill."
        let r = try ingestBytes(enc(prose.joined(separator: "\n\n")), "b.txt")
        #expect(r.manifest.toc.isEmpty)
        #expect(r.blocks[10].k == .p)
    }

    @Test func aHeadingDoesntSwallowTheUnindentedFirstParagraphAfterIt() throws {
        let words = (0..<40).map { "word\($0)" }.joined(separator: " ")
        var s = ""
        for c in 1...3 {
            s += "CHAPTER \(c)\nThe first paragraph of chapter \(c) is not indented, as in printed books. \(words).\n"
            for k in 0..<6 { s += "\tAnother paragraph \(k) of chapter \(c). \(words).\n" }
        }
        let r = try ingestBytes(enc(s), "b.txt")
        #expect(r.manifest.toc.map(\.t) == ["CHAPTER 1", "CHAPTER 2", "CHAPTER 3"])
        #expect(r.blocks[1].text.hasPrefix("The first paragraph of chapter 1"))
    }

    @Test func aTitleTakenFromTheFirstLineIsComposed() throws {
        let r = try ingestBytes(enc("Bo\u{0308}lu\u{0308}m Bir\n\nMetin.\n"), "Untitled")
        #expect(Array(r.manifest.title.utf16) == Array("B\u{00F6}l\u{00FC}m Bir".utf16))
    }
}

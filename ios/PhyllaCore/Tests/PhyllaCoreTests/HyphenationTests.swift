import Foundation
import Testing
@testable import PhyllaCore

private func look(_ hyph: String?, _ prefix: String = "") -> Look {
    Look(
        fontSize: 10, lineHeight: 10, font: "serif", weight: .regular, bold: false, letterSpacing: 0, textAlign: .left, marginTop: 0, marginBottom: 0,
        paddingLeft: 0, prefix: prefix, hyph: hyph)
}

@Suite struct HyphenationTests {
    @Test func picksPatternsFromTheBookLanguageOrTheScript() {
        #expect(pickLanguage("ru-RU", "Привет мир") == "ru")
        #expect(pickLanguage("en", "Привет мир") == "ru")
        #expect(pickLanguage(nil, "Hello world") == "en")
        #expect(pickLanguage("az", "Salam dünya") == "tr")
        #expect(pickLanguage(nil, "12345") == nil)
    }

    @Test func takesTheLanguageHoweverTheBookNamesItOrTellsItFromTheText() {
        #expect(pickLanguage("tur", "Kitaplarımızdan geldik") == "tr")
        #expect(pickLanguage("Turkish", "Kitaplarımızdan geldik") == "tr")
        #expect(pickLanguage("tr-TR", "Kitaplarımızdan geldik") == "tr")
        // A book that doesn't say (TXT): a paragraph long enough to tell.
        let tr = "Bu kitap, uzun bir yolculuğun ve o yolculukta karşılaşılan insanların hikâyesidir. ".repeated(4)
        #expect(pickLanguage(nil, tr) == "tr")
        // Too short to tell: by the script.
        #expect(pickLanguage(nil, "kitaplarımızdan geldik") == "en")
    }

    @Test func turkishCapitalIBreaksWhereItDoesInLowerCase() {
        func show(_ w: String) -> String {
            let pts = Set(hyphenPoints(w, "tr"))
            var out = ""
            for (i, u) in w.utf16.enumerated() { out += (pts.contains(i) ? "-" : "") + String(decoding: [u], as: UTF16.self) }
            return out
        }
        #expect(show("istanbul") == "is-tan-bul")
        #expect(show("İstanbul") == "İs-tan-bul")
        #expect(show("İnsanlığın") == "İn-san-lı-ğın")
        #expect(show("Öğretmenimiz") == "Öğ-ret-me-ni-miz")
        #expect(show("ISLAKLIĞI") == show("ıslaklığı").uppercased(with: Locale(identifier: "tr")))
    }

    @Test func findsSyllableBreakPoints() {
        let text = "international"
        let pts = hyphenPoints(text, "en")
        #expect(pts.count > 2)
        #expect(pts.map { text.jsSlice(0, $0) }.contains("inter"))
    }

    @Test func mapsBookOffsetsToDrawnOffsetsAndBack() {
        let block = Block(k: .p, r: [Run("An "), Run("international", 2), Run(" responsibility.")])
        let d = drawn(block, look("en", "  "), testHyphenation)
        let plain = "An international responsibility."
        #expect(d.text.replacingOccurrences(of: "\u{AD}", with: "") == "  " + plain)
        #expect(d.hyphens.count > 3)
        let p = Array(plain.utf16)
        let t = Array(d.text.utf16)
        for o in 0...p.count {
            let i = toDrawn(d, o)
            // The drawn character at i is the book character at o.
            if o < p.count { #expect(t[i] == p[o]) }
            #expect(toBlock(d, i) == o)
        }
        // Styles survive the inserted hyphens.
        #expect(d.runs.contains { $0.style == 2 && $0.text.replacingOccurrences(of: "\u{AD}", with: "") == "international" })
    }

    @Test func leavesTextUntouchedWhenOff() {
        let d = drawn(Block(k: .p, r: [Run("international")]), look(nil), testHyphenation)
        #expect(d.text == "international")
        #expect(toDrawn(d, 5) == 5)
    }

    @Test func aLessThanSignDoesNotStopTheRestBeingHyphenated() {
        let text = "If x<y then everything afterwards needs hyphenation too"
        let at = text.jsIndexOf("hyphenation")
        #expect(hyphenPoints(text, "en").filter { $0 > at && $0 < at + 11 }.count > 0)
        // The break points still line up with the text.
        #expect(hyphenPoints("<<international>>", "en").allSatisfy { $0 > 2 && $0 < 15 })
    }
}

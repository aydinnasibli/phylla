import Testing

@testable import PhyllaCore

@Suite struct FoldTests {
    @Test func ignoresCapitalsAndTheTurkishDottedAndDotlessI() {
        for w in ["IŞIK", "Işık", "ışık", "işik"] { #expect(fold(w) == "isik") }
        #expect(fold("İstanbul") == fold("istanbul"))
        #expect(fold("KAPI") == fold("kapı"))
        #expect(fold("ILIK RÜZGÂR") == "ilik ruzgar")
    }

    @Test func ignoresAccents() {
        #expect(fold("Kırmızı güneş") == "kirmizi gunes")
        #expect(fold("Çöl ağacı") == "col agaci")
        #expect(fold("café crème") == "cafe creme")
        #expect(fold("Ёлка") == "елка")
    }

    @Test func keepsTheLengthSoOffsetsInTheFoldedTextAreOffsetsInTheOriginal() {
        for s in ["İİİ", "Straße ẞ", "Ǆemal", "emoji 📚 here", "Iıİi", "ﬁne"] { #expect(fold(s).utf16.count == s.utf16.count) }
        let text = "Eski İstanbul ışıkları"
        let at = fold(text).jsIndexOf(fold("ISIKLARI"))
        #expect(text.jsSlice(at, at + "ISIKLARI".utf16.count) == "ışıkları")
    }

    @Test func leavesPlainLowerCaseTextAsItIs() {
        #expect(fold("call me ishmael, 1851.") == "call me ishmael, 1851.")
    }
}

import Testing

@testable import PhyllaCore

private let block = Block(k: .p, r: [Run("Ёлка и елка. "), Run("Ёлки", Style.bold), Run(" зелёные")])

private func hits(_ text: String, _ query: String) -> [String] {
    var out: [Hit] = []
    findInBlock(Block(k: .p, r: [Run(text)]), 0, fold(query.jsTrimmed), &out, 100)
    return out.map(\.match)
}

@Suite struct FeaturesSearchTests {
    @Test func findsTheRightPlaceAfterATurkishI() {
        let text = "İstanbul and İzmir are big cities"
        #expect(fold(text).utf16.count == text.utf16.count)
        var hits: [Hit] = []
        findInBlock(Block(k: .p, r: [Run(text)]), 0, fold("izmir"), &hits, 10)
        #expect(hits.count == 1)
        #expect(hits[0].o == text.jsIndexOf("İzmir"))
        #expect(hits[0].match == "İzmir")
    }

    @Test func findsWordsSplitAcrossStyleRuns() {
        var hits: [Hit] = []
        findInBlock(Block(k: .p, r: [Run("T", Style.bold), Run("he whale surfaced.")]), 0, fold("the whale"), &hits, 10)
        #expect(hits.map(\.match) == ["The whale"])
    }

    @Test func foldsCaseAndYoWithoutChangingOffsets() {
        #expect(fold("ЁлКа") == "елка")
        #expect(fold("ЁлКа").utf16.count == 4)
    }

    @Test func findsEveryMatchAcrossStyledRunsWithOffsetsIntoTheBlock() {
        var hits: [Hit] = []
        findInBlock(block, 7, fold("ёлк"), &hits, 100)
        #expect(hits.map(\.b) == [7, 7, 7])
        #expect(hits.map(\.o) == [0, 7, 13])
        #expect(hits.map(\.match) == ["Ёлк", "елк", "Ёлк"])
        #expect(hits[1].before == "Ёлка и ")
    }

    @Test func turkishDottedAndDotlessIAllMatch() {
        #expect(hits("Işık yandı. Odada ışık vardı.", "ışık") == ["Işık", "ışık"])
        #expect(hits("IŞIK", "ışık") == ["IŞIK"])
        #expect(hits("Odada ışık vardı.", "Işık") == ["ışık"])
        #expect(hits("İstanbul ve istanbul", "istanbul") == ["İstanbul", "istanbul"])
        // "ILIK" (typed without Turkish letters) finds "ılık" and the heading "ILIK".
        #expect(hits("ILIK bir rüzgâr; ılık su.", "ILIK") == ["ILIK", "ılık"])
        #expect(hits("Kırmızı güneş", "kirmizi gunes") == ["Kırmızı güneş"])
    }

    @Test func respectsTheHitLimit() {
        var hits: [Hit] = []
        findInBlock(block, 0, "л", &hits, 2)
        #expect(hits.count == 2)
    }
}

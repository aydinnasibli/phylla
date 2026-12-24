import Foundation
import Testing
@testable import PhyllaCore

// Marks found again on another conversion of their book (Remap): by their
// text and the text around them, near where they were, then anywhere; never dropped.

private func hl(_ id: String, _ b: Int, _ s: Int, _ e: Int, _ text: String, note: String? = nil) -> Highlight {
    Highlight(id: id, b: b, s: s, e: e, color: .yellow, text: text, note: note, createdAt: 0)
}

@Suite struct MovingMarks {
    @Test func aHighlightLandsOnTheSameWordsWhenBlocksWereAddedAndDropped() async throws {
        let story = "He kissed her on the cheek and the night went on."
        let old = TestConversion(filler(30) + [story] + filler(30))
        // The new conversion drops 10 paragraphs of hidden text and adds a contents page.
        let neu = TestConversion(["Contents", "Chapter One"] + filler(20) + [story] + filler(30))
        let s = story.jsIndexOf("the cheek")
        let anchors = try await anchorsOn(old.conv, [RemapMark(key: "h", b: 30, o: s, end: s + 3, text: "the")])
        let at = try #require(try await locate(neu.conv, anchors)["h"])
        #expect(at.found && at.b == 22 && at.o == s && at.endB == 22 && at.endO == s + 3)
        // "the" is everywhere: the words around it decided which one.
        let placed = placeHighlight(hl("h", 30, s, s + 3, "the", note: "mine"), at, neu.conv)
        #expect(placed == [hl("h", 22, s, s + 3, "the", note: "mine")])
    }

    @Test func aHighlightSplitAcrossTwoParagraphsBecomesTwoTheNoteStayingWithTheFirst() async throws {
        let old = TestConversion(filler(5) + ["Alpha beta. Gamma delta."] + filler(5))
        let neu = TestConversion(filler(5) + ["Alpha beta.", "Gamma delta."] + filler(5))
        let anchors = try await anchorsOn(old.conv, [RemapMark(key: "h", b: 5, o: 6, end: 17, text: "beta. Gamma")])
        let at = try #require(try await locate(neu.conv, anchors)["h"])
        let parts = placeHighlight(hl("h", 5, 6, 17, "beta. Gamma", note: "n"), at, neu.conv)
        // The second piece's id is the same however often it is placed.
        #expect(parts == [hl("h", 5, 6, 11, "beta.", note: "n"), hl("h~1", 6, 0, 5, "Gamma")])
    }

    @Test func decomposedLettersSoftHyphensAndSpacingDontStopAMarkFromBeingFound() async throws {
        let t = "Kuşlar  ve ağaç\u{AD}lar.".decomposedStringWithCanonicalMapping
        let old = TestConversion(filler(4) + [t] + filler(4))
        let neu = TestConversion(filler(4) + ["Kuşlar ve ağaçlar."] + filler(4))
        let s = utf16IndexOf(Array(t.utf16), Array("ağa".decomposedStringWithCanonicalMapping.utf16), from: 0)
        let anchors = try await anchorsOn(old.conv, [RemapMark(key: "h", b: 4, o: s, end: t.jsLength - 1, text: t.jsSlice(s, -1))])
        let at = try #require(try await locate(neu.conv, anchors)["h"])
        #expect(at.found)
        #expect(Array(neu.text(at.b, at.o, at.endO).utf16) == Array("ağaçlar".utf16))
    }

    @Test func theReadingPlaceAndABookmarkAreFoundByTheTextFromWhereTheyAre() async throws {
        let line = "The storm came at dawn, and the masts broke one by one."
        let old = TestConversion(filler(40) + [line] + filler(40))
        let neu = TestConversion(filler(10) + [line] + filler(40))
        let anchors = try await anchorsOn(old.conv, [RemapMark(key: "place", b: 40, o: 4)])
        #expect(anchors["place"]!.text.hasPrefix("storm came at dawn"))
        let at = try await locate(neu.conv, anchors)["place"]!
        #expect(at.b == 10 && at.o == 4 && at.found)
    }

    @Test func textThatChangedCaseOrPunctuationIsStillFoundLoosely() async throws {
        let old = TestConversion(filler(8) + ["CHAPTER ONE — The Beginning"] + filler(8))
        let neu = TestConversion(filler(8) + ["Chapter One: the beginning"] + filler(8))
        let anchors = try await anchorsOn(old.conv, [RemapMark(key: "h", b: 8, o: 0, end: 27, text: "CHAPTER ONE — The Beginning")])
        let at = try await locate(neu.conv, anchors)["h"]!
        #expect(at.found && at.b == 8 && at.o == 0 && at.endO == 26)
    }

    @Test func aMarkWhoseTextIsGoneStaysAtTheBestEstimate() async throws {
        let old = TestConversion(filler(20) + ["A sentence the new version no longer has."] + filler(20))
        let neu = TestConversion(filler(20) + filler(20))
        let anchors = try await anchorsOn(old.conv, [RemapMark(key: "h", b: 20, o: 2, end: 10, text: "sentence")])
        let at = try await locate(neu.conv, anchors)["h"]!
        #expect(!at.found)
        #expect(at.b >= 18 && at.b <= 21)
        let h = try #require(placeHighlight(hl("h", 20, 2, 10, "sentence"), at, neu.conv).first)
        #expect(h.e > h.s)
    }

    @Test func withoutTheOldConversionItsBlockNumberIsTheEstimateAndTheSavedTextFindsIt() async throws {
        let neu = TestConversion(filler(3) + ["Call me Ishmael."] + filler(30) + ["Call me Ishmael."] + filler(3))
        let anchors = try await anchorsOn(
            nil,
            [
                RemapMark(key: "early", b: 2, o: 0, end: 4, text: "Call"), RemapMark(key: "late", b: 35, o: 0, end: 4, text: "Call"),
                RemapMark(key: "bm", b: 34, o: 0, fallback: "Call me Ishmael."),
            ])
        let at = try await locate(neu.conv, anchors)
        #expect(at["early"]!.found && at["early"]!.b == 3 && at["early"]!.o == 0)
        #expect(at["late"]!.found && at["late"]!.b == 34 && at["late"]!.o == 0)
        #expect(at["bm"]!.found && at["bm"]!.b == 34)
    }

    @Test func readsAChunkAtATimeBetweenPauses() async throws {
        // 64 chunks that all changed a little (quotes): nothing is found exactly, the whole book is gone through twice.
        func p(_ i: Int) -> String {
            "Paragraf \(i). Kuşlar uçtu, ağaçlar sallandı; gün ışığı İstanbul’un üzerine düştü ve şehir uyandı, \(i * 7). ".repeated(3)
        }
        let paras = (0..<(64 * 20)).map(p)
        let old = TestConversion(paras, per: 20)
        let reads = Shared(0)
        let neu = TestConversion(
            paras.map { $0.replacingOccurrences(of: "’", with: "'").replacingOccurrences(of: ";", with: ",") }, per: 20, reads: reads)
        let marks = (0..<40).map { k in RemapMark(key: "h\(k)", b: k * 31, o: 10, end: 40, text: paras[k * 31].jsSlice(10, 40)) }
        let anchors = try await anchorsOn(old.conv, marks)
        let most = Shared(0)
        _ = try await locate(neu.conv, anchors) {
            let n = reads.update { r in
                defer { r = 0 }
                return r
            }
            most.update { $0 = max($0, n) }
        }
        #expect(most.value <= 1)
    }

    @Test func aMovedBookmarksSnippetIsTheNewConversionsText() async throws {
        // The old conversion read a windows-1254 book as windows-1252: Turkish letters came out as �.
        let garbled = "Onları birbirinden ay\u{FFFD}rm\u{FFFD}yordu, dedi yaşlı adam, ve kapıyı kapattı."
        let right = "Onları birbirinden ayırmıyordu, dedi yaşlı adam, ve kapıyı kapattı."
        let old = TestConversion(filler(10) + [garbled] + filler(10))
        let neu = TestConversion(filler(10) + [right] + filler(10))
        let bookmarks = [Bookmark(id: "bm", b: 10, o: 21, snippet: snippetAt(garbled, 21), createdAt: 1)]
        #expect(bookmarks[0].snippet.hasPrefix("ay\u{FFFD}rm"))
        let set = try await ownMarks(old.conv, Annotations(bookmarks: bookmarks), nil)
        let moved = try await moveMarks(set, neu.conv)
        let bm = try #require(moved.bookmarks["bm"])
        #expect(bm.b == 10 && bm.snippet == snippetAt(right, bm.o))
        #expect(bm.snippet.contains("ayırmıyordu"))
        // And so it is saved: the book's bookmark gets the new snippet with its new place.
        let after = withMoved(Annotations(bookmarks: bookmarks), set, moved)
        #expect(after.bookmarks[0].snippet == bm.snippet)
    }

    @Test func snippetsStartAtAWordAndAreAtMost140Characters() {
        let t = "The  sea was calm\nand the night " + "was long ".repeated(30)
        #expect(snippetAt(t, 6) == snippetAt(t, 5))
        #expect(snippetAt(t, 6).hasPrefix("sea was calm and the night"))
        #expect(snippetAt(t, 0).jsLength <= 140)
    }

    @Test func comparesTextComposedWithoutSoftHyphensWithSpacesCollapsed() {
        #expect(comparable("  a\u{AD}b   c\n\nd  ") == "ab c d")
        #expect(Array(comparable("kuş".decomposedStringWithCanonicalMapping).utf16) == Array("kuş".utf16))
        #expect(comparable("İSTANBUL’da!", loose: true) == "istanbulda")
    }
}

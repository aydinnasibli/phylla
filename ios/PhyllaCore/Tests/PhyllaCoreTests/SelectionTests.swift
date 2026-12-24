import Testing
@testable import PhyllaCore

private let TEXT = "The quick brown fox jumps over the lazy dog"

private struct H: Ranged, Equatable {
    var id: String
    var b: Int
    var s: Int
    var e: Int
    var text: String
    var note: String?
}

private func h(_ id: String, _ s: Int, _ e: Int, _ b: Int = 0) -> H { H(id: id, b: b, s: s, e: e, text: TEXT.jsSlice(s, e)) }

private func P(_ b: Int, _ o: Int) -> TextPoint { TextPoint(b: b, o: o) }
private func R(_ b: Int, _ s: Int, _ e: Int) -> BlockRange { BlockRange(b: b, s: s, e: e) }

private func textOf(_ b: Int) -> String? { [0: "The quick brown fox", 2: "jumps over the lazy dog"][b] }

@Suite struct HighlightRangeTests {
    final class Ids {
        var n = 0
        func next() -> String {
            n += 1
            return "new\(n)"
        }
    }

    @Test func highlightingOneWordInsideAParagraphHighlightSplitsIt() {
        let ids = Ids()
        let fs = TEXT.jsIndexOf("fox")
        let out = cutRange([h("p", 0, TEXT.utf16.count)], 0, fs, fs + 3, ids.next)
        // The pieces left don't keep the spaces at their cut ends.
        #expect(out.map(\.text) == ["The quick brown", "jumps over the lazy dog"])
        #expect(out[0].id == "p")
        #expect(out[1].id != "p")
    }

    @Test func aNoteStaysWithOnePieceWhenItsHighlightIsSplit() {
        let ids = Ids()
        let fs = TEXT.jsIndexOf("fox")
        var whole = h("p", 0, TEXT.utf16.count)
        whole.note = "Aesop?"
        let out = cutRange([whole], 0, fs, fs + 3, ids.next)
        #expect(out.map(\.note) == ["Aesop?", nil])
    }

    @Test func trimsOverlappingEdgesDropsCoveredLeavesOthersAlone() {
        let ids = Ids()
        let list = [h("a", 0, 9), h("b", 10, 15), h("c", 16, 25), h("other-block", 0, 5, 1)]
        let out = cutRange(list, 0, 4, 20, ids.next)
        #expect(out.map { "\($0.id) \($0.s) \($0.e) \($0.text)" } == ["a 0 3 The", "c 20 25 jumps", "other-block 0 5 The q"])
    }
}

@Suite struct DragToHighlightTests {
    @Test func widensToWholeWordsInEitherDirection() {
        // From inside "quick" to inside "brown".
        #expect(dragRanges(P(0, 6), P(0, 11), textOf) == [R(0, 4, 15)])
        #expect(dragRanges(P(0, 11), P(0, 6), textOf) == [R(0, 4, 15)])
    }

    @Test func aTapSizedDragOnOneWordHighlightsThatWord() {
        #expect(dragRanges(P(0, 17), P(0, 17), textOf) == [R(0, 16, 19)])
    }

    @Test func spansParagraphsAndSkipsImages() {
        #expect(dragRanges(P(0, 17), P(2, 2), textOf) == [R(0, 16, 19), R(2, 0, 5)])
    }

    @Test func neverStartsOrEndsOnASpace() {
        #expect(dragRanges(P(0, 3), P(0, 3), textOf) == [])
        #expect(dragRanges(P(0, 3), P(0, 5), textOf) == [R(0, 4, 9)])
    }
}

@Suite struct SelectionWithHandlesTests {
    @Test func aLongPressSelectsTheWordUnderTheFinger() {
        let sel = selectBetween(P(0, 6), P(0, 6), textOf)!
        #expect(selectionText(sel, textOf) == "quick")
    }

    @Test func draggingAHandleAcrossParagraphsKeepsWholeWordsInOrder() {
        // The end handle dragged into the next paragraph...
        var sel = selectBetween(P(0, 4), P(2, 7), textOf)!
        #expect(selectionText(sel, textOf) == "quick brown fox\njumps over")
        // ...then the start handle dragged past it: the selection turns around.
        sel = selectBetween(sel.z, P(2, 20), textOf)!
        #expect(selectionText(sel, textOf) == "over the lazy dog")
        #expect(selectionRanges(sel, textOf) == [R(2, 6, 23)])
    }

    @Test func onlySpacesIsNoSelection() {
        #expect(selectBetween(P(0, 3), P(0, 3), textOf) == nil)
    }
}

@Suite struct CopyingASelectionTests {
    @Test func takesExactlyTheCharactersSelected() {
        // From inside "quick" to inside "brown" (the last character is included).
        #expect(exactText(TextSel(a: P(0, 6), z: P(0, 11)), textOf) == "ick br")
        #expect(selectionText(TextSel(a: P(0, 6), z: P(0, 11)), textOf) == "quick brown")
    }

    @Test func acrossParagraphsPastAPictureEitherWayRound() {
        #expect(exactText(TextSel(a: P(0, 16), z: P(2, 4)), textOf) == "fox\njumps")
        #expect(exactText(TextSel(a: P(2, 4), z: P(0, 16)), textOf) == "fox\njumps")
        // Up to the end of a paragraph (a selection ending at the start of the next).
        #expect(exactText(TextSel(a: P(0, 16), z: P(0, 9_007_199_254_740_991)), textOf) == "fox")
    }
}

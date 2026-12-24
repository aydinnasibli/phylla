import Testing
@testable import PhyllaCore

@Suite struct ListenTests {
    private let blocks: [Block] = [
        Block(k: .h, r: [Run("Chapter 1")], l: 1),
        Block(k: .p, r: [Run("Mr. Bennet sat down."), Run("12", Style.sup | Style.link, "n12"), Run(" He was “very” tired. ")]),
        Block(k: .img, s: "x"),
        Block(k: .p, r: [Run("* * *")]),
        Block(k: .p, r: [Run("The end")]),
    ]
    private var script: ListenScript { ListenScript(block: { $0 < blocks.count ? blocks[$0] : nil }, count: { blocks.count }) }

    @Test func saysSentencesWithoutNoteMarks() {
        var said: [String] = []
        var p = script.from(Position(b: 0, o: 0))
        while let piece = p {
            // A piece's place is its place in the book's own text.
            #expect(blocks[piece.b].text.jsSlice(piece.s, piece.e).utf16.count == piece.text.utf16.count)
            said.append(piece.text)
            p = script.after(piece)
        }
        #expect(said == ["Chapter 1", "Mr. Bennet sat down.", "He was “very” tired.", "The end"])
    }

    @Test func startsMidSentenceAndGoesBack() {
        let mid = script.from(Position(b: 1, o: 11))
        #expect(mid == SpokenPiece(b: 1, s: 11, e: 20, text: "sat down."))
        let last = script.from(Position(b: 2, o: 0))
        #expect(last?.text == "The end")
        #expect(script.before(last!)?.text == "He was “very” tired.")
        #expect(script.before(script.from(Position(b: 0, o: 0))!)?.text == "Chapter 1")
    }

    @Test func cutsLongSentences() {
        let long = String(repeating: "word, ", count: 300)
        let ranges = spokenRanges(long)
        #expect(ranges.count > 2)
        #expect(ranges.allSatisfy { $0.count <= 600 })
        #expect(ranges.last?.upperBound == long.utf16.count - 1)
    }
}

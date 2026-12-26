import Foundation
import Testing
@testable import PhyllaCore

private func book(_ id: String, _ percent: Double?, _ opened: Double = 0) -> BookEntry {
    var b = BookEntry(id: id, title: id, author: "", fileName: "", sourceName: "", size: 0, addedAt: 0, openedAt: opened, status: .ready, progress: 1)
    b.percent = percent
    return b
}

// Books on the shelves: their size, colour and which shelf they stand on.
@Suite struct Spines {
    @Test func longerBooksAreWiderWithinBounds() {
        #expect(spineWidth(1_000, "Alice") == 28)
        #expect(spineWidth(715_000, "Emma") == 50)
        #expect(spineWidth(9_000_000, "Moby-Dick") == 84)
        #expect(spineWidth(nil, "Emma") == 40)
        #expect(spineWidth(1_000, "The Hound of the Baskervilles") == 40)
    }

    @Test func aBookIsAlwaysAsTallAsLastTime() {
        // The same numbers as on the other phone.
        #expect(stableHash("Frankenstein") == 1_176_934_002)
        #expect(spineHeight("Frankenstein") == 161)
        for i in 0..<200 { #expect((134...168).contains(spineHeight("book\(i)"))) }
    }

    @Test func theCoversMainLivelyColourIsUsedAndTextReadsOnIt() {
        #expect(spineColor([]) == nil)
        #expect(spineColor(Array(repeating: 0x1B4F8F, count: 6) + Array(repeating: 0xFFFFFF, count: 9)) == 0x1B4F8F)
        for c in [0x808080, 0xE0703A, 0x5C8FD0, 0xFFFFFF, 0, 0x8A8A20] {
            let s = spineColor([c])!
            #expect(contrast(s, textOn(s)) >= 4.5)
        }
        #expect(textOn(0xF0AFC0) == INK)
        #expect(bandOn(0) == 0x333333)
        #expect(bandOn(0x646464) == 0x414141)
    }

    @Test func booksStandOnTheShelfTheyBelongTo() {
        var done = book("done", 0.4)
        done.finished = true
        let g = shelfGroups([book("new", nil), book("b", 0.2, 1), done, book("a", 0.1, 2)], .recent)
        #expect(g.reading.map(\.id) == ["a", "b"])
        #expect(g.unread.map(\.id) == ["new"])
        #expect(g.finished.map(\.id) == ["done"])
    }

    @Test func theReadersBarsAreCreamOrOliveAndTintedPagesKeepTheirs() {
        #expect(THEMES[.light]!.bars.chrome == "#FBF4E2")
        #expect(THEMES[.black]!.bars.chrome == "#1D1F16")
        #expect(THEMES[.sepia]!.bars == THEMES[.sepia]!)
        let mine = customTheme("#E6EEF7", "#000000")
        #expect(mine.bars.chrome == mine.chrome)
        #expect(mine.bars.accent == "#2F6B3F")
    }
}

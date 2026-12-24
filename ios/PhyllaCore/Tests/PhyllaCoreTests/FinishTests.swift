import Testing
@testable import PhyllaCore

private func toc(_ titles: String...) -> [TocEntry] { titles.enumerated().map { TocEntry(t: $1, l: 0, b: $0 * 100) } }

// Blocks are 100 characters each here.
private func at(_ b: Int) -> Int { b * 100 }

@Suite struct FinishTests {
    @Test func recognisesBackMatterTitles() {
        for t in [
            "Notes", "NOTES.", "Acknowledgments", "About the Author", "Also by Haruki Murakami", "Примечания", "Об авторе", "Qeydlər", "Yazar Hakkında",
            "A Preview of The Next Book",
        ] { #expect(isBackMatter(t), "\(t)") }
        for t in ["Chapter 12", "Epilogue", "The Notes of a Madman", "Глава 3", "Index Cards and Other Stories"] { #expect(!isBackMatter(t), "\(t)") }
    }

    @Test func turkishTitlesInCapitals() {
        for t in ["YAZAR HAKKINDA", "İçindekiler", "İÇİNDEKİLER", "DİZİN", "KAYNAKÇA", "TEŞEKKÜRLER", "Yazar hakkında"] { #expect(isBackMatter(t), "\(t)") }
        #expect(!isBackMatter("BİRİNCİ BÖLÜM"))
    }

    @Test func theStoryEndsWhereTheTrailingBackMatterStarts() {
        #expect(storyEnd(toc("One", "Two", "Three", "Acknowledgements", "Notes"), at, 50_000) == 300)
        // Back matter in the middle doesn't count; only what ends the book.
        #expect(storyEnd(toc("One", "Notes", "Two", "Three"), at, 40_000) == nil)
        // A book with no back matter ends on its last page.
        #expect(storyEnd(toc("One", "Two"), at, 20_000) == nil)
        // Too early in the book to be trusted.
        #expect(storyEnd(toc("Preface", "Notes"), at, 100_000) == nil)
    }

    @Test func notesSplitByChapterAndALongIndexStillEndTheStory() {
        let nested = [
            TocEntry(t: "One", l: 0, b: 0), TocEntry(t: "Two", l: 0, b: 100), TocEntry(t: "Notes", l: 0, b: 200), TocEntry(t: "Chapter 1", l: 1, b: 210),
            TocEntry(t: "Chapter 2", l: 1, b: 220), TocEntry(t: "Index", l: 0, b: 300),
        ]
        #expect(storyEnd(nested, at, 25_000) == 200)
        // The index has far more (tiny) blocks than the story, but fewer characters.
        #expect(storyEnd(toc("One", "Index"), { $0 == 0 ? 0 : 90_000 }, 100_000) == 100)
    }
}

// The story is blocks 0–899, the notes start at 900, the last page shows block 990.
private func step(runStart: Int? = 100, prev: Int = 880, now: Int = 890, turnedToLast: Bool = false, storyEnd: Int? = 900) -> Bool {
    finishesBook(Step(runStart: runStart, prev: prev, now: now, turnedToLast: turnedToLast, storyEnd: storyEnd))
}

@Suite struct FinishingMovesTests {
    @Test func turningFromTheStoryIntoTheNotesOrOntoTheLastPage() {
        #expect(step(prev: 895, now: 905))
        #expect(step(prev: 980, now: 990, turnedToLast: true))
        // Still in the story.
        #expect(!step(prev: 880, now: 890))
    }

    @Test func notByJumpingOrReadingNotesThatWereJumpedTo() {
        // The jump itself.
        #expect(!step(runStart: nil, prev: 300, now: 905))
        // Turning a page in the notes.
        #expect(!step(runStart: 905, prev: 905, now: 910))
        // ...to the end of them.
        #expect(!step(runStart: 905, prev: 980, now: 990, turnedToLast: true))
    }

    @Test func notByLayingPagesOutAgain() {
        #expect(!step(prev: 980, now: 990, turnedToLast: false))
        #expect(!step(prev: 905, now: 905))
    }

    @Test func booksWithoutBackMatterTheLastPage() {
        #expect(step(prev: 980, now: 990, turnedToLast: true, storyEnd: nil))
        #expect(!step(prev: 980, now: 985, storyEnd: nil))
    }
}

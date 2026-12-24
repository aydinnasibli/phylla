import Testing
@testable import PhyllaCore

@Suite struct NavigateTests {
    // Chapters start at blocks 0, 10, 20; a part heading shares block 10 with its first chapter.
    let toc = [TocEntry(t: "One", l: 0, b: 0), TocEntry(t: "Part II", l: 0, b: 10), TocEntry(t: "Two", l: 1, b: 10), TocEntry(t: "Three", l: 1, b: 20)]

    @Test func nextChapter() {
        #expect(chapterTarget(toc, Position(b: 3, o: 0), 1) == 10)
        #expect(chapterTarget(toc, Position(b: 10, o: 0), 1) == 20)
        #expect(chapterTarget(toc, Position(b: 25, o: 0), 1) == nil)
    }

    @Test func previousChapterThisOnesStartFirstThenTheOneBefore() {
        #expect(chapterTarget(toc, Position(b: 15, o: 0), -1) == 10)
        #expect(chapterTarget(toc, Position(b: 10, o: 0), -1) == 0)
        // Further into the chapter's first paragraph: back to its start, not the chapter before.
        #expect(chapterTarget(toc, Position(b: 10, o: 500), -1) == 10)
        #expect(chapterTarget(toc, Position(b: 0, o: 0), -1) == nil)
        #expect(chapterTarget([], Position(b: 5, o: 0), -1) == nil)
    }

    @Test func aPageNumberOrAPercentage() {
        // The middle of page 1.
        #expect(parseGoTo("1", 200) == 0.0025)
        #expect(parseGoTo(" 101 ", 200) == 0.5025)
        #expect(parseGoTo("45%", 200) == 0.45)
        #expect(parseGoTo("12,5%", 200) == 0.125)
        // No page numbers (scroll mode): a plain number is a percentage.
        #expect(parseGoTo("45", nil) == 0.45)
        for bad in ["", "abc", "0", "201", "2.5", "150%", "-3"] { #expect(parseGoTo(bad, 200) == nil, "\(bad)") }
    }
}

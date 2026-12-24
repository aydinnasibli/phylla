import Testing
@testable import PhyllaCore

@Suite struct AutoReadTests {
    @Test func aPageStaysAsLongAsReadingItTakes() {
        // 1500 characters at 250 wpm (1500 chars/min): one minute.
        #expect(pageDelay(1500, 250) == 60_000)
        // A short last page of a chapter turns sooner, but never in under 2 s.
        #expect(pageDelay(300, 250) == 12_000)
        #expect(pageDelay(5, 250) == 2000)
    }

    @Test func speedButtonsMoveAbout10PercentAndStayInRange() {
        #expect(stepWpm(200, 1) == 220)
        #expect(stepWpm(200, -1) == 180)
        #expect(stepWpm(MAX_WPM, 1) == MAX_WPM)
        #expect(stepWpm(MIN_WPM, -1) == MIN_WPM)
        // Small numbers still move.
        #expect(stepWpm(60, 1) == 70)
    }

    @Test func scrollsFasterForFasterReadingAndBiggerText() {
        let base = scrollSpeed(250, 350, 19, 28)
        #expect(abs(scrollSpeed(500, 350, 19, 28) - base * 2) < 0.005)
        #expect(scrollSpeed(250, 350, 19, 40) > base)
        // 1500 chars/min, ~37 chars per line at 28 pt lines: about 19 pt a second.
        #expect(base > 15)
        #expect(base < 25)
    }
}

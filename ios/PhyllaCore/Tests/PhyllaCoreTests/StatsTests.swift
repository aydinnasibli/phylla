import Foundation
import Testing
@testable import PhyllaCore

// Characters on a page.
private let PAGE = 1500.0
private let SEC = 1000.0
private let MIN = 60 * SEC

/// A tracker for a fresh book on a fake clock, assuming 1200 characters a minute.
@MainActor private final class Bench {
    let stats = StatsStore(storage: tempStorage())
    var clock = 1_000_000.0
    var n = 0

    func reader() -> (id: String, t: ReadingTracker) {
        n += 1
        let id = "book\(n)"
        let t = ReadingTracker(now: { [unowned self] in MainActor.assumeIsolated { self.clock } }, speed: { 1200 }) { [unowned self] ms, sMs, sChars in
            MainActor.assumeIsolated { self.stats.recordReading(id, ms, sMs, sChars) }
        }
        t.reset(0)
        return (id, t)
    }

    /// Read `pages` pages forward, `perPage` ms each.
    @discardableResult
    func read(_ t: ReadingTracker, _ from: Double, _ pages: Int, _ perPage: Double) -> Double {
        var c = from
        for _ in 0..<pages {
            clock += perPage
            c += PAGE
            t.turn(c)
        }
        return c
    }

    func time(_ id: String) -> Double { stats.bookTimeMs(id) }
    func speed(_ id: String? = nil) -> (cpm: Double, measured: Bool) { stats.readingSpeed(id) }
}

@MainActor @Suite struct ReadingTimeAndSpeed {
    @Test func normalReadingTimeAndSpeedAreWhatTheyWere() {
        let b = Bench()
        let (id, t) = b.reader()
        // 1500 chars in 75 s = 1200 chars/min
        b.read(t, 0, 4, 75 * SEC)
        t.stop()
        #expect(b.time(id) == 4 * 75 * SEC)
        #expect(b.speed(id).cpm.rounded() == 1200)
        #expect(b.speed(id).measured)
    }

    @Test func tappingQuicklyThroughPagesCountsForNothing() {
        let b = Bench()
        let (id, t) = b.reader()
        var c = b.read(t, 0, 4, 75 * SEC)
        // 30 pages flipped in 12 s
        c = b.read(t, c, 30, 400)
        b.read(t, c, 1, 75 * SEC)
        t.stop()
        #expect(b.time(id) == 5 * 75 * SEC)
        #expect(b.speed(id).cpm.rounded() == 1200)
    }

    @Test func aLongBreakOnAPageAddsCappedTimeAndIsLeftOutOfTheSpeed() {
        let b = Bench()
        let (id, t) = b.reader()
        let c = b.read(t, 0, 4, 75 * SEC)
        // The phone left on the table for an hour.
        b.read(t, c, 1, 60 * MIN)
        t.stop()
        // The page counts at most 3x its normal reading time (75 s -> 225 s).
        #expect(b.time(id) == 4 * 75 * SEC + 225 * SEC)
        #expect(b.speed(id).cpm.rounded() == 1200)
    }

    @Test func timeInOtherAppsDoesNotCountThePageOpenWhenLeavingDoes() {
        let b = Bench()
        let (id, t) = b.reader()
        let c = b.read(t, 0, 4, 75 * SEC)
        b.clock += 40 * SEC
        t.pause()
        b.clock += 30 * MIN
        t.resume()
        b.clock += 35 * SEC
        t.turn(c + PAGE)
        t.stop()
        #expect(b.time(id) == 4 * 75 * SEC + 40 * SEC + 35 * SEC)
    }

    @Test func goingBackToRereadCountsTimeButNotSpeedJumpsCountNothing() {
        let b = Bench()
        let (id, t) = b.reader()
        let c = b.read(t, 0, 4, 75 * SEC)
        b.clock += 20 * SEC
        t.turn(c - PAGE)
        t.reset(500_000)
        b.clock += 75 * SEC
        t.turn(500_000 + PAGE)
        t.stop()
        #expect(b.time(id) == 4 * 75 * SEC + 20 * SEC + 75 * SEC)
        #expect(b.speed(id).cpm.rounded() == 1200)
    }

    @Test func scrollModeAMinuteReadingTheScreenThenParagraphsPassingInABurst() {
        let b = Bench()
        let (id, t) = b.reader()
        var c = 0.0
        for _ in 0..<6 {
            b.clock += 60 * SEC
            for _ in 0..<4 {
                c += 300
                t.turn(c)
                b.clock += 150
            }
        }
        t.stop()
        // About six minutes of reading at 1200 characters a minute, not a break per screen.
        #expect(b.time(id) > 6 * 60 * SEC)
        #expect(jsRound(b.speed(id).cpm / 10) == jsRound((6 * 1200) / (6 * 60.6) * 6))
    }

    @Test func aPageReadPartlyBeforeSwitchingAppsAndFinishedAfterIsTimedAsOnePage() {
        let b = Bench()
        let (id, t) = b.reader()
        var c = b.read(t, 0, 3, 75 * SEC)
        b.clock += 40 * SEC
        t.pause()
        b.clock += 20 * MIN
        t.resume()
        b.clock += 35 * SEC
        c += PAGE
        t.turn(c)
        t.stop()
        #expect(b.time(id) == 4 * 75 * SEC)
        #expect(b.speed(id).cpm.rounded() == 1200)
    }

    @Test func under3MinutesOfRealReadingTheSpeedIsAnEstimate() {
        let b = Bench()
        let (id, t) = b.reader()
        b.read(t, 0, 1, 75 * SEC)
        t.stop()
        #expect(b.time(id) == 75 * SEC)
        #expect(!b.speed(id).measured)
    }

    @Test func aJumpKeepsTheTimeSpentOnThePageJumpedFrom() {
        let b = Bench()
        let (id, t) = b.reader()
        b.clock += 90 * SEC
        t.reset(50_000)
        t.stop()
        #expect(b.time(id) == 90 * SEC)
    }

    @Test func autoPageTurnCountsAsReadingTimeButNotAsTheReadersSpeed() {
        let b = Bench()
        let (first, ft) = b.reader()
        b.read(ft, 0, 4, 75 * SEC)
        ft.stop()
        let before = b.speed().cpm
        #expect(b.speed(first).measured)
        let (id, t) = b.reader()
        var c = 0.0
        for _ in 0..<20 {
            // 3000 chars a minute, the machine's pace
            b.clock += 30 * SEC
            c += PAGE
            t.autoTurn(c)
        }
        t.stop()
        #expect(b.time(id) == 20 * 30 * SEC)
        // This book has no speed of its own, and the overall speed is unchanged.
        #expect(b.speed(id).cpm == before)
    }

    @Test func statsAreSavedAndBackupsMergeTheLargerOfTheTwo() {
        let storage = tempStorage()
        let s = StatsStore(storage: storage)
        s.recordReading("a", 1000, 0, 0, now: Date(timeIntervalSince1970: 86400 * 3))
        s.flush()
        let again = StatsStore(storage: storage)
        #expect(again.bookTimeMs("a") == 1000)
        #expect(again.stats.days.values.reduce(0, +) == 1000)
        again.mergeDays(["2026-01-01": 50, dayKey(Date(timeIntervalSince1970: 86400 * 3)): 10])
        #expect(again.stats.days[dayKey(Date(timeIntervalSince1970: 86400 * 3))] == 1000)
        #expect(again.stats.days["2026-01-01"] == 50)
        again.mergeBookStats("a", BookStats(ms: 500))
        #expect(again.bookTimeMs("a") == 1000)
        again.mergeBookStats("a", BookStats(ms: 5000, sMs: 1, sChars: 2))
        #expect(again.bookTimeMs("a") == 5000)
    }
}

@Suite struct FormatMinutes {
    @Test func showsShortTimesHonestly() {
        #expect(formatMinutes(0.1) == "< 1 min")
        #expect(formatMinutes(1) == "1 min")
        #expect(formatMinutes(95) == "1 h 35 min")
    }
}

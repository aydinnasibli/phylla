import Foundation
import Testing
@testable import PhyllaCore

private var cal: Calendar { Calendar(identifier: .gregorian) }

private func at(_ y: Int, _ m: Int, _ d: Int) -> Date { cal.date(from: DateComponents(year: y, month: m, day: d, hour: 21))! }

private func book(_ id: String, finished: Bool? = nil, at t: Date? = nil) -> BookEntry {
    var b = BookEntry(id: id, title: id, author: "", fileName: id, sourceName: "source.epub", size: 1, addedAt: 0, openedAt: 0, status: .ready, progress: 1)
    b.finished = finished
    b.finishedAt = t.map { $0.timeIntervalSince1970 * 1000 }
    return b
}

@Suite struct HistoryTests {
    @Test func barsEndToday() {
        let days = ["2026-03-01": 5.0, "2026-02-27": 7.0, "2025-04-30": 3.0, "2025-03-31": 100.0]
        let week = historyBars(days, .week, today: at(2026, 3, 1))
        #expect(week.map(\.start) == ["2026-02-23", "2026-02-24", "2026-02-25", "2026-02-26", "2026-02-27", "2026-02-28", "2026-03-01"])
        #expect(week.map(\.ms) == [0, 0, 0, 0, 7, 0, 5])
        #expect(week.map(\.now) == [false, false, false, false, false, false, true])
        #expect(historyBars(days, .month, today: at(2026, 3, 1)).count == 30)
        // Twelve months: last March is out.
        let year = historyBars(days, .year, today: at(2026, 3, 31))
        #expect(year.first == HistoryBar(start: "2025-04-01", ms: 3, now: false))
        #expect(year.last == HistoryBar(start: "2026-03-01", ms: 5, now: true))
        #expect(year[10].ms == 7)
    }

    @Test func aYearInReview() {
        let stats = {
            var s = ReadingStats()
            s.days = ["2026-01-02": 10, "2026-01-05": 30, "2026-12-31": 20, "2025-12-31": 500, "2026-02-01": 0]
            s.books = ["a": BookStats(ms: 5), "b": BookStats(ms: 50), "old": BookStats(ms: 900)]
            return s
        }()
        let books = [
            book("b", finished: true, at: at(2026, 6, 1)), book("a", finished: true, at: at(2026, 2, 1)), book("old", finished: true, at: at(2025, 6, 1)),
            book("reopened", finished: false, at: at(2026, 6, 1)),
        ]
        func mark(_ note: String?, _ d: Date) -> Highlight {
            Highlight(id: "h", b: 0, s: 0, e: 1, color: .yellow, text: "x", note: note, createdAt: d.timeIntervalSince1970 * 1000)
        }
        let r = yearReview(2026, stats, books, [mark("yes", at(2026, 5, 5)), mark(" ", at(2026, 5, 6)), mark("no", at(2025, 5, 5))])
        #expect(r.ms == 60)
        #expect(r.months[0] == 40 && r.months[11] == 20)
        #expect(r.daysRead == 3)
        #expect(r.bestDay == "2026-01-05")
        #expect(r.finished == ["a", "b"])
        #expect(r.longest == "b")
        #expect(r.highlights == 2 && r.notes == 1)
        #expect(reviewYears(stats, books) == [2026, 2025])
    }

    @MainActor @Test func finishingABookKeepsWhen() {
        let lib = Library(storage: tempStorage())
        lib.load()
        lib.store.mutate { $0 = [book("a")] }
        lib.setFinished("a", true, now: 1000)
        #expect(lib.book("a")?.finished == true && lib.book("a")?.finishedAt == 1000)
        // Reaching the end again doesn't move it.
        lib.setFinished("a", true, now: 2000)
        #expect(lib.book("a")?.finishedAt == 1000)
        lib.setFinished("a", false, now: 3000)
        #expect(lib.book("a")?.finished == false && lib.book("a")?.finishedAt == nil)
    }
}

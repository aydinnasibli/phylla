import Foundation

// Looking back on reading: time per day or month, and a year in review. Only
// something to look back on: nothing here counts days missed.

public enum HistoryRange: String, Sendable, CaseIterable { case week, month, year }

/// A bar of the reading history: a day, or a month (`start` is its first day, "YYYY-MM-DD").
public struct HistoryBar: Sendable, Equatable {
    public var start: String
    public var ms: Double
    /// Today, or this month.
    public var now: Bool
}

private let gregorian = Calendar(identifier: .gregorian)

/// The last 7 days, the last 30 days, or the last 12 months, up to `today`.
public func historyBars(_ days: [String: Double], _ range: HistoryRange, today: Date = Date()) -> [HistoryBar] {
    // Noon: a day added or taken never lands on another date where the clocks change.
    let noon = gregorian.date(bySettingHour: 12, minute: 0, second: 0, of: today) ?? today
    if range == .year {
        var byMonth: [String: Double] = [:]
        for (d, ms) in days { byMonth[String(d.prefix(7)), default: 0] += ms }
        let first = gregorian.date(from: gregorian.dateComponents([.year, .month], from: noon)) ?? noon
        return (0..<12).map { i in
            let start = dayKey(gregorian.date(byAdding: .month, value: i - 11, to: first) ?? first, calendar: gregorian)
            return HistoryBar(start: start, ms: byMonth[String(start.prefix(7))] ?? 0, now: i == 11)
        }
    }
    let n = range == .week ? 7 : 30
    return (0..<n).map { i in
        let key = dayKey(gregorian.date(byAdding: .day, value: i - n + 1, to: noon) ?? noon, calendar: gregorian)
        return HistoryBar(start: key, ms: days[key] ?? 0, now: i == n - 1)
    }
}

public struct YearReview: Sendable, Equatable {
    public var year: Int
    public var ms = 0.0
    /// Reading time of each month, January first.
    public var months = [Double](repeating: 0, count: 12)
    public var daysRead = 0
    /// The day with the most reading ("YYYY-MM-DD").
    public var bestDay: String?
    public var bestDayMs = 0.0
    /// Books finished that year, in the order they were (their ids).
    public var finished: [String] = []
    /// Of those, the one with the most reading time.
    public var longest: String?
    public var highlights = 0
    public var notes = 0
}

private func yearOf(_ ms: Double, _ calendar: Calendar) -> Int { calendar.component(.year, from: Date(timeIntervalSince1970: ms / 1000)) }

/// Years with any reading or a finished book, latest first.
public func reviewYears(_ stats: ReadingStats, _ books: [BookEntry], calendar: Calendar = Calendar(identifier: .gregorian)) -> [Int] {
    let read = stats.days.filter { $0.value > 0 }.compactMap { Int($0.key.prefix(4)) }
    let done = books.filter(isFinished).compactMap(\.finishedAt).map { yearOf($0, calendar) }
    return Set(read + done).sorted(by: >)
}

public func yearReview(
    _ year: Int, _ stats: ReadingStats, _ books: [BookEntry], _ highlights: [Highlight], calendar: Calendar = Calendar(identifier: .gregorian)
) -> YearReview {
    var r = YearReview(year: year)
    let prefix = String(format: "%04d-", year)
    for (day, ms) in stats.days.sorted(by: { $0.key < $1.key }) where ms > 0 && day.hasPrefix(prefix) {
        guard let m = Int(day.dropFirst(5).prefix(2)), (1...12).contains(m) else { continue }
        r.ms += ms
        r.months[m - 1] += ms
        r.daysRead += 1
        if ms > r.bestDayMs {
            r.bestDay = day
            r.bestDayMs = ms
        }
    }
    let done = books.filter { b in isFinished(b) && b.finishedAt.map { yearOf($0, calendar) == year } == true }
        .sorted { ($0.finishedAt ?? 0) < ($1.finishedAt ?? 0) }
    r.finished = done.map(\.id)
    r.longest = done.filter { (stats.books[$0.id]?.ms ?? 0) > 0 }.max { (stats.books[$0.id]?.ms ?? 0) < (stats.books[$1.id]?.ms ?? 0) }?.id
    let marked = highlights.filter { $0.createdAt > 0 && yearOf($0.createdAt, calendar) == year }
    r.highlights = marked.count
    r.notes = marked.filter { !($0.note ?? "").jsTrimmed.isEmpty }.count
    return r
}

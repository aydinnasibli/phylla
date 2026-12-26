import PhyllaCore
import SwiftUI

// The person's own tab: how much they've read, the books they finished, and
// the way to a year in review and the settings.

struct YouView: View {
    @Environment(\.colorScheme) private var scheme
    @State private var range = HistoryRange.week
    private let model = AppModel.shared

    var body: some View {
        let c = AppColors.of(scheme)
        let _ = model.statsVersion
        let stats = model.library.stats.stats
        let bars = historyBars(stats.days, range)
        let rangeMs = bars.reduce(0) { $0 + $1.ms }
        let totalMs = stats.books.values.reduce(0) { $0 + $1.ms }
        let speed = model.library.stats.readingSpeed()
        let wpm = Int(jsRound(speed.cpm / CHARS_PER_WORD))
        VStack(spacing: 0) {
            ScreenHead(title: "You", plainEnd: true, c: c) {
                PlainButton(icon: "gearshape", label: "Settings", c: c) { Router.shared.pushOnce(.settings) }
            }
            ScrollView {
                VStack(alignment: .leading, spacing: 0) {
                    VStack(alignment: .leading, spacing: 0) {
                        Text(rangeMs > 0 ? "\(formatMinutes(rangeMs / 60_000)) \(span)" : "No reading \(span)")
                            .font(.app(38, .bold)).foregroundStyle(c.text).lineLimit(1).minimumScaleFactor(0.5)
                        Text("\(speed.measured ? "" : "About ")\(wpm) words a minute" + (totalMs > rangeMs ? ", \(formatMinutes(totalMs / 60_000)) read in all" : ""))
                            .font(.app(15)).foregroundStyle(c.secondary).padding(.top, 4)
                        Segments(options: [(.week, "7 days"), (.month, "30 days"), (.year, "12 months")], picked: $range, c: c)
                            .frame(maxWidth: COLUMN_WIDTH).padding(.top, 18).padding(.bottom, 20)
                    }
                    .padding(.horizontal, WALL)
                    BarsView(bars: bars.enumerated().map { i, b in Bar(label(i, b), b.ms, now: b.now) }, c: c, height: 118)
                    finished(stats, c)
                    if let y = reviewYears(stats, model.books).first {
                        Button { Router.shared.pushOnce(.year(y)) } label: {
                            HStack(spacing: 8) {
                                Text("\(String(y)) in review").font(.app(17, .semibold))
                                Image(systemName: "chevron.right").font(.system(size: 14, weight: .semibold))
                            }
                            .foregroundStyle(c.text).frame(minHeight: 48).contentShape(Rectangle())
                        }
                        .buttonStyle(CardPress())
                        .padding(.horizontal, WALL).padding(.top, 8)
                    }
                }
                .padding(.bottom, 32)
            }
        }
        .background(c.bg)
    }

    @ViewBuilder private func finished(_ stats: ReadingStats, _ c: AppColors) -> some View {
        let books = model.books
        let year = Calendar(identifier: .gregorian).component(.year, from: Date())
        let thisYear = yearReview(year, stats, books, []).finished.reversed().compactMap { id in books.first { $0.id == id } }
        // Early in a year, or with books finished before dates were kept: all of them.
        let done = thisYear.isEmpty ? books.filter(isFinished).sorted { ($0.finishedAt ?? 0) > ($1.finishedAt ?? 0) } : thisYear
        if !done.isEmpty {
            Button { Router.shared.pushOnce(.shelf(.finished)) } label: {
                ShelfTitle(title: thisYear.isEmpty ? "Finished" : "Finished in \(String(year))", note: plural(done.count, "book", "books"), c: c)
                    .padding(.horizontal, WALL).frame(minHeight: 44).contentShape(Rectangle())
            }
            .buttonStyle(CardPress())
            .padding(.top, 18)
            Shelf(c: c, height: COVER_SMALL * 1.5, spacing: 10) {
                ForEach(done) { b in
                    Button { Router.shared.pushOnce(.finished(b.id)) } label: { CoverView(book: b, width: COVER_SMALL) }
                        .buttonStyle(CardPress())
                        .accessibilityLabel("\(b.title), \(b.author)")
                }
            }
        }
    }

    private var span: String {
        switch range {
        case .week: "this week"
        case .month: "in 30 days"
        case .year: "in 12 months"
        }
    }

    /// Under a bar: the weekday, the month, or the date of every seventh day (today's is one of them).
    private func label(_ i: Int, _ b: HistoryBar) -> String {
        let d = dayDate(b.start)
        switch range {
        case .week: return b.now ? "Today" : dateText(d, "EEEEE")
        case .year: return dateText(d, "LLLLL")
        case .month: return i % 7 == 1 ? dateText(d, "dMMM") : ""
        }
    }
}

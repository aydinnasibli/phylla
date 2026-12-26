import PhyllaCore
import SwiftUI

// A year in review: time read, month by month, and the books finished.

struct YearView: View {
    @Environment(\.colorScheme) private var scheme
    @State var year: Int
    private let model = AppModel.shared

    var body: some View {
        let c = AppColors.of(scheme)
        let _ = model.statsVersion
        let stats = model.library.stats.stats
        let books = model.books
        let years = reviewYears(stats, books)
        let r = yearReview(year, stats, books, books.flatMap { model.annotations($0.id).highlights })
        let done = r.finished.compactMap { id in books.first { $0.id == id } }
        ScrollView {
            VStack(alignment: .leading, spacing: 0) {
                if years.count > 1 {
                    ScrollView(.horizontal, showsIndicators: false) {
                        HStack(spacing: 8) {
                            ForEach(years, id: \.self) { y in
                                Chip(label: String(y), on: y == year, c: c) { year = y }
                            }
                        }
                    }
                    .padding(.bottom, 12)
                }
                Text(r.ms > 0 ? yearTime(r.ms) : "No reading time yet").font(.app(38, .bold)).foregroundStyle(c.text).minimumScaleFactor(0.6)
                if r.ms > 0 {
                    Text("of reading on \(plural(r.daysRead, "day", "days"))").font(.app(17)).foregroundStyle(c.secondary)
                    BarsView(bars: r.months.enumerated().map { i, ms in Bar(monthLetter(i), ms) }, c: c).padding(.horizontal, -WALL).padding(.top, 26)
                }
                TileGrid(
                    tiles: [
                        ("Books finished", "\(done.count)"), ("Highlights", "\(r.highlights)"), ("Notes", "\(r.notes)"),
                    ], c: c
                )
                .padding(.top, 26)
                if let day = r.bestDay {
                    line("Your longest day", "\(dateText(dayDate(day), "dMMMM")), \(formatMinutes(r.bestDayMs / 60_000))", c).padding(.top, 10)
                }
                if let b = done.first(where: { $0.id == r.longest }) {
                    line("Most time spent on", "\(b.title), \(formatMinutes((stats.books[b.id]?.ms ?? 0) / 60_000))", c).padding(.top, 10)
                }
                if !done.isEmpty {
                    SmallHeading(text: "Finished", c: c)
                    LazyVGrid(columns: [GridItem(.adaptive(minimum: 84), spacing: 14, alignment: .top)], alignment: .leading, spacing: 16) {
                        ForEach(done) { b in
                            Button { Router.shared.pushOnce(.finished(b.id)) } label: {
                                VStack(alignment: .leading, spacing: 6) {
                                    CoverView(book: b, width: 84)
                                    Text(b.title).font(.app(13)).foregroundStyle(c.text).lineLimit(2).multilineTextAlignment(.leading)
                                }
                                .frame(width: 84)
                            }
                            .buttonStyle(CardPress())
                            .accessibilityLabel(b.title)
                        }
                    }
                }
                if r.ms > 0 {
                    WideButton(label: "Share my \(String(year))", c: c) {
                        CardImages.share(CardImages.year(r, titles: done.map(\.title), .blue), "My \(year) in books.png")
                    }
                    .padding(.top, 30)
                }
            }
            .padding(.horizontal, WALL).padding(.top, 12).padding(.bottom, 40)
            .readableColumn()
        }
        .background(c.bg)
        .navigationTitle("\(String(year)) in review")
        .navigationBarTitleDisplayMode(.inline)
    }

    private func monthLetter(_ i: Int) -> String { dateText(dayDate(String(format: "2026-%02d-01", i + 1)), "LLLLL") }

    private func line(_ label: String, _ value: String, _ c: AppColors) -> some View {
        VStack(alignment: .leading, spacing: 4) {
            Text(label).font(.app(13)).foregroundStyle(c.secondary)
            Text(value).font(.app(17, .semibold)).foregroundStyle(c.text)
        }
        .frame(maxWidth: .infinity, alignment: .leading)
        .padding(14)
        .background(c.card, in: RoundedRectangle(cornerRadius: 16))
        .accessibilityElement(children: .combine)
    }
}

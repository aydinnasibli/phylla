import PhyllaCore
import SwiftUI
import UniformTypeIdentifiers

// The person's own tab: how much they've read, the way to a year in review,
// their account, backups and the crash log.

struct YouView: View {
    @Environment(\.colorScheme) private var scheme
    @State private var range = HistoryRange.week
    @State private var restoring = false
    private let model = AppModel.shared
    private let friends = Friends.shared

    var body: some View {
        let c = AppColors.of(scheme)
        let _ = model.statsVersion
        let stats = model.library.stats.stats
        let bars = historyBars(stats.days, range)
        let rangeMs = bars.reduce(0) { $0 + $1.ms }
        let today = historyBars(stats.days, .week).last?.ms ?? 0
        let speed = model.library.stats.readingSpeed()
        let wpm = Int(jsRound(speed.cpm / CHARS_PER_WORD))
        VStack(spacing: 0) {
            ScreenHead(title: "You", c: c) {}
            ScrollView {
                VStack(alignment: .leading, spacing: 0) {
                    VStack(alignment: .leading, spacing: 0) {
                        VStack(alignment: .leading, spacing: 6) {
                            Text(rangeMs > 0 ? "\(formatMinutes(rangeMs / 60_000)) \(span)" : "No reading \(span)")
                                .font(.app(38, .bold)).foregroundStyle(c.text).lineLimit(2).minimumScaleFactor(0.7)
                            Text("\(today > 0 ? formatMinutes(today / 60_000) : "Nothing") today, \(speed.measured ? "" : "about ")\(wpm) words a minute")
                                .font(.app(17)).foregroundStyle(c.secondary)
                        }
                        .padding(.horizontal, WALL).padding(.bottom, 14)
                        HStack(spacing: 8) {
                            Chip(label: "7 days", on: range == .week, c: c) { range = .week }
                            Chip(label: "30 days", on: range == .month, c: c) { range = .month }
                            Chip(label: "12 months", on: range == .year, c: c) { range = .year }
                        }
                        .padding(.horizontal, WALL).padding(.bottom, 18)
                        BarsView(bars: bars.enumerated().map { i, b in (label(i, b), b.ms) }, c: c)
                    }
                    .padding(.bottom, 14)
                    .background(c.bg)
                    rows(stats, c)
                }
            }
            .background { VStack(spacing: 0) { c.bg; c.card } }
        }
        .background(c.bg)
        .fileImporter(isPresented: $restoring, allowedContentTypes: [.json, .item]) { result in
            if case .success(let url) = result { Task { await LibraryActions.restore(from: url) } }
        }
    }

    private var span: String {
        switch range {
        case .week: "this week"
        case .month: "in 30 days"
        case .year: "in 12 months"
        }
    }

    private func rows(_ stats: ReadingStats, _ c: AppColors) -> some View {
        let books = model.books
        let totalMs = stats.books.values.reduce(0) { $0 + $1.ms }
        return VStack(spacing: 0) {
            Button { Router.shared.pushOnce(.shelf(.finished)) } label: {
                RuleRow(icon: "book", label: "Books finished", value: "\(books.filter(isFinished).count) of \(books.count)", more: true, c: c)
            }
            if totalMs > 0 {
                Rule(c: c)
                RuleRow(icon: "clock", label: "All time", value: formatMinutes(totalMs / 60_000), c: c)
            }
            if let y = reviewYears(stats, books).first {
                Rule(c: c)
                Button { Router.shared.pushOnce(.year(y)) } label: { RuleRow(icon: "bookmark", label: "\(String(y)) in review", more: true, c: c) }
            }
            if friends.on {
                if let me = friends.home?.me {
                    Rule(c: c)
                    Toggle(isOn: Binding(get: { me.sharing }, set: { friends.setProfile(me.name, sharing: $0) })) {
                        RuleRow(icon: "person.2", label: "Share my shelf", c: c)
                    }
                    .tint(c.switchOn)
                }
            }
            Rule(c: c)
            Menu {
                Button { Task { await LibraryActions.backUp() } } label: { Label("Back up highlights & notes", systemImage: "square.and.arrow.up") }
                Button { restoring = true } label: { Label("Restore a backup…", systemImage: "arrow.uturn.backward") }
            } label: {
                RuleRow(icon: "folder", label: "Back up and restore", more: true, c: c)
            }
            if friends.on {
                Rule(c: c)
                if let home = friends.home, let me = home.me {
                    AccountMenu(home: home, me: me) { RuleRow(icon: "person", label: "Account", value: me.name, more: true, c: c) }
                } else {
                    Button { Router.shared.tab = .friends } label: { RuleRow(icon: "person", label: "Account", value: "Sign in", more: true, c: c) }
                }
            }
            if !model.crashes.isEmpty {
                Rule(c: c)
                Button { CrashDialogs.showLog() } label: { RuleRow(icon: "ladybug", label: "Crash log", value: "\(model.crashes.count)", more: true, c: c) }
            }
            Text(
                "Time counts while a book is open in front of you: breaks, other apps and flipping quickly through pages don’t count. Your speed comes from pages read at a normal pace, and makes the “time left” estimates fit you."
            )
            .font(.app(14)).lineSpacing(3).foregroundStyle(c.secondary)
            .frame(maxWidth: .infinity, alignment: .leading)
            .padding(.top, 18)
            Text(Self.version)
                .font(.app(13)).foregroundStyle(c.secondary)
                .frame(maxWidth: .infinity, alignment: .leading)
                .padding(.top, 18)
        }
        .buttonStyle(CardPress())
        .readableColumn()
        .padding(.horizontal, WALL).padding(.top, 10).padding(.bottom, 32)
        .background(c.card)
    }

    /// With the build's date: iPhone builds are installed from Xcode and all carry the same number.
    private static let version: String = {
        let number = Bundle.main.object(forInfoDictionaryKey: "CFBundleShortVersionString") as? String ?? ""
        let built = Bundle.main.executableURL.flatMap { try? $0.resourceValues(forKeys: [.contentModificationDateKey]).contentModificationDate }
        return "Version \(number)" + (built.map { ", \(dateText($0, "dMMMMyyyy"))" } ?? "")
    }()

    /// Under a bar: the weekday, the month, or the date of every seventh day.
    private func label(_ i: Int, _ b: HistoryBar) -> String {
        let d = dayDate(b.start)
        switch range {
        case .week: return dateText(d, "EEEEE")
        case .year: return dateText(d, "LLLLL")
        case .month: return i % 7 == 1 ? dateText(d, "dMMM") : ""
        }
    }
}

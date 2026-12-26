import PhyllaCore
import SwiftUI

// Reading time drawn: days or months as books on a shelf, and numbers in tiles.

/// "YYYY-MM-DD" as that day's noon, to be written out.
func dayDate(_ key: String) -> Date {
    let p = key.split(separator: "-").compactMap { Int($0) }
    guard p.count == 3 else { return Date() }
    return Calendar(identifier: .gregorian).date(from: DateComponents(year: p[0], month: p[1], day: p[2], hour: 12)) ?? Date()
}

func dateText(_ d: Date, _ template: String) -> String {
    let f = DateFormatter()
    f.setLocalizedDateFormatFromTemplate(template)
    return f.string(from: d)
}

/// A day's or month's reading. `label` goes under the board (empty: none). `now`: today, or this month.
struct Bar {
    let label: String
    let ms: Double
    let now: Bool

    init(_ label: String, _ ms: Double, now: Bool = false) {
        self.label = label
        self.ms = ms
        self.now = now
    }
}

/// Every day's (or month's) reading as a book on a shelf: the taller, the longer.
struct BarsView: View {
    let bars: [Bar]
    let c: AppColors
    var height: CGFloat = 154
    private static let COLORS = [0xF2C4A8, 0x3F6B43, 0xB4502E, 0xEBC35A, 0x2C7468, 0x3A5A78, 0xE08A4A]

    var body: some View {
        let most = max(bars.map(\.ms).max() ?? 0, 1)
        let many = bars.count > 12
        VStack(spacing: 0) {
            HStack(alignment: .bottom, spacing: many ? 2 : bars.count > 7 ? 5 : 12) {
                ForEach(Array(bars.enumerated()), id: \.offset) { i, b in
                    let color = Self.COLORS[i % Self.COLORS.count]
                    let tall = max(bars.count > 7 ? 6 : 28, height * b.ms / most)
                    Group {
                        if b.ms > 0 {
                            RoundedRectangle(cornerRadius: many ? 1.5 : 3).fill(Color(rgb: UInt32(color))).bookEdge(many ? 1.5 : 3)
                                .overlay(alignment: .top) {
                                    if bars.count <= 7 {
                                        Text(minutes(b.ms)).font(.app(15, .bold)).foregroundStyle(Color(rgb: UInt32(textOn(color))))
                                            .lineLimit(1).minimumScaleFactor(0.6).padding(.horizontal, 2).padding(.top, 6)
                                    }
                                }
                                .frame(height: tall)
                        } else {
                            Color.clear.frame(height: 1)
                        }
                    }
                    .frame(maxWidth: .infinity)
                }
            }
            .frame(height: height, alignment: .bottom)
            .padding(.horizontal, WALL)
            Board(c: c)
            HStack(spacing: many ? 2 : bars.count > 7 ? 5 : 12) {
                ForEach(Array(bars.enumerated()), id: \.offset) { _, b in
                    Text(b.label.isEmpty ? " " : b.label).font(.app(15, b.now ? .bold : .medium)).foregroundStyle(b.now ? c.text : c.secondary).lineLimit(1).fixedSize()
                        .frame(width: 0).frame(maxWidth: .infinity)
                }
            }
            .padding(.horizontal, WALL).padding(.top, 8)
        }
        // The total is written above.
        .accessibilityHidden(true)
    }

    /// Minutes, or hours once there are many: "48", "2.5 h".
    private func minutes(_ ms: Double) -> String {
        let m = ms / 60_000
        return m < 100 ? "\(max(1, Int(jsRound(m))))" : "\(fixed1(m / 60)) h"
    }
}

struct StatTile: View {
    let label: String
    let value: String
    let c: AppColors

    var body: some View {
        VStack(alignment: .leading, spacing: 4) {
            Text(value).font(.app(22, .bold)).foregroundStyle(c.text).lineLimit(1).minimumScaleFactor(0.6)
            Text(label).font(.app(13)).foregroundStyle(c.secondary)
        }
        .frame(maxWidth: .infinity, minHeight: 64, alignment: .topLeading)
        .padding(14)
        .background(c.card, in: RoundedRectangle(cornerRadius: 16))
        .accessibilityElement(children: .combine)
    }
}

struct TileGrid: View {
    let tiles: [(String, String)]
    let c: AppColors

    var body: some View {
        LazyVGrid(columns: Array(repeating: GridItem(.flexible(), spacing: 10), count: 3), spacing: 10) {
            ForEach(tiles, id: \.0) { StatTile(label: $0.0, value: $0.1, c: c) }
        }
    }
}

struct SmallHeading: View {
    let text: String
    let c: AppColors

    var body: some View {
        Text(text).font(.app(20, .bold)).foregroundStyle(c.text)
            .padding(.top, 26).padding(.bottom, 10)
            .accessibilityAddTraits(.isHeader)
    }
}

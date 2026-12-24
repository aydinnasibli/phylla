import PhyllaCore
import SwiftUI
import WidgetKit

// The book being read, on the home and lock screens: its cover, how far it
// is, and a tap to go on reading.

private struct Entry: TimelineEntry {
    let date = Date()
    let book: WidgetSnapshot?
    let cover: UIImage?

    static func now() -> Entry {
        guard let folder = WidgetSnapshot.folder, let b = WidgetSnapshot.read(folder) else { return Entry(book: nil, cover: nil) }
        return Entry(book: b, cover: b.cover.flatMap { UIImage(contentsOfFile: folder.appendingPathComponent($0).path) })
    }
}

private struct Provider: TimelineProvider {
    func placeholder(in context: Context) -> Entry { sample }

    func getSnapshot(in context: Context, completion: @escaping (Entry) -> Void) {
        let now = Entry.now()
        completion(context.isPreview && now.book == nil ? sample : now)
    }

    /// The app asks for a new one when something changes.
    func getTimeline(in context: Context, completion: @escaping (Timeline<Entry>) -> Void) { completion(Timeline(entries: [.now()], policy: .never)) }

    private var sample: Entry {
        Entry(book: WidgetSnapshot(id: "", title: "Pride and Prejudice", author: "Jane Austen", percent: 0.42, color: 0x5E8A5A), cover: nil)
    }
}

private struct Palette {
    let bg: Color
    let text: Color
    let secondary: Color
    let accent: Color
    let chip: Color

    init(_ dark: Bool) {
        bg = dark ? Self.rgb(0x0B1629) : Self.rgb(0xFFFFFF)
        text = dark ? Self.rgb(0xEAF2FB) : Self.rgb(0x14233D)
        secondary = dark ? Self.rgb(0xB0C4DE) : Self.rgb(0x565B6B)
        accent = dark ? Self.rgb(0xFFD24A) : Self.rgb(0xC4371F)
        chip = dark ? Self.rgb(0x26395A) : Self.rgb(0xE8E5DE)
    }

    static func rgb(_ v: UInt32) -> Color { Color(red: Double(v >> 16 & 0xFF) / 255, green: Double(v >> 8 & 0xFF) / 255, blue: Double(v & 0xFF) / 255) }
}

private struct WidgetView: View {
    let entry: Entry
    @Environment(\.widgetFamily) private var family
    @Environment(\.colorScheme) private var scheme

    var body: some View {
        let p = Palette(scheme == .dark)
        Group {
            switch family {
            case .accessoryCircular: circle
            case .accessoryRectangular: strip
            default: home(p)
            }
        }
        .containerBackground(for: .widget) { p.bg }
        .widgetURL(entry.book?.url)
    }

    private var circle: some View {
        Gauge(value: entry.book?.percent ?? 0) {
            Image(systemName: "book")
        } currentValueLabel: {
            Text(entry.book.map { "\(Int(($0.percent * 100).rounded()))%" } ?? "—")
        }
        .gaugeStyle(.accessoryCircularCapacity)
    }

    private var strip: some View {
        VStack(alignment: .leading, spacing: 2) {
            if let b = entry.book {
                Text(b.title).font(.headline).lineLimit(1).privacySensitive()
                Text("\(Int((b.percent * 100).rounded()))% read").font(.caption)
                ProgressView(value: b.percent)
            } else {
                Text("Phylla").font(.headline)
                Text("Pick a book to read").font(.caption)
            }
        }
        .frame(maxWidth: .infinity, alignment: .leading)
    }

    @ViewBuilder private func home(_ p: Palette) -> some View {
        if let b = entry.book {
            let small = family == .systemSmall
            if small {
                VStack(alignment: .leading, spacing: 8) {
                    cover(b, 52)
                    Spacer(minLength: 0)
                    Text(b.title).font(.system(size: 14, weight: .semibold)).foregroundStyle(p.text).lineLimit(1)
                    progress(b, p)
                }
                .frame(maxWidth: .infinity, alignment: .leading)
            } else {
                HStack(spacing: 16) {
                    cover(b, 82)
                    VStack(alignment: .leading, spacing: 4) {
                        Text("Continue reading").font(.system(size: 12, weight: .semibold)).foregroundStyle(p.secondary)
                        Text(b.title).font(.system(size: 17, weight: .bold)).foregroundStyle(p.text).lineLimit(2)
                        if !b.author.isEmpty { Text(b.author).font(.system(size: 13)).foregroundStyle(p.secondary).lineLimit(1) }
                        Spacer(minLength: 0)
                        progress(b, p)
                    }
                    .frame(maxWidth: .infinity, alignment: .leading)
                }
            }
        } else {
            VStack(spacing: 8) {
                Image(systemName: "book").font(.system(size: 28)).foregroundStyle(p.accent)
                Text("Pick a book to read").font(.system(size: 14, weight: .semibold)).foregroundStyle(p.text).multilineTextAlignment(.center)
            }
            .frame(maxWidth: .infinity, maxHeight: .infinity)
        }
    }

    private func progress(_ b: WidgetSnapshot, _ p: Palette) -> some View {
        HStack(spacing: 8) {
            GeometryReader { g in
                ZStack(alignment: .leading) {
                    Capsule().fill(p.chip)
                    Capsule().fill(p.accent).frame(width: g.size.width * b.percent)
                }
            }
            .frame(height: 4)
            Text("\(Int((b.percent * 100).rounded()))%").font(.system(size: 12, weight: .semibold)).foregroundStyle(p.secondary)
        }
    }

    private func cover(_ b: WidgetSnapshot, _ width: CGFloat) -> some View {
        ZStack(alignment: .topLeading) {
            Palette.rgb(b.color)
            if let img = entry.cover {
                Image(uiImage: img).resizable().scaledToFill().frame(width: width, height: width * 1.5)
            } else {
                Text(b.title).font(.system(size: width / 7, weight: .bold)).foregroundStyle(.white).lineLimit(5).padding(width / 10)
            }
        }
        .frame(width: width, height: width * 1.5)
        .clipShape(RoundedRectangle(cornerRadius: 5))
        .accessibilityHidden(true)
    }
}

@main
struct PhyllaWidget: Widget {
    var body: some WidgetConfiguration {
        StaticConfiguration(kind: "CurrentBook", provider: Provider()) { WidgetView(entry: $0) }
            .configurationDisplayName("Continue reading")
            .description("The book you’re reading and how far you are.")
            .supportedFamilies([.systemSmall, .systemMedium, .accessoryCircular, .accessoryRectangular])
    }
}

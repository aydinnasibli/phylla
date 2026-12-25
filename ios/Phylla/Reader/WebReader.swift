import PhyllaCore
import SwiftUI
import UIKit

// The reader: the book drawn as HTML in a web view (page or scroll mode), with
// the page header and footer drawn natively around it, the time and battery
// (the phone's status bar is hidden while reading), and the reading area the
// book is laid out for.

/// Height of scroll mode's strip with the place read (above the bottom inset).
let SCROLL_BADGE = 26.0
/// The strip fades in above, so a line going under it isn't cut off sharply.
private let FADE: [Double] = [0.25, 0.5, 0.75]
private let FADE_STEP = 4.0
/// Laid out for another width (the phone turned): the page is covered until it's drawn for this one, or this long at most.
private let COVER_MS = 10_000.0
/// How long a change in the window's height or the insets must hold before the book is laid out for it.
private let SETTLE_MS = 300.0
/// After the status bar goes, the insets may take a moment to follow: what they are in between isn't taken until this long after.
private let BARS_GONE_MS = 1000.0
/// At or below this the battery's fill turns red, as on the phone's own.
private let BATTERY_LOW = 0.2

// MARK: - the reading area

/// The size and safe-area insets the book is laid out for. The status bar is hidden as the reader opens
/// and shown with the menu, which can change the insets; laying the book out again for that would move
/// the text and change the page numbers. So a change of width (rotation, split view) is taken at once, any
/// other only once it has held for a moment with the bars hidden. `settled`: the area has held since the
/// reader opened. `steady`: nothing is still settling.
@Observable final class ReadingArea {
    private(set) var area: Area
    private(set) var settled = false
    private(set) var turning = false
    @ObservationIgnored private var latest: Area
    @ObservationIgnored private var barsGone = Date.distantPast
    @ObservationIgnored private var barsWere: Bool?
    @ObservationIgnored private var timer: Cancellable?
    @ObservationIgnored private var barsShown = false

    init(_ now: Area) {
        area = now
        latest = now
    }

    private var changed: Bool {
        latest.width == area.width
            && (latest.height != area.height || latest.top != area.top || latest.bottom != area.bottom || latest.left != area.left
                || latest.right != area.right)
    }

    var steady: Bool { settled && !turning && !(changed && !barsShown) }

    func feed(_ now: Area, barsShown: Bool) {
        latest = now
        self.barsShown = barsShown
        if now.width != area.width {
            area = now
            turning = true
        }
        if barsWere == true && !barsShown { barsGone = Date() }
        barsWere = barsShown
        timer?.cancel()
        if barsShown || (settled && !changed && !turning) { return }
        let wait = max(SETTLE_MS, barsGone.timeIntervalSinceNow * 1000 + BARS_GONE_MS)
        timer = after(wait) { [weak self] in
            guard let self else { return }
            if self.area != self.latest { self.area = self.latest }
            self.settled = true
            self.turning = false
        }
    }

    func close() { timer?.cancel() }
}

/// The window's safe-area insets as UIKit has them (the keyboard of a sheet is never one).
struct SafeAreaProbe: UIViewRepresentable {
    let onChange: (UIEdgeInsets) -> Void

    final class Probe: UIView {
        var onChange: ((UIEdgeInsets) -> Void)?
        override func safeAreaInsetsDidChange() {
            super.safeAreaInsetsDidChange()
            onChange?(safeAreaInsets)
        }
        override func didMoveToWindow() {
            super.didMoveToWindow()
            if window != nil { onChange?(safeAreaInsets) }
        }
    }

    func makeUIView(context: Context) -> Probe {
        let v = Probe()
        v.isUserInteractionEnabled = false
        v.backgroundColor = .clear
        v.onChange = onChange
        return v
    }

    func updateUIView(_ v: Probe, context: Context) { v.onChange = onChange }
}

// MARK: - time and battery

/// The time now, and the battery level (0..1, or nil when unknown), read every minute.
struct StatusClock<Content: View>: View {
    @ViewBuilder let content: (_ time: String, _ battery: Double?) -> Content

    var body: some View {
        TimelineView(.everyMinute) { ctx in
            let level = Double(UIDevice.current.batteryLevel)
            content(ctx.date.formatted(date: .omitted, time: .shortened), level >= 0 ? level : nil)
        }
        .onAppear { UIDevice.current.isBatteryMonitoringEnabled = true }
    }
}

/// A battery drawn filled to its level (so its percentage isn't taken for the reading progress), red when low.
struct BatteryGlyph: View {
    let level: Double
    let color: Color
    var height: CGFloat = 11

    var body: some View {
        let fill = min(1, max(0, level))
        HStack(spacing: 1) {
            ZStack(alignment: .leading) {
                RoundedRectangle(cornerRadius: height * 0.25).stroke(color.opacity(0.9), lineWidth: 1)
                GeometryReader { g in
                    RoundedRectangle(cornerRadius: height * 0.12).fill(fill <= BATTERY_LOW ? Color(rgb: 0xE5484D) : color)
                        .frame(width: g.size.width * fill)
                }
                .padding(2)
            }
            .frame(width: height * 2, height: height)
            UnevenRoundedRectangle(bottomTrailingRadius: 1, topTrailingRadius: 1).fill(color).frame(width: 1.5, height: height * 0.4)
        }
    }
}

struct BatteryView: View {
    let level: Double?
    let color: Color
    let size: CGFloat
    var suffix = ""
    var glyphHeight: CGFloat = 11

    var body: some View {
        if let level {
            let t = "\(Int(jsRound(level * 100)))%"
            HStack(spacing: 4) {
                BatteryGlyph(level: level, color: color, height: glyphHeight)
                Text(t + suffix).font(.system(size: size)).foregroundStyle(color).lineLimit(1)
            }
            .accessibilityElement(children: .ignore)
            .accessibilityLabel("Battery \(t)")
        }
    }
}

/// `x` with one decimal, as JavaScript's toFixed(1) writes it.
func fixed1(_ x: Double) -> String { String(format: "%.1f", jsRound(x * 10) / 10) }

// MARK: - the page

/// Header and footer text grows with the phone's text size only so far.
private func metaSize() -> CGFloat { min(12 * META_SCALE, UIFontMetrics.default.scaledValue(for: 12)) }

private func isWide(_ w: Double, _ h: Double) -> Bool { w > h }

/// The page, with its header and footer, laid out for `props.area`; `now`: the window as it is.
struct WebReader: View {
    let ctl: PageController
    let props: PageProps
    let now: Area
    let book: BookData
    let bookDir: URL
    let title: String
    let bookmarked: Bool
    let footerRight: String
    /// A tap while the page is hidden for a redraw (after a change in the Display panel, a turn of
    /// the phone): the menu still opens, instead of the tap going nowhere.
    var onCoveredTap: () -> Void = {}
    @State private var gaveUp: String?

    var body: some View {
        let s = props.settings
        let t = ThemeColors(props.theme)
        let area = props.area
        let page = s.mode == .page
        let frame = frameOf(props)
        let geometry = "\(s.mode.rawValue)|\(frame.width)"
        let turningOver = isWide(now.width, now.height) != isWide(area.width, area.height)
        let waitingFor = ctl.drawnFor != geometry || turningOver ? "\(geometry)|\(turningOver)" : nil
        let covered = waitingFor != nil && gaveUp != waitingFor
        let shownAt = ctl.shownAt
        let info = ctl.pageInfo
        let chapter = book.chapterAt(shownAt.b)?.t
        let pct = fixed1(book.fraction(shownAt) * 100)
        let pageText = info.map { "\($0.last > $0.page ? "\($0.page)–\($0.last)" : "\($0.page)") of \($0.approx ? "~" : "")\($0.total) · " } ?? ""
        let preparing = "preparing \(Int(jsRound(book.progress * 100)))%"
        let waitingForPlace = !book.complete && props.start.b >= book.totalBlocks
        let below = !page && props.marking ? toolBar(area.top, .scroll).height : 0
        let size = metaSize()
        let webTop = page ? area.top + HEADER : below
        let webHeight = page ? frame.height : max(0, now.height - below)

        ZStack(alignment: .topLeading) {
            t.bg
            if page {
                PageHeader(
                    left: frame.left, right: frame.right, settings: s, size: size, title: chapter ?? title, t: t
                )
                .frame(width: now.width, height: HEADER)
                .offset(y: area.top)
            }
            ZStack {
                if ctl.broken == nil {
                    PageWebHost(
                        ctl: ctl, assetsDir: AppModel.shared.assetsDir, bookDir: bookDir, background: UIColor(hex: props.theme.bg), paged: page
                    )
                    .id(ctl.webKey)
                }
                if let broken = ctl.broken {
                    overlay(t) {
                        Text(broken).font(.system(size: 16)).foregroundStyle(t.text).multilineTextAlignment(.center)
                        Button { ctl.tryAgain() } label: {
                            Text("Try again").font(.system(size: 16, weight: .semibold)).foregroundStyle(t.accentText)
                                .padding(.horizontal, 20).padding(.vertical, 12)
                                .background(t.accent, in: RoundedRectangle(cornerRadius: 10))
                        }
                        .padding(.top, 16)
                    }
                } else if waitingForPlace {
                    overlay(t) {
                        Text("Preparing the book up to where you left off… \(Int(jsRound(book.progress * 100)))%")
                            .foregroundStyle(t.muted).multilineTextAlignment(.center)
                    }
                }
            }
            .frame(width: now.width, height: webHeight)
            .offset(y: webTop)
            if page {
                HStack(spacing: 12) {
                    Text(book.complete ? "\(pageText)\(pct)%" : "\(pageText)\(pct)% · \(preparing)").lineLimit(1).layoutPriority(1)
                    Spacer(minLength: 0)
                    Text(footerRight).lineLimit(1).truncationMode(.tail)
                }
                .font(.system(size: size))
                .foregroundStyle(t.muted)
                .padding(.leading, frame.left).padding(.trailing, frame.right)
                .frame(width: now.width, height: FOOTER)
                .offset(y: area.top + HEADER + frame.height)
            } else {
                ScrollStrip(
                    area: area, now: now, t: t, settings: s,
                    text: "\(pct)%\(book.complete ? "" : " · \(preparing)")\(footerRight.isEmpty ? "" : " · \(footerRight)")")
            }
            // A ribbon hanging from the top of a bookmarked page. Scrolling, text goes under it: it stays in the margin then.
            if bookmarked && !props.marking {
                RibbonShape().fill(RIBBON_RED).frame(width: page ? 18 : min(14, max(5, s.margin - 6)), height: area.top + HEADER - 4)
                    .frame(width: now.width, alignment: .trailing).offset(x: -(area.right + (page ? 12 : 3)))
                    .allowsHitTesting(false)
                    .accessibilityElement().accessibilityLabel("Bookmarked page")
            }
            // The page's colour until the text is drawn for this size (taps wait too). Not over a message.
            if covered && ctl.broken == nil && !waitingForPlace {
                t.bg.contentShape(Rectangle()).onTapGesture(perform: onCoveredTap)
            }
        }
        .frame(width: now.width, height: now.height, alignment: .topLeading)
        .task(id: waitingFor) {
            guard let w = waitingFor else { return }
            try? await Task.sleep(for: .milliseconds(COVER_MS))
            if !Task.isCancelled { gaveUp = w }
        }
    }

    private func overlay<V: View>(_ t: ThemeColors, @ViewBuilder _ content: () -> V) -> some View {
        VStack(spacing: 0) { content() }
            .padding(.horizontal, 24)
            .frame(maxWidth: .infinity, maxHeight: .infinity)
            .background(t.bg)
            .contentShape(Rectangle())
            .onTapGesture {}
    }
}

/// Clock, chapter, battery; the right edge is kept clear for the bookmark ribbon.
private struct PageHeader: View {
    let left: Double
    let right: Double
    let settings: ReaderSettings
    let size: CGFloat
    let title: String
    let t: ThemeColors

    var body: some View {
        let side = ceil(64 * min(META_SCALE, max(1, UIFontMetrics.default.scaledValue(for: 100) / 100)))
        StatusClock { time, battery in
            HStack(spacing: 0) {
                if settings.showClock {
                    Text(time).lineLimit(1).frame(width: side, alignment: .leading)
                }
                Text(title).lineLimit(1).truncationMode(.tail).multilineTextAlignment(.center).frame(maxWidth: .infinity)
                if settings.showClock {
                    BatteryView(level: battery, color: t.muted, size: size).frame(width: side, alignment: .trailing)
                }
            }
        }
        .font(.system(size: size))
        .foregroundStyle(t.muted)
        .padding(.leading, left + (settings.showClock ? 0 : 22))
        .padding(.trailing, right + 22)
        .frame(maxHeight: .infinity)
    }
}

/// Scroll mode: the place read, on a strip of the page's colour at the bottom that the text goes under.
private struct ScrollStrip: View {
    let area: Area
    let now: Area
    let t: ThemeColors
    let settings: ReaderSettings
    let text: String

    var body: some View {
        let h = area.bottom + SCROLL_BADGE
        VStack(spacing: 0) {
            ForEach(Array(FADE.enumerated()), id: \.offset) { _, o in t.bg.opacity(o).frame(height: FADE_STEP) }
            ZStack(alignment: .topTrailing) {
                t.bg
                StatusClock { time, battery in
                    HStack(spacing: 0) {
                        if settings.showClock {
                            Text("\(time) · ").lineLimit(1)
                            BatteryView(level: battery, color: t.muted, size: 12, suffix: " · ", glyphHeight: 9)
                        }
                        Text(text).lineLimit(1).truncationMode(.tail)
                    }
                }
                .font(.system(size: 12))
                .foregroundStyle(t.muted)
                .frame(maxWidth: max(0, area.width - 24), alignment: .trailing)
                .padding(.top, 6)
                .padding(.trailing, 12 + area.right)
            }
            .frame(height: h)
        }
        .allowsHitTesting(false)
        .frame(width: now.width, height: now.height, alignment: .bottom)
    }
}

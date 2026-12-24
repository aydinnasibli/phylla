import PhyllaCore
import SwiftUI

// The "Display" panel: slides up over the bottom of the page and changes
// reading settings live. Settings are global and saved immediately. While a
// slider is dragged the reader shows the text redrawn with each value (the
// live preview); the value is saved, and pages laid out, when it is released.

private enum DisplayTab: String, CaseIterable { case text = "Text", spacing = "Spacing", colors = "Colours", page = "Page" }

/// A Display panel slider moved (`done` false) or was released (`done` true): the change it makes.
typealias SlideHandler = (_ patch: @escaping (inout ReaderSettings) -> Void, _ done: Bool) -> Void

private func set(_ change: (inout ReaderSettings) -> Void) { AppModel.shared.setSettings(change) }

struct DisplayPanel: View {
    let visible: Bool
    let onClose: () -> Void
    let settings: ReaderSettings
    let t: ThemeColors
    let safe: Area
    let onSlide: SlideHandler
    @State private var tab = DisplayTab.text
    @State private var sliding = false
    @Environment(\.accessibilityReduceMotion) private var still

    var body: some View {
        GeometryReader { g in
            let height = min(460, jsRound(g.size.height * 0.5)) + safe.bottom
            VStack(spacing: 0) {
                // Tapping the page above closes the panel.
                if visible {
                    Color.clear.contentShape(Rectangle()).onTapGesture(perform: onClose)
                        .accessibilityLabel("Close display settings")
                        .accessibilityAddTraits(.isButton)
                } else {
                    Spacer(minLength: 0).allowsHitTesting(false)
                }
                if visible {
                    panel
                        .frame(height: height)
                        .geometryGroup()
                        .transition(still ? .opacity : .move(edge: .bottom))
                }
            }
            .animation(.easeOut(duration: visible ? 0.22 : 0.16), value: visible)
        }
    }

    private var panel: some View {
        VStack(spacing: 0) {
            HStack(spacing: 12) {
                Segmented(value: tab, options: DisplayTab.allCases, onPick: { tab = $0 }, track: t.bg, thumb: t.chrome, fill: true) { k, on in
                    Text(k.rawValue).font(.app(cappedSize(14, 1.3), on ? .bold : .medium)).foregroundStyle(t.text).lineLimit(1)
                }
                Button(action: onClose) {
                    Image(systemName: "chevron.down").font(.system(size: 16, weight: .semibold)).foregroundStyle(t.text)
                        .frame(width: 34, height: 34).background(t.bg, in: Circle())
                }
                .accessibilityLabel("Close")
            }
            .padding(.horizontal, 16).padding(.top, 12).padding(.bottom, 6)
            // One per tab: a tab opens at its top, not where the last one was scrolled to.
            ScrollView {
                VStack(alignment: .leading, spacing: 0) {
                    switch tab {
                    case .text: textTab
                    case .spacing: spacingTab
                    case .colors: colorsTab
                    case .page: pageTab
                    }
                }
                .padding(.horizontal, 18).padding(.bottom, 18)
            }
            .scrollDisabled(sliding)
            .id(tab)
        }
        .padding(.leading, safe.left).padding(.trailing, safe.right).padding(.bottom, safe.bottom)
        // The shadow is the shape's own: on the whole panel, every label would cast one.
        .background { UnevenRoundedRectangle(topLeadingRadius: 18, topTrailingRadius: 18).fill(t.chrome).shadow(color: .black.opacity(0.2), radius: 12) }
        .overlay(UnevenRoundedRectangle(topLeadingRadius: 18, topTrailingRadius: 18).stroke(t.border, lineWidth: hairline))
        .contentShape(Rectangle())
        .onTapGesture {}
    }

    // MARK: tabs

    @ViewBuilder private var textTab: some View {
        let s = settings
        ScrollView(.horizontal, showsIndicators: false) {
            HStack(spacing: 10) {
                ForEach(FONTS, id: \.id) { f in
                    let active = s.font == f.id
                    Button {
                        Haptics.select()
                        set { $0.font = f.id }
                    } label: {
                        VStack(spacing: 2) {
                            Text("Aa").font(ReadingFonts.font(f.id, size: 26)).foregroundStyle(t.text)
                            Text(f.label).font(ReadingFonts.font(f.id, size: 13)).foregroundStyle(t.text).lineLimit(1)
                            if let note = f.note { Text(note).font(.app(cappedSize(10, 1.3))).foregroundStyle(t.muted) }
                        }
                        .padding(.horizontal, 6)
                        .frame(width: 112).frame(minHeight: 82)
                        .background(t.bg, in: RoundedRectangle(cornerRadius: 12))
                        .overlay(RoundedRectangle(cornerRadius: 12).stroke(active ? t.accent : t.border, lineWidth: 2))
                    }
                    .buttonStyle(.plain)
                    .accessibilityAddTraits(active ? .isSelected : [])
                }
            }
            .padding(.vertical, 10)
        }
        SliderRow(
            t: t, label: "Size", value: s.fontSize, range: FONT_SIZE, step: 1, format: { "\(Int(jsRound($0)))" }, sliding: $sliding,
            left: AnyView(Text("A").font(.app(14)).foregroundStyle(t.text)), right: AnyView(Text("A").font(.app(24)).foregroundStyle(t.text))
        ) { v, done in onSlide({ $0.fontSize = v }, done) }
        SettingRow(t: t, label: "Weight") {
            Choice(t: t, value: s.weight, options: Weight.allCases, render: { $0 == .regular ? "Regular" : "Bolder" }) { w in set { $0.weight = w } }
        }
        SettingRow(t: t, label: "Alignment") {
            Segmented(
                value: s.align, options: [.left, .justify], onPick: { a in set { $0.align = a } }, track: t.bg, thumb: t.accent,
                itemPadding: EdgeInsets(top: 6, leading: 15, bottom: 6, trailing: 15), accessibility: { $0 == .left ? "Left" : "Justified" }
            ) { v, on in
                Image(systemName: v == .left ? "text.alignleft" : "text.justify").font(.system(size: 17)).foregroundStyle(on ? t.accentText : t.text)
            }
        }
        SettingRow(t: t, label: "Indent paragraphs") { Toggle(t: t, value: s.indent) { v in set { $0.indent = v } } }
        SettingRow(t: t, label: "Hyphenation") { Toggle(t: t, value: s.hyphenate) { v in set { $0.hyphenate = v } } }
    }

    @ViewBuilder private var spacingTab: some View {
        let s = settings
        SliderRow(t: t, label: "Line spacing", value: s.lineSpacing, range: LINE_SPACING, step: 0.05, format: { String(format: "%.2f", $0) }, sliding: $sliding) {
            v, done in onSlide({ $0.lineSpacing = v }, done)
        }
        SliderRow(t: t, label: "Letter spacing", value: s.letterSpacing, range: LETTER_SPACING, step: 0.1, format: { String(format: "%.1f", $0) }, sliding: $sliding) {
            v, done in onSlide({ $0.letterSpacing = v }, done)
        }
        SliderRow(
            t: t, label: "Paragraph spacing", value: s.paraSpacing, range: PARA_SPACING, step: 0.05, format: { String(format: "%.2f lines", $0) }, sliding: $sliding
        ) { v, done in onSlide({ $0.paraSpacing = v }, done) }
        SliderRow(t: t, label: "Margins", value: s.margin, range: MARGIN, step: 2, format: { "\(Int(jsRound($0)))" }, sliding: $sliding) { v, done in
            onSlide({ $0.margin = v }, done)
        }
        Button {
            Haptics.light()
            AppModel.shared.resetTextSettings()
        } label: {
            Text("Reset text and spacing").font(.app(cappedSize(15, 1.3), .medium)).foregroundStyle(t.text)
                .padding(.horizontal, 16).padding(.vertical, 9)
                .background(t.bg, in: RoundedRectangle(cornerRadius: 10))
                .overlay(RoundedRectangle(cornerRadius: 10).stroke(t.border, lineWidth: hairline))
        }
        .buttonStyle(PressDim())
        .frame(maxWidth: .infinity)
        .padding(.top, 18)
    }

    private func themeLabel(_ n: ThemeName) -> String { n.rawValue.prefix(1).uppercased() + n.rawValue.dropFirst() }

    @ViewBuilder private var colorsTab: some View {
        let s = settings
        let names = ThemeName.allCases.filter { $0 != .custom }
        LazyVGrid(columns: [GridItem(.adaptive(minimum: 60, maximum: 60), spacing: 10, alignment: .leading)], alignment: .leading, spacing: 10) {
            ForEach(names, id: \.self) { n in swatch(n, THEMES[n]!, themeLabel(n)) }
            swatch(.custom, customTheme(s.customBg, s.customText), "Custom")
        }
        .padding(.vertical, 10)
        Section_(t: t, text: "CUSTOM BACKGROUND")
        Swatches(t: t, colors: BG_SWATCHES, value: s.theme == .custom ? s.customBg : "") { v in
            set {
                $0.customBg = v
                $0.theme = .custom
            }
        }
        Section_(t: t, text: "CUSTOM TEXT")
        Swatches(t: t, colors: TEXT_SWATCHES, value: s.theme == .custom ? s.customText : "") { v in
            set {
                $0.customText = v
                $0.theme = .custom
            }
        }
        SettingRow(t: t, label: "Dark theme when phone is in dark mode") { Toggle(t: t, value: s.autoNight) { v in set { $0.autoNight = v } } }
        if s.autoNight {
            SettingRow(t: t, label: "Night theme") {
                Choice(t: t, value: s.nightTheme, options: [.night, .gray, .dark, .black], render: themeLabel) { n in set { $0.nightTheme = n } }
            }
        }
    }

    private func swatch(_ name: ThemeName, _ th: Theme, _ label: String) -> some View {
        let on = settings.theme == name
        return Button {
            Haptics.select()
            set { $0.theme = name }
        } label: {
            VStack(spacing: 2) {
                Text("Aa").font(.app(16, .semibold)).foregroundStyle(Color(hex: th.text))
                Text(label).font(.app(cappedSize(10, 1.3))).foregroundStyle(Color(hex: th.muted))
            }
            .frame(width: 60).frame(minHeight: 56)
            .background(Color(hex: th.bg), in: RoundedRectangle(cornerRadius: 12))
            .overlay(RoundedRectangle(cornerRadius: 12).stroke(on ? t.accent : t.border, lineWidth: 2))
        }
        .buttonStyle(.plain)
        .accessibilityLabel("\(label) theme")
        .accessibilityAddTraits(on ? .isSelected : [])
    }

    @ViewBuilder private var pageTab: some View {
        let s = settings
        SettingRow(t: t, label: "Reading mode") {
            Choice(t: t, value: s.mode, options: ReadMode.allCases, render: { $0 == .page ? "Pages" : "Scroll" }) { m in set { $0.mode = m } }
        }
        SettingRow(t: t, label: "Page turn") {
            Choice(t: t, value: s.pageTurn, options: PageTurn.allCases, render: { $0 == .slide ? "Slide" : $0 == .fade ? "Fade" : "Instant" }) { p in
                set { $0.pageTurn = p }
            }
        }
        SettingRow(t: t, label: "Rotation") {
            Choice(t: t, value: s.rotation, options: Rotation.allCases, render: { $0 == .auto ? "Auto" : $0 == .portrait ? "Portrait" : "Landscape" }) { r in
                set { $0.rotation = r }
            }
        }
        VStack(alignment: .leading, spacing: 8) {
            Text("Keep the screen on").font(.app(cappedSize(16, 1.3), .medium)).foregroundStyle(t.text)
            Choice(t: t, value: s.screenAwake, options: ScreenAwake.allCases, render: { $0 == .system ? "Phone" : $0 == .always ? "Always" : "\($0.rawValue) min" }) {
                v in set { $0.screenAwake = v }
            }
            Hint(
                t: t,
                text: s.screenAwake == .system
                    ? "The screen turns off after the phone’s usual time."
                    : s.screenAwake == .always
                        ? "The screen stays on while a book is open."
                        : "The screen stays on while you read, and turns off \(s.screenAwake.rawValue) minutes after the last page turn.")
        }
        .padding(.vertical, 8)
        SettingRow(t: t, label: "Time and battery while reading") { Toggle(t: t, value: s.showClock) { v in set { $0.showClock = v } } }
        SettingRow(t: t, label: "Tap left side to go forward") { Toggle(t: t, value: s.tapForward) { v in set { $0.tapForward = v } } }
        Hint(
            t: t,
            text:
                "Tap the right side of a page (or swipe) to turn it. With the switch on, both sides go forward — handy for one-handed reading; swipe right to go back."
        )
    }
}

// MARK: - controls

private struct Hint: View {
    let t: ThemeColors
    let text: String
    var body: some View { Text(text).font(.app(cappedSize(13, 1.3))).lineSpacing(3).foregroundStyle(t.muted).padding(.top, 6) }
}

private struct Section_: View {
    let t: ThemeColors
    let text: String
    var body: some View {
        Text(text).font(.app(cappedSize(12, 1.3), .bold)).kerning(0.6).foregroundStyle(t.muted).padding(.top, 12).padding(.bottom, 8)
    }
}

private struct SettingRow<Content: View>: View {
    let t: ThemeColors
    let label: String
    @ViewBuilder let content: () -> Content

    var body: some View {
        HStack(spacing: 12) {
            Text(label).font(.app(cappedSize(16, 1.3), .medium)).foregroundStyle(t.text).frame(maxWidth: .infinity, alignment: .leading)
            content()
        }
        .frame(minHeight: 50)
    }
}

private struct Choice<T: Hashable>: View {
    let t: ThemeColors
    let value: T
    let options: [T]
    let render: (T) -> String
    let onPick: (T) -> Void

    var body: some View {
        Segmented(value: value, options: options, onPick: onPick, track: t.bg, thumb: t.accent) { o, on in
            Text(render(o)).font(.app(cappedSize(14, 1.3), on ? .semibold : .medium)).foregroundStyle(on ? t.accentText : t.text).lineLimit(1)
        }
    }
}

private struct Toggle: View {
    let t: ThemeColors
    let value: Bool
    let onChange: (Bool) -> Void

    var body: some View {
        SwiftUI.Toggle(
            "",
            isOn: Binding(
                get: { value },
                set: {
                    Haptics.select()
                    onChange($0)
                })
        )
        .labelsHidden()
        // Its knob is white: it would be lost on yellow.
        .tint(t.accentText == .white ? t.accent : Color(rgb: 0x5F8FD6))
    }
}

private struct Swatches: View {
    let t: ThemeColors
    let colors: [String]
    let value: String
    let onPick: (String) -> Void

    var body: some View {
        LazyVGrid(columns: [GridItem(.adaptive(minimum: 34, maximum: 34), spacing: 10, alignment: .leading)], alignment: .leading, spacing: 10) {
            ForEach(colors, id: \.self) { col in
                let on = value.caseInsensitiveCompare(col) == .orderedSame
                Button {
                    Haptics.select()
                    onPick(col)
                } label: {
                    // On a dark panel the dark colours' edge is drawn lighter: a black dot on a black panel still shows.
                    Circle().fill(Color(hex: col)).frame(width: 34, height: 34)
                        .overlay(Circle().stroke(on ? t.accent : t.dark ? t.muted : t.border, lineWidth: on ? 3 : 2))
                        .frame(width: 44, height: 44)
                }
                .buttonStyle(.plain)
                .frame(width: 34, height: 34)
                .accessibilityLabel(col)
                .accessibilityAddTraits(on ? .isSelected : [])
            }
        }
    }
}

/// A slider that shows its value live and applies it when released (laying out a book on every pixel would be wasteful).
private struct SliderRow: View {
    let t: ThemeColors
    let label: String
    let value: Double
    let range: SettingRange
    let step: Double
    let format: (Double) -> String
    @Binding var sliding: Bool
    var left: AnyView?
    var right: AnyView?
    let onChange: (Double, Bool) -> Void
    @State private var live: Double?

    private func snap(_ v: Double) -> Double { ((v / step).rounded() * step * 1000).rounded() / 1000 }

    var body: some View {
        let shown = live ?? value
        VStack(spacing: 0) {
            HStack(alignment: .lastTextBaseline) {
                Text(label).font(.app(cappedSize(16, 1.3), .medium)).foregroundStyle(t.text)
                Spacer()
                Text(format(shown)).font(.system(size: cappedSize(15, 1.3), weight: .semibold).monospacedDigit()).foregroundStyle(live == nil ? t.muted : t.accent)
            }
            HStack(spacing: 10) {
                left
                Slider(
                    value: Binding(
                        get: { shown },
                        set: { raw in
                            let n = min(range.max, max(range.min, snap(raw)))
                            // Sliders report every point; only pass on real changes.
                            if n == shown { return }
                            Haptics.select()
                            live = n
                            onChange(n, false)
                        }), in: range.min...range.max,
                    onEditingChanged: { editing in
                        if editing {
                            sliding = true
                            return
                        }
                        let n = live ?? value
                        sliding = false
                        live = nil
                        onChange(n, true)
                    }
                )
                .tint(t.accent)
                .frame(height: 48)
                .accessibilityLabel(label)
                .accessibilityValue(format(shown))
                right
            }
        }
        .padding(.top, 10)
    }
}

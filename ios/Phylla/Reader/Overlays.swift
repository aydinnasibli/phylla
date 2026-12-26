import AVFoundation
import PhyllaCore
import SwiftUI

// What's drawn over the page besides the menu: the tap-zone guide, the chip
// back to where you were, the auto reading bar, the highlight tool's bar, the
// menu over selected text and the edge swipe back to the library.

// MARK: - the edge swipe back

/// How far a swipe in from the left edge goes before letting go closes the book.
private let EDGE_BACK_DISTANCE: CGFloat = 72

/// A thin strip along the left edge: a swipe in from it goes back to the library, as everywhere
/// else on iPhone. Swipes that start on the page itself still turn pages; a tap on the strip
/// does what a tap at that side of the page does.
struct EdgeBack: View {
    let t: ThemeColors
    let onBack: () -> Void
    let onTap: () -> Void
    @State private var dx: CGFloat = 0
    @Environment(\.accessibilityReduceMotion) private var still

    var body: some View {
        let armed = dx >= EDGE_BACK_DISTANCE
        Color.clear
            .frame(width: 18)
            .frame(maxHeight: .infinity)
            .contentShape(Rectangle())
            .overlay(alignment: .leading) {
                if dx > 0 {
                    Image(systemName: "chevron.backward")
                        .font(.system(size: 17, weight: .semibold))
                        .foregroundStyle(armed ? t.accentText : t.text)
                        .frame(width: 40, height: 40)
                        .background(armed ? t.accent : t.chrome, in: Circle())
                        .overlay(Circle().stroke(t.border, lineWidth: hairline))
                        .shadow(color: .black.opacity(0.15), radius: 6, y: 2)
                        .offset(x: min(dx, EDGE_BACK_DISTANCE + 12) * 0.6 - 20)
                        .allowsHitTesting(false)
                }
            }
            .gesture(
                DragGesture(minimumDistance: 6)
                    .onChanged { v in dx = max(0, v.translation.width) }
                    .onEnded { v in
                        let go = v.translation.width >= EDGE_BACK_DISTANCE || v.predictedEndTranslation.width > EDGE_BACK_DISTANCE * 2.5
                        withAnimation(still ? nil : .easeOut(duration: 0.15)) { dx = 0 }
                        if go && abs(v.translation.height) < max(60, v.translation.width) { onBack() }
                    }
            )
            .onTapGesture(perform: onTap)
            .sensoryFeedback(.impact(weight: .light), trigger: armed) { _, now in now }
            .accessibilityHidden(true)
    }
}

// MARK: - the tap-zone guide

/// Shown once, the first time a book is read in page mode: where to tap.
struct TapZones: View {
    let t: ThemeColors
    let tapForward: Bool
    let onDismiss: () -> Void

    var body: some View {
        let labelSize = cappedSize(15, 1.3)
        GeometryReader { g in
            ZStack(alignment: .bottom) {
                HStack(spacing: 0) {
                    zone(
                        g.size.width * TAP_EDGE, tapForward ? "arrow.right" : "arrow.left", tapForward ? "Next\npage" : "Previous\npage", 0.55, labelSize)
                    Color.white.opacity(0.5).frame(width: hairline)
                    zone(g.size.width * (1 - 2 * TAP_EDGE) - 2 * hairline, "line.3.horizontal", "Menu", 0.38, labelSize)
                    Color.white.opacity(0.5).frame(width: hairline)
                    zone(g.size.width * TAP_EDGE, "arrow.right", "Next\npage", 0.55, labelSize)
                }
                Text("Tap a side to turn the page, or swipe. Tap anywhere to start reading.")
                    .font(.app(15)).foregroundStyle(t.text).multilineTextAlignment(.center)
                    .frame(maxWidth: .infinity)
                    .padding(14)
                    .background(t.chrome, in: RoundedRectangle(cornerRadius: 14))
                    .padding(.horizontal, 24).padding(.bottom, 60)
            }
        }
        .contentShape(Rectangle())
        .onTapGesture(perform: onDismiss)
        .accessibilityElement(children: .combine)
        .accessibilityAddTraits(.isButton)
        .accessibilityHint("Got it")
    }

    private func zone(_ width: CGFloat, _ icon: String, _ label: String, _ dim: Double, _ size: CGFloat) -> some View {
        VStack(spacing: 8) {
            Image(systemName: icon).font(.system(size: 26, weight: .semibold))
            Text(label).font(.app(size, .semibold)).multilineTextAlignment(.center).lineLimit(2)
                // VoiceOver runs the two words together across the line break.
                .accessibilityLabel(label.replacingOccurrences(of: "\n", with: " "))
        }
        .foregroundStyle(.white)
        .padding(.horizontal, 6)
        .frame(width: max(0, width))
        .frame(maxHeight: .infinity)
        .background(Color.black.opacity(dim))
    }
}

// MARK: - the chip back

/// "Back to page 34": shown after a jump, to return to where you were reading. Also "Finished" at the end of a book.
struct BackChip: View {
    let label: String
    let t: ThemeColors
    let safe: Area
    var icon = "arrow.uturn.backward"
    /// Drawn dark on light (light on dark), to be seen over the page.
    var solid = false
    let onPress: () -> Void
    let onDismiss: () -> Void

    var body: some View {
        VStack {
            Spacer(minLength: 0)
            HStack(spacing: 8) {
                Button(action: onPress) {
                    HStack(spacing: 6) {
                        Image(systemName: icon).font(.system(size: 14, weight: .semibold)).foregroundStyle(solid ? t.chrome : t.accent)
                        Text(label).font(.app(14, .semibold)).foregroundStyle(solid ? t.chrome : t.text).lineLimit(1)
                    }
                    .frame(minHeight: 30)
                }
                .accessibilityLabel(label)
                Button(action: onDismiss) {
                    Image(systemName: "xmark").font(.system(size: 13, weight: .semibold)).foregroundStyle(solid ? t.chrome : t.muted).frame(width: 30, height: 30)
                }
                .accessibilityLabel("Dismiss")
            }
            .padding(.leading, 12).padding(.trailing, 4).padding(.vertical, 3)
            .background(solid ? t.text : t.chrome, in: Capsule())
            .overlay(Capsule().stroke(solid ? .clear : t.border, lineWidth: hairline))
            .shadow(color: .black.opacity(0.18), radius: 4, y: 2)
            .padding(.leading, safe.left + 16).padding(.bottom, safe.bottom + 40)
            .frame(maxWidth: .infinity, alignment: .leading)
        }
    }
}

// MARK: - auto reading

/// Auto page turn / auto-scroll: speed, pause/resume, stop, and (page mode) a line filling up until the next page turns.
struct AutoBar: View {
    let t: ThemeColors
    let bottom: Double
    let wpm: Int
    let running: Bool
    let pageTimer: PageTimer?
    let onSlower: () -> Void
    let onFaster: () -> Void
    let onToggle: () -> Void
    let onStop: () -> Void
    @State private var fill = 0.0

    var body: some View {
        VStack {
            Spacer(minLength: 0)
            HStack(spacing: 0) {
                btn("minus", "Slower", onSlower)
                Text("\(wpm) wpm").font(.app(14, .semibold)).foregroundStyle(t.text).frame(minWidth: 70)
                    .accessibilityLabel("\(wpm) words per minute")
                btn("plus", "Faster", onFaster)
                btn(running ? "pause.fill" : "play.fill", running ? "Pause" : "Resume", onToggle, 20)
                btn("xmark", "Stop", onStop)
            }
            .padding(.horizontal, 10)
            .overlay(alignment: .bottom) {
                if pageTimer != nil {
                    GeometryReader { g in
                        ZStack(alignment: .leading) {
                            t.border
                            t.accent.frame(width: g.size.width * fill)
                        }
                    }
                    .frame(height: 2)
                    .clipShape(RoundedRectangle(cornerRadius: 1))
                    .padding(.horizontal, 22).padding(.bottom, 3)
                }
            }
            .background(t.chrome, in: RoundedRectangle(cornerRadius: 26))
            .overlay(RoundedRectangle(cornerRadius: 26).stroke(t.border, lineWidth: hairline))
            .shadow(color: .black.opacity(0.18), radius: 4, y: 2)
            .opacity(running ? 0.75 : 1)
            .padding(.bottom, bottom)
        }
        .frame(maxWidth: .infinity)
        .onChange(of: pageTimer?.n, initial: true) {
            guard let pt = pageTimer else { return }
            fill = 0
            withAnimation(.linear(duration: pt.ms / 1000)) { fill = 1 }
        }
    }

    private func btn(_ icon: String, _ label: String, _ action: @escaping () -> Void, _ size: CGFloat = 18) -> some View {
        Button(action: action) {
            Image(systemName: icon).font(.system(size: size, weight: .semibold)).foregroundStyle(t.text).frame(width: 44, height: 44)
        }
        .accessibilityLabel(label)
    }
}

// MARK: - listening

/// Listen mode: a sentence back or on, pause, the speed, the voice, and stop.
struct ListenBar: View {
    let t: ThemeColors
    let bottom: Double
    let listener: Listener
    /// Only a wait long enough to wonder about is told.
    @State private var slow = false

    private var note: String? {
        if let p = Voices.shared.progress { return "Getting a more natural voice, \(Int(p * 100))%" }
        return slow ? "One moment…" : nil
    }

    var body: some View {
        let playing = listener.playing == true
        VStack {
            Spacer(minLength: 0)
            VStack(spacing: 0) {
                HStack(spacing: 0) {
                    btn("backward.fill", "Previous sentence") { listener.skip(-1) }
                    btn(playing ? "pause.fill" : "play.fill", playing ? "Pause" : "Resume", 22) { listener.toggle() }
                    btn("forward.fill", "Next sentence") { listener.skip(1) }
                    Menu {
                        Picker("Speed", selection: Binding(get: { listener.speed }, set: { listener.setSpeed($0) })) {
                            ForEach(LISTEN_SPEEDS, id: \.self) { Text(speedLabel($0)).tag($0) }
                        }
                    } label: {
                        Text(speedLabel(listener.speed)).font(.app(14, .semibold)).foregroundStyle(t.text).frame(minWidth: 52, minHeight: 44)
                    }
                    .accessibilityLabel("Speed, \(speedLabel(listener.speed))")
                    Menu {
                        voices
                    } label: {
                        Image(systemName: "person.wave.2").font(.system(size: 17, weight: .semibold)).foregroundStyle(t.text).frame(width: 44, height: 44)
                    }
                    .accessibilityLabel("Voice")
                    btn("xmark", "Stop listening") { listener.stop() }
                }
                if let note {
                    Text(note).font(.app(13)).monospacedDigit().foregroundStyle(t.muted).padding(.horizontal, 8).padding(.bottom, 9)
                }
            }
            .padding(.horizontal, 10)
            .background(t.chrome, in: RoundedRectangle(cornerRadius: 26))
            .overlay(RoundedRectangle(cornerRadius: 26).stroke(t.border, lineWidth: hairline))
            .shadow(color: .black.opacity(0.18), radius: 4, y: 2)
            .padding(.bottom, bottom)
        }
        .frame(maxWidth: .infinity)
        .task(id: listener.waiting && playing) {
            slow = false
            guard listener.waiting, playing, (try? await Task.sleep(for: .seconds(0.9))) != nil else { return }
            slow = true
        }
    }

    /// Phylla's own voice first, then the phone's.
    @ViewBuilder private var voices: some View {
        let own = Voices.shared
        let picked = Binding(
            get: { listener.natural ? NATURAL_VOICE : listener.voiceId ?? "" },
            set: { id in if id == NATURAL_VOICE { listener.setNatural() } else { listener.voices.first { $0.identifier == id }.map(listener.setVoice) } })
        if listener.naturalOffered {
            if own.ready {
                Picker("Voice", selection: picked) { Text("\(NATURAL_VOICE), natural").tag(NATURAL_VOICE) }
                Button("Delete \(NATURAL_VOICE) (\(own.size))", systemImage: "trash", role: .destructive) {
                    Alerts.alert(
                        "Delete \(NATURAL_VOICE)?", "Listening goes on with the phone’s voice. You can get \(NATURAL_VOICE) again from this menu.",
                        [AlertButton("Cancel", .cancel), AlertButton("Delete", .destructive) { listener.deleteNatural() }])
                }
            } else if own.progress != nil {
                Button("Stop getting \(NATURAL_VOICE)", systemImage: "xmark") { own.stopFetching() }
            } else {
                Button("Get \(NATURAL_VOICE), a more natural voice (\(own.size))", systemImage: "arrow.down.circle") { listener.setNatural() }
            }
        }
        Picker("The phone’s voices", selection: picked) {
            ForEach(listener.voices, id: \.identifier) { v in Text(voiceName(v)).tag(v.identifier) }
        }
    }

    private func voiceName(_ v: AVSpeechSynthesisVoice) -> String {
        let region = Locale(identifier: v.language).region.flatMap { Locale.current.localizedString(forRegionCode: $0.identifier) }
        return region.map { "\(v.name) (\($0))" } ?? v.name
    }

    private func btn(_ icon: String, _ label: String, _ size: CGFloat = 18, _ action: @escaping () -> Void) -> some View {
        Button(action: action) {
            Image(systemName: icon).font(.system(size: size, weight: .semibold)).foregroundStyle(t.text).frame(width: 44, height: 44)
        }
        .accessibilityLabel(label)
    }
}

// MARK: - the highlight tool's bar

/// The highlight tool's bar, across the top of the screen while it's on: over the page's header (see
/// toolBar), so no text is under it. Its buttons are drawn in the row at its foot and touched from higher up (`reach`).
struct HighlightBar: View {
    let t: ThemeColors
    let height: Double
    let row: Double
    let reach: Double
    let left: Double
    let right: Double
    let color: HighlightColor
    let made: Bool
    let hasNote: Bool
    let onColor: (HighlightColor) -> Void
    let onNote: () -> Void
    let onCopy: () -> Void
    let onRemove: () -> Void
    let onDone: () -> Void

    var body: some View {
        VStack(spacing: 0) {
            HStack(alignment: .bottom, spacing: 0) {
                ForEach(HighlightColor.allCases, id: \.self) { c in
                    target("Highlight colour \(c.rawValue)", { onColor(c) }, selected: c == color) {
                        Circle().fill(highlightSwiftColor(c, dark: t.dark)).frame(width: 22, height: 22)
                            .overlay(Circle().stroke(c == color ? t.text : .clear, lineWidth: 2))
                    }
                }
                HStack(alignment: .bottom, spacing: 0) {
                    if made {
                        target(hasNote ? "Edit note" : "Note", onNote) {
                            Image(systemName: hasNote ? "square.and.pencil.circle.fill" : "square.and.pencil").font(.system(size: 18)).foregroundStyle(t.text)
                        }
                        target("Copy", onCopy) { Image(systemName: "doc.on.doc").font(.system(size: 17)).foregroundStyle(t.text) }
                        target("Remove", onRemove) { Image(systemName: "trash").font(.system(size: 17)).foregroundStyle(t.text) }
                    } else {
                        Text("Tap or drag over text to highlight").font(.app(cappedSize(11, 1.1))).foregroundStyle(t.muted)
                            .multilineTextAlignment(.center).lineLimit(2)
                            .padding(.horizontal, 4)
                            .frame(maxWidth: .infinity)
                            .frame(height: row)
                    }
                }
                .frame(maxWidth: .infinity)
                Button(action: onDone) {
                    Text("Done").font(.app(cappedSize(13, 1.2), .semibold)).foregroundStyle(t.accentText)
                        .padding(.horizontal, 12).frame(height: 26)
                        .background(t.accent, in: Capsule())
                        .frame(height: row)
                        .frame(maxHeight: .infinity, alignment: .bottom)
                        .padding(.leading, 4)
                        .contentShape(Rectangle())
                }
                .buttonStyle(.plain)
                .accessibilityLabel("Done highlighting")
            }
            .frame(maxWidth: 480)
            .frame(height: reach)
            .padding(.leading, left + 8).padding(.trailing, right + 8)
            .frame(maxWidth: .infinity, maxHeight: .infinity, alignment: .bottom)
            .frame(height: height)
            .background(t.chrome)
            .overlay(alignment: .bottom) { t.border.frame(height: hairline) }
            .contentShape(Rectangle())
            .onTapGesture {}
            Spacer(minLength: 0).allowsHitTesting(false)
        }
    }

    private func target<V: View>(_ label: String, _ action: @escaping () -> Void, selected: Bool = false, @ViewBuilder _ content: () -> V) -> some View {
        Button(action: action) {
            content()
                .frame(width: 44, height: row)
                .frame(maxHeight: .infinity, alignment: .bottom)
                .contentShape(Rectangle())
        }
        .buttonStyle(PressDim())
        .accessibilityLabel(label)
        .accessibilityAddTraits(selected ? .isSelected : [])
    }
}

/// Dims a little while pressed.
struct PressDim: ButtonStyle {
    func makeBody(configuration: Configuration) -> some View { configuration.label.opacity(configuration.isPressed ? 0.7 : 1) }
}

// MARK: - the menu over selected text

/// The bar's height: each item is a full-size target for the finger.
private let MENU_HEIGHT = 44.0
/// The arrow is a square turned 45°, centred on the bar's edge; its tip sticks out this far.
private let SIDE = 12.0
private let ARROW = ceil(SIDE * 0.5.squareRoot())
/// Room for a handle's knob between the text and the arrow.
private let KNOB_ROOM = 18.0
private let EDGE = 8.0
private let MENU_BG = Color(rgb: 0x1C1C1E)

/// Copy, Look Up, Translate, Share in a dark rounded bar, with an arrow pointing at the selection: above
/// it, or below it near the top of the screen. Carets in the reader's coordinates.
struct SelectionMenu: View {
    let start: Caret
    let end: Caret
    let width: Double
    let height: Double
    let safe: Area
    let canLookUp: Bool
    let onCopy: () -> Void
    let onLookUp: () -> Void
    let onTranslate: () -> Void
    let onShare: () -> Void
    @State private var menuWidth = 0.0
    @State private var grown = false
    @Environment(\.accessibilityReduceMotion) private var still

    var body: some View {
        // Over the middle of the selection when it's on one line; over the middle of the text otherwise.
        let oneLine = abs(start.y - end.y) < 1
        let anchorX = oneLine ? (start.x + end.x) / 2 : width / 2
        let mw = menuWidth
        let minLeft = safe.left + EDGE
        let maxLeft = width - safe.right - EDGE - mw
        let left = max(minLeft, min(maxLeft, anchorX - mw / 2))
        let arrowX = max(14, min(mw - 14, anchorX - left))
        let aboveTop = start.y - KNOB_ROOM - ARROW - MENU_HEIGHT
        let above = aboveTop >= safe.top + EDGE
        let top = above ? aboveTop : min(end.y + end.h + KNOB_ROOM + ARROW, height - safe.bottom - MENU_HEIGHT - EDGE)
        var items: [(String, () -> Void)] = [("Copy", onCopy)]
        if canLookUp { items.append(("Look Up", onLookUp)) }
        items.append(("Translate", onTranslate))
        items.append(("Share", onShare))

        return ZStack(alignment: .topLeading) {
            RoundedRectangle(cornerRadius: 2).fill(MENU_BG).frame(width: SIDE, height: SIDE).rotationEffect(.degrees(45))
                .offset(x: arrowX - SIDE / 2, y: above ? MENU_HEIGHT - SIDE / 2 : -SIDE / 2)
            HStack(spacing: 0) {
                ForEach(Array(items.enumerated()), id: \.offset) { i, item in
                    if i > 0 { Color.white.opacity(0.28).frame(width: hairline).padding(.vertical, 9) }
                    Button(action: item.1) {
                        Text(item.0).font(.app(cappedSize(15, 1.2), .medium)).kerning(-0.2).foregroundStyle(.white).lineLimit(1)
                            .padding(.horizontal, 13).frame(maxHeight: .infinity).contentShape(Rectangle())
                    }
                    .buttonStyle(MenuPress())
                }
            }
            .frame(height: MENU_HEIGHT)
            .background(MENU_BG, in: RoundedRectangle(cornerRadius: 10))
            .clipShape(RoundedRectangle(cornerRadius: 10))
            .shadow(color: .black.opacity(0.3), radius: 8, y: 2)
            .fixedSize()
            .onGeometryChange(for: Double.self) { $0.size.width } action: { menuWidth = $0 }
        }
        // Out of its arrow, once its width is known and it is in its place.
        .scaleEffect(grown || still ? 1 : 0.92, anchor: UnitPoint(x: mw > 0 ? arrowX / mw : 0.5, y: above ? 1 : 0))
        .opacity(grown ? 1 : 0)
        .animation(.easeOut(duration: 0.1), value: grown)
        .onChange(of: menuWidth > 0) { _, known in grown = known }
        .offset(x: left, y: top)
        .frame(maxWidth: .infinity, maxHeight: .infinity, alignment: .topLeading)
    }
}

private struct MenuPress: ButtonStyle {
    func makeBody(configuration: Configuration) -> some View {
        configuration.label.background(configuration.isPressed ? Color(rgb: 0x3A3A3C) : .clear)
    }
}

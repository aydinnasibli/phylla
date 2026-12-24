import PhyllaCore
import ImageIO
import SwiftUI
import UIKit

// Blocks drawn as native text, outside the reader page: the Display panel's
// live preview and the footnote sheet. Laid out with the same values as the
// page (sizes, line height, indent, soft hyphens, run styles).

private func align(_ a: LookAlign) -> NSTextAlignment {
    switch a {
    case .justify: .justified
    case .center: .center
    case .right: .right
    case .left: .left
    }
}

/// `block` as `look` lays it out. `range`: only this [start, end) of the drawn text (the preview starting mid-paragraph).
func blockAttributed(_ block: Block, _ look: Look, _ t: ThemeColors, hyphenation: Hyphenation?, range: (Int, Int)? = nil) -> NSAttributedString {
    let d = drawn(block, look, hyphenation)
    let pre = block.k == .pre
    let baseWeight: UIFont.Weight = look.bold ? .bold : look.weight == .medium ? .medium : .regular
    let para = NSMutableParagraphStyle()
    para.alignment = align(look.textAlign)
    para.minimumLineHeight = look.lineHeight
    para.maximumLineHeight = look.lineHeight
    para.lineBreakMode = .byWordWrapping
    let out = NSMutableAttributedString()
    var pos = 0
    let from = range?.0 ?? 0
    let to = range?.1 ?? Int.max
    for r in d.runs {
        let units = Array(r.text.utf16)
        let a = max(0, from - pos)
        let z = min(units.count, to - pos)
        pos += units.count
        if a >= z { continue }
        var text = String(decoding: units[a..<z], as: UTF16.self)
        // The page ends at a hyphenation point: draw the hyphen (a soft hyphen at the very end stays invisible).
        if range != nil && pos >= to && to < d.text.utf16.count && text.hasSuffix("\u{AD}") { text = String(text.dropLast()) + "\u{2010}" }
        let style = r.style
        let mono = pre || style & 4 != 0
        let bold = style & 1 != 0
        let italic = style & 2 != 0
        var size = look.fontSize
        var offset = 0.0
        if style & 8 != 0 || style & 16 != 0 {
            size = (look.fontSize * 0.75).rounded()
            offset = style & 8 != 0 ? look.fontSize * 0.33 : -look.fontSize * 0.15
        }
        let font: UIFont =
            mono
            ? .monospacedSystemFont(ofSize: size * (pre ? 1 : 0.9), weight: .regular)
            : ReadingFonts.uiFont(look.font, size: size, weight: bold ? .bold : baseWeight, italic: italic)
        var attrs: [NSAttributedString.Key: Any] = [
            .font: font, .foregroundColor: UIColor(r.link != nil ? t.accent : t.text), .paragraphStyle: para, .kern: look.letterSpacing,
        ]
        if offset != 0 { attrs[.baselineOffset] = offset }
        // The line's height is fixed: the text sits in the middle of it, as on the page.
        attrs[.baselineOffset] = (attrs[.baselineOffset] as? Double ?? 0) + (look.lineHeight - font.lineHeight) / 4
        out.append(NSAttributedString(string: text, attributes: attrs))
    }
    return out
}

/// A block's text, its margins as on the page. `noTopMargin`: the first thing shown.
struct BlockText: UIViewRepresentable {
    let text: NSAttributedString
    let look: Look
    var noTopMargin = false

    func makeUIView(context: Context) -> UILabel {
        let l = UILabel()
        l.numberOfLines = 0
        l.lineBreakMode = .byWordWrapping
        l.setContentCompressionResistancePriority(.defaultLow, for: .horizontal)
        return l
    }

    func updateUIView(_ l: UILabel, context: Context) {
        l.attributedText = text
    }

    func sizeThatFits(_ proposal: ProposedViewSize, uiView: UILabel, context: Context) -> CGSize? {
        let w = proposal.width ?? 320
        let size = uiView.sizeThatFits(CGSize(width: w, height: .greatestFiniteMagnitude))
        return CGSize(width: w, height: ceil(size.height))
    }
}

/// A block drawn with its margins.
struct BlockView: View {
    let block: Block
    let look: Look
    let t: ThemeColors
    let hyphenation: Hyphenation?
    var range: (Int, Int)?
    var noTopMargin = false

    var body: some View {
        BlockText(text: blockAttributed(block, look, t, hyphenation: hyphenation, range: range), look: look)
            .padding(.top, noTopMargin ? 0 : look.marginTop)
            .padding(.bottom, look.marginBottom)
            .padding(.leading, look.paddingLeft)
            .accessibilityLabel(block.text)
    }
}

/// Separator and empty-line blocks.
struct BlockSpacer: View {
    let block: Block
    let settings: ReaderSettings
    let t: ThemeColors

    var body: some View {
        let h = lineHeightOf(settings)
        if block.k == .hr {
            GeometryReader { g in
                t.muted.opacity(0.6).frame(width: g.size.width * 0.3, height: 1).frame(maxWidth: .infinity, maxHeight: .infinity)
            }
            .frame(height: h)
        } else {
            Color.clear.frame(height: h)
        }
    }
}

/// Height an image takes: never wider than the column, never upscaled past 2x, never taller than maxHeight.
func imageBoxHeight(_ info: ImageInfo?, _ width: Double, _ maxHeight: Double) -> Double {
    guard let info, info.width > 0, info.height > 0 else { return 0 }
    let w = min(width, info.width * 2)
    return min(maxHeight, jsRound(w * info.height / info.width))
}

/// An image block, sized to the column (its picture already taken out of the book: the preview reads nothing new).
struct BlockImage: View {
    let info: ImageInfo?
    let width: Double
    @State private var image: UIImage?

    var body: some View {
        let h = imageBoxHeight(info, width, .infinity)
        ZStack {
            if let image { Image(uiImage: image).resizable().scaledToFit() }
        }
        .frame(width: width, height: h)
        .task(id: info?.uri) {
            guard let uri = info?.uri, let url = URL(string: uri), url.isFileURL else { return }
            let px = width * 3
            image = await Task.detached(priority: .utility) { () -> UIImage? in
                guard let src = CGImageSourceCreateWithURL(url as CFURL, nil) else { return nil }
                let opts: [CFString: Any] = [
                    kCGImageSourceCreateThumbnailFromImageAlways: true, kCGImageSourceThumbnailMaxPixelSize: px, kCGImageSourceCreateThumbnailWithTransform: true,
                ]
                return CGImageSourceCreateThumbnailAtIndex(src, 0, opts as CFDictionary).map { UIImage(cgImage: $0) }
            }.value
        }
    }
}

// MARK: - the live preview

private enum PreviewItem {
    case image(Int, ImageInfo?)
    case gap(Int, Block)
    case text(Int, Block, Int, Bool)
}

/// What the page looks like with the values of a Display slider being dragged: laying the book out into
/// pages takes a moment, so that happens once, on release; meanwhile this redraws the text from the
/// reading position with every value, right where the page is.
struct LivePreview: View {
    let book: BookData
    let lang: String?
    let area: Area
    let settings: ReaderSettings
    let t: ThemeColors
    let pos: Position

    var body: some View {
        let hyph = AppModel.shared.hyphenation
        let frame = frameFor(area, settings, .page)
        let width = frame.column
        // Enough text to fill the screen at any size, and no more.
        let lines = frame.height / lineHeightOf(settings) + 2
        let perLine = width / max(4, settings.fontSize * 0.4)
        let budget = min(12000, Int(ceil(lines * perLine)))
        let items = collect(budget, hyph)
        let page = settings.mode == .page
        if !items.isEmpty {
            ZStack(alignment: .topLeading) {
                VStack(alignment: .leading, spacing: 0) {
                    ForEach(Array(items.enumerated()), id: \.offset) { _, item in
                        switch item {
                        case .image(_, let info): BlockImage(info: info, width: width)
                        case .gap(_, let b): BlockSpacer(block: b, settings: settings, t: t)
                        case .text(_, let b, let from, let first):
                            let look = lookOf(b, settings, lang)
                            let len = drawn(b, look, hyph).text.utf16.count
                            BlockView(block: b, look: look, t: t, hyphenation: hyph, range: from > 0 ? (from, len) : nil, noTopMargin: first)
                        }
                    }
                }
                .frame(width: width, alignment: .topLeading)
                .fixedSize(horizontal: false, vertical: true)
                .padding(.leading, frame.left)
            }
            .frame(width: area.width, height: page ? frame.height : area.height - area.top - 12, alignment: .topLeading)
            .clipped()
            .background(t.bg)
            .offset(y: page ? area.top + HEADER : area.top + 12)
            .frame(maxWidth: .infinity, maxHeight: .infinity, alignment: .topLeading)
            .allowsHitTesting(false)
        }
    }

    private func collect(_ budget: Int, _ hyph: Hyphenation) -> [PreviewItem] {
        var items: [PreviewItem] = []
        var chars = 0
        var c = book.chunkOf(pos.b)
        var b = pos.b
        while chars < budget && c < book.chunkCount {
            // Only chunks the reader already has in memory; nothing is read from disk here.
            guard let blocks = book.cached(c) else { break }
            let k = b - book.chunkStart(c)
            guard k >= 0 && k < blocks.count else {
                c += 1
                b = book.chunkStart(c)
                continue
            }
            let blk = blocks[k]
            let first = b == pos.b
            switch blk.k {
            case .img: if let key = blk.s { items.append(.image(b, book.knownImage(key) ?? nil)) }
            case .sp, .hr: items.append(.gap(b, blk))
            default:
                let look = lookOf(blk, settings, lang)
                let from = first && pos.o > 0 ? toDrawn(drawn(blk, look, hyph), pos.o) : 0
                items.append(.text(b, blk, from, first))
            }
            chars += blk.length
            b += 1
        }
        return items
    }
}

// MARK: - footnotes

/// Most notes are a paragraph or two; never pull in more than this.
private let MAX_BLOCKS = 12
/// The note sheet's title row and its "Go to note" row.
private let NOTE_CHROME: CGFloat = 112

private enum NoteState {
    case loading
    case missing(String)
    case ready(Int, [Block])
}

/// A footnote over the page, without leaving it.
struct NoteSheet: View {
    let book: BookData
    let lang: String?
    let target: String
    let settings: ReaderSettings
    let t: ThemeColors
    let onClose: () -> Void
    let onGo: (Position) -> Void
    @State private var state = NoteState.loading
    /// The note's text, measured: a one-line footnote gets a short sheet, a long one up to the full height.
    @State private var textHeight: CGFloat = 0
    @State private var detent = PresentationDetent.height(NOTE_CHROME + 60)

    var body: some View {
        var small = settings
        small.fontSize = max(14, jsRound(settings.fontSize * 0.9))
        small.indent = false
        small.paraSpacing = 0.4
        let hyph = AppModel.shared.hyphenation
        return VStack(spacing: 0) {
            HStack {
                Text("Note").font(.app(.headline)).foregroundStyle(t.text)
                Spacer()
                SheetCloseButton(t: t, action: onClose)
            }
            .padding(.leading, 20).padding(.trailing, 8).padding(.top, 8)
            switch state {
            case .loading:
                ProgressView().tint(t.muted).padding(24)
            case .missing(let reason):
                Text(reason).font(.app(15)).foregroundStyle(t.muted).padding(24)
            case .ready(let start, let blocks):
                ScrollView {
                    VStack(alignment: .leading, spacing: 0) {
                        ForEach(Array(blocks.enumerated()), id: \.offset) { i, b in
                            if b.r != nil {
                                BlockView(block: b, look: lookOf(b, small, lang), t: t, hyphenation: hyph, noTopMargin: i == 0)
                            } else if b.k == .sp || b.k == .hr {
                                BlockSpacer(block: b, settings: small, t: t)
                            }
                        }
                    }
                    .padding(.horizontal, 20).padding(.bottom, 12)
                    .onGeometryChange(for: CGFloat.self) { $0.size.height } action: { textHeight = $0 }
                }
                .scrollBounceBehavior(.basedOnSize)
                t.border.frame(height: hairline)
                HStack {
                    Spacer()
                    Button { onGo(Position(b: start, o: 0)) } label: {
                        Text("Go to note").font(.app(.subheadline, .semibold)).foregroundStyle(t.accent).padding(4).frame(minHeight: TARGET)
                    }
                }
                .padding(.horizontal, 20)
            }
        }
        .frame(maxHeight: .infinity, alignment: .top)
        .presentationDetents([fitDetent, .large], selection: $detent)
        .onChange(of: fitDetent) { _, d in if detent != .large { detent = d } }
        .task(id: target) { state = load() }
    }

    private var fitDetent: PresentationDetent {
        switch state {
        case .ready: .height((NOTE_CHROME + textHeight).rounded(.up))
        default: .height(NOTE_CHROME + 60)
        }
    }

    private func load() -> NoteState {
        guard let range = book.manifest?.notes?[target], let start = range.first else {
            return .missing(book.complete ? "This note couldn’t be found in the book." : "Notes become available once the book has finished preparing.")
        }
        let rangeEnd = range.count > 1 ? range[1] : start + 1
        let end = min(max(rangeEnd, start + 1), start + MAX_BLOCKS, book.totalBlocks)
        var out: [Block] = []
        var b = start
        while b < end {
            let c = book.chunkOf(b)
            let blocks = (try? book.loadChunk(c)) ?? []
            if blocks.isEmpty { break }
            let first = book.chunkStart(c)
            while b < end && b - first < blocks.count {
                out.append(blocks[b - first])
                b += 1
            }
            if b - first >= blocks.count && b < end && c + 1 >= book.chunkCount { break }
        }
        // A note's own number heading ("1") adds nothing in a popup, nor does its link back to the reference.
        let anchors = book.manifest?.anchors
        let shown = (out.count > 1 && out[0].k == .h ? Array(out.dropFirst()) : out).compactMap { withoutBackLinks($0, anchors) }
        return .ready(start, shown)
    }
}

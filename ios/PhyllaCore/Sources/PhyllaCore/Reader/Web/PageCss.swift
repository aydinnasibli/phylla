import Foundation

// The book's look as CSS for the page: the same values lookOf() gives
// (sizes, spacing, alignment per kind of block), the reading font, the
// theme's colours, and where the text goes (frame).

private let KINDS: [Block] = [Block(k: .p, r: [Run("")]), Block(k: .q, r: [Run("")]), Block(k: .v, r: [Run("")]), Block(k: .pre, r: [Run("")])]
    + (1...6).map { Block(k: .h, r: [Run("")], l: $0) }

private func px(_ x: Double) -> String { "\(jsNumberString(x))px" }

private func rule(_ sel: String, _ look: Look, _ extra: String = "") -> String {
    "\(sel){font-size:\(px(look.fontSize));line-height:\(px(look.lineHeight));letter-spacing:\(px(look.letterSpacing));"
        + "text-align:\(look.textAlign.rawValue);margin-top:\(px(look.marginTop));margin-bottom:\(px(look.marginBottom));"
        + "padding-left:\(px(look.paddingLeft));\(look.bold ? "font-weight:700;" : "")\(extra)}"
}

/// The font's faces the text uses: its weight (regular or medium) and bold, upright and italic.
private func fontFaces(_ font: WebFont, _ weight: Int) -> String {
    guard let faces = font.faces else { return font.css }
    return faces.filter { $0.weight == weight || $0.weight == 700 }.map(\.css).joined()
}

public func bookCss(_ settings: ReaderSettings, _ theme: Theme, _ frame: PageFrame, _ font: WebFont, _ mode: ReadMode) -> String {
    let weight = settings.weight == .medium && font.medium ? 500 : 400
    var css = fontFaces(font, weight)
    css += "html,body{background:\(theme.bg);color:\(theme.text);}"
    css += "body{font-family:\(font.family);font-weight:\(weight);}"
    // Text selected and its handles; the line read, marked for a moment after the layout changed.
    css += ":root{--sel:\(theme.accent)55;--knob:\(theme.accent);--flash:\(theme.accent)33;}"
    let lh = lineHeightOf(settings)
    let gap = lookOf(Block(k: .p, r: [Run("")]), settings).marginTop
    for b in KINDS {
        let cls = blockClass(b)
        let look = lookOf(b, settings)
        css += rule(".\(cls)", look, cls == "pre" ? "font-family:\(MONO_FAMILY);" : "")
        if b.k == .h {
            // A heading keeps room under it: until the page measures what follows it
            // (--keep), the space after it and three lines.
            let keep = "var(--keep,\(jsNumberString(max(look.marginBottom, gap) + 3 * lh + 1))px)"
            css += ".\(cls)::after{height:\(keep);margin-bottom:calc(\(keep) * -1);}"
        }
    }
    css += ".c{margin-top:0;}"
    // The book's own alignment (lookOf honours it the same way).
    css += ".ac{text-align:center;}.ar{text-align:right;}"
    css += ".b{font-weight:700;}.i{font-style:italic;}.sc{font-variant-caps:small-caps;}.mono{font-family:\(MONO_FAMILY);}.a{color:\(theme.accent);}"
    css += ".sup,.sub{font-size:\(px(jsRound(settings.fontSize * 0.7)));}"
    css += ".sp,.hr{height:\(px(lh));}.hr i{background:\(theme.muted);}"
    css += ".end{color:\(theme.muted);}"
    if mode == .page {
        // Pictures fit a page; a body line and the space between paragraphs, for the page's measures.
        css += ":root{--page-h:\(px(frame.height));--line:\(px(lh));--gap:\(px(gap));}"
        // Pages are drawn between the notch and the camera: a screen is that wide.
        let inset = frame.inset ?? PageFrame.Inset(left: 0, right: 0)
        let screen = frame.width - inset.left - inset.right
        css += "html[data-mode='page'] #viewport{left:\(px(inset.left));width:\(px(screen));right:auto;}"
        css += "#strip>.chunk{width:\(px(screen));height:\(px(frame.height));padding:0 \(px(frame.right - inset.right)) 0 \(px(frame.left - inset.left));column-width:\(px(frame.column));column-gap:\(px(frame.gap));}"
    } else {
        css += ":root{--page-h:\(px(jsRound(frame.height * 0.9)));}"
        css += "#flow{padding:\(px(frame.top)) \(px(frame.right)) \(px(frame.bottom)) \(px(frame.left));}"
    }
    return css
}

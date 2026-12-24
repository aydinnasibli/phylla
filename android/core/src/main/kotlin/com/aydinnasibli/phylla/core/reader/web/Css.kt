// The book's look as CSS for the page: the same values Look.kt gives the
// native text (sizes, spacing, alignment per kind of block), the reading
// font, the theme's colours, and where the text goes (frame).
package com.aydinnasibli.phylla.core.reader.web

import com.aydinnasibli.phylla.core.engine.Block
import com.aydinnasibli.phylla.core.engine.BlockKind
import com.aydinnasibli.phylla.core.engine.Run
import com.aydinnasibli.phylla.core.engine.jsNum
import com.aydinnasibli.phylla.core.engine.jsRound
import com.aydinnasibli.phylla.core.library.ReadMode
import com.aydinnasibli.phylla.core.library.ReaderSettings
import com.aydinnasibli.phylla.core.library.Theme
import com.aydinnasibli.phylla.core.library.Weight
import com.aydinnasibli.phylla.core.reader.Look
import com.aydinnasibli.phylla.core.reader.lineHeightOf
import com.aydinnasibli.phylla.core.reader.lookOf

private val EMPTY = listOf(Run(""))

private val KINDS: List<Block> = listOf(
    Block(BlockKind.P, EMPTY),
    Block(BlockKind.Q, EMPTY),
    Block(BlockKind.V, EMPTY),
    Block(BlockKind.PRE, EMPTY),
) + (1..6).map { Block(BlockKind.H, EMPTY, l = it) }

private fun rule(out: StringBuilder, sel: String, look: Look, extra: String = "") {
    out.append(sel).append("{font-size:").append(jsNum(look.fontSize)).append("px;line-height:").append(look.lineHeight)
        .append("px;letter-spacing:").append(jsNum(look.letterSpacing)).append("px;")
        .append("text-align:").append(look.textAlign).append(";margin-top:").append(look.marginTop)
        .append("px;margin-bottom:").append(look.marginBottom).append("px;")
        .append("padding-left:").append(look.paddingLeft).append("px;").append(if (look.bold) "font-weight:700;" else "").append(extra).append('}')
}

/** The font's faces the text uses: its weight (regular or medium) and bold, upright and italic. */
private fun fontFaces(font: WebFont, weight: Int): String {
    val faces = font.faces ?: return font.css
    return faces.filter { it.weight == weight || it.weight == 700 }.joinToString("") { it.css }
}

fun bookCss(settings: ReaderSettings, theme: Theme, frame: PageFrame, font: WebFont, mode: ReadMode): String {
    val weight = if (settings.weight == Weight.MEDIUM && font.medium) 500 else 400
    val css = StringBuilder(fontFaces(font, weight))
    css.append("html,body{background:").append(theme.bg).append(";color:").append(theme.text).append(";}")
    css.append("body{font-family:").append(font.family).append(";font-weight:").append(weight).append(";}")
    // Text selected and its handles (page/selection.ts); the line read, marked for a moment after the layout changed (page/flash.ts).
    css.append(":root{--sel:").append(theme.accent).append("55;--knob:").append(theme.accent).append(";--flash:").append(theme.accent).append("33;}")
    val lh = lineHeightOf(settings)
    val gap = lookOf(Block(BlockKind.P, EMPTY), settings).marginTop
    for (b in KINDS) {
        val cls = blockClass(b)
        val look = lookOf(b, settings)
        rule(css, ".$cls", look, if (cls == "pre") "font-family:$MONO_FAMILY;" else "")
        if (b.k == BlockKind.H) {
            // A heading keeps room under it (base.css): until the page measures what follows it
            // (paged.ts, --keep), the space after it and three lines.
            val keep = "var(--keep,${maxOf(look.marginBottom, gap) + 3 * lh + 1}px)"
            css.append('.').append(cls).append("::after{height:").append(keep).append(";margin-bottom:calc(").append(keep).append(" * -1);}")
        }
    }
    css.append(".c{margin-top:0;}")
    // The book's own alignment (Look.kt honours it the same way).
    css.append(".ac{text-align:center;}.ar{text-align:right;}")
    css.append(".b{font-weight:700;}.i{font-style:italic;}.sc{font-variant-caps:small-caps;}.mono{font-family:").append(MONO_FAMILY)
        .append(";}.a{color:").append(theme.accent).append(";}")
    css.append(".sup,.sub{font-size:").append(jsRound(settings.fontSize * 0.7)).append("px;}")
    css.append(".sp,.hr{height:").append(lh).append("px;}.hr i{background:").append(theme.muted).append(";}")
    css.append(".end{color:").append(theme.muted).append(";}")
    if (mode == ReadMode.PAGE) {
        // Pictures fit a page (Html.kt sizes them by it); a body line and the space between paragraphs, for the page's measures.
        css.append(":root{--page-h:").append(jsNum(frame.height)).append("px;--line:").append(lh).append("px;--gap:").append(gap).append("px;}")
        // Pages are drawn between the notch and the camera: a screen is that wide.
        val inset = frame.inset ?: PageInset(0.0, 0.0)
        val screen = frame.width - inset.left - inset.right
        css.append("html[data-mode='page'] #viewport{left:").append(jsNum(inset.left)).append("px;width:").append(jsNum(screen)).append("px;right:auto;}")
        css.append("#strip>.chunk{width:").append(jsNum(screen)).append("px;height:").append(jsNum(frame.height)).append("px;padding:0 ")
            .append(jsNum(frame.right - inset.right)).append("px 0 ").append(jsNum(frame.left - inset.left)).append("px;column-width:")
            .append(jsNum(frame.column)).append("px;column-gap:").append(jsNum(frame.gap)).append("px;}")
    } else {
        css.append(":root{--page-h:").append(jsRound(frame.height * 0.9)).append("px;}")
        css.append("#flow{padding:").append(jsNum(frame.top)).append("px ").append(jsNum(frame.right)).append("px ")
            .append(jsNum(frame.bottom)).append("px ").append(jsNum(frame.left)).append("px;}")
    }
    return css.toString()
}

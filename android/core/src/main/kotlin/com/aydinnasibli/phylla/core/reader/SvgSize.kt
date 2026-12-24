// The size of an SVG picture, from its own markup: the phone's image decoder
// can't open SVG files, though the reader's page shows them. Pure, so it's
// tested.
package com.aydinnasibli.phylla.core.reader

import com.aydinnasibli.phylla.core.engine.JS_SPACE_CLASS
import com.aydinnasibli.phylla.core.engine.jsRound
import com.aydinnasibli.phylla.core.engine.jsTrim

data class PixelSize(val width: Int, val height: Int)

/** CSS lengths in an SVG's width and height, in pixels (relative ones can't be told here). */
private val UNITS = mapOf(
    "" to 1.0, "px" to 1.0, "pt" to 4.0 / 3, "pc" to 16.0, "in" to 96.0, "cm" to 96 / 2.54, "mm" to 96 / 25.4, "em" to 16.0, "ex" to 8.0,
)

private val LENGTH = Regex("^$JS_SPACE_CLASS*([\\d.]+(?:e[-+]?\\d+)?)$JS_SPACE_CLASS*([a-z]*)$JS_SPACE_CLASS*$", RegexOption.IGNORE_CASE)
private val SVG_TAG = Regex("<svg\\b[^>]*>", RegexOption.IGNORE_CASE)
private val BOX_SPLIT = Regex("(?:$JS_SPACE_CLASS|,)+")

private fun length(v: String?): Double? {
    val m = (if (v.isNullOrEmpty()) null else LENGTH.find(v)) ?: return null
    val unit = UNITS[m.groupValues[2].lowercase()] ?: Double.NaN
    val n = jsNumber(m.groupValues[1]) * unit
    return if (n.isFinite() && n > 0) n else null
}

private fun attr(tag: String, name: String): String? {
    val m = Regex("${JS_SPACE_CLASS}$name$JS_SPACE_CLASS*=$JS_SPACE_CLASS*(?:\"([^\"]*)\"|'([^']*)')", RegexOption.IGNORE_CASE).find(tag) ?: return null
    return m.groups[1]?.value ?: m.groups[2]?.value
}

/**
 * Width and height of an SVG from the start of its file (its <svg> tag):
 * the width and height it gives, completed from its viewBox's proportions,
 * or the viewBox alone. Null if it says neither.
 */
fun svgSize(head: String): PixelSize? {
    val tag = SVG_TAG.find(head)?.value ?: return null
    val box = attr(tag, "viewBox")?.let { v -> jsTrim(v).split(BOX_SPLIT).map { jsNumber(it) } }
    val bw = if (box != null && box.size == 4 && box[2] > 0) box[2] else null
    val bh = if (box != null && box.size == 4 && box[3] > 0) box[3] else null
    var w = length(attr(tag, "width"))
    var h = length(attr(tag, "height"))
    if (w != null && h == null && bw != null && bh != null) h = w * bh / bw
    if (h != null && w == null && bw != null && bh != null) w = h * bw / bh
    if (w == null || h == null) {
        if (bw == null || bh == null) return null
        w = bw
        h = bh
    }
    return PixelSize(jsRound(w).toInt(), jsRound(h).toInt())
}

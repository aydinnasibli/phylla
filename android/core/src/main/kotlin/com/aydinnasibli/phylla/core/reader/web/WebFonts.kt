// Reading fonts for the page in the WebView: the bundled font files (shared
// assets fonts/...) named in @font-face rules, at a URL the WebView can load.
// The app decides the URL scheme (an asset loader, or copies in its files):
// `urlOf` turns a font file's asset path into that URL, and may name the copy
// after the file's contents, so a font file changed by an update is not taken
// from a stale copy.
package com.aydinnasibli.phylla.core.reader.web

import com.aydinnasibli.phylla.core.library.FontVariants
import com.aydinnasibli.phylla.core.library.fontDef

/** The phone's own fonts, as the native text views name them (Android). */
const val SYSTEM_SERIF = "'Noto Serif', serif"
const val SYSTEM_SANS = "-apple-system, system-ui, Roboto, 'Helvetica Neue', sans-serif"
const val MONO_FAMILY = "monospace"

/** A font file's variant: its name, weight and style. */
private data class Variant(val name: String, val weight: Int, val style: String, val path: (FontVariants) -> String?)

private val VARIANTS = listOf(
    Variant("regular", 400, "normal") { it.regular },
    Variant("italic", 400, "italic") { it.italic },
    Variant("bold", 700, "normal") { it.bold },
    Variant("boldItalic", 700, "italic") { it.boldItalic },
    Variant("medium", 500, "normal") { it.medium },
    Variant("mediumItalic", 500, "italic") { it.mediumItalic },
)

data class FontFace(val weight: Int, val css: String)

data class WebFont(
    /** @font-face rules (empty for the phone's own fonts). */
    val css: String,
    /** The same rules one face at a time, so the page is given only the faces its text uses. */
    val faces: List<FontFace>? = null,
    val family: String,
    /** The font has a medium weight (the "medium" text weight uses it). */
    val medium: Boolean,
)

/** The name of a copy of a font file: its font, its variant and what's in it (`hash`, when known). */
fun copyName(id: String, variant: String, hash: String?): String =
    if (!hash.isNullOrEmpty()) "$id-$variant-$hash.ttf" else "$id-$variant.ttf"

/**
 * The CSS that makes reading font `id` available in the page. `urlOf(assetPath, variant)`:
 * where the WebView loads that file from, or null if it can't (that face is left out).
 */
fun webFont(id: String, urlOf: (assetPath: String, variant: String) -> String?): WebFont {
    val def = fontDef(id)
    val files = def.files ?: return WebFont(css = "", family = if (def.serif) SYSTEM_SERIF else SYSTEM_SANS, medium = true)
    val family = "phylla-$id"
    val faces = ArrayList<FontFace>()
    var medium = false
    for (v in VARIANTS) {
        val path = v.path(files) ?: continue
        val url = urlOf(path, v.name) ?: continue
        if (v.weight == 500) medium = true
        faces.add(FontFace(v.weight, "@font-face{font-family:'$family';src:url('$url');font-weight:${v.weight};font-style:${v.style};}"))
    }
    return WebFont(css = faces.joinToString("") { it.css }, faces = faces, family = "'$family', ${if (def.serif) "serif" else "sans-serif"}", medium = medium)
}

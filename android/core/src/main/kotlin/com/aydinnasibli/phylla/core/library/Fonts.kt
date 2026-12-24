// Reading fonts: two of the phone's own fonts plus bundled ones. The bundled
// files are shared assets (fonts/<file>.ttf); the app loads them, the core
// only names them.
package com.aydinnasibli.phylla.core.library

/** Asset paths (under the shared assets) of a font's variants. */
data class FontVariants(
    val regular: String,
    val italic: String,
    val bold: String,
    val boldItalic: String,
    val medium: String? = null,
    val mediumItalic: String? = null,
)

data class FontDef(
    val id: String,
    val label: String,
    /** Shown under the name, e.g. missing Cyrillic. */
    val note: String? = null,
    val serif: Boolean,
    val files: FontVariants? = null,
)

private fun bundled(prefix: String, medium: Boolean = true) = FontVariants(
    regular = "fonts/${prefix}_400Regular.ttf",
    italic = "fonts/${prefix}_400Regular_Italic.ttf",
    bold = "fonts/${prefix}_700Bold.ttf",
    boldItalic = "fonts/${prefix}_700Bold_Italic.ttf",
    medium = if (medium) "fonts/${prefix}_500Medium.ttf" else null,
    mediumItalic = if (medium) "fonts/${prefix}_500Medium_Italic.ttf" else null,
)

val FONTS: List<FontDef> = listOf(
    FontDef(id = "serif", label = "Noto Serif", serif = true),
    FontDef(id = "sans", label = "Roboto", serif = false),
    FontDef(id = "literata", label = "Literata", serif = true, files = bundled("Literata")),
    FontDef(id = "merriweather", label = "Merriweather", serif = true, files = bundled("Merriweather")),
    FontDef(id = "lora", label = "Lora", serif = true, files = bundled("Lora")),
    FontDef(id = "ptserif", label = "PT Serif", serif = true, files = bundled("PTSerif", medium = false)),
    FontDef(id = "garamond", label = "EB Garamond", serif = true, files = bundled("EBGaramond")),
    FontDef(id = "opensans", label = "Open Sans", serif = false, files = bundled("OpenSans")),
    // The "Next" edition: the first one has no capital İ, so Turkish words
    // were drawn with a letter from another font. Same id, so a saved choice
    // of the old one carries over.
    FontDef(id = "atkinson", label = "Atkinson Hyperlegible Next", note = "Latin only", serif = false, files = bundled("AtkinsonHyperlegibleNext")),
)

fun fontDef(id: String): FontDef = FONTS.firstOrNull { it.id == id } ?: FONTS[0]

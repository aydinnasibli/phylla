// Reader settings: global for all books, saved to settings.json. Also the
// colour themes, including user-defined colours and automatic night mode.
package com.aydinnasibli.phylla.core.library

import com.aydinnasibli.phylla.core.engine.jsRound
import kotlinx.serialization.SerialName
import kotlinx.serialization.Serializable
import kotlinx.serialization.json.JsonElement
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.booleanOrNull
import kotlinx.serialization.json.doubleOrNull
import kotlinx.serialization.json.jsonObject
import java.io.File

@Serializable
enum class ThemeName(val code: String) {
    @SerialName("light") LIGHT("light"),
    @SerialName("paper") PAPER("paper"),
    @SerialName("sepia") SEPIA("sepia"),
    @SerialName("mint") MINT("mint"),
    @SerialName("gray") GRAY("gray"),
    @SerialName("night") NIGHT("night"),
    @SerialName("dark") DARK("dark"),
    @SerialName("black") BLACK("black"),
    @SerialName("custom") CUSTOM("custom");

    companion object {
        fun of(code: String): ThemeName? = entries.firstOrNull { it.code == code }
    }
}

@Serializable
enum class ReadMode(val code: String) {
    @SerialName("page") PAGE("page"),
    @SerialName("scroll") SCROLL("scroll");
}

@Serializable
enum class PageTurn(val code: String) {
    @SerialName("slide") SLIDE("slide"),
    @SerialName("fade") FADE("fade"),
    @SerialName("none") NONE("none");
}

/** How long the screen stays on while reading without turning a page: minutes, always, or the phone's own setting. */
@Serializable
enum class ScreenAwake(val code: String) {
    @SerialName("system") SYSTEM("system"),
    @SerialName("2") MIN2("2"),
    @SerialName("5") MIN5("5"),
    @SerialName("10") MIN10("10"),
    @SerialName("always") ALWAYS("always");
}

@Serializable
enum class TextAlign(val code: String) {
    @SerialName("justify") JUSTIFY("justify"),
    @SerialName("left") LEFT("left");
}

@Serializable
enum class Rotation(val code: String) {
    @SerialName("auto") AUTO("auto"),
    @SerialName("portrait") PORTRAIT("portrait"),
    @SerialName("landscape") LANDSCAPE("landscape");
}

@Serializable
enum class Weight(val code: String) {
    @SerialName("regular") REGULAR("regular"),
    @SerialName("medium") MEDIUM("medium");
}

/** Highlight colours, as drawn on a light and on a dark page, and the lines that go with them. */
@Serializable
enum class HighlightColor(val code: String, val light: String, val dark: String, val lineLight: String, val lineDark: String) {
    @SerialName("yellow") YELLOW("yellow", "#FFE58A", "#7A6420", "#B98A00", "#E6C34F"),
    @SerialName("green") GREEN("green", "#B6EBA8", "#3E6B35", "#3F8F2C", "#86CC74"),
    @SerialName("blue") BLUE("blue", "#B4D8FF", "#2F5480", "#2E74B8", "#86B7EE"),
    @SerialName("pink") PINK("pink", "#FFC2D9", "#7A3550", "#C43C74", "#EF93B9");

    companion object {
        fun of(code: String): HighlightColor? = entries.firstOrNull { it.code == code }
    }
}

/** A highlight colour as drawn on a light or dark page. */
fun highlightColor(color: HighlightColor, dark: Boolean): String = if (dark) color.dark else color.light

/** The line under a highlight with something written on it. */
fun highlightLine(color: HighlightColor, dark: Boolean): String = if (dark) color.lineDark else color.lineLight

@Serializable
data class ReaderSettings(
    val mode: ReadMode = ReadMode.PAGE,
    val theme: ThemeName = ThemeName.LIGHT,
    val customBg: String = "#FAF7F0",
    val customText: String = "#2B2A27",
    /** Follow the phone's dark mode by switching to `nightTheme`. */
    val autoNight: Boolean = true,
    val nightTheme: ThemeName = ThemeName.DARK,
    val font: String = "serif",
    val weight: Weight = Weight.REGULAR,
    val fontSize: Double = 19.0,
    val lineSpacing: Double = 1.5,
    /** Extra space between letters, in points. */
    val letterSpacing: Double = 0.0,
    /** Space between paragraphs, in lines. */
    val paraSpacing: Double = 0.0,
    val margin: Double = 20.0,
    val align: TextAlign = TextAlign.JUSTIFY,
    val indent: Boolean = true,
    /** Break long words at syllables (soft hyphens). */
    val hyphenate: Boolean = true,
    val pageTurn: PageTurn = PageTurn.SLIDE,
    /** Tapping either side goes forward (swipe to go back). */
    val tapForward: Boolean = false,
    /** Screen rotation while reading. Landscape shows two pages side by side. */
    val rotation: Rotation = Rotation.AUTO,
    /** Colour the highlight tool uses (the last one picked). */
    val highlightColor: HighlightColor = HighlightColor.YELLOW,
    /** The tap-zone guide has been shown. */
    val seenTapZones: Boolean = false,
    /** Auto page turn / auto-scroll speed in words per minute; 0 = the reader's measured speed. */
    val autoWpm: Double = 0.0,
    /** Language to translate into, from versions that kept one for all books; "" = the phone's language. */
    val translateTo: String = "",
    /** Language to translate into, by the language of the book ("" when not known). */
    val translateTargets: Map<String, String> = emptyMap(),
    val screenAwake: ScreenAwake = ScreenAwake.MIN10,
    /** The time and battery level at the top of the page while reading. */
    val showClock: Boolean = true,
)

data class Theme(
    val bg: String,
    val text: String,
    val muted: String,
    val chrome: String,
    val border: String,
    val accent: String,
    val dark: Boolean,
) {
    /**
     * The bars and sheets over a page in this theme: the app's cream or olive
     * around white, paper and dark pages; a tinted page keeps bars in its own tint.
     */
    val bars: Theme
        get() = when {
            this == THEMES[ThemeName.LIGHT] || this == THEMES[ThemeName.PAPER] -> Theme("#FFFDF7", "#23301F", "#5F634D", "#FBF4E2", "#D8C9A0", BARS_GREEN, false)
            dark && THEMES.containsValue(this) -> Theme("#12130D", "#F6EFDC", "#BDB69D", "#1D1F16", "#57543F", BARS_PALE_GREEN, true)
            this == THEMES[ThemeName.SEPIA] || this == THEMES[ThemeName.MINT] -> this
            else -> copy(accent = if (dark) BARS_PALE_GREEN else BARS_GREEN)
        }
}

private const val BARS_GREEN = "#2F6B3F"

/** The bars' accent on dark: what's written on it is ink, not white. */
const val BARS_PALE_GREEN = "#A9CF8F"

val THEMES: Map<ThemeName, Theme> = mapOf(
    ThemeName.LIGHT to Theme("#FFFFFF", "#1B1B1B", "#6E6E73", "#F2F2F7", "#D1D1D6", "#2F6FEB", false),
    ThemeName.PAPER to Theme("#FAF7F0", "#2B2A27", "#6E685E", "#EEE8DA", "#D5CCB8", "#3A6FD8", false),
    ThemeName.SEPIA to Theme("#F5EDDC", "#4A3B2A", "#715F49", "#EADCBF", "#CFBD98", "#A0522D", false),
    ThemeName.MINT to Theme("#E9F3EA", "#1F3324", "#566B5B", "#DAE8DD", "#B7CEBD", "#2E7D4F", false),
    ThemeName.GRAY to Theme("#3A3A3D", "#E6E6E6", "#B6B6BA", "#48484C", "#606066", "#7FB2FF", true),
    ThemeName.NIGHT to Theme("#0F1A2A", "#C9D3E0", "#8696B0", "#1A2A40", "#2C4160", "#6EA8FE", true),
    ThemeName.DARK to Theme("#1E1E20", "#D8D8D8", "#9C9CA1", "#2C2C2F", "#48484C", "#6EA8FE", true),
    ThemeName.BLACK to Theme("#000000", "#B9B9B9", "#8A8A8F", "#1C1C1E", "#38383A", "#6EA8FE", true),
)

val BG_SWATCHES = listOf("#FFFFFF", "#FAF7F0", "#F5EDDC", "#EFE6D2", "#E9F3EA", "#E6EEF7", "#F3E8EE", "#3A3A3D", "#2B2B2E", "#0F1A2A", "#1E2A22", "#000000")
val TEXT_SWATCHES = listOf("#000000", "#1B1B1B", "#333333", "#4A3B2A", "#1F3324", "#1E2B44", "#B9B9B9", "#D8D8D8", "#E8E2D0", "#C9D3E0", "#FFFFFF", "#F2C88A")

data class Range(val min: Double, val max: Double)

val FONT_SIZE = Range(12.0, 40.0)
val LINE_SPACING = Range(1.0, 2.4)
val LETTER_SPACING = Range(-0.5, 3.0)
val PARA_SPACING = Range(0.0, 1.5)
val MARGIN = Range(8.0, 56.0)
private val AUTO_WPM = Range(0.0, 2000.0)

val DEFAULT_SETTINGS = ReaderSettings()

private val COLOR = Regex("^#(?:[0-9a-fA-F]{3}|[0-9a-fA-F]{6})$")
/** A language code as a translation target or source ("tr", "zh-CN"). */
private val LANG_CODE = Regex("^[a-z]{2,3}(?:-[A-Za-z]{2,4})?$")

/** Bring settings saved by older versions up to date. */
private fun migrate(raw: JsonObject): JsonObject {
    val s = raw.toMutableMap()
    val justify = (s["justify"] as? JsonPrimitive)?.takeIf { !it.isString }?.booleanOrNull
    if (justify != null && s["align"] == null) s["align"] = JsonPrimitive(if (justify) "justify" else "left")
    s.remove("justify")
    s.remove("volumeKeys")
    // Older versions added half a line between paragraphs when indent was off.
    val indent = (s["indent"] as? JsonPrimitive)?.takeIf { !it.isString }?.booleanOrNull
    if (s["paraSpacing"] == null && indent == false) s["paraSpacing"] = JsonPrimitive(0.5)
    return JsonObject(s)
}

private fun str(v: JsonElement?): String? = (v as? JsonPrimitive)?.takeIf { it.isString }?.content
private fun num(v: JsonElement?): Double? = (v as? JsonPrimitive)?.takeIf { !it.isString }?.doubleOrNull
private fun bool(v: JsonElement?): Boolean? = (v as? JsonPrimitive)?.takeIf { !it.isString }?.booleanOrNull

private fun clamp(v: Double?, r: Range, d: Double): Double = if (v == null || !v.isFinite()) d else minOf(r.max, maxOf(r.min, v))

/** Translation targets by book language: only codes that look like language codes. */
private fun targets(v: JsonElement?): Map<String, String>? {
    val o = v as? JsonObject ?: return null
    val out = LinkedHashMap<String, String>()
    for ((from, to) in o) {
        val t = str(to)
        if ((from == "" || LANG_CODE.matches(from)) && t != null && LANG_CODE.matches(t)) out[from] = t
    }
    return out
}

/**
 * Settings from disk, checked field by field: a damaged file, a value from
 * another version or a hand edit falls back to the default instead of
 * reaching the layout code (an unknown theme name would crash the reader).
 */
fun sanitizeSettings(raw: JsonObject, defaults: ReaderSettings = DEFAULT_SETTINGS): ReaderSettings {
    val d = defaults
    fun <E> choice(key: String, of: (String) -> E?, def: E): E = str(raw[key])?.let(of) ?: def
    fun color(key: String, def: String) = str(raw[key])?.takeIf { COLOR.matches(it) } ?: def
    return ReaderSettings(
        mode = choice("mode", { c -> ReadMode.entries.firstOrNull { it.code == c } }, d.mode),
        theme = choice("theme", ThemeName::of, d.theme),
        customBg = color("customBg", d.customBg),
        customText = color("customText", d.customText),
        autoNight = bool(raw["autoNight"]) ?: d.autoNight,
        nightTheme = choice("nightTheme", ThemeName::of, d.nightTheme),
        font = str(raw["font"]) ?: d.font,
        weight = choice("weight", { c -> Weight.entries.firstOrNull { it.code == c } }, d.weight),
        fontSize = clamp(num(raw["fontSize"]), FONT_SIZE, d.fontSize),
        lineSpacing = clamp(num(raw["lineSpacing"]), LINE_SPACING, d.lineSpacing),
        letterSpacing = clamp(num(raw["letterSpacing"]), LETTER_SPACING, d.letterSpacing),
        paraSpacing = clamp(num(raw["paraSpacing"]), PARA_SPACING, d.paraSpacing),
        margin = clamp(num(raw["margin"]), MARGIN, d.margin),
        align = choice("align", { c -> TextAlign.entries.firstOrNull { it.code == c } }, d.align),
        indent = bool(raw["indent"]) ?: d.indent,
        hyphenate = bool(raw["hyphenate"]) ?: d.hyphenate,
        pageTurn = choice("pageTurn", { c -> PageTurn.entries.firstOrNull { it.code == c } }, d.pageTurn),
        tapForward = bool(raw["tapForward"]) ?: d.tapForward,
        rotation = choice("rotation", { c -> Rotation.entries.firstOrNull { it.code == c } }, d.rotation),
        highlightColor = choice("highlightColor", HighlightColor::of, d.highlightColor),
        seenTapZones = bool(raw["seenTapZones"]) ?: d.seenTapZones,
        autoWpm = clamp(num(raw["autoWpm"]), AUTO_WPM, d.autoWpm),
        translateTo = str(raw["translateTo"]) ?: d.translateTo,
        translateTargets = targets(raw["translateTargets"]) ?: d.translateTargets,
        screenAwake = choice("screenAwake", { c -> ScreenAwake.entries.firstOrNull { it.code == c } }, d.screenAwake),
        showClock = bool(raw["showClock"]) ?: d.showClock,
    )
}

/** First run: the book text starts as large as the phone's own text size setting asks. */
fun firstRunFontSize(scale: Double): Double {
    val s = if (scale.isFinite()) scale else 1.0
    return jsRound(minOf(FONT_SIZE.max, maxOf(DEFAULT_SETTINGS.fontSize, DEFAULT_SETTINGS.fontSize * s))).toDouble()
}

/**
 * The settings, loaded from `file` on first use. `systemDark` and
 * `fontScale` describe the phone, for the first run only.
 */
class SettingsStore(
    private val file: File,
    private val systemDark: () -> Boolean = { false },
    private val fontScale: () -> Double = { 1.0 },
) : Store() {
    @Volatile
    private var settings: ReaderSettings? = null

    fun get(): ReaderSettings {
        settings?.let { return it }
        synchronized(this) {
            settings?.let { return it }
            val saved = readJson(file) { it is JsonObject }?.jsonObject
            // First run: start in a dark theme if the phone is in dark mode, at the phone's text size.
            val first = if (saved != null) DEFAULT_SETTINGS else DEFAULT_SETTINGS.copy(
                theme = if (systemDark()) ThemeName.DARK else ThemeName.LIGHT,
                fontSize = firstRunFontSize(fontScale()),
            )
            val s = if (saved != null) sanitizeSettings(migrate(saved), first) else first
            settings = s
            return s
        }
    }

    fun set(update: (ReaderSettings) -> ReaderSettings) {
        val s = synchronized(this) {
            val next = update(get())
            settings = next
            next
        }
        saveJson(file, ReaderSettings.serializer(), s)
        notifyChanged()
    }

    /** Replace every setting (a restored backup). */
    fun replace(s: ReaderSettings) = set { s }

    /** Reset text and spacing (not colours or page options). */
    fun reset() {
        val d = DEFAULT_SETTINGS
        set {
            it.copy(
                font = d.font, weight = d.weight, fontSize = d.fontSize, lineSpacing = d.lineSpacing,
                letterSpacing = d.letterSpacing, paraSpacing = d.paraSpacing, margin = d.margin, align = d.align,
                indent = d.indent, hyphenate = d.hyphenate,
            )
        }
    }
}

// ---------- colours ----------

private fun rgb(hex: String): IntArray {
    val h = hex.removePrefix("#")
    val full = if (h.length == 3) h.map { "$it$it" }.joinToString("") else h
    val n = full.toIntOrNull(16) ?: 0
    return intArrayOf((n shr 16) and 255, (n shr 8) and 255, n and 255)
}

private fun mix(a: String, b: String, t: Double): String {
    val x = rgb(a)
    val y = rgb(b)
    fun c(i: Int) = jsRound(x[i] + (y[i] - x[i]) * t).toString(16).padStart(2, '0')
    return "#${c(0)}${c(1)}${c(2)}"
}

fun isDarkColor(hex: String): Boolean {
    val (r, g, b) = rgb(hex)
    return 0.2126 * r + 0.7152 * g + 0.0722 * b < 128
}

fun customTheme(bg: String, text: String): Theme {
    val dark = isDarkColor(bg)
    return Theme(
        bg = bg,
        text = text,
        muted = mix(text, bg, 0.38),
        chrome = mix(bg, text, 0.07),
        border = mix(bg, text, 0.2),
        accent = if (dark) "#6EA8FE" else "#2F6FEB",
        dark = dark,
    )
}

fun themeOf(name: ThemeName, s: ReaderSettings): Theme =
    if (name == ThemeName.CUSTOM) customTheme(s.customBg, s.customText) else THEMES.getValue(name)

/** The theme to draw with now, honouring automatic night mode (`systemDark`: the phone is in dark mode). */
fun readerTheme(s: ReaderSettings, systemDark: Boolean): Theme {
    val name = if (s.autoNight && systemDark && !themeOf(s.theme, s).dark) s.nightTheme else s.theme
    return themeOf(name, s)
}

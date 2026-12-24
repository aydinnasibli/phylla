// The little of a book's own CSS the reader honours: italic, bold, small
// capitals, raised and lowered text (vertical-align), centred or
// right-aligned text, and text hidden with display:none. Fonts, sizes,
// colours and margins stay the reader's settings. Selectors are matched as
// far as they're cheap to match while streaming: element names, classes,
// ids, and descendant/child combinations of those; anything else
// (attributes, pseudo-classes, siblings) is left out.
package com.aydinnasibli.phylla.core.engine

/** What a rule or a style="" attribute says, in the terms the converter uses. */
data class Declarations(
    /** Style bits turned on, and turned off (font-style:normal inside italics). */
    val set: Int = 0,
    val clear: Int = 0,
    /** text-align: "c" centre, "r" right, or "l" left/justify (which undoes an inherited centre). */
    val align: String? = null,
    /** display:none (true), or any other display, which undoes a display:none it overrides (false). */
    val hidden: Boolean? = null,
    /** list-style-type, for list numbering ("none", "decimal", "lower-alpha"...). */
    val list: String? = null,
)

/** An element on the way down to the one being styled, for matching descendant selectors. */
class StyledElement(val name: String, val id: String? = null, val classes: List<String> = emptyList())

/**
 * What the open elements have, counted: a descendant selector whose
 * ancestors' classes, ids or names aren't there at all is passed over
 * without walking up the elements (books can leave hundreds unclosed).
 */
class PathIndex {
    private val classes = HashMap<String, Int>()
    private val ids = HashMap<String, Int>()
    private val names = HashMap<String, Int>()

    /** Count an element entering (1) or leaving (-1) the open elements. */
    fun add(e: StyledElement, d: Int) {
        for (c in e.classes) bump(classes, c, d)
        if (!e.id.isNullOrEmpty()) bump(ids, e.id, d)
        if (e.name.isNotEmpty()) bump(names, e.name, d)
    }

    /** Some open element could match `c`. */
    internal fun mayHave(c: CompoundView): Boolean {
        if (c.classes.isNotEmpty()) return (classes[c.classes[0]] ?: 0) > 0
        if (c.id != null) return (ids[c.id] ?: 0) > 0
        return c.name == null || (names[c.name] ?: 0) > 0
    }
}

internal interface CompoundView {
    val name: String?
    val id: String?
    val classes: List<String>
}

private fun bump(map: HashMap<String, Int>, key: String, d: Int) {
    val n = (map[key] ?: 0) + d
    if (n > 0) map[key] = n else map.remove(key)
}

/** How far up a descendant selector looks for its ancestors. */
private const val MAX_DEPTH = 64

val EMPTY_DECLARATIONS = Declarations()

private fun hasEffect(d: Declarations) = d.set != 0 || d.clear != 0 || d.align != null || d.hidden != null || d.list != null

private val IMPORTANT = Regex("!" + JS_SPACE_CLASS + "*important", RegexOption.IGNORE_CASE)
private val LIST_TYPES = setOf(
    "none", "disc", "circle", "square", "decimal", "decimal-leading-zero", "lower-alpha", "upper-alpha", "lower-latin",
    "upper-latin", "lower-roman", "upper-roman",
)

private fun splitWords(value: String): List<String> {
    val out = ArrayList<String>()
    var i = 0
    // value.split(/\s+/): an empty first word when it starts with a space, as in JS.
    val sb = StringBuilder()
    while (i < value.length) {
        val c = value[i]
        if (isJsSpace(c)) {
            out.add(sb.toString())
            sb.setLength(0)
            while (i < value.length && isJsSpace(value[i])) i++
            continue
        }
        sb.append(c)
        i++
    }
    out.add(sb.toString())
    return out
}

/** JavaScript's Number() of a CSS value; NaN when it isn't a number. */
private fun jsNumber(s: String): Double {
    val t = jsTrim(s)
    if (t.isEmpty()) return 0.0
    if (t.startsWith("0x") || t.startsWith("0X")) return t.substring(2).toLongOrNull(16)?.toDouble() ?: Double.NaN
    if (t.any { it != '.' && it != '-' && it != '+' && it != 'e' && it != 'E' && !it.isDigit() }) {
        return if (t == "Infinity" || t == "+Infinity") Double.POSITIVE_INFINITY else if (t == "-Infinity") Double.NEGATIVE_INFINITY else Double.NaN
    }
    return t.toDoubleOrNull() ?: Double.NaN
}

/** Parse declarations ("font-style: italic; text-align: center"), keeping the ones that matter. */
fun parseDeclarations(text: String): Declarations {
    var set = 0
    var clear = 0
    var align: String? = null
    var hidden: Boolean? = null
    var list: String? = null
    for (part in text.split(';')) {
        val colon = part.indexOf(':')
        if (colon < 0) continue
        val prop = jsTrim(part.substring(0, colon)).lowercase()
        val value = jsTrim(IMPORTANT.replaceFirst(part.substring(colon + 1), "")).lowercase()
        when (prop) {
            "font-style" -> if (value == "italic" || value.startsWith("oblique")) {
                set = set or ITALIC
                clear = clear and ITALIC.inv()
            } else if (value == "normal") {
                clear = clear or ITALIC
                set = set and ITALIC.inv()
            }
            "font-weight" -> {
                val n = when (value) {
                    "bold", "bolder" -> 700.0
                    "normal", "lighter" -> 400.0
                    else -> jsNumber(value)
                }
                if (n >= 600) {
                    set = set or BOLD
                    clear = clear and BOLD.inv()
                } else if (n > 0) {
                    clear = clear or BOLD
                    set = set and BOLD.inv()
                }
            }
            "font-variant", "font-variant-caps" -> if (value.contains("small-caps")) {
                set = set or SMALLCAPS
                clear = clear and SMALLCAPS.inv()
            } else if (value == "normal" || value == "none") {
                clear = clear or SMALLCAPS
                set = set and SMALLCAPS.inv()
            }
            "font" -> {
                // The shorthand: "italic bold 1em/1.2 Georgia", "small-caps 90% serif". What
                // it leaves out is reset to normal: "font: 1em serif" inside italics is upright.
                if (value != "inherit" && value != "initial" && value != "unset") {
                    var bits = 0
                    for (word in splitWords(value)) {
                        if (word == "italic" || word == "oblique") bits = bits or ITALIC
                        else if (word == "bold" || word == "bolder" || (word.length == 3 && word[0] in '6'..'9' && word.endsWith("00"))) bits = bits or BOLD
                        else if (word == "small-caps") bits = bits or SMALLCAPS
                    }
                    val all = ITALIC or BOLD or SMALLCAPS
                    set = (set and all.inv()) or bits
                    clear = (clear and bits.inv()) or (bits.inv() and all)
                }
            }
            "text-align" -> {
                // (inherit, unset and match-parent keep what the block inherits.)
                if (value == "center" || value == "-webkit-center") align = "c"
                else if (value == "right" || value == "end") align = "r"
                else if (value == "left" || value == "start" || value == "justify" || value == "initial") align = "l"
            }
            "vertical-align" -> {
                // Raised or lowered by a class rather than <sup>/<sub>: a note's mark, an exponent, a chemical formula.
                if (value == "super" || value == "top") {
                    set = (set and SUB.inv()) or SUP
                    clear = (clear and SUP.inv()) or SUB
                } else if (value == "sub") {
                    set = (set and SUP.inv()) or SUB
                    clear = (clear and SUB.inv()) or SUP
                } else if (value == "baseline") {
                    set = set and (SUP or SUB).inv()
                    clear = clear or SUP or SUB
                }
            }
            "display" -> if (value != "inherit" && value != "initial" && value != "unset") hidden = value == "none"
            "list-style-type", "list-style" -> for (word in splitWords(value)) if (word in LIST_TYPES) list = word
        }
    }
    return Declarations(set, clear, align, hidden, list)
}

/** Merge `d` over `base` (later wins). */
private fun merge(base: Declarations, d: Declarations) = Declarations(
    set = (base.set and d.clear.inv()) or d.set,
    clear = (base.clear and d.set.inv()) or d.clear,
    align = d.align ?: base.align,
    hidden = d.hidden ?: base.hidden,
    list = d.list ?: base.list,
)

/**
 * A character of a class or id name: any letter, in any alphabet (".başlık",
 * "#bölüm1"), a digit, '_' or '-', or an escape: up to six hex digits and
 * the space ending them ("\31 0" is "10"), or one other character ("\:").
 */
private const val NAME_CHAR = "(?:[\\w\\u0080-\\uffff-]|\\\\[0-9a-fA-F]{1,6}$JS_SPACE_CLASS?|\\\\[^\\r\\n\\f0-9a-fA-F])"
private val COMPOUND = Regex("^(\\*|[a-zA-Z][\\w-]*)?((?:[.#]$NAME_CHAR+)*)$")
private val NAME_PIECE = Regex("[.#]$NAME_CHAR+")
private val ESCAPE = Regex("\\\\([0-9a-fA-F]{1,6})$JS_SPACE_CLASS?|\\\\(.)")
private val HEX_ESCAPE = Regex("^[0-9a-fA-F]{1,6}$JS_SPACE_CLASS?")

/** A class or id name as the HTML writes it: its escapes undone. */
private fun unescapeName(name: String): String {
    if (name.indexOf('\\') < 0) return name
    return ESCAPE.replace(name) { m ->
        val hex = m.groups[1]?.value
        if (hex == null) {
            m.groupValues[2]
        } else {
            val cp = hex.toInt(16)
            if (cp != 0 && cp <= 0x10ffff && (cp < 0xd800 || cp > 0xdfff)) String(Character.toChars(cp)) else "�"
        }
    }
}

internal class ParsedCompound(override val name: String?, override val id: String?, override val classes: List<String>) : CompoundView

/** Parse one compound selector; null if it uses anything we don't match. */
private fun compound(text: String): ParsedCompound? {
    val m = COMPOUND.find(text) ?: return null
    val tag = m.groups[1]?.value
    var id: String? = null
    val classes = ArrayList<String>()
    for (piece in NAME_PIECE.findAll(m.groupValues[2])) {
        val v = piece.value
        val name = unescapeName(v.substring(1))
        if (v[0] == '.') classes.add(name) else id = name
    }
    return ParsedCompound(if (tag != null && tag != "*") tag.lowercase() else null, id, classes)
}

/** A selector's compounds and '>' combinators, split at whitespace that isn't part of an escape. */
private fun selectorTokens(text: String): List<String> {
    val tokens = ArrayList<String>()
    val cur = StringBuilder()
    var i = 0
    while (i < text.length) {
        val c = text[i]
        if (c == '\\') {
            // The escape and what it escapes: hex digits and the space after them, or one character.
            val hex = HEX_ESCAPE.find(text.substring(minOf(text.length, i + 1), minOf(text.length, i + 8)))
            val n = hex?.value?.length ?: 1
            cur.append(text, i, minOf(text.length, i + 1 + n))
            i += n
        } else if (c == '>' || c == ' ' || c == '\t' || c == '\n' || c == '\r' || c == '\u000C') {
            if (cur.isNotEmpty()) tokens.add(cur.toString())
            cur.setLength(0)
            if (c == '>') tokens.add(">")
        } else {
            cur.append(c)
        }
        i++
    }
    if (cur.isNotEmpty()) tokens.add(cur.toString())
    return tokens
}

private class ParsedSelector(val parts: List<ParsedCompound>, val child: List<Boolean>, val specificity: Int)

private fun parseSelector(text: String): ParsedSelector? {
    val tokens = selectorTokens(text)
    val parts = ArrayList<ParsedCompound>()
    val child = ArrayList<Boolean>()
    var pendingChild = false
    for (i in tokens.indices.reversed()) {
        val t = tokens[i]
        if (t == ">") {
            if (parts.isEmpty() || pendingChild) return null
            pendingChild = true
            continue
        }
        val c = compound(t) ?: return null
        if (parts.isNotEmpty()) child.add(pendingChild)
        pendingChild = false
        parts.add(c)
    }
    if (parts.isEmpty() || pendingChild) return null
    var specificity = 0
    for (p in parts) specificity += (if (p.id != null) 10000 else 0) + p.classes.size * 100 + (if (p.name != null) 1 else 0)
    return ParsedSelector(parts, child, specificity)
}

private fun matches(c: CompoundView, e: StyledElement): Boolean {
    if (c.name != null && c.name != e.name) return false
    if (c.id != null && c.id != e.id) return false
    for (cls in c.classes) if (cls !in e.classes) return false
    return true
}

internal class SheetRule(
    val parts: List<ParsedCompound>,
    val child: List<Boolean>,
    val specificity: Int,
    val order: Int,
    val decl: Declarations,
)

internal class FoundRule(val rule: SheetRule, val sheet: Int)

/** Rules from one or more style sheets, indexed by what the element itself must have. */
class StyleSheet {
    private val byClass = HashMap<String, MutableList<SheetRule>>()
    private val byId = HashMap<String, MutableList<SheetRule>>()
    private val byName = HashMap<String, MutableList<SheetRule>>()
    private val any = ArrayList<SheetRule>()
    private var count = 0

    val empty: Boolean get() = count == 0

    /** Add the rules of a style sheet; later ones win over earlier ones of the same specificity. */
    fun add(css: String) {
        val text = stripComments(css)
        val len = text.length
        var i = 0
        while (i < len) {
            val c = text[i].code
            if (c <= 32 || c == 125 || c == 59) {
                i++
                continue
            }
            val brace = text.indexOf('{', i)
            if (c == 64) {
                // At-rules are skipped whole: media queries (often for other devices), fonts, pages, imports.
                val semi = text.indexOf(';', i)
                if (brace < 0 || (semi in 0 until brace)) {
                    i = if (semi < 0) len else semi + 1
                    continue
                }
                var depth = 0
                var j = brace
                while (j < len) {
                    val d = text[j].code
                    if (d == 123) depth++ else if (d == 125 && --depth == 0) break
                    j++
                }
                i = j + 1
                continue
            }
            if (brace < 0) break
            val close = text.indexOf('}', brace)
            val head = text.substring(i, brace)
            val decl = parseDeclarations(text.substring(brace + 1, if (close < 0) len else close))
            i = if (close < 0) len else close + 1
            if (!hasEffect(decl)) continue
            for (sel in head.split(',')) {
                val parsed = parseSelector(sel) ?: continue
                val rule = SheetRule(parsed.parts, parsed.child, parsed.specificity, count++, decl)
                val self = parsed.parts[0]
                when {
                    self.classes.isNotEmpty() -> byClass.getOrPut(self.classes[0]) { ArrayList() }.add(rule)
                    self.id != null -> byId.getOrPut(self.id) { ArrayList() }.add(rule)
                    self.name != null -> byName.getOrPut(self.name) { ArrayList() }.add(rule)
                    else -> any.add(rule)
                }
            }
        }
    }

    /** css.replace(/\/\*[\s\S]*?(\*\/|$)/g, ' ') */
    private fun stripComments(css: String): String {
        var at = css.indexOf("/*")
        if (at < 0) return css
        val sb = StringBuilder(css.length)
        var from = 0
        while (at >= 0) {
            sb.append(css, from, at).append(' ')
            val end = css.indexOf("*/", at + 2)
            from = if (end < 0) css.length else end + 2
            at = if (end < 0) -1 else css.indexOf("/*", from)
        }
        sb.append(css, from, css.length)
        return sb.toString()
    }

    /**
     * The rules that apply to element `e` (its ancestors in `path`, outermost
     * first, counted in `index`), added to `out`.
     */
    internal fun collect(e: StyledElement, path: List<StyledElement>, sheet: Int, out: MutableList<FoundRule>, index: PathIndex?) {
        if (count == 0) return
        for (c in e.classes) consider(byClass[c], e, path, sheet, out, index)
        if (e.id != null) consider(byId[e.id], e, path, sheet, out, index)
        consider(byName[e.name], e, path, sheet, out, index)
        if (any.isNotEmpty()) consider(any, e, path, sheet, out, index)
    }

    private fun consider(list: List<SheetRule>?, e: StyledElement, path: List<StyledElement>, sheet: Int, out: MutableList<FoundRule>, index: PathIndex?) {
        if (list == null) return
        for (rule in list) {
            if (!applies(rule, e, path, index)) continue
            if (out.none { it.rule === rule }) out.add(FoundRule(rule, sheet))
        }
    }

    private fun applies(r: SheetRule, e: StyledElement, path: List<StyledElement>, index: PathIndex?): Boolean {
        if (!matches(r.parts[0], e)) return false
        if (r.parts.size == 1) return true
        if (index != null) for (p in 1 until r.parts.size) if (!index.mayHave(r.parts[p])) return false
        // Walk outward through the ancestors for the rest of the selector, not past MAX_DEPTH of them.
        val stop = maxOf(-1, path.size - 1 - MAX_DEPTH)
        var at = path.size - 1
        for (p in 1 until r.parts.size) {
            val child = r.child[p - 1]
            if (child) {
                if (at <= stop || !matches(r.parts[p], path[at])) return false
                at--
            } else {
                while (at > stop && !matches(r.parts[p], path[at])) at--
                if (at <= stop) return false
                at--
            }
        }
        return true
    }
}

/**
 * What a chapter's style sheets (in the order they apply) and the element's
 * own style="" say about element `e`: the most specific rule wins, the later
 * one between equals, and style="" over all of them.
 */
fun styleOf(sheets: List<StyleSheet>, e: StyledElement, path: List<StyledElement>, inline: String?, index: PathIndex? = null): Declarations {
    var d = EMPTY_DECLARATIONS
    if (sheets.isNotEmpty()) {
        val found = ArrayList<FoundRule>()
        for (i in sheets.indices) sheets[i].collect(e, path, i, found, index)
        if (found.size > 1) found.sortWith(compareBy({ it.rule.specificity }, { it.sheet }, { it.rule.order }))
        for (f in found) d = merge(d, f.rule.decl)
    }
    return if (!inline.isNullOrEmpty()) merge(d, parseDeclarations(inline)) else d
}

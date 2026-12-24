import Foundation

// The little of a book's own CSS the reader honours: italic, bold, small
// capitals, raised and lowered text (vertical-align), centred or
// right-aligned text, and text hidden with display:none. Fonts, sizes,
// colours and margins stay the reader's settings. Selectors are matched as
// far as they're cheap to match while streaming: element names, classes,
// ids, and descendant/child combinations of those; anything else
// (attributes, pseudo-classes, siblings) is left out.

public enum TextAlign: Character, Sendable {
    case center = "c"
    case right = "r"
    case left = "l"
}

/// What a rule or a style="" attribute says, in the terms the converter uses.
public struct Declarations: Equatable, Sendable {
    /// Style bits turned on, and turned off (font-style:normal inside italics).
    public var setBits = 0
    public var clearBits = 0
    /// text-align: centre, right, or left/justify (which undoes an inherited centre).
    public var align: TextAlign?
    /// display:none (true), or any other display, which undoes a display:none it overrides (false).
    public var hidden: Bool?
    /// list-style-type, for list numbering ('none', 'decimal', 'lower-alpha'...).
    public var list: String?

    public init(setBits: Int = 0, clearBits: Int = 0, align: TextAlign? = nil, hidden: Bool? = nil, list: String? = nil) {
        self.setBits = setBits
        self.clearBits = clearBits
        self.align = align
        self.hidden = hidden
        self.list = list
    }

    var hasEffect: Bool { setBits != 0 || clearBits != 0 || align != nil || hidden != nil || list != nil }

    public static let empty = Declarations()
}

/// One element of a selector: `p.note.small`, `#x`, `*`.
struct Compound {
    var name: String?
    var id: String?
    var classes: [String] = []
}

final class CssRule {
    /// Compounds from the element itself outward; child[i] joins parts[i] to parts[i + 1].
    let parts: [Compound]
    let child: [Bool]
    let specificity: Int
    let order: Int
    let decl: Declarations

    init(parts: [Compound], child: [Bool], specificity: Int, order: Int, decl: Declarations) {
        self.parts = parts
        self.child = child
        self.specificity = specificity
        self.order = order
        self.decl = decl
    }
}

struct FoundRule {
    let rule: CssRule
    let sheet: Int
}

/// An element on the way down to the one being styled, for matching descendant selectors.
public struct StyledElement: Sendable {
    public var name: String
    public var id: String?
    public var classes: [String]

    public init(name: String, id: String? = nil, classes: [String] = []) {
        self.name = name
        self.id = id
        self.classes = classes
    }
}

/// What the open elements have, counted: a descendant selector whose
/// ancestors' classes, ids or names aren't there at all is passed over
/// without walking up the elements (books can leave hundreds unclosed).
public final class PathIndex {
    private var classes = [String: Int]()
    private var ids = [String: Int]()
    private var names = [String: Int]()

    public init() {}

    /// Count an element entering (1) or leaving (-1) the open elements.
    public func add(_ e: StyledElement, _ d: Int) {
        for c in e.classes { bump(&classes, c, d) }
        if let id = e.id, !id.isEmpty { bump(&ids, id, d) }
        if !e.name.isEmpty { bump(&names, e.name, d) }
    }

    /// Some open element could match `c`.
    func mayHave(_ c: Compound) -> Bool {
        if let first = c.classes.first { return (classes[first] ?? 0) > 0 }
        if let id = c.id { return (ids[id] ?? 0) > 0 }
        guard let name = c.name else { return true }
        return (names[name] ?? 0) > 0
    }

    private func bump(_ map: inout [String: Int], _ key: String, _ d: Int) {
        let n = (map[key] ?? 0) + d
        if n > 0 { map[key] = n } else { map[key] = nil }
    }
}

/// How far up a descendant selector looks for its ancestors.
private let MAX_DEPTH = 64

private let LIST_STYLES: Set<String> = [
    "none", "disc", "circle", "square", "decimal", "decimal-leading-zero", "lower-alpha", "upper-alpha", "lower-latin", "upper-latin",
    "lower-roman", "upper-roman",
]

/// `value.split(/\s+/)`.
func splitSpaces(_ s: String) -> [String] {
    s.split(whereSeparator: { $0.isWhitespace }).map(String.init)
}

/// The first `!important` (any case, any space after the '!') taken out.
private func dropImportant(_ s: String) -> String {
    guard s.contains("!") else { return s }
    let lower = Array(s.lowercased().utf16)
    let units = Array(s.utf16)
    guard lower.count == units.count else { return s }
    let word = Array("important".utf16)
    var i = 0
    while i < units.count {
        if units[i] == 0x21 {
            var j = i + 1
            while j < units.count && isJSSpace(units[j]) { j += 1 }
            if j + word.count <= units.count && Array(lower[j..<(j + word.count)]) == word {
                return String(decoding: units[..<i] + units[(j + word.count)...], as: UTF16.self)
            }
        }
        i += 1
    }
    return s
}

/// Parse declarations ("font-style: italic; text-align: center"), keeping the ones that matter.
public func parseDeclarations(_ text: String) -> Declarations {
    var d = Declarations()
    let B = Style.bold
    let I = Style.italic
    let SC = Style.smallCaps
    let SUP = Style.sup
    let SUB = Style.sub
    for part in text.split(separator: ";", omittingEmptySubsequences: false) {
        guard let colon = part.firstIndex(of: ":") else { continue }
        let prop = String(part[..<colon]).jsTrimmed.lowercased()
        let value = dropImportant(String(part[part.index(after: colon)...])).jsTrimmed.lowercased()
        switch prop {
        case "font-style":
            if value == "italic" || value.hasPrefix("oblique") {
                d.setBits |= I
                d.clearBits &= ~I
            } else if value == "normal" {
                d.clearBits |= I
                d.setBits &= ~I
            }
        case "font-weight":
            let n: Double =
                value == "bold" || value == "bolder" ? 700 : value == "normal" || value == "lighter" ? 400 : (value.isEmpty ? 0 : Double(value) ?? .nan)
            if n >= 600 {
                d.setBits |= B
                d.clearBits &= ~B
            } else if n > 0 {
                d.clearBits |= B
                d.setBits &= ~B
            }
        case "font-variant", "font-variant-caps":
            if value.contains("small-caps") {
                d.setBits |= SC
                d.clearBits &= ~SC
            } else if value == "normal" || value == "none" {
                d.clearBits |= SC
                d.setBits &= ~SC
            }
        case "font":
            // The shorthand: "italic bold 1em/1.2 Georgia", "small-caps 90% serif". What
            // it leaves out is reset to normal: "font: 1em serif" inside italics is upright.
            if value == "inherit" || value == "initial" || value == "unset" { break }
            var bits = 0
            for word in splitSpaces(value) {
                if word == "italic" || word == "oblique" {
                    bits |= I
                } else if word == "bold" || word == "bolder" || (word.count == 3 && word.hasSuffix("00") && "6789".contains(word.first!)) {
                    bits |= B
                } else if word == "small-caps" {
                    bits |= SC
                }
            }
            d.setBits = (d.setBits & ~(I | B | SC)) | bits
            d.clearBits = (d.clearBits & ~bits) | (~bits & (I | B | SC))
        case "text-align":
            // (inherit, unset and match-parent keep what the block inherits.)
            if value == "center" || value == "-webkit-center" {
                d.align = .center
            } else if value == "right" || value == "end" {
                d.align = .right
            } else if value == "left" || value == "start" || value == "justify" || value == "initial" {
                d.align = .left
            }
        case "vertical-align":
            // Raised or lowered by a class rather than <sup>/<sub>: a note's mark, an exponent, a chemical formula.
            if value == "super" || value == "top" {
                d.setBits = (d.setBits & ~SUB) | SUP
                d.clearBits = (d.clearBits & ~SUP) | SUB
            } else if value == "sub" {
                d.setBits = (d.setBits & ~SUP) | SUB
                d.clearBits = (d.clearBits & ~SUB) | SUP
            } else if value == "baseline" {
                d.setBits &= ~(SUP | SUB)
                d.clearBits |= SUP | SUB
            }
        case "display":
            if value != "inherit" && value != "initial" && value != "unset" { d.hidden = value == "none" }
        case "list-style-type", "list-style":
            for word in splitSpaces(value) where LIST_STYLES.contains(word) { d.list = word }
        default:
            break
        }
    }
    return d
}

/// Merge `d` over `base` (later wins).
func mergeDeclarations(_ base: Declarations, _ d: Declarations) -> Declarations {
    Declarations(
        setBits: (base.setBits & ~d.clearBits) | d.setBits,
        clearBits: (base.clearBits & ~d.setBits) | d.clearBits,
        align: d.align ?? base.align,
        hidden: d.hidden ?? base.hidden,
        list: d.list ?? base.list
    )
}

@inline(__always) private func isHexScalar(_ c: Unicode.Scalar) -> Bool {
    (c >= "0" && c <= "9") || (c >= "a" && c <= "f") || (c >= "A" && c <= "F")
}

@inline(__always) private func isWordScalar(_ c: Unicode.Scalar) -> Bool {
    (c >= "0" && c <= "9") || (c >= "a" && c <= "z") || (c >= "A" && c <= "Z") || c == "_"
}

@inline(__always) private func isCssSpace(_ c: Unicode.Scalar) -> Bool {
    c.value < 0x10000 && isJSSpace(UInt16(c.value))
}

/// Length of the escape at `i` (a backslash), or 0 if it isn't one a name may hold:
/// up to six hex digits and one white-space after them, or one other character (not a line break).
private func escapeLength(_ s: [Unicode.Scalar], _ i: Int) -> Int {
    guard i < s.count, s[i] == "\\", i + 1 < s.count else { return 0 }
    var j = i + 1
    if isHexScalar(s[j]) {
        while j < s.count && j < i + 7 && isHexScalar(s[j]) { j += 1 }
        if j < s.count && isCssSpace(s[j]) { j += 1 }
        return j - i
    }
    let c = s[j]
    if c == "\r" || c == "\n" || c == "\u{0C}" { return 0 }
    return 2
}

/// A class or id name as the HTML writes it: its escapes undone.
private func unescapeName(_ name: [Unicode.Scalar]) -> String {
    var out = String.UnicodeScalarView()
    var i = 0
    while i < name.count {
        let c = name[i]
        if c == "\\" && i + 1 < name.count && name[i + 1] != "\n" && name[i + 1] != "\r" {
            if isHexScalar(name[i + 1]) {
                var j = i + 1
                var cp: UInt32 = 0
                while j < name.count && j < i + 7 && isHexScalar(name[j]) {
                    cp = cp * 16 + UInt32(Int(String(name[j]), radix: 16)!)
                    j += 1
                }
                if j < name.count && isCssSpace(name[j]) { j += 1 }
                if cp != 0, cp <= 0x10FFFF, cp < 0xD800 || cp > 0xDFFF, let u = Unicode.Scalar(cp) { out.append(u) } else { out.append("\u{FFFD}") }
                i = j
            } else {
                out.append(name[i + 1])
                i += 2
            }
            continue
        }
        out.append(c)
        i += 1
    }
    return String(out)
}

/// Parse one compound selector; nil if it uses anything we don't match.
private func compound(_ text: String) -> Compound? {
    let s = Array(text.unicodeScalars)
    var i = 0
    var c = Compound()
    if i < s.count && s[i] == "*" {
        i += 1
    } else if i < s.count && ((s[i] >= "a" && s[i] <= "z") || (s[i] >= "A" && s[i] <= "Z")) {
        var j = i + 1
        while j < s.count && (isWordScalar(s[j]) || s[j] == "-") { j += 1 }
        c.name = String(String.UnicodeScalarView(s[i..<j])).lowercased()
        i = j
    }
    while i < s.count {
        let kind = s[i]
        guard kind == "." || kind == "#" else { return nil }
        var j = i + 1
        while j < s.count {
            let ch = s[j]
            if isWordScalar(ch) || ch == "-" || (ch.value >= 0x80 && ch.value <= 0xFFFF) {
                j += 1
            } else if ch.value > 0xFFFF {
                j += 1
            } else if ch == "\\" {
                let n = escapeLength(s, j)
                if n == 0 { break }
                j += n
            } else {
                break
            }
        }
        if j == i + 1 { return nil }
        let name = unescapeName(Array(s[(i + 1)..<j]))
        if kind == "." { c.classes.append(name) } else { c.id = name }
        i = j
    }
    return c
}

/// A selector's compounds and '>' combinators, split at whitespace that isn't part of an escape.
private func selectorTokens(_ text: String) -> [String] {
    var tokens = [String]()
    var cur = String.UnicodeScalarView()
    let s = Array(text.unicodeScalars)
    var i = 0
    while i < s.count {
        let c = s[i]
        if c == "\\" {
            // The escape and what it escapes: hex digits and the space after them, or one character.
            var n = 0
            var j = i + 1
            while j < s.count && n < 6 && isHexScalar(s[j]) {
                j += 1
                n += 1
            }
            if n > 0 {
                if j < s.count && isCssSpace(s[j]) { n += 1 }
            } else {
                n = 1
            }
            let end = min(s.count, i + 1 + n)
            cur.append(contentsOf: s[i..<end])
            i = end
            continue
        }
        if c == ">" || c == " " || c == "\t" || c == "\n" || c == "\r" || c == "\u{0C}" {
            if !cur.isEmpty { tokens.append(String(cur)) }
            cur = String.UnicodeScalarView()
            if c == ">" { tokens.append(">") }
        } else {
            cur.append(c)
        }
        i += 1
    }
    if !cur.isEmpty { tokens.append(String(cur)) }
    return tokens
}

private func parseSelector(_ text: String) -> (parts: [Compound], child: [Bool], specificity: Int)? {
    let tokens = selectorTokens(text)
    var parts = [Compound]()
    var child = [Bool]()
    var pendingChild = false
    for t in tokens.reversed() {
        if t == ">" {
            if parts.isEmpty || pendingChild { return nil }
            pendingChild = true
            continue
        }
        guard let c = compound(t) else { return nil }
        if !parts.isEmpty { child.append(pendingChild) }
        pendingChild = false
        parts.append(c)
    }
    if parts.isEmpty || pendingChild { return nil }
    var specificity = 0
    for p in parts { specificity += (p.id != nil ? 10000 : 0) + p.classes.count * 100 + (p.name != nil ? 1 : 0) }
    return (parts, child, specificity)
}

private func matches(_ c: Compound, _ e: StyledElement) -> Bool {
    if let n = c.name, n != e.name { return false }
    if let id = c.id, id != e.id { return false }
    for cls in c.classes where !e.classes.contains(cls) { return false }
    return true
}

/// `css` with its comments replaced by a space (`/\*[\s\S]*?(\*\/|$)/g`), as UTF-8 bytes.
private func stripComments(_ css: String) -> [UInt8] {
    let b = Array(css.utf8)
    var out = [UInt8]()
    out.reserveCapacity(b.count)
    var i = 0
    while i < b.count {
        if b[i] == 0x2F && i + 1 < b.count && b[i + 1] == 0x2A {
            var j = i + 2
            while j < b.count && !(b[j] == 0x2A && j + 1 < b.count && b[j + 1] == 0x2F) { j += 1 }
            i = j < b.count ? j + 2 : b.count
            out.append(0x20)
            continue
        }
        out.append(b[i])
        i += 1
    }
    return out
}

/// Rules from one or more style sheets, indexed by what the element itself must have.
public final class StyleSheet {
    private var byClass = [String: [CssRule]]()
    private var byId = [String: [CssRule]]()
    private var byName = [String: [CssRule]]()
    private var any = [CssRule]()
    private var count = 0

    public init() {}

    public var isEmpty: Bool { count == 0 }

    /// Add the rules of a style sheet; later ones win over earlier ones of the same specificity.
    public func add(_ css: String) {
        let text = stripComments(css)
        let len = text.count
        func indexOf(_ c: UInt8, _ from: Int) -> Int {
            var j = from
            while j < len {
                if text[j] == c { return j }
                j += 1
            }
            return -1
        }
        var i = 0
        while i < len {
            let c = text[i]
            if c <= 32 || c == 125 || c == 59 {
                i += 1
                continue
            }
            let brace = indexOf(123, i)
            if c == 64 {
                // At-rules are skipped whole: media queries (often for other devices), fonts, pages, imports.
                let semi = indexOf(59, i)
                if brace < 0 || (semi >= 0 && semi < brace) {
                    i = semi < 0 ? len : semi + 1
                    continue
                }
                var depth = 0
                var j = brace
                while j < len {
                    let d = text[j]
                    if d == 123 {
                        depth += 1
                    } else if d == 125 {
                        depth -= 1
                        if depth == 0 { break }
                    }
                    j += 1
                }
                i = j + 1
                continue
            }
            if brace < 0 { break }
            let close = indexOf(125, brace)
            let head = String(decoding: text[i..<brace], as: UTF8.self)
            let decl = parseDeclarations(String(decoding: text[(brace + 1)..<(close < 0 ? len : close)], as: UTF8.self))
            i = close < 0 ? len : close + 1
            if !decl.hasEffect { continue }
            for sel in head.split(separator: ",", omittingEmptySubsequences: false) {
                guard let parsed = parseSelector(String(sel)) else { continue }
                let rule = CssRule(parts: parsed.parts, child: parsed.child, specificity: parsed.specificity, order: count, decl: decl)
                count += 1
                let me = parsed.parts[0]
                if let first = me.classes.first {
                    byClass[first, default: []].append(rule)
                } else if let id = me.id {
                    byId[id, default: []].append(rule)
                } else if let name = me.name {
                    byName[name, default: []].append(rule)
                } else {
                    any.append(rule)
                }
            }
        }
    }

    /// The rules that apply to element `e` (its ancestors in `path`, outermost first, counted in `index`), added to `out`.
    func collect(_ e: StyledElement, _ path: [StyledElement], _ sheet: Int, _ out: inout [FoundRule], _ index: PathIndex?) {
        if count == 0 { return }
        for c in e.classes { consider(byClass[c], e, path, sheet, &out, index) }
        if let id = e.id { consider(byId[id], e, path, sheet, &out, index) }
        consider(byName[e.name], e, path, sheet, &out, index)
        if !any.isEmpty { consider(any, e, path, sheet, &out, index) }
    }

    private func consider(_ list: [CssRule]?, _ e: StyledElement, _ path: [StyledElement], _ sheet: Int, _ out: inout [FoundRule], _ index: PathIndex?) {
        guard let list else { return }
        for rule in list {
            if !applies(rule, e, path, index) { continue }
            if !out.contains(where: { $0.rule === rule }) { out.append(FoundRule(rule: rule, sheet: sheet)) }
        }
    }

    private func applies(_ r: CssRule, _ e: StyledElement, _ path: [StyledElement], _ index: PathIndex?) -> Bool {
        if !matches(r.parts[0], e) { return false }
        if r.parts.count == 1 { return true }
        if let index {
            for p in 1..<r.parts.count where !index.mayHave(r.parts[p]) { return false }
        }
        // Walk outward through the ancestors for the rest of the selector, not past MAX_DEPTH of them.
        let stop = max(-1, path.count - 1 - MAX_DEPTH)
        var at = path.count - 1
        for p in 1..<r.parts.count {
            if r.child[p - 1] {
                if at <= stop || !matches(r.parts[p], path[at]) { return false }
                at -= 1
            } else {
                while at > stop && !matches(r.parts[p], path[at]) { at -= 1 }
                if at <= stop { return false }
                at -= 1
            }
        }
        return true
    }
}

/// What a chapter's style sheets (in the order they apply) and the element's
/// own style="" say about element `e`: the most specific rule wins, the later
/// one between equals, and style="" over all of them.
public func styleOf(_ sheets: [StyleSheet], _ e: StyledElement, _ path: [StyledElement], _ inline: String?, _ index: PathIndex? = nil) -> Declarations {
    var d = Declarations.empty
    if !sheets.isEmpty {
        var found = [FoundRule]()
        for (i, s) in sheets.enumerated() { s.collect(e, path, i, &found, index) }
        if found.count > 1 {
            found.sort {
                if $0.rule.specificity != $1.rule.specificity { return $0.rule.specificity < $1.rule.specificity }
                if $0.sheet != $1.sheet { return $0.sheet < $1.sheet }
                return $0.rule.order < $1.rule.order
            }
        }
        for f in found { d = mergeDeclarations(d, f.rule.decl) }
    }
    if let inline, !inline.isEmpty { return mergeDeclarations(d, parseDeclarations(inline)) }
    return d
}

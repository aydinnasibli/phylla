import Foundation

// A small, forgiving, streaming XML/HTML tokenizer. Feed it string slices of
// any size; it emits tags and text as soon as they are complete. It never
// builds a DOM, so a 100 MB chapter costs no more memory than a 100 KB one.
// Malformed markup (common in ebooks) degrades to text instead of throwing.
//
// It scans UTF-8 bytes: every delimiter it looks for is ASCII, so a cut at
// one never splits a character, and no Character indexing is needed.

public protocol MarkupHandler: AnyObject {
    func open(_ name: String, _ attrs: [String: String], _ selfClosing: Bool)
    func close(_ name: String)
    func text(_ text: String)
    /// The content of a <style> or <script> element, as is (no tags, no entities), in pieces.
    func raw(_ text: String)
}

public extension MarkupHandler {
    func raw(_ text: String) {}
}

// The HTML 4 named entities (as HTML5 decodes them), and a few later ones
// ebooks use. Names are case-sensitive: &Omega; is Ω, &omega; is ω.
private let ENTITIES: [String: String] = {
    var m = [String: String]()
    func ch(_ u: Int) -> String { String(Unicode.Scalar(UInt32(u))!) }
    // Latin-1: &nbsp; to &yuml; are U+00A0..U+00FF in order.
    let latin =
        "nbsp iexcl cent pound curren yen brvbar sect uml copy ordf laquo not shy reg macr deg plusmn sup2 sup3 acute micro para middot cedil sup1 ordm raquo frac14 frac12 frac34 iquest Agrave Aacute Acirc Atilde Auml Aring AElig Ccedil Egrave Eacute Ecirc Euml Igrave Iacute Icirc Iuml ETH Ntilde Ograve Oacute Ocirc Otilde Ouml times Oslash Ugrave Uacute Ucirc Uuml Yacute THORN szlig agrave aacute acirc atilde auml aring aelig ccedil egrave eacute ecirc euml igrave iacute icirc iuml eth ntilde ograve oacute ocirc otilde ouml divide oslash ugrave uacute ucirc uuml yacute thorn yuml"
    for (i, name) in latin.split(separator: " ").enumerated() { m[String(name)] = ch(0xA0 + i) }
    // Greek: &Alpha; to &Omega; and &alpha; to &omega; follow the Unicode order (there's no capital final sigma).
    let greek = "Alpha Beta Gamma Delta Epsilon Zeta Eta Theta Iota Kappa Lambda Mu Nu Xi Omicron Pi Rho - Sigma Tau Upsilon Phi Chi Psi Omega"
    for (i, name) in greek.split(separator: " ").enumerated() where name != "-" {
        m[String(name)] = ch(0x391 + i)
        m[name.lowercased()] = ch(0x3B1 + i)
    }
    let pairs =
        "quot:22 amp:26 apos:27 lt:3c gt:3e QUOT:22 AMP:26 LT:3c GT:3e COPY:a9 REG:ae "
        + "OElig:152 oelig:153 Scaron:160 scaron:161 Yuml:178 fnof:192 circ:2c6 tilde:2dc sigmaf:3c2 thetasym:3d1 upsih:3d2 piv:3d6 "
        + "ensp:2002 emsp:2003 thinsp:2009 hairsp:200a ZeroWidthSpace:200b zwnj:200c zwj:200d lrm:200e rlm:200f hyphen:2010 "
        + "ndash:2013 mdash:2014 horbar:2015 lsquo:2018 rsquo:2019 sbquo:201a ldquo:201c rdquo:201d bdquo:201e dagger:2020 Dagger:2021 "
        + "bull:2022 hellip:2026 permil:2030 prime:2032 Prime:2033 lsaquo:2039 rsaquo:203a oline:203e frasl:2044 euro:20ac "
        + "image:2111 weierp:2118 real:211c trade:2122 alefsym:2135 frac13:2153 frac23:2154 frac15:2155 frac16:2159 frac18:215b "
        + "frac38:215c frac58:215d frac78:215e larr:2190 uarr:2191 rarr:2192 darr:2193 harr:2194 crarr:21b5 lArr:21d0 uArr:21d1 "
        + "rArr:21d2 dArr:21d3 hArr:21d4 forall:2200 part:2202 exist:2203 empty:2205 nabla:2207 isin:2208 notin:2209 ni:220b "
        + "prod:220f sum:2211 minus:2212 lowast:2217 radic:221a prop:221d infin:221e ang:2220 and:2227 or:2228 cap:2229 cup:222a "
        + "int:222b there4:2234 sim:223c cong:2245 asymp:2248 ne:2260 equiv:2261 le:2264 ge:2265 sub:2282 sup:2283 nsub:2284 "
        + "sube:2286 supe:2287 oplus:2295 otimes:2297 perp:22a5 sdot:22c5 lceil:2308 rceil:2309 lfloor:230a rfloor:230b "
        + "lang:27e8 rang:27e9 loz:25ca spades:2660 clubs:2663 hearts:2665 diams:2666"
    for pair in pairs.split(separator: " ") {
        let p = pair.split(separator: ":")
        m[String(p[0])] = ch(Int(p[1], radix: 16)!)
    }
    return m
}()

// &#128; to &#159; name the windows-1252 characters there, as old HTML meant them (&#150; is an en dash).
private let C1: [Int] =
    "20ac 81 201a 192 201e 2026 2020 2021 2c6 2030 160 2039 152 8d 17d 8f 90 2018 2019 201c 201d 2022 2013 2014 2dc 2122 161 203a 153 9d 17e 178"
    .split(separator: " ").map { Int($0, radix: 16)! }

@inline(__always) private func isAsciiLetter(_ c: UInt8) -> Bool { (c | 32) >= 97 && (c | 32) <= 122 }
@inline(__always) private func isDigit(_ c: UInt8) -> Bool { c >= 48 && c <= 57 }
@inline(__always) private func isHex(_ c: UInt8) -> Bool { isDigit(c) || ((c | 32) >= 97 && (c | 32) <= 102) }
@inline(__always) func isAsciiSpace(_ c: UInt8) -> Bool { c == 32 || (c >= 9 && c <= 13) }

/// `&name;`, `&#nn;` and `&#xhh;` replaced by their characters; unknown names kept as written.
public func decodeEntities(_ s: String) -> String {
    var str = s
    let hasAmp = str.withUTF8 { $0.contains(0x26) }
    if !hasAmp { return s }
    let b = Array(s.utf8)
    var out = [UInt8]()
    out.reserveCapacity(b.count)
    var i = 0
    let n = b.count
    while i < n {
        let c = b[i]
        if c != 0x26 {
            out.append(c)
            i += 1
            continue
        }
        // &(#[xX][0-9a-fA-F]+|#[0-9]+|[a-zA-Z][a-zA-Z0-9]*);
        var j = i + 1
        var replacement: String?
        if j < n && b[j] == 0x23 {
            j += 1
            let hex = j < n && (b[j] == 0x78 || b[j] == 0x58)
            if hex { j += 1 }
            let start = j
            while j < n && (hex ? isHex(b[j]) : isDigit(b[j])) { j += 1 }
            if j > start && j < n && b[j] == 0x3B {
                var cp = 0
                for k in start..<j {
                    let d = b[k]
                    let v = isDigit(d) ? Int(d - 48) : Int((d | 32) - 87)
                    cp = cp * (hex ? 16 : 10) + v
                    if cp > 0x10FFFF { cp = 0x110000 }
                }
                if cp >= 0x80 && cp <= 0x9F { cp = C1[cp - 0x80] }
                if cp == 0 || cp > 0x10FFFF || (cp >= 0xD800 && cp <= 0xDFFF) {
                    replacement = "\u{FFFD}"
                } else {
                    replacement = String(Unicode.Scalar(UInt32(cp))!)
                }
            }
        } else if j < n && isAsciiLetter(b[j]) {
            let start = j
            while j < n && (isAsciiLetter(b[j]) || isDigit(b[j])) { j += 1 }
            if j < n && b[j] == 0x3B {
                let name = String(decoding: b[start..<j], as: UTF8.self)
                if let e = ENTITIES[name] { replacement = e } else { replacement = nil }
                if replacement == nil {
                    // Unknown: kept as written, and the match (with its ';') is consumed as JavaScript's replace does.
                    out.append(contentsOf: b[i...j])
                    i = j + 1
                    continue
                }
            }
        }
        if let r = replacement {
            out.append(contentsOf: Array(r.utf8))
            i = j + 1
        } else {
            out.append(c)
            i += 1
        }
    }
    return String(decoding: out, as: UTF8.self)
}

/// Elements whose content is raw text that must not be tokenized: HTML's (FB2 has none, its <style> holds text).
public let HTML_RAW_TEXT: Set<String> = ["script", "style"]
// Tags longer than this (an image embedded as a data: URI, a huge SVG path)
// aren't buffered: the tag is skipped up to its closing '>'.
private let MAX_TAG = 64 * 1024

private func localName(_ qname: [UInt8]) -> String {
    let i = qname.firstIndex(of: 0x3A)
    let part = i.map { Array(qname[($0 + 1)...]) } ?? qname
    if !part.contains(where: { $0 >= 0x80 || ($0 >= 65 && $0 <= 90) }) {
        return String(decoding: part, as: UTF8.self)
    }
    return String(decoding: part, as: UTF8.self).lowercased()
}

public final class MarkupTokenizer {
    private var buf: [UInt8] = []
    private var pos = 0
    /// Inside <script>/<style>: the element's name, matched by its closing tag (any case, optional namespace prefix).
    private var raw: [UInt8]?
    /// Skipping an oversized tag: the quote character we're inside, or 0.
    private var skipping: UInt8?
    /// Inside a comment, CDATA section or declaration: what ends it, and
    /// whether its content is text. Searched for as the input arrives, so one
    /// that never ends costs no more than reading past it.
    private var until: (end: [UInt8], text: Bool)?
    private unowned let h: MarkupHandler
    private let rawText: Set<String>

    /// `rawText`: the elements whose content isn't markup (see HTML_RAW_TEXT).
    public init(_ h: MarkupHandler, rawText: Set<String> = HTML_RAW_TEXT) {
        self.h = h
        self.rawText = rawText
    }

    public func feed(_ chunk: String) {
        if pos < buf.count {
            if pos > 0 { buf.removeSubrange(0..<pos) }
            buf.append(contentsOf: chunk.utf8)
        } else {
            buf = Array(chunk.utf8)
        }
        pos = 0
        run(false)
    }

    public func end() {
        run(true)
        buf = []
        pos = 0
    }

    private func str(_ a: Int, _ b: Int) -> String {
        String(decoding: buf[a..<b], as: UTF8.self)
    }

    private func emitText(_ a: Int, _ b: Int) {
        if b > a { h.text(decodeEntities(str(a, b))) }
    }

    /// Back from `i` to the start of the character it's in.
    private func charStart(_ i: Int) -> Int {
        var i = i
        while i > 0 && i < buf.count && buf[i] & 0xC0 == 0x80 { i -= 1 }
        return i
    }

    private func indexOf(_ c: UInt8, _ from: Int) -> Int {
        var i = from
        let n = buf.count
        while i < n {
            if buf[i] == c { return i }
            i += 1
        }
        return -1
    }

    private func indexOf(_ s: [UInt8], _ from: Int) -> Int {
        let n = buf.count
        let m = s.count
        var i = from
        while i + m <= n {
            if buf[i] == s[0] {
                var k = 1
                while k < m && buf[i + k] == s[k] { k += 1 }
                if k == m { return i }
            }
            i += 1
        }
        return -1
    }

    private func startsWith(_ s: [UInt8], at p: Int) -> Bool {
        if p + s.count > buf.count { return false }
        for k in 0..<s.count where buf[p + k] != s[k] { return false }
        return true
    }

    /// `</(?:[^\s>/:]+:)?name(?=[\s>/])`, any case, from `from`; -1 when there's none.
    private func findRawClose(_ name: [UInt8], _ from: Int) -> Int {
        let n = buf.count
        var i = from
        while i + 1 < n {
            if buf[i] == 0x3C && buf[i + 1] == 0x2F {
                if matchesRawName(name, i + 2) { return i }
                // With a prefix: up to the first ':' through name characters.
                var j = i + 2
                while j < n {
                    let c = buf[j]
                    if isAsciiSpace(c) || c == 0x3E || c == 0x2F || c == 0x3A { break }
                    j += 1
                }
                if j > i + 2 && j < n && buf[j] == 0x3A && matchesRawName(name, j + 1) { return i }
            }
            i += 1
        }
        return -1
    }

    private func matchesRawName(_ name: [UInt8], _ at: Int) -> Bool {
        let n = buf.count
        if at + name.count >= n { return false }
        for k in 0..<name.count where buf[at + k] | 32 != name[k] { return false }
        let after = buf[at + name.count]
        return isAsciiSpace(after) || after == 0x3E || after == 0x2F
    }

    private static let commentOpen = Array("<!--".utf8)
    private static let cdataOpen = Array("<![CDATA[".utf8)
    private static let commentEnd = Array("-->".utf8)
    private static let cdataEnd = Array("]]>".utf8)
    private static let declEnd = Array(">".utf8)

    private func run(_ final: Bool) {
        let len = buf.count
        var pos = self.pos
        while pos < len {
            if let name = raw {
                let close = findRawClose(name, pos)
                // Keep enough to see a closing tag cut in half by the next chunk.
                let stop = close >= 0 ? close : final ? len : max(pos, charStart(len - 64))
                if stop > pos { h.raw(str(pos, stop)) }
                pos = stop
                if close < 0 { break }
                raw = nil
                continue
            }
            if let u = until {
                let at = indexOf(u.end, pos)
                // Keep what could be the start of the end marker cut off by the next chunk.
                let stop = at >= 0 ? at : final ? len : max(pos, charStart(len - u.end.count + 1))
                if u.text && stop > pos { h.text(str(pos, stop)) }
                pos = stop
                if at < 0 { break }
                pos += u.end.count
                until = nil
                continue
            }
            if var quote = skipping {
                var i = pos
                while i < len {
                    let c = buf[i]
                    if quote != 0 {
                        if c == quote { quote = 0 }
                    } else if c == 34 || c == 39 {
                        quote = c
                    } else if c == 62 {
                        break
                    }
                    i += 1
                }
                if i == len {
                    skipping = quote
                    pos = len
                    break
                }
                skipping = nil
                pos = i + 1
                continue
            }
            let lt = indexOf(0x3C, pos)
            if lt == -1 {
                if final {
                    emitText(pos, len)
                    pos = len
                } else {
                    // Hold back a possibly cut-off entity like "&mda".
                    var cut = len
                    var amp = len - 1
                    while amp >= 0 && buf[amp] != 0x26 { amp -= 1 }
                    if amp >= pos && len - amp < 12 && indexOf(0x3B, amp) == -1 { cut = amp }
                    emitText(pos, cut)
                    pos = cut
                }
                break
            }
            if lt > pos {
                emitText(pos, lt)
                pos = lt
            }
            if pos + 1 >= len {
                if final {
                    h.text("<")
                    pos = len
                }
                break
            }
            let next = buf[pos + 1]
            if next == 33 || next == 63 {
                // Wait for enough input to tell a comment or CDATA section from other declarations.
                if !final && len - pos < 9 {
                    let rest = Array(buf[pos..<len])
                    let c4 = Array(rest.prefix(4))
                    if Self.commentOpen.starts(with: c4) || Self.cdataOpen.starts(with: rest) { break }
                }
                if startsWith(Self.commentOpen, at: pos) {
                    until = (Self.commentEnd, false)
                    pos += 4
                } else if startsWith(Self.cdataOpen, at: pos) {
                    until = (Self.cdataEnd, true)
                    pos += 9
                } else {
                    // <!DOCTYPE ...>, <?xml ...?>
                    until = (Self.declEnd, false)
                    pos += 2
                }
                continue
            }
            let isTagStart = next == 47 || isAsciiLetter(next) || next == 95 || next > 127
            if !isTagStart {
                h.text("<")
                pos += 1
                continue
            }
            let end = findTagEnd(pos + 1)
            if end == -2 {
                h.text("<")
                pos += 1
                continue
            }
            if end == -1 {
                if final {
                    h.text("<")
                    pos += 1
                    continue
                }
                if len - pos > MAX_TAG {
                    skipping = 0
                    pos += 1
                    continue
                }
                break
            }
            self.pos = pos
            tag(pos + 1, end)
            pos = end + 1
        }
        self.pos = pos
    }

    /// Index of the '>' closing the tag, -1 if not buffered yet, -2 if it isn't a tag.
    private func findTagEnd(_ from: Int) -> Int {
        var quote: UInt8 = 0
        var i = from
        let n = buf.count
        while i < n {
            let c = buf[i]
            if quote != 0 {
                if c == quote { quote = 0 }
            } else if c == 34 || c == 39 {
                quote = c
            } else if c == 62 {
                return i
            } else if c == 60 {
                // A new tag started before this one closed: the '<' we saw was text.
                return -2
            }
            i += 1
        }
        return -1
    }

    private func tag(_ a: Int, _ b: Int) {
        var inner = Array(buf[a..<b])
        if inner.first == 0x2F {
            // localName(inner.slice(1).trim().split(/\s/)[0])
            var i = 1
            while i < inner.count && isAsciiSpace(inner[i]) { i += 1 }
            var j = i
            while j < inner.count && !isAsciiSpace(inner[j]) { j += 1 }
            let name = localName(Array(inner[i..<j]))
            if !name.isEmpty { h.close(name) }
            return
        }
        var selfClosing = false
        if inner.last == 0x2F {
            selfClosing = true
            inner.removeLast()
        }
        var e = 0
        while e < inner.count && !isAsciiSpace(inner[e]) && inner[e] != 0x2F && inner[e] != 0x3E { e += 1 }
        if e == 0 { return }
        let name = localName(Array(inner[0..<e]))
        let attrs = parseAttributes(inner, from: e)
        h.open(name, attrs, selfClosing)
        if selfClosing {
            h.close(name)
        } else if rawText.contains(name) {
            raw = Array(name.utf8)
        }
    }
}

/// `([^\s=/"']+)(?:\s*=\s*(?:"([^"]*)"|'([^']*)'|([^\s"'>]+)))?`, all matches, names lower-cased.
private func parseAttributes(_ s: [UInt8], from: Int) -> [String: String] {
    var attrs = [String: String]()
    let n = s.count
    var i = from
    @inline(__always) func isNameChar(_ c: UInt8) -> Bool {
        !(isAsciiSpace(c) || c == 0x3D || c == 0x2F || c == 0x22 || c == 0x27)
    }
    while i < n {
        if !isNameChar(s[i]) {
            i += 1
            continue
        }
        let ns = i
        while i < n && isNameChar(s[i]) { i += 1 }
        let name = String(decoding: s[ns..<i], as: UTF8.self).lowercased()
        var value = ""
        var j = i
        while j < n && isAsciiSpace(s[j]) { j += 1 }
        if j < n && s[j] == 0x3D {
            j += 1
            while j < n && isAsciiSpace(s[j]) { j += 1 }
            if j < n && (s[j] == 0x22 || s[j] == 0x27) {
                let q = s[j]
                var k = j + 1
                while k < n && s[k] != q { k += 1 }
                if k < n {
                    value = String(decoding: s[(j + 1)..<k], as: UTF8.self)
                    i = k + 1
                }
            } else if j < n && s[j] != 0x3E {
                var k = j
                while k < n && !isAsciiSpace(s[k]) && s[k] != 0x22 && s[k] != 0x27 && s[k] != 0x3E { k += 1 }
                if k > j {
                    value = String(decoding: s[j..<k], as: UTF8.self)
                    i = k
                }
            }
        }
        attrs[name] = decodeEntities(value)
    }
    return attrs
}

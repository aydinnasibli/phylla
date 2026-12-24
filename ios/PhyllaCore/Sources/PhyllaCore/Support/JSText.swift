import Foundation

// Offsets that cross the page boundary or are stored (block offsets,
// highlight ranges, positions) are JavaScript string indices: UTF-16 code
// units. These helpers keep that arithmetic, and JavaScript's idea of white
// space, in one place.

/// JavaScript's `\s` (and `trim()`), for one UTF-16 unit.
@inline(__always)
public func isJSSpace(_ c: UInt16) -> Bool {
    if c <= 32 { return c == 32 || (c >= 9 && c <= 13) }
    if c < 0xA0 { return false }
    return c == 0xA0 || c == 0x1680 || (c >= 0x2000 && c <= 0x200A) || c == 0x2028 || c == 0x2029 || c == 0x202F
        || c == 0x205F || c == 0x3000 || c == 0xFEFF
}

public extension String {
    /// Length in UTF-16 code units, as JavaScript counts it.
    @inline(__always) var jsLength: Int { utf16.count }

    /// `slice(from, to)` with UTF-16 offsets, clamped like JavaScript's.
    func jsSlice(_ from: Int, _ to: Int? = nil) -> String {
        let n = utf16.count
        let a = from < 0 ? max(0, n + from) : min(from, n)
        let b = to.map { $0 < 0 ? max(0, n + $0) : min($0, n) } ?? n
        if b <= a { return "" }
        if a == 0 && b == n { return self }
        if isASCIIFast {
            let u = utf8
            let i = u.index(u.startIndex, offsetBy: a)
            let j = u.index(i, offsetBy: b - a)
            return String(self[i..<j])
        }
        // A cut through a surrogate pair leaves JavaScript a lone half; here it becomes U+FFFD.
        return String(decoding: Array(utf16)[a..<b], as: UTF16.self)
    }

    /// The UTF-16 unit at `i` (JavaScript `charCodeAt`), or nil past the end.
    func jsCharCode(at i: Int) -> UInt16? {
        guard i >= 0 else { return nil }
        let u = utf16
        guard i < u.count else { return nil }
        return u[u.index(u.startIndex, offsetBy: i)]
    }

    /// All bytes are ASCII (cheap for short strings; a scan otherwise).
    var isASCIIFast: Bool {
        var s = self
        return s.withUTF8 { buf in
            for b in buf where b >= 0x80 { return false }
            return true
        }
    }

    /// JavaScript `trim()`.
    var jsTrimmed: String {
        let u = Array(utf16)
        var a = 0
        var b = u.count
        while a < b && isJSSpace(u[a]) { a += 1 }
        while b > a && isJSSpace(u[b - 1]) { b -= 1 }
        if a == 0 && b == u.count { return self }
        return String(decoding: u[a..<b], as: UTF16.self)
    }

    /// JavaScript `trimStart()`.
    var jsTrimmedStart: String {
        let u = Array(utf16)
        var a = 0
        while a < u.count && isJSSpace(u[a]) { a += 1 }
        return a == 0 ? self : String(decoding: u[a...], as: UTF16.self)
    }

    /// JavaScript `trimEnd()`.
    var jsTrimmedEnd: String {
        let u = Array(utf16)
        var b = u.count
        while b > 0 && isJSSpace(u[b - 1]) { b -= 1 }
        return b == u.count ? self : String(decoding: u[..<b], as: UTF16.self)
    }

    /// `replace(/\s+/g, ' ')`.
    var jsCollapsedSpaces: String {
        let u = Array(utf16)
        var out = [UInt16]()
        out.reserveCapacity(u.count)
        var i = 0
        var changed = false
        while i < u.count {
            if isJSSpace(u[i]) {
                var j = i + 1
                while j < u.count && isJSSpace(u[j]) { j += 1 }
                if j - i > 1 || u[i] != 32 { changed = true }
                out.append(32)
                i = j
            } else {
                out.append(u[i])
                i += 1
            }
        }
        return changed ? String(decoding: out, as: UTF16.self) : self
    }

    /// `replace(/\s+/g, ' ').trim()`.
    var jsSquashed: String { jsCollapsedSpaces.jsTrimmed }

    /// Has a character that isn't JavaScript white space (`/\S/.test`).
    var hasNonSpace: Bool {
        for c in utf16 where !isJSSpace(c) { return true }
        return false
    }

    /// `indexOf` in UTF-16 units; -1 when not found.
    func jsIndexOf(_ needle: String, from: Int = 0) -> Int {
        let h = Array(utf16)
        let n = Array(needle.utf16)
        return utf16IndexOf(h, n, from: from)
    }

    /// `lastIndexOf` in UTF-16 units; -1 when not found.
    func jsLastIndexOf(_ needle: String, from: Int? = nil) -> Int {
        let h = Array(utf16)
        let n = Array(needle.utf16)
        return utf16LastIndexOf(h, n, from: from ?? h.count)
    }

    /// Composed form (NFC).
    var nfc: String { precomposedStringWithCanonicalMapping }
}

/// `String(decoding: units, as: UTF16.self)`, lone surrogates becoming U+FFFD
/// the same way. The standard library decodes UTF-16 through an unspecialised
/// slow path that took most of a big TXT book's conversion time.
func utf16String(_ units: UnsafeBufferPointer<UInt16>) -> String {
    let n = units.count
    if n == 0 { return "" }
    // At most 3 UTF-8 bytes per unit (a surrogate pair is 4 for 2).
    return String(unsafeUninitializedCapacity: n * 3) { out in
        var o = 0
        var i = 0
        while i < n {
            let c = units[i]
            if c < 0x80 {
                out[o] = UInt8(c)
                o += 1
                i += 1
                continue
            }
            if c < 0x800 {
                out[o] = 0xC0 | UInt8(c >> 6)
                out[o + 1] = 0x80 | UInt8(c & 0x3F)
                o += 2
                i += 1
                continue
            }
            if c >= 0xD800 && c <= 0xDBFF && i + 1 < n && units[i + 1] >= 0xDC00 && units[i + 1] <= 0xDFFF {
                let v = 0x10000 + ((UInt32(c) - 0xD800) << 10) + (UInt32(units[i + 1]) - 0xDC00)
                out[o] = 0xF0 | UInt8(v >> 18)
                out[o + 1] = 0x80 | UInt8((v >> 12) & 0x3F)
                out[o + 2] = 0x80 | UInt8((v >> 6) & 0x3F)
                out[o + 3] = 0x80 | UInt8(v & 0x3F)
                o += 4
                i += 2
                continue
            }
            let v: UInt16 = c >= 0xD800 && c <= 0xDFFF ? 0xFFFD : c
            out[o] = 0xE0 | UInt8(v >> 12)
            out[o + 1] = 0x80 | UInt8((v >> 6) & 0x3F)
            out[o + 2] = 0x80 | UInt8(v & 0x3F)
            o += 3
            i += 1
        }
        return o
    }
}

func utf16String(_ units: [UInt16]) -> String { units.withUnsafeBufferPointer { utf16String($0) } }
func utf16String(_ units: ArraySlice<UInt16>) -> String { units.withUnsafeBufferPointer { utf16String($0) } }

/// First index of `needle` in `hay` at or after `from`; -1 when there's none.
func utf16IndexOf(_ hay: [UInt16], _ needle: [UInt16], from: Int = 0) -> Int {
    let n = needle.count
    let start = max(0, from)
    if n == 0 { return min(start, hay.count) }
    if hay.count < n { return -1 }
    let first = needle[0]
    var i = start
    let last = hay.count - n
    while i <= last {
        if hay[i] == first {
            var k = 1
            while k < n && hay[i + k] == needle[k] { k += 1 }
            if k == n { return i }
        }
        i += 1
    }
    return -1
}

/// Last index of `needle` in `hay` at or before `from`; -1 when there's none.
func utf16LastIndexOf(_ hay: [UInt16], _ needle: [UInt16], from: Int) -> Int {
    let n = needle.count
    var i = min(from, hay.count - n)
    while i >= 0 {
        var k = 0
        while k < n && hay[i + k] == needle[k] { k += 1 }
        if k == n { return i }
        i -= 1
    }
    return -1
}

/// JavaScript's `Number.prototype.toString(36)` for non-negative integers.
func base36(_ n: UInt64) -> String {
    String(n, radix: 36)
}

/// A number as `JSON.stringify` writes it.
func jsNumberString(_ d: Double) -> String {
    if d.isNaN || d.isInfinite { return "null" }
    if d == d.rounded() && abs(d) < 1e21 {
        if abs(d) < 9.0e15 { return String(Int64(d)) }
    }
    var s = "\(d)"
    // Swift writes exponents as "1e-07"; JavaScript as "1e-7".
    if let e = s.firstIndex(where: { $0 == "e" }) {
        var mant = String(s[..<e])
        var exp = String(s[s.index(after: e)...])
        if mant.hasSuffix(".0") { mant.removeLast(2) }
        var sign = "+"
        if exp.hasPrefix("-") { sign = "-"; exp.removeFirst() } else if exp.hasPrefix("+") { exp.removeFirst() }
        while exp.count > 1 && exp.hasPrefix("0") { exp.removeFirst() }
        s = mant + "e" + sign + exp
    }
    return s
}

/// JavaScript's `parseInt(s, 10)`: leading white space, a sign, then digits; nil (NaN) without any.
public func jsParseInt(_ s: String?) -> Int? {
    guard let s else { return nil }
    let u = Array(s.utf16)
    var i = 0
    while i < u.count && isJSSpace(u[i]) { i += 1 }
    var neg = false
    if i < u.count && (u[i] == 0x2B || u[i] == 0x2D) {
        neg = u[i] == 0x2D
        i += 1
    }
    let start = i
    var n = 0
    while i < u.count && u[i] >= 0x30 && u[i] <= 0x39 {
        if n < 1_000_000_000_000 { n = n * 10 + Int(u[i] - 0x30) }
        i += 1
    }
    if i == start { return nil }
    return neg ? -n : n
}

/// The runs of ASCII word characters (`\w`) in `s`, as JavaScript's `\b...\b` sees words.
func asciiWords(_ s: String) -> [Substring] {
    var out = [Substring]()
    var start: String.Index?
    let u = s.utf8
    var j = u.startIndex
    while j < u.endIndex {
        let c = u[j]
        let w = (c >= 0x30 && c <= 0x39) || (c >= 0x41 && c <= 0x5A) || (c >= 0x61 && c <= 0x7A) || c == 0x5F
        if w {
            if start == nil { start = j }
        } else if let s0 = start {
            out.append(s[s0..<j])
            start = nil
        }
        j = u.index(after: j)
    }
    if let s0 = start { out.append(s[s0..<u.endIndex]) }
    return out
}

@inline(__always) private func isAsciiWordByte(_ c: UInt8) -> Bool {
    (c >= 0x30 && c <= 0x39) || (c >= 0x41 && c <= 0x5A) || (c >= 0x61 && c <= 0x7A) || c == 0x5F
}

/// `/\bword\b/` (with `i`: any case), for a `word` that starts and ends with word characters.
func hasWord(_ s: String, _ word: String, ignoreCase: Bool = false) -> Bool {
    let h = Array((ignoreCase ? s.lowercased() : s).utf8)
    let w = Array((ignoreCase ? word.lowercased() : word).utf8)
    if w.isEmpty || h.count < w.count { return false }
    var i = 0
    while i + w.count <= h.count {
        if h[i] == w[0] && (i == 0 || !isAsciiWordByte(h[i - 1])) {
            var k = 1
            while k < w.count && h[i + k] == w[k] { k += 1 }
            if k == w.count && (i + k == h.count || !isAsciiWordByte(h[i + k])) { return true }
        }
        i += 1
    }
    return false
}

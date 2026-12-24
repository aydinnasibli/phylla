import Foundation

// The size of an SVG picture, from its own markup: the system image loaders
// can't open SVG files, though the reader's page shows them.

/// CSS lengths in an SVG's width and height, in pixels (relative ones can't be told here).
private let UNITS: [String: Double] = ["": 1, "px": 1, "pt": 4.0 / 3, "pc": 16, "in": 96, "cm": 96 / 2.54, "mm": 96 / 25.4, "em": 16, "ex": 8]

/// /^\s*([\d.]+(?:e[-+]?\d+)?)\s*([a-z]*)\s*$/i
private func length(_ v: String?) -> Double? {
    guard let v else { return nil }
    let u = Array(v.jsTrimmed.utf8)
    var i = 0
    while i < u.count && ((u[i] >= 0x30 && u[i] <= 0x39) || u[i] == 0x2E) { i += 1 }
    if i == 0 { return nil }
    var numEnd = i
    if i < u.count && (u[i] == 0x65 || u[i] == 0x45) {
        var j = i + 1
        if j < u.count && (u[j] == 0x2D || u[j] == 0x2B) { j += 1 }
        let d0 = j
        while j < u.count && u[j] >= 0x30 && u[j] <= 0x39 { j += 1 }
        if j > d0 {
            numEnd = j
            i = j
        }
    }
    var k = i
    while k < u.count && isJSSpace(UInt16(u[k])) { k += 1 }
    let unitStart = k
    while k < u.count && ((u[k] >= 0x41 && u[k] <= 0x5A) || (u[k] >= 0x61 && u[k] <= 0x7A)) { k += 1 }
    if k != u.count { return nil }
    let num = String(decoding: u[0..<numEnd], as: UTF8.self)
    let unitName = String(decoding: u[unitStart..<k], as: UTF8.self).lowercased()
    // Number("1.2.3") is NaN, as Double() is nil.
    guard let n = jsNumber(num), let unit = UNITS[unitName] else { return nil }
    let r = n * unit
    return r.isFinite && r > 0 ? r : nil
}

/// Number(s) for a plain decimal (with "." alone or "1." allowed, as JS does).
private func jsNumber(_ s: String) -> Double? {
    if s == "." { return nil }
    if let d = Double(s) { return d }
    if s.hasSuffix(".") { return Double(s.dropLast()) }
    if s.hasPrefix(".") { return Double("0" + s) }
    return nil
}

/// Width and height of an SVG from the start of its file (its <svg> tag):
/// the width and height it gives, completed from its viewBox's proportions,
/// or the viewBox alone. nil if it says neither.
public func svgSize(_ head: String) -> (width: Double, height: Double)? {
    let hu = Array(head.utf16)
    var tag: String?
    // /<svg\b[^>]*>/i
    var i = 0
    while i + 4 <= hu.count {
        if hu[i] == 0x3C && (hu[i + 1] | 0x20) == 0x73 && (hu[i + 2] | 0x20) == 0x76 && (hu[i + 3] | 0x20) == 0x67 {
            let after = i + 4
            if after < hu.count {
                let c = hu[after]
                if (c >= 0x30 && c <= 0x39) || (c >= 0x41 && c <= 0x5A) || (c >= 0x61 && c <= 0x7A) || c == 0x5F {
                    i += 1
                    continue
                }
            }
            guard let close = hu[after...].firstIndex(of: 0x3E) else { return nil }
            tag = String(decoding: hu[i...close], as: UTF16.self)
            break
        }
        i += 1
    }
    guard let tag else { return nil }
    let t = Array(String(tag).utf16)
    let lt = Array(String(tag).lowercased().utf16)
    // /\s<name>\s*=\s*(?:"([^"]*)"|'([^']*)')/i: the first place that matches.
    func attr(_ name: String) -> String? {
        let n = Array(name.lowercased().utf16)
        guard lt.count == t.count, n.count < t.count else { return nil }
        var i = 1
        while i + n.count <= t.count {
            if isJSSpace(t[i - 1]) && Array(lt[i..<(i + n.count)]) == n {
                var j = i + n.count
                while j < t.count && isJSSpace(t[j]) { j += 1 }
                if j < t.count && t[j] == 0x3D {
                    j += 1
                    while j < t.count && isJSSpace(t[j]) { j += 1 }
                    if j < t.count && (t[j] == 0x22 || t[j] == 0x27) {
                        let q = t[j]
                        if let end = t[(j + 1)...].firstIndex(of: q) {
                            return String(decoding: t[(j + 1)..<end], as: UTF16.self)
                        }
                    }
                }
            }
            i += 1
        }
        return nil
    }
    let box = attr("viewBox")?.jsTrimmed.utf16.split(whereSeparator: { $0 == 0x2C || isJSSpace($0) }).map { jsNumber(String(decoding: Array($0), as: UTF16.self)) ?? .nan }
    let bw = box != nil && box!.count == 4 && box![2] > 0 ? box![2] : nil
    let bh = box != nil && box!.count == 4 && box![3] > 0 ? box![3] : nil
    var w = length(attr("width"))
    var h = length(attr("height"))
    if let ww = w, h == nil, let bw, let bh { h = (ww * bh) / bw }
    if let hh = h, w == nil, let bw, let bh { w = (hh * bw) / bh }
    if w == nil || h == nil {
        guard let bw, let bh else { return nil }
        w = bw
        h = bh
    }
    return (jsRound(w!), jsRound(h!))
}

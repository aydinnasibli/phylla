import Foundation

// Streaming text decoders. Books arrive in whatever encoding the author's
// tool produced (lots of FB2/TXT files are still windows-1251, Turkish ones
// windows-1254), and we decode them a slice at a time so a huge file never
// has to sit in memory as one string.

public enum TextEncoding: String, Sendable, CaseIterable {
    case utf8 = "utf-8"
    case utf16le = "utf-16le"
    case utf16be = "utf-16be"
    case windows1251 = "windows-1251"
    case windows1252 = "windows-1252"
    case windows1254 = "windows-1254"
    case koi8r = "koi8-r"

    var isWide: Bool { self == .utf16le || self == .utf16be }
}

public protocol StreamDecoder: AnyObject {
    /// Decode the next slice. Incomplete multi-byte sequences are carried over.
    func decode(_ bytes: [UInt8]) -> String
    /// Flush anything still buffered.
    func end() -> String
}

// Characters for bytes 0x80..0xFF, 4 hex digits each.
private let TABLES: [TextEncoding: String] = [
    .windows1251:
        "04020403201a0453201e20262020202120ac203004092039040a040c040b040f045220182019201c201d202220132014fffd21220459203a045a045c045b045f00a0040e045e040800a4049000a600a7040100a9040400ab00ac00ad00ae040700b000b104060456049100b500b600b704512116045400bb04580405045504570410041104120413041404150416041704180419041a041b041c041d041e041f0420042104220423042404250426042704280429042a042b042c042d042e042f0430043104320433043404350436043704380439043a043b043c043d043e043f0440044104420443044404450446044704480449044a044b044c044d044e044f",
    .windows1252:
        "20acfffd201a0192201e20262020202102c62030016020390152fffd017dfffdfffd20182019201c201d20222013201402dc21220161203a0153fffd017e017800a000a100a200a300a400a500a600a700a800a900aa00ab00ac00ad00ae00af00b000b100b200b300b400b500b600b700b800b900ba00bb00bc00bd00be00bf00c000c100c200c300c400c500c600c700c800c900ca00cb00cc00cd00ce00cf00d000d100d200d300d400d500d600d700d800d900da00db00dc00dd00de00df00e000e100e200e300e400e500e600e700e800e900ea00eb00ec00ed00ee00ef00f000f100f200f300f400f500f600f700f800f900fa00fb00fc00fd00fe00ff",
    // Turkish. ISO-8859-9 is the same outside 0x80..0x9F, which it leaves to control characters.
    .windows1254:
        "20acfffd201a0192201e20262020202102c62030016020390152fffdfffdfffdfffd20182019201c201d20222013201402dc21220161203a0153fffdfffd017800a000a100a200a300a400a500a600a700a800a900aa00ab00ac00ad00ae00af00b000b100b200b300b400b500b600b700b800b900ba00bb00bc00bd00be00bf00c000c100c200c300c400c500c600c700c800c900ca00cb00cc00cd00ce00cf011e00d100d200d300d400d500d600d700d800d900da00db00dc0130015e00df00e000e100e200e300e400e500e600e700e800e900ea00eb00ec00ed00ee00ef011f00f100f200f300f400f500f600f700f800f900fa00fb00fc0131015f00ff",
    .koi8r:
        "25002502250c251025142518251c2524252c2534253c258025842588258c2590259125922593232025a02219221a22482264226500a0232100b000b200b700f725502551255204512553255425552556255725582559255a255b255c255d255e255f25602561040125622563256425652566256725682569256a256b256c00a9044e0430043104460434043504440433044504380439043a043b043c043d043e043f044f044004410442044304360432044c044b04370448044d04490447044a042e0410041104260414041504240413042504180419041a041b041c041d041e041f042f042004210422042304160412042c042b04170428042d04290427042a",
]

/// Each byte's character as UTF-8 bytes, for one one-byte encoding.
private final class ByteTable: Sendable {
    let utf8: [[UInt8]]
    init(_ enc: TextEncoding) {
        let hex = Array(TABLES[enc]!.utf8)
        var t = [[UInt8]]()
        for i in 0..<256 {
            if i < 128 {
                t.append([UInt8(i)])
                continue
            }
            let k = (i - 128) * 4
            let code = UInt32(String(decoding: hex[k..<k + 4], as: UTF8.self), radix: 16)!
            t.append(Array(String(Unicode.Scalar(code)!).utf8))
        }
        utf8 = t
    }
}

private let byteTables: [TextEncoding: ByteTable] = {
    var out = [TextEncoding: ByteTable]()
    for e in [TextEncoding.windows1251, .windows1252, .windows1254, .koi8r] { out[e] = ByteTable(e) }
    return out
}()

final class SingleByteDecoder: StreamDecoder {
    private let t: [[UInt8]]
    init(_ enc: TextEncoding) { t = byteTables[enc]!.utf8 }

    func decode(_ bytes: [UInt8]) -> String {
        var out = [UInt8]()
        out.reserveCapacity(bytes.count + bytes.count / 2)
        for b in bytes {
            if b < 0x80 { out.append(b) } else { out.append(contentsOf: t[Int(b)]) }
        }
        return String(decoding: out, as: UTF8.self)
    }

    func end() -> String { "" }
}

public final class Utf8Decoder: StreamDecoder {
    private var carry: [UInt8] = []

    public init() {}

    public func decode(_ input: [UInt8]) -> String {
        var bytes = input
        if !carry.isEmpty {
            bytes = carry + input
            carry = []
        }
        // Leave a trailing incomplete sequence for the next call.
        var end = bytes.count
        var back = 1
        while back <= 3 && end - back >= 0 {
            let b = bytes[end - back]
            if b & 0xC0 != 0x80 {
                let need = b >= 0xF0 ? 4 : b >= 0xE0 ? 3 : b >= 0xC0 ? 2 : 1
                if need > back {
                    carry = Array(bytes[(end - back)...])
                    end -= back
                }
                break
            }
            back += 1
        }
        return decodeUtf8(bytes, 0, end)
    }

    public func end() -> String {
        let c = carry
        carry = []
        return c.isEmpty ? "" : decodeUtf8(c)
    }
}

/// UTF-8 as browsers decode it: a broken sequence becomes one U+FFFD per
/// maximal subpart and the byte that broke it starts afresh, so a stray byte
/// never swallows the letter after it. (Swift's own UTF-8 repair is the same.)
public func decodeUtf8(_ bytes: [UInt8], _ start: Int = 0, _ end: Int? = nil) -> String {
    let e = end ?? bytes.count
    if start == 0 && e == bytes.count { return String(decoding: bytes, as: UTF8.self) }
    return String(decoding: bytes[start..<e], as: UTF8.self)
}

final class Utf16Decoder: StreamDecoder {
    private var carry: UInt8?
    private let le: Bool
    init(le: Bool) { self.le = le }

    func decode(_ input: [UInt8]) -> String {
        var bytes = input
        if let c = carry {
            bytes = [c] + input
            carry = nil
        }
        let pairs = bytes.count >> 1
        if bytes.count & 1 == 1 { carry = bytes[bytes.count - 1] }
        var codes = [UInt16](repeating: 0, count: pairs)
        for i in 0..<pairs {
            let a = UInt16(bytes[i * 2])
            let b = UInt16(bytes[i * 2 + 1])
            codes[i] = le ? a | (b << 8) : (a << 8) | b
        }
        return utf16String(codes)
    }

    func end() -> String { "" }
}

/// A decoder for `enc`. (`native` is kept for parity with the TypeScript API: there is only one kind here.)
public func createDecoder(_ enc: TextEncoding, _ native: Bool = true) -> StreamDecoder {
    switch enc {
    case .utf8: return Utf8Decoder()
    case .utf16le: return Utf16Decoder(le: true)
    case .utf16be: return Utf16Decoder(le: false)
    default: return SingleByteDecoder(enc)
    }
}

// Encoding names as files write them, with everything but letters and digits
// left out ("ISO_8859-9" -> "iso88599"): the labels browsers accept.
private let LABELS: [String: TextEncoding] = {
    var out = [String: TextEncoding]()
    let list: [(TextEncoding, String)] = [
        (.utf8, "utf8 unicode11utf8 unicode20utf8 xunicode20utf8"),
        (.utf16le, "utf16 utf16le unicode ucs2 iso10646ucs2 csunicode unicodefeff"),
        (.utf16be, "utf16be unicodefffe"),
        (.windows1251, "windows1251 cp1251 xcp1251 win1251"),
        (.windows1252, "windows1252 cp1252 xcp1252 win1252 iso88591 iso885911987 latin1 l1 usascii ascii ansix341968 cp819 ibm819 csisolatin1 isoir100"),
        (.windows1254, "windows1254 cp1254 xcp1254 win1254 iso88599 iso885991989 latin5 l5 isoir148 csisolatin5"),
        (.koi8r, "koi8r koi8 koi cskoi8r koi8u koi8ru"),
    ]
    for (enc, names) in list {
        for n in names.split(separator: " ") { out[String(n)] = enc }
    }
    return out
}()

/// The encoding an encoding label names; nil if it isn't one we know.
public func normalizeEncoding(_ label: String?) -> TextEncoding? {
    guard let label, !label.isEmpty else { return nil }
    var key = ""
    for ch in label.lowercased().unicodeScalars where (ch >= "a" && ch <= "z") || (ch >= "0" && ch <= "9") {
        key.unicodeScalars.append(ch)
    }
    return LABELS[key]
}

public func detectBom(_ bytes: [UInt8]) -> (enc: TextEncoding, skip: Int)? {
    if byteAt(bytes, 0) == 0xEF && byteAt(bytes, 1) == 0xBB && byteAt(bytes, 2) == 0xBF { return (.utf8, 3) }
    if byteAt(bytes, 0) == 0xFF && byteAt(bytes, 1) == 0xFE { return (.utf16le, 2) }
    if byteAt(bytes, 0) == 0xFE && byteAt(bytes, 1) == 0xFF { return (.utf16be, 2) }
    return nil
}

/// What a sample of bytes looks like, for guessing its encoding.
struct ByteStats {
    var bytes = 0
    /// Bytes 0x80 and up.
    var high = 0
    /// ASCII letters.
    var latin = 0
    /// High bytes in runs of three or more: Cyrillic words in a one-byte encoding.
    var runs = 0
    /// Well-formed UTF-8 multi-byte sequences, and bytes that can't be UTF-8.
    var utf8 = 0
    var bad = 0
    var zeroEven = 0
    var zeroOdd = 0
    var counts = [Int](repeating: 0, count: 256)

    /// Add a sample, in one pass. One cut from the middle of a file (`mid`)
    /// may start inside a UTF-8 sequence; any sample may end inside one.
    /// Neither counts as bad.
    mutating func add(_ bytes: [UInt8], mid: Bool = false) {
        let n = bytes.count
        var i = 0
        if mid { while i < n && i < 3 && bytes[i] & 0xC0 == 0x80 { i += 1 } }
        if self.bytes == 0 {
            for j in 0..<min(n, 4096) where bytes[j] == 0 {
                if j & 1 == 1 { zeroOdd += 1 } else { zeroEven += 1 }
            }
        }
        self.bytes += n - i
        var run = 0
        // UTF-8: continuation bytes still needed, and the range the next one must be in.
        var need = 0
        var lo: UInt8 = 0x80
        var hi: UInt8 = 0xBF
        while i < n {
            let b = bytes[i]
            i += 1
            if need > 0 {
                if b >= lo && b <= hi {
                    lo = 0x80
                    hi = 0xBF
                    need -= 1
                    if need == 0 { utf8 += 1 }
                    high += 1
                    counts[Int(b)] += 1
                    run += 1
                    continue
                }
                // Broken off: this byte starts afresh.
                bad += 1
                need = 0
                lo = 0x80
                hi = 0xBF
            }
            if b < 0x80 {
                if run >= 3 { runs += run }
                run = 0
                if (b | 32) >= 97 && (b | 32) <= 122 { latin += 1 }
                continue
            }
            high += 1
            counts[Int(b)] += 1
            run += 1
            if b >= 0xC2 && b <= 0xDF {
                need = 1
            } else if b >= 0xE0 && b <= 0xEF {
                need = 2
                if b == 0xE0 { lo = 0xA0 } else if b == 0xED { hi = 0x9F }
            } else if b >= 0xF0 && b <= 0xF4 {
                need = 3
                if b == 0xF0 { lo = 0x90 } else if b == 0xF4 { hi = 0x8F }
            } else {
                bad += 1
            }
        }
        if run >= 3 { runs += run }
    }

    /// Plausibly UTF-8: no bytes that can't be, or so few next to the
    /// well-formed multi-byte characters that they're damage rather than
    /// another encoding.
    var isUtf8: Bool { bad == 0 || bad * 8 <= utf8 }

    /// Clearly UTF-8 whatever a declaration says.
    var surelyUtf8: Bool { utf8 >= 4 && bad * 8 <= utf8 }

    /// In windows-1254 these bytes are ğ Ğ ı İ ş Ş; in windows-1252 the rarely used ð Ð ý Ý þ Þ.
    var looksTurkish: Bool {
        let c = counts
        let tr = c[0xD0] + c[0xDD] + c[0xDE] + c[0xF0] + c[0xFD] + c[0xFE]
        // Icelandic (the other language using ð ý þ) also has plenty of æ á ó ú, which Turkish never uses.
        let icelandic = c[0xE6] + c[0xE1] + c[0xF3] + c[0xFA]
        return tr >= 3 && Double(tr) > Double(high) * 0.2 && Double(icelandic) < Double(high) * 0.1
    }

    var singleByte: TextEncoding {
        // Cyrillic text in a one-byte encoding: most letters are high bytes,
        // and they come in whole words.
        let share = Double(high) / Double(max(1, high + latin))
        if share > 0.4 || (share > 0.15 && Double(runs) > Double(high) * 0.5) {
            // Lower case is more common: 0xE0..0xFF in windows-1251, 0xC0..0xDF in koi8-r.
            var upperHalf = 0
            var lowerHalf = 0
            for b in 0xC0..<0xE0 { lowerHalf += counts[b] }
            for b in 0xE0...0xFF { upperHalf += counts[b] }
            return upperHalf >= lowerHalf ? .windows1251 : .koi8r
        }
        return looksTurkish ? .windows1254 : .windows1252
    }

    /// UTF-16 without BOM: lots of zero bytes in alternating positions.
    var utf16: TextEncoding? {
        let lim = Double(min(bytes, 4096))
        if Double(zeroOdd) > lim / 4 && Double(zeroEven) < lim / 50 { return .utf16le }
        if Double(zeroEven) > lim / 4 && Double(zeroOdd) < lim / 50 { return .utf16be }
        return nil
    }

    var guess: TextEncoding { utf16 ?? (isUtf8 ? .utf8 : singleByte) }

    /// Plainly not UTF-8: many bytes that can't be UTF-8, and far more of them
    /// than well-formed characters. `whole`: the sample is all the rest of the
    /// file, so a few are enough.
    func plainlyNotUtf8(whole: Bool) -> Bool {
        bad > utf8 * 8 && (bad >= 16 || (whole && bad >= 3 && utf8 == 0))
    }
}

/// Plausible UTF-8 throughout (a sequence cut off at the very end is allowed).
public func looksLikeUtf8(_ bytes: [UInt8]) -> Bool {
    var s = ByteStats()
    s.add(bytes)
    return s.bad == 0
}

/// Best guess for plain text without a BOM, from its start and, for a big
/// file, samples from further in (a file can open with pages of plain ASCII).
public func sniffEncoding(_ sample: [UInt8], _ more: [[UInt8]] = []) -> TextEncoding {
    if let bom = detectBom(sample) { return bom.enc }
    var s = ByteStats()
    s.add(sample)
    for m in more { s.add(m, mid: true) }
    return s.guess
}

/// The encoding labels markup declares near its start: `<?xml encoding>`, and an HTML `<meta charset>`.
public func declaredEncodings(_ head: [UInt8]) -> (xml: String?, meta: String?) {
    // A Latin-1 view of the first bytes (zero bytes of UTF-16 dropped), lower-cased where it's matched.
    var chars = [UInt8]()
    for b in head.prefix(2048) where b != 0 { chars.append(b) }
    let s = String(decoding: chars.map { $0 < 0x80 ? $0 : 0x3F }, as: UTF8.self)
    var xml: String?
    var meta: String?
    // ^\s*<\?xml[^>]*encoding\s*=\s*["']([^"']+)["']
    let t = s.drop(while: { $0 == " " || $0 == "\t" || $0 == "\n" || $0 == "\r" || $0 == "\u{0C}" })
    if t.hasPrefix("<?xml") {
        let decl = t[t.startIndex..<(t.firstIndex(of: ">") ?? t.endIndex)]
        if let r = decl.range(of: "encoding") {
            var rest = decl[r.upperBound...].drop(while: { $0.isWhitespace })
            if rest.first == "=" {
                rest = rest.dropFirst().drop(while: { $0.isWhitespace })
                if let q = rest.first, q == "\"" || q == "'" {
                    let body = rest.dropFirst()
                    if let end = body.firstIndex(where: { $0 == "\"" || $0 == "'" }), end > body.startIndex {
                        xml = String(body[..<end])
                    }
                }
            }
        }
    }
    // <meta\b[^>]*?charset\s*=\s*["']?\s*([A-Za-z0-9._:-]+)  (case-insensitive)
    let lower = s.lowercased()
    var from = lower.startIndex
    while meta == nil, let m = lower.range(of: "<meta", range: from..<lower.endIndex) {
        from = m.upperBound
        if let next = lower[m.upperBound...].first, next.isLetter || next.isNumber || next == "_" { continue }
        let tagEnd = lower[m.upperBound...].firstIndex(of: ">") ?? lower.endIndex
        guard let cs = lower.range(of: "charset", range: m.upperBound..<tagEnd) else { continue }
        var i = cs.upperBound
        while i < lower.endIndex, lower[i].isWhitespace { i = lower.index(after: i) }
        guard i < lower.endIndex, lower[i] == "=" else { continue }
        i = lower.index(after: i)
        while i < lower.endIndex, lower[i].isWhitespace { i = lower.index(after: i) }
        if i < lower.endIndex, lower[i] == "\"" || lower[i] == "'" { i = lower.index(after: i) }
        while i < lower.endIndex, lower[i].isWhitespace { i = lower.index(after: i) }
        var j = i
        while j < lower.endIndex, let a = lower[j].asciiValue,
            (a >= 0x30 && a <= 0x39) || (a >= 0x61 && a <= 0x7A) || a == 0x2E || a == 0x5F || a == 0x3A || a == 0x2D
        {
            j = lower.index(after: j)
        }
        if j > i {
            // The label as written (the case doesn't matter to normalizeEncoding).
            let start = s.index(s.startIndex, offsetBy: lower.distance(from: lower.startIndex, to: i))
            let end = s.index(start, offsetBy: lower.distance(from: i, to: j))
            meta = String(s[start..<end])
        }
    }
    return (xml, meta)
}

/// Where the first byte above ASCII is (the length if there's none), and the ASCII before it as text.
private func asciiPrefix(_ bytes: [UInt8]) -> (at: Int, text: String) {
    var at = bytes.count
    for (i, b) in bytes.enumerated() where b >= 0x80 {
        at = i
        break
    }
    return (at, String(decoding: bytes[0..<at], as: UTF8.self))
}

/// The encoding of an XML or HTML file, from what it declares and a sample
/// of its bytes from the first one above ASCII on. A one-byte encoding its
/// XML declaration names holds unless the bytes are plainly UTF-8 (Turkish
/// labelled Latin-1 is read as Turkish). Otherwise it's UTF-8, as XML has it,
/// unless the bytes are plainly not; then a <meta charset> (which XHTML
/// doesn't go by) or a guess from the bytes says which one-byte encoding.
private func markupChoice(_ xml: TextEncoding?, _ meta: TextEncoding?, _ s: ByteStats, whole: Bool) -> TextEncoding {
    func turkish(_ e: TextEncoding) -> TextEncoding { e == .windows1252 && s.looksTurkish ? .windows1254 : e }
    if let xml, xml != .utf8, !xml.isWide { return s.surelyUtf8 ? .utf8 : turkish(xml) }
    if !s.plainlyNotUtf8(whole: whole) { return .utf8 }
    if let meta, meta != .utf8, !meta.isWide { return turkish(meta) }
    return s.singleByte
}

public final class MarkupDecoder: StreamDecoder {
    /// Bytes held back: the first ones, until the declarations can be read; then the sample being judged.
    private var held: [UInt8] = []
    private var started = false
    private var judging = false
    private var xml: TextEncoding?
    private var meta: TextEncoding?
    private var d: StreamDecoder?
    /// The encoding chosen, once it has been.
    public private(set) var encoding: TextEncoding?
    /// How many bytes from the first one above ASCII the choice is made on.
    private let probe: Int

    public init(probe: Int = 16 * 1024) { self.probe = probe }

    public func decode(_ bytes: [UInt8]) -> String {
        if let d { return d.decode(bytes) }
        if !started {
            held.append(contentsOf: bytes)
            return held.count >= 2048 ? start() : ""
        }
        if judging {
            held.append(contentsOf: bytes)
            return held.count >= probe ? judge(whole: false) : ""
        }
        return ascii(bytes)
    }

    public func end() -> String {
        var s = started ? "" : start()
        if d == nil { s += judge(whole: true) }
        return s + d!.end()
    }

    private func take() -> [UInt8] {
        let all = held
        held = []
        return all
    }

    private func use(_ enc: TextEncoding, _ bytes: [UInt8]) -> String {
        encoding = enc
        let dec = createDecoder(enc)
        d = dec
        return dec.decode(bytes)
    }

    private func start() -> String {
        started = true
        let all = take()
        if let bom = detectBom(all) { return use(bom.enc, Array(all[bom.skip...])) }
        // UTF-16 without a BOM: markup starts with "<" or a space, so one of the first two bytes is zero.
        if all.count > 1 && (all[0] == 0 || all[1] == 0) {
            var s = ByteStats()
            s.add(Array(all.prefix(4096)))
            if let e = s.utf16 { return use(e, all) }
        }
        let labels = declaredEncodings(all)
        xml = normalizeEncoding(labels.xml)
        meta = normalizeEncoding(labels.meta)
        return ascii(all)
    }

    /// ASCII passes through; from the first byte above it, the bytes are held to choose the encoding by.
    private func ascii(_ bytes: [UInt8]) -> String {
        let (at, text) = asciiPrefix(bytes)
        if at == bytes.count { return text }
        judging = true
        held.append(contentsOf: bytes[at...])
        return text + (held.count >= probe ? judge(whole: false) : "")
    }

    private func judge(whole: Bool) -> String {
        let sample = take()
        if xml == nil || xml == .utf8 || xml!.isWide {
            // Nearly always: UTF-8, read as such without a hitch. Only damage calls for a closer look.
            let dec = createDecoder(.utf8)
            let text = dec.decode(sample)
            if !containsReplacement(text) {
                encoding = .utf8
                d = dec
                return text
            }
            var s = ByteStats()
            s.add(sample)
            let enc = markupChoice(xml, meta, s, whole: whole)
            if enc == .utf8 {
                encoding = enc
                d = dec
                return text
            }
            return use(enc, sample)
        }
        var s = ByteStats()
        s.add(sample)
        return use(markupChoice(xml, meta, s, whole: whole), sample)
    }
}

/// The text has a U+FFFD in it (UTF-8 EF BF BD).
func containsReplacement(_ s: String) -> Bool {
    var t = s
    return t.withUTF8 { buf in
        var i = 0
        while i + 2 < buf.count {
            if buf[i] == 0xEF && buf[i + 1] == 0xBF && buf[i + 2] == 0xBD { return true }
            i += 1
        }
        return false
    }
}

/// A whole small XML or HTML file (package, contents, stylesheet) as text.
public func decodeMarkup(_ bytes: [UInt8]) -> String {
    let d = MarkupDecoder(probe: Int.max)
    return d.decode(bytes) + d.end()
}

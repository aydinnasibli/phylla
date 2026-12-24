import Foundation
import Synchronization

// Hyphenation by inserting soft hyphens (U+00AD) at the break points the
// language's TeX patterns allow. The patterns are hyphen.js's, shipped as
// assets/hyphenation/<lang>.json ([levelsTable, trie, exceptions]); this is
// hyphen.js's word splitting and pattern matching, with hyphenChar U+00AD,
// minWordLength 6 and html off, so both platforms break words alike.

private let HYPHEN_LANGUAGES: Set<String> = ["en", "ru", "uk", "be", "bg", "de", "fr", "es", "it", "pt", "pl", "nl", "sv", "cs", "tr"]
/// Languages without their own patterns that read well with a close relative's.
private let ALIASES: [String: String] = ["az": "tr", "kk": "ru", "ky": "ru", "tt": "ru", "ba": "ru", "sk": "cs"]
private let CYRILLIC: Set<String> = ["ru", "uk", "be", "bg"]
/// Languages whose dotless I and dotted İ are separate letters.
private let TURKIC: Set<String> = ["tr", "az"]

private let SOFT_HYPHEN: UInt16 = 0xAD
private let MIN_WORD_LENGTH = 6

/// One language's patterns, ready to use.
public final class Hyphenator: Sendable {
    /// Trie nodes: children by UTF-16 unit, and the levels table index matched there (-1: none).
    private let children: [[UInt16: Int32]]
    private let levelIndex: [Int32]
    private let levels: [[Int]]
    /// Words hyphenated by hand: word -> break positions.
    private let exceptions: [[UInt16]: [Int]]

    init?(json: JSONValue) {
        guard let parts = json.arrayValue, parts.count >= 2, let table = parts[0].arrayValue, case .object = parts[1] else { return nil }
        levels = table.map { ($0.arrayValue ?? []).map { Int($0.numberValue ?? 0) } }
        var children: [[UInt16: Int32]] = [[:]]
        var levelIndex: [Int32] = [-1]
        // (Iterative, so a deep trie can't overflow the stack.)
        var stack: [(JSONValue, Int)] = [(parts[1], 0)]
        while let (node, at) = stack.popLast() {
            guard let obj = node.objectValue else { continue }
            for (key, value) in obj {
                let units = Array(key.utf16)
                // A key of two units (outside the BMP) can never match one JS char.
                guard units.count == 1 else { continue }
                let id = children.count
                children.append([:])
                levelIndex.append(-1)
                children[at][units[0]] = Int32(id)
                switch value {
                case .array(let a):
                    if a.count > 0 { stack.append((a[0], id)) }
                    if a.count > 1, let n = a[1].numberValue { levelIndex[id] = Int32(n) }
                case .object:
                    stack.append((value, id))
                case .number(let n):
                    levelIndex[id] = Int32(n)
                default:
                    break
                }
            }
        }
        self.children = children
        self.levelIndex = levelIndex
        var ex: [[UInt16]: [Int]] = [:]
        if parts.count > 2, let e = parts[2].objectValue {
            for (word, markers) in e { ex[Array(word.utf16)] = (markers.arrayValue ?? []).map { Int($0.numberValue ?? 0) } }
        }
        exceptions = ex
    }

    /// hyphen.js hyphenateWord: break positions inside `word` (already lower case).
    private func markers(_ word: ArraySlice<UInt16>) -> [Int] {
        let n = word.count
        if let ex = exceptions[Array(word)] { return ex }
        var dotted = [UInt16]()
        dotted.reserveCapacity(n + 2)
        dotted.append(0x2E)
        dotted.append(contentsOf: word)
        dotted.append(0x2E)
        // Slots past the word are NaN in the JS (a write past an array's end): -1 here.
        var lv = [Int](repeating: 0, count: n + 1)
        var length = n + 1
        var pei = -1
        var start = 0
        while dotted.count - start >= 3 {
            pei += 1
            if start == 1 { pei -= 1 }
            var node = 0
            var i = start
            while i < dotted.count {
                guard let next = children[node][dotted[i]] else { break }
                node = Int(next)
                let li = levelIndex[node]
                i += 1
                if li < 0 || Int(li) >= levels.count { continue }
                let pattern = levels[Int(li)]
                for k in 0..<pattern.count {
                    let at = pei + k
                    while at >= lv.count { lv.append(-1) }
                    if at >= length { length = at + 1 }
                    if lv[at] >= 0 { lv[at] = max(pattern[k], lv[at]) }
                }
            }
            start += 1
        }
        lv[0] = 0
        if length > 1 { lv[1] = 0 }
        lv[length - 1] = 0
        if length >= 2 { lv[length - 2] = 0 }
        var out = [Int]()
        for i in 0..<length where lv[i] > 0 && lv[i] & 1 == 1 { out.append(i) }
        return out
    }

    /// hyphen.js's isNotLetter: /\s|(?![\'])[\!-\@\[-\`\{-\~–-‼]/ on one char ("" is a letter).
    @inline(__always) private static func isNotLetter(_ c: UInt16?) -> Bool {
        guard let c else { return false }
        if isJSSpace(c) { return true }
        if c == 0x27 { return false }
        return (c >= 0x21 && c <= 0x40) || (c >= 0x5B && c <= 0x60) || (c >= 0x7B && c <= 0x7E) || (c >= 0x2013 && c <= 0x203C)
    }

    /// Positions in `text` (UTF-16, lower case) before which hyphen.js puts a soft hyphen, ascending.
    func points(_ text: [UInt16]) -> [Int] {
        var points = [Int]()
        let n = text.count
        // The output so far, in characters (soft hyphens not counted).
        var o = 0
        var accum0 = 0
        var accumStart = 0
        var accumLen = 0
        var skip = false
        var i = 0
        func word(_ start: Int, _ len: Int) {
            let ms = markers(text[start..<(start + len)])
            var prev = 0
            for m in ms {
                let c = min(max(m, 0), len)
                o += max(0, c - prev)
                prev = max(prev, c)
                points.append(o)
            }
            o += len - prev
        }
        while i < n {
            let c1 = text[i]
            i += 1
            let c2: UInt16? = i < n ? text[i] : nil
            accumLen += 1
            // The hyphen-char verifier: a word already holding soft hyphens is left as it is.
            if skip {
                if !Self.isNotLetter(c1) && Self.isNotLetter(c2) {
                    accum0 += accumLen
                    accumStart += accumLen
                    accumLen = 0
                    skip = false
                }
            } else if !Self.isNotLetter(c1) && c2 == SOFT_HYPHEN {
                skip = true
            }
            if !skip {
                if Self.isNotLetter(c1) && !Self.isNotLetter(c2) {
                    accum0 += accumLen
                    accumStart += accumLen
                    accumLen = 0
                }
                if !Self.isNotLetter(c1) && Self.isNotLetter(c2) {
                    if accumLen >= MIN_WORD_LENGTH {
                        o += accum0
                        word(accumStart, accumLen)
                        accumStart += accumLen
                        accum0 = 0
                        accumLen = 0
                        continue
                    } else {
                        accum0 += accumLen
                        accumStart += accumLen
                        accumLen = 0
                    }
                }
            }
            if c2 == nil {
                if accumLen < MIN_WORD_LENGTH || skip {
                    accum0 += accumLen
                    accumStart += accumLen
                    accumLen = 0
                }
                o += accum0
                if accumLen > 0 { word(accumStart, accumLen) }
                accum0 = 0
                accumLen = 0
            }
        }
        return points
    }
}

/// The patterns of every language, loaded from `assets/hyphenation` the first time a book in that language is read.
public final class Hyphenation: Sendable {
    public let directory: URL
    private let loaded = Mutex<[String: Hyphenator?]>([:])

    /// `directory`: the app's assets/hyphenation folder.
    public init(directory: URL) {
        self.directory = directory
    }

    /// `assets`: the app's assets folder.
    public convenience init(assets: URL) {
        self.init(directory: assets.appendingPathComponent("hyphenation", isDirectory: true))
    }

    public func hyphenator(_ lang: String) -> Hyphenator? {
        if let hit = loaded.withLock({ $0[lang] }) { return hit }
        var h: Hyphenator?
        if HYPHEN_LANGUAGES.contains(lang), let data = try? Data(contentsOf: directory.appendingPathComponent("\(lang).json")), let json = JSONValue.parse(data) {
            h = Hyphenator(json: json)
        }
        loaded.withLock { $0[lang] = .some(h) }
        return h
    }

    /// Positions in `text` before which a soft hyphen may go (ascending, UTF-16 offsets).
    public func points(_ text: String, _ lang: String) -> [Int] {
        guard let h = hyphenator(lang) else { return [] }
        return h.points(lowerLetters(text, lang))
    }
}

private func scriptOf(_ text: String) -> String? {
    var cyr = 0
    var lat = 0
    var i = 0
    for c in text.utf16 {
        if i >= 400 { break }
        i += 1
        if c >= 0x400 && c <= 0x4FF {
            cyr += 1
        } else if (c >= 65 && c <= 90) || (c >= 97 && c <= 122) || (c >= 0xC0 && c <= 0x24F) {
            lat += 1
        }
    }
    if cyr == 0 && lat == 0 { return nil }
    return cyr > lat ? "cyrillic" : "latin"
}

/// Which patterns to use for a block: the book's language ('tr', 'tr-TR',
/// 'tur', 'Turkish') when it fits the block's script; for a book that doesn't
/// say, the language of the block's text when it can be told; otherwise a
/// guess from the script.
public func pickLanguage(_ bookLang: String?, _ text: String) -> String? {
    guard let script = scriptOf(text) else { return nil }
    var lang = normaliseLanguage(bookLang) ?? guessLanguage(text) ?? ""
    lang = ALIASES[lang] ?? lang
    if HYPHEN_LANGUAGES.contains(lang) && CYRILLIC.contains(lang) == (script == "cyrillic") { return lang }
    return script == "cyrillic" ? "ru" : "en"
}

/// The text in lower case, letter for letter (the same length): the patterns
/// are matched in lower case, and lowercasing it whole would turn İ into two
/// characters and shift every break after it. Turkish I is lowercased to ı.
func lowerLetters(_ text: String, _ lang: String) -> [UInt16] {
    let turkic = TURKIC.contains(lang)
    var out = [UInt16]()
    out.reserveCapacity(text.utf16.count)
    for c in text.utf16 {
        if c < 0x80 {
            if c == 0x49 && turkic {
                out.append(0x131)
            } else {
                out.append(c >= 0x41 && c <= 0x5A ? c + 32 : c)
            }
        } else if c == 0x130 {
            out.append(0x69)
        } else {
            out.append(lowerUnit(c))
        }
    }
    return out
}

/// toLowerCase of one UTF-16 unit, when that is one unit; else the unit itself.
private let lowerTable: [UInt16] = {
    var t = [UInt16](repeating: 0, count: 65536)
    for u in 0..<65536 {
        t[u] = UInt16(u)
        guard u >= 0x80, let s = Unicode.Scalar(UInt32(u)) else { continue }
        let l = String(s).lowercased().utf16
        if l.count == 1 { t[u] = l.first! }
    }
    return t
}()

@inline(__always) private func lowerUnit(_ c: UInt16) -> UInt16 { lowerTable[Int(c)] }

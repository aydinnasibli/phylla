import Foundation
import Synchronization

// Definitions and translations shown inside the app. No keys: definitions come
// from Wiktionary (every language, explained in English), with Google's
// dictionary as a fallback; Turkish words also from the Turkish Language
// Association's dictionary (TDK), in Turkish, with the English meaning under
// it. Translations come from Google Translate, with MyMemory as a fallback.

public struct Sense: Sendable, Equatable {
    public struct Def: Sendable, Equatable {
        public var text: String
        public var example: String?

        public init(text: String, example: String? = nil) {
            self.text = text
            self.example = example
        }
    }

    /// Part of speech: "Noun", "Verb", ...
    public var pos: String
    public var defs: [Def]

    public init(pos: String, defs: [Def]) {
        self.pos = pos
        self.defs = defs
    }
}

public enum DefinitionSource: String, Sendable { case wiktionary = "Wiktionary", google = "Google", tdk = "TDK" }

public struct Definition: Sendable, Equatable {
    public var word: String
    /// Language the entry is for, e.g. "English".
    public var language: String?
    public var senses: [Sense]
    public var source: DefinitionSource
    /// Google's short translation of the very word selected ("evlerinden": "from their homes").
    public var gloss: String?
    // (A struct can't hold itself directly.)
    private var englishBox: [Definition] = []

    /// Under a Turkish definition: what the word means in English.
    public var english: Definition? {
        get { englishBox.first }
        set { englishBox = newValue.map { [$0] } ?? [] }
    }

    public init(word: String, language: String? = nil, senses: [Sense], source: DefinitionSource, english: Definition? = nil, gloss: String? = nil) {
        self.word = word
        self.language = language
        self.senses = senses
        self.source = source
        self.gloss = gloss
        self.english = english
    }
}

public enum TranslationSource: String, Sendable { case google = "Google Translate", myMemory = "MyMemory" }

public struct Translation: Sendable, Equatable {
    public var text: String
    /// Detected source language code.
    public var from: String?
    /// Only the beginning of a long selection was translated.
    public var partial: Bool?
    /// The service that translated it, credited under the translation.
    public var source: TranslationSource

    public init(text: String, from: String? = nil, partial: Bool? = nil, source: TranslationSource) {
        self.text = text
        self.from = from
        self.partial = partial
        self.source = source
    }
}

/// A translation as a service's answer gives it, before it is credited.
public struct RawTranslation: Sendable, Equatable {
    public var text: String
    public var from: String?
}

/// Languages offered as translation targets.
public let LANGUAGES: [(code: String, name: String)] = [
    ("en", "English"), ("az", "Azərbaycan"), ("tr", "Türkçe"), ("ru", "Русский"), ("uk", "Українська"), ("de", "Deutsch"), ("fr", "Français"),
    ("es", "Español"), ("it", "Italiano"), ("pt", "Português"), ("pl", "Polski"), ("nl", "Nederlands"), ("ka", "ქართული"), ("kk", "Қазақ"),
    ("uz", "Oʻzbek"), ("fa", "فارسی"), ("ar", "العربية"), ("zh-CN", "中文"), ("ja", "日本語"), ("ko", "한국어"),
]

/// The language to translate a book's text into: the one chosen for books in
/// its language (`chosen`, "" for books whose language isn't known); else the
/// one chosen by older versions for all books, the phone's, English or
/// Turkish, whichever isn't the book's own (Turkish into Turkish says nothing).
public func translateTarget(_ bookLang: String?, _ chosen: [String: String], _ legacy: String, _ phone: String) -> String {
    let from = normaliseLanguage(bookLang) ?? ""
    if let c = chosen[from], !c.isEmpty { return c }
    let target = [legacy, phone, "en", "tr"].first { !$0.isEmpty && normaliseLanguage($0) != from }
    return LANGUAGES.first { $0.code == target || $0.code.jsSlice(0, 2) == target }?.code ?? target ?? "en"
}

public func languageName(_ code: String?) -> String? {
    guard let code, !code.isEmpty else { return nil }
    let c = code.lowercased()
    return LANGUAGES.first { $0.code.lowercased() == c || $0.code.jsSlice(0, 2) == c.jsSlice(0, 2) }?.name
}

private let TIMEOUT: TimeInterval = 12

/// Who is asking, sent to Wikimedia and TDK. Wikimedia refuses requests
/// without a real User-Agent ("Please set a user-agent", 403).
public let USER_AGENT = "Phylla/1.0 (https://github.com/aydinnasibli/phylla; personal e-book reader)"
private let IDENTIFIED = ["User-Agent": USER_AGENT, "Api-User-Agent": USER_AGENT]

/// Thrown when there is no connection (`offline`) or the service didn't answer properly.
public struct LookupError: Error, Sendable, Equatable {
    public let message: String
    public let offline: Bool

    public init(_ message: String, offline: Bool = false) {
        self.message = message
        self.offline = offline
    }
}

/// Sends a request and gives the body and HTTP status. Tests supply their own.
public typealias HTTPFetch = @Sendable (URLRequest) async throws -> (Data, Int)

public let urlSessionFetch: HTTPFetch = { req in
    let (data, res) = try await URLSession.shared.data(for: req)
    return (data, (res as? HTTPURLResponse)?.statusCode ?? 0)
}

// MARK: - text

/// The word to look up from a selection: composed, no punctuation around it
/// (a final accent stays: "kuş" written decomposed).
public func cleanWord(_ text: String) -> String {
    var s = Array(text.nfc.unicodeScalars.filter { $0.value != 0xAD && $0.value != 0x200B })
    func letterOrNumber(_ c: Unicode.Scalar) -> Bool {
        switch c.properties.generalCategory {
        case .uppercaseLetter, .lowercaseLetter, .titlecaseLetter, .modifierLetter, .otherLetter, .decimalNumber, .letterNumber, .otherNumber: true
        default: false
        }
    }
    func isMark(_ c: Unicode.Scalar) -> Bool {
        switch c.properties.generalCategory {
        case .nonspacingMark, .spacingMark, .enclosingMark: true
        default: false
        }
    }
    var a = 0
    while a < s.count && !letterOrNumber(s[a]) { a += 1 }
    var b = s.count
    while b > a && !letterOrNumber(s[b - 1]) && !isMark(s[b - 1]) { b -= 1 }
    s = Array(s[a..<b])
    var out = String.UnicodeScalarView()
    out.append(contentsOf: s)
    return String(out).jsCollapsedSpaces.jsTrimmed
}

/// A word in lower case as its language writes it: Turkish (and Azerbaijani)
/// I is ı and İ is i ("Işık" → "ışık", "İnsan" → "insan").
public func lowerWord(_ word: String, _ lang: String? = nil) -> String {
    let turkic = lang == "tr" || lang == "az"
    var w = turkic ? word.replacingOccurrences(of: "I", with: "ı") : word
    w = w.replacingOccurrences(of: "İ", with: "i")
    return w.lowercased()
}

private let ENTITIES: [String: String] = ["amp": "&", "lt": "<", "gt": ">", "quot": "\"", "apos": "'", "nbsp": " ", "#39": "'"]

private func isAsciiWord(_ u: UInt16) -> Bool {
    (u >= 0x30 && u <= 0x39) || (u >= 0x41 && u <= 0x5A) || (u >= 0x61 && u <= 0x7A) || u == 0x5F
}

private func isHex(_ u: UInt16) -> Bool {
    (u >= 0x30 && u <= 0x39) || (u >= 0x41 && u <= 0x46) || (u >= 0x61 && u <= 0x66)
}

/// Wiktionary returns small bits of HTML; keep only the text.
public func stripHtml(_ html: String) -> String {
    // /<[^>]*>/g
    let u = Array(html.utf16)
    var t = [UInt16]()
    t.reserveCapacity(u.count)
    var i = 0
    while i < u.count {
        if u[i] == 0x3C, let close = u[(i + 1)...].firstIndex(of: 0x3E) {
            i = close + 1
            continue
        }
        t.append(u[i])
        i += 1
    }
    // /&(#\d+|#x[0-9a-f]+|\w+);/gi
    var out = [UInt16]()
    out.reserveCapacity(t.count)
    i = 0
    while i < t.count {
        guard t[i] == 0x26 else {
            out.append(t[i])
            i += 1
            continue
        }
        var j = i + 1
        var ok = false
        if j < t.count && t[j] == 0x23 {
            j += 1
            if j < t.count && (t[j] == 0x78 || t[j] == 0x58) && j + 1 < t.count && isHex(t[j + 1]) {
                j += 1
                while j < t.count && isHex(t[j]) { j += 1 }
                ok = true
            } else {
                let start = j
                while j < t.count && t[j] >= 0x30 && t[j] <= 0x39 { j += 1 }
                ok = j > start
            }
            // "&#x" with no hex digits may still be "&#" + word characters: not an entity either way.
        } else {
            let start = j
            while j < t.count && isAsciiWord(t[j]) { j += 1 }
            ok = j > start
        }
        guard ok, j < t.count, t[j] == 0x3B else {
            out.append(t[i])
            i += 1
            continue
        }
        let e = String(decoding: t[(i + 1)..<j], as: UTF16.self)
        let m = Array(t[i...j])
        i = j + 1
        if let r = ENTITIES[e] {
            out.append(contentsOf: r.utf16)
        } else if e.hasPrefix("#") {
            let hex = e.utf16.count > 1 && (e.jsSlice(1, 2) == "x" || e.jsSlice(1, 2) == "X")
            let n = hex ? UInt32(e.jsSlice(2), radix: 16) : UInt32(e.jsSlice(1), radix: 10)
            // Beyond the last code point (a damaged entry) it is kept as written.
            if let n, let scalar = Unicode.Scalar(n) {
                out.append(contentsOf: String(Character(scalar)).utf16)
            } else if let n, n >= 0xD800 && n <= 0xDFFF {
                out.append(0xFFFD)
            } else {
                out.append(contentsOf: m)
            }
        } else {
            out.append(contentsOf: m)
        }
    }
    return String(decoding: out, as: UTF16.self).jsCollapsedSpaces.jsTrimmed
}

/// The keys of a JSON object in the order they are written (JSONValue keeps no order).
func objectKeyOrder(_ data: Data) -> [String] {
    let b = [UInt8](data)
    var keys: [String] = []
    var depth = 0
    var i = 0
    var expectKey = false
    while i < b.count {
        let c = b[i]
        if c == 0x22 {
            var j = i + 1
            while j < b.count && b[j] != 0x22 {
                if b[j] == 0x5C { j += 1 }
                j += 1
            }
            if depth == 1 && expectKey, let s = String(data: Data(b[i...min(j, b.count - 1)]), encoding: .utf8), let v = JSONValue.parse("[\(s)]"),
                let k = v.arrayValue?.first?.stringValue
            {
                keys.append(k)
                expectKey = false
            }
            i = j + 1
            continue
        }
        switch c {
        case 0x7B, 0x5B:
            depth += 1
            if depth == 1 && c == 0x7B { expectKey = true }
        case 0x7D, 0x5D: depth -= 1
        case 0x2C: if depth == 1 { expectKey = true }
        default: break
        }
        i += 1
    }
    return keys
}

/// Read Wiktionary's answer, preferring the entry in the book's language, then
/// English. `only`: that language's entry or nothing.
public func parseWiktionary(_ word: String, _ data: Data?, _ lang: String? = nil, only: Bool = false) -> Definition? {
    guard let data, let json = JSONValue.parse(data), let byLang = json.objectValue else { return nil }
    let codes = objectKeyOrder(data).filter { byLang[$0]?.arrayValue != nil }
    let want = normaliseLanguage(lang)
    let code = (want.flatMap { w in codes.first { $0 == w } }) ?? (only ? nil : (codes.first { $0 == "en" } ?? codes.first))
    guard let code, let list = byLang[code]?.arrayValue else { return nil }
    var senses: [Sense] = []
    for s in list {
        let o = s.objectValue ?? [:]
        let defs = (o["definitions"]?.arrayValue ?? []).compactMap { d -> Sense.Def? in
            let dd = d.objectValue ?? [:]
            let text = stripHtml(dd["definition"]?.stringValue ?? "")
            let ex = dd["parsedExamples"]?.arrayValue?.first?.objectValue?["example"]?.stringValue ?? dd["examples"]?.arrayValue?.first?.stringValue
            return text.isEmpty ? nil : Sense.Def(text: text, example: ex.map(stripHtml))
        }
        if !defs.isEmpty { senses.append(Sense(pos: o["partOfSpeech"]?.stringValue ?? "", defs: Array(defs.prefix(6)))) }
    }
    if senses.isEmpty { return nil }
    return Definition(word: word, language: list.first?.objectValue?["language"]?.stringValue, senses: senses, source: .wiktionary)
}

/// Google's dictionary (dt=md with dj=1, named fields):
/// { definitions: [{ pos, entry: [{ gloss, example? }], base_form? }] }.
public func parseGoogleDefinitions(_ word: String, _ json: JSONValue?) -> Definition? {
    guard let list = json?.objectValue?["definitions"]?.arrayValue else { return nil }
    var senses: [Sense] = []
    var base: String?
    for d in list {
        guard let o = d.objectValue, let entry = o["entry"]?.arrayValue else { continue }
        if base == nil, let b = o["base_form"]?.stringValue { base = b }
        let defs = entry.compactMap { e -> Sense.Def? in
            let eo = e.objectValue
            let text = eo?["gloss"]?.stringValue ?? ""
            return text.isEmpty ? nil : Sense.Def(text: text, example: eo?["example"]?.stringValue)
        }
        if !defs.isEmpty { senses.append(Sense(pos: o["pos"]?.stringValue ?? "", defs: Array(defs.prefix(6)))) }
    }
    if senses.isEmpty { return nil }
    return Definition(word: base ?? word, senses: senses, source: .google)
}

/// Google's answer with named fields (dj=1): the short translation of the word and the language it detected.
public func parseGoogleGloss(_ json: JSONValue?) -> (gloss: String?, from: String?) {
    let o = json?.objectValue
    let gloss = (o?["sentences"]?.arrayValue ?? []).map { $0.objectValue?["trans"]?.stringValue ?? "" }.joined().jsTrimmed
    return (gloss.isEmpty ? nil : gloss, o?["src"]?.stringValue)
}

/// String(x) of a JSON value, as JavaScript writes it.
private func jsString(_ v: JSONValue?) -> String {
    switch v {
    case .string(let s)?: s
    case .number(let n)?: jsNumberString(n)
    case .bool(let b)?: b ? "true" : "false"
    case .null?: "null"
    case nil: "undefined"
    default: ""
    }
}

/// TDK's dictionary (sozluk.gov.tr/gts, unofficial): a list of entries, one
/// per word of that spelling, [{ madde, anlamlarListe: [{ anlam,
/// orneklerListe?: [{ ornek }], ozelliklerListe?: [{ tur, tam_adi }] }] }],
/// or { error } when there's none. Part of speech is the feature of type 3,
/// usage (mecaz, eskimiş…) of type 4.
public func parseTdk(_ json: JSONValue?) -> Definition? {
    guard let list = json?.arrayValue else { return nil }
    var senses: [Sense] = []
    var word: String?
    for entry in list {
        guard let e = entry.objectValue, let meanings = e["anlamlarListe"]?.arrayValue else { continue }
        if word == nil, let m = e["madde"]?.stringValue { word = m }
        var current: Int?
        for a in meanings {
            guard let ao = a.objectValue, let anlam = ao["anlam"]?.stringValue, !anlam.jsTrimmed.isEmpty else { continue }
            let features = ao["ozelliklerListe"]?.arrayValue ?? []
            func named(_ tur: String) -> [String] {
                features.compactMap { f in
                    guard let fo = f.objectValue, jsString(fo["tur"]) == tur, let n = fo["tam_adi"]?.stringValue else { return nil }
                    return n
                }
            }
            let pos = named("3").joined(separator: ", ")
            // A new part of speech starts a new group; meanings without one belong to the one before.
            if current == nil || (!pos.isEmpty && pos != senses[current!].pos) {
                senses.append(Sense(pos: pos, defs: []))
                current = senses.count - 1
            }
            let usage = named("4")
            let example = (ao["orneklerListe"]?.arrayValue ?? []).lazy.compactMap { $0.objectValue?["ornek"]?.stringValue }.first
            let text = stripHtml(anlam)
            senses[current!].defs.append(
                Sense.Def(text: usage.isEmpty ? text : "(\(usage.joined(separator: ", "))) \(text)", example: example.map(stripHtml)))
        }
    }
    let kept = senses.filter { !$0.defs.isEmpty }.map { Sense(pos: $0.pos, defs: Array($0.defs.prefix(8))) }
    guard let word, !kept.isEmpty else { return nil }
    return Definition(word: word, language: "Turkish", senses: kept, source: .tdk)
}

/// Read Google Translate's answer: [[[translated, original, ...], ...], null, "from", ...].
public func parseTranslation(_ json: JSONValue?) -> RawTranslation? {
    guard let a = json?.arrayValue, let parts = a.first?.arrayValue else { return nil }
    let text = parts.map { $0.arrayValue?.first?.stringValue ?? "" }.joined().jsTrimmed
    if text.isEmpty { return nil }
    return RawTranslation(text: text, from: a.count > 2 ? a[2].stringValue : nil)
}

/// Read MyMemory's answer. Its errors (text too long, daily limit used up)
/// come back as a "translation" with another responseStatus: nil then.
public func parseMyMemory(_ json: JSONValue?) -> RawTranslation? {
    guard let j = json?.objectValue else { return nil }
    let status: Double? =
        switch j["responseStatus"] {
        case .number(let n)?: n
        case .string(let s)?: Double(s.jsTrimmed.isEmpty ? "0" : s.jsTrimmed)
        default: nil
        }
    if status != 200 || j["quotaFinished"] == .bool(true) { return nil }
    let data = j["responseData"]?.objectValue
    let text = data?["translatedText"]?.stringValue?.jsTrimmed ?? ""
    if text.isEmpty { return nil }
    return RawTranslation(text: text, from: data?["detectedLanguage"]?.stringValue)
}

/// encodeURIComponent.
public func encodeURIComponent(_ s: String) -> String {
    var out = ""
    out.reserveCapacity(s.utf8.count)
    let hex = Array("0123456789ABCDEF")
    for b in s.utf8 {
        switch b {
        case 0x41...0x5A, 0x61...0x7A, 0x30...0x39, 0x2D, 0x5F, 0x2E, 0x21, 0x7E, 0x2A, 0x27, 0x28, 0x29:
            out.unicodeScalars.append(Unicode.Scalar(b))
        default:
            out.append("%")
            out.append(hex[Int(b >> 4)])
            out.append(hex[Int(b & 15)])
        }
    }
    return out
}

func gtxUrl(_ q: String, _ to: String, _ dt: [String], named: Bool = false) -> String {
    "https://translate.googleapis.com/translate_a/single?client=gtx&sl=auto&tl=\(encodeURIComponent(to))&\(dt.map { "dt=\($0)" }.joined(separator: "&"))\(named ? "&dj=1" : "")&q=\(encodeURIComponent(q))"
}

func wiktionaryUrl(_ w: String) -> String {
    "https://en.wiktionary.org/api/rest_v1/page/definition/\(encodeURIComponent(w.replacingOccurrences(of: " ", with: "_")))"
}

func tdkUrl(_ w: String) -> String { "https://sozluk.gov.tr/gts?ara=\(encodeURIComponent(w))" }

// MARK: - Turkish base words

// Turkish endings, as patterns: A is a or e, I is ı, i, u or ü, D is d or t,
// C is c or ç (vowel harmony and consonant assimilation). Verb endings leave a
// verb stem, looked up as its infinitive ("geldi" → gel → gelmek).
private let VERB_ENDINGS =
    "Iyordu Iyorum Iyorsun Iyoruz Iyorlar Iyor yor mIyor AcAktI AcAğIm AcAğIz AcAk yAcAk mAyAcAk mAlIydI mAlI mIştI mIş mAmIş DIlAr DIğImIz DIğInI DIğIm DIğI DIm DIn DIk DInIz DI mAdI "
    + "ArAk yArAk IncA yIncA Ip yIp Abil yAbil mAz mAk mAsI mA sA An yAn Ar Ir r"
private let NOUN_ENDINGS =
    "lArInDAn lArInDA lArInA lArInI lArIn lArI lAr ImIzIn ImIzDAn ImIzDA ImIzA ImIz InIzIn InIzDAn InIzDA InIz mIz nIz "
    + "InDAn nDAn DAn InDA nDA DA InA nA yA A InI nI yI sI I InIn nIn In Im m ylA lA DIr ki CA lIk sIz lI CI yken ken ydI ymIş ysA"

private func expand(_ pattern: String) -> [String] {
    let choices: [Character: [String]] = ["A": ["a", "e"], "I": ["ı", "i", "u", "ü"], "D": ["d", "t"], "C": ["c", "ç"]]
    var out = [""]
    for c in pattern { out = out.flatMap { o in (choices[c] ?? [String(c)]).map { o + $0 } } }
    return out
}

/// All endings (UTF-16), longest first, with whether they leave a verb stem.
private let ENDINGS: [(ending: [UInt16], verb: Bool)] = {
    let all = VERB_ENDINGS.split(separator: " ").flatMap { expand(String($0)).map { (Array($0.utf16), true) } }
        + NOUN_ENDINGS.split(separator: " ").flatMap { expand(String($0)).map { (Array($0.utf16), false) } }
    // A stable sort, as JavaScript's.
    return all.enumerated().sorted { a, b in a.element.0.count != b.element.0.count ? a.element.0.count > b.element.0.count : a.offset < b.offset }.map(\.element)
}()

private let VOWELS = Set("aeıioöuüâîû".utf16)
private let BACK_VOWELS = Set("aıouâû".utf16)

/// The infinitive of a verb stem: -mak after a back vowel, -mek after a front one.
private func infinitive(_ stem: [UInt16]) -> [UInt16] {
    let v = stem.last { VOWELS.contains($0) }
    return stem + Array((v != nil && BACK_VOWELS.contains(v!) ? "mak" : "mek").utf16)
}

/// p, ç, t, k at the end of a word become b, c, d, ğ before an ending: back again ("kitabı" → kitap).
private func hardened(_ stem: [UInt16]) -> [UInt16]? {
    let to: [UInt16: UInt16] = [0x62: 0x70, 0x63: 0xE7, 0x64: 0x74, 0x11F: 0x6B, 0x67: 0x6B]
    guard let last = stem.last, let h = to[last] else { return nil }
    return stem.dropLast() + [h]
}

/// Most base words tried for an inflected one (TDK only knows base words).
private let MAX_STEMS = 4

/// The verb stems an ending may have left, most likely first. -(I)yor takes
/// the stem's own last vowel: "okuyor" is oku-, "yaşıyor" yaşa- (a and e turn
/// into ı and i before it), "diyor" de-, and "geliyor" gel-, with the vowel
/// only joining. A softened last consonant is hardened again ("gidiyor": git-).
private func verbStems(_ stem: [UInt16], _ ending: [UInt16]) -> [[UInt16]] {
    var out: [[UInt16]] = []
    let yor = Array("yor".utf16)
    let iyor: Set<UInt16> = [0x131, 0x69, 0x75, 0xFC]
    if ending.count >= 4 && iyor.contains(ending[0]) && Array(ending[1..<4]) == yor {
        let v = ending[0]
        if v == 0x131 || v == 0x69 { out.append(stem + [v == 0x131 ? 0x61 : 0x65]) }
        out.append(stem + [v])
    } else if ending.starts(with: yor), let last = stem.last, last == 0x131 || last == 0x69 {
        out.append(stem.dropLast() + [last == 0x131 ? 0x61 : 0x65])
    }
    out.append(stem)
    if let hard = hardened(stem) { out.append(hard) }
    return out
}

/// Words a Turkish word may come from, most likely first: its endings trimmed
/// one after another ("evlerinden" → ev; "kızlarımızın" → kızlarımız, kızlar,
/// kız), softened consonants hardened again; after a verb ending only verbs,
/// as infinitives ("okuyorum" → okumak, never "ok", an arrow).
public func turkishStems(_ word: String) -> [String] {
    let w = Array(word.utf16)
    var out: [[UInt16]] = []
    func add(_ x: [UInt16]?) {
        if let x, x != w, !out.contains(x) { out.append(x) }
    }
    var stem = w
    var peel = 0
    while peel < 3 && out.count < MAX_STEMS {
        peel += 1
        guard
            let found = ENDINGS.first(where: { e in
                stem.count - e.ending.count >= 2 && stem.suffix(e.ending.count).elementsEqual(e.ending)
                    && stem[..<(stem.count - e.ending.count)].contains { VOWELS.contains($0) }
            })
        else { break }
        stem = Array(stem.dropLast(found.ending.count))
        if found.verb {
            for v in verbStems(stem, found.ending) { add(infinitive(v)) }
            break
        }
        add(hardened(stem))
        add(stem)
    }
    return out.prefix(MAX_STEMS).map { String(decoding: $0, as: UTF16.self) }
}

// MARK: - requests

/// Longest text sent in one request, counted as it travels in the address
/// (a Cyrillic letter takes 6 characters there, a Chinese one 9): servers
/// refuse addresses much longer than this.
public let MAX_ENCODED = 6000

/// Text with any broken surrogate pairs replaced, so it can be sent. (A Swift
/// string never has any: kept for the same calls as the other apps.)
public func wellFormed(_ text: String) -> String { text }

private func encodedLength(_ s: String) -> Int { encodeURIComponent(s).utf8.count }

/// The beginning of `text` that fits in one request, cut at a sentence (or a
/// space) when it doesn't all fit. `size` measures a piece of text; by default
/// its length in the address.
public func fitForRequest(_ text: String, max: Int = MAX_ENCODED, size: ((String) -> Int)? = nil) -> String {
    let size = size ?? encodedLength
    if size(text) <= max { return text }
    let u = Array(text.utf16)
    // Never end on the first half of a pair: that can't be encoded.
    func end(_ n: Int) -> Int { n > 0 && UTF16.isLeadSurrogate(u[n - 1]) ? n - 1 : n }
    func prefix(_ n: Int) -> String { String(decoding: u[0..<n], as: UTF16.self) }
    // Longest prefix that fits, then back to the last sentence end or space in it.
    var lo = 0
    var hi = u.count
    while lo < hi {
        let mid = (lo + hi + 1) / 2
        if size(prefix(end(mid))) <= max { lo = mid } else { hi = mid - 1 }
    }
    lo = end(lo)
    let head = Array(u[0..<lo])
    let last = { (s: String) in utf16LastIndexOf(head, Array(s.utf16), from: head.count) }
    let sentence = Swift.max(last(". "), last("! "), last("? "), last("。"))
    if Double(sentence) > Double(lo) / 2 { return prefix(sentence + 1) }
    let space = last(" ")
    return Double(space) > Double(lo) / 2 ? prefix(space) : prefix(lo)
}

/// MyMemory takes at most 500 characters per request…
public let MYMEMORY_PIECE = 500
/// …and 5,000 a day without an account: a long selection sends only its beginning.
public let MYMEMORY_TOTAL = 1500

/// TDK is unofficial and sometimes slow: not waited for as long as the others.
private let TDK_TIMEOUT: TimeInterval = 7
/// TDK's server now and then leaves a connection unanswered (it answers the
/// next one at once): a second request goes out when the first hasn't
/// answered after this long, or failed.
private let TDK_AGAIN = Duration.milliseconds(2500)

/// A definition that is only Google's short translation of the word.
private func glossOnly(_ word: String, _ gloss: String) -> Definition {
    Definition(word: word, senses: [Sense(pos: "", defs: [Sense.Def(text: gloss)])], source: .google)
}

/// A task made the first time it is wanted (Google is asked only when needed, then once).
private final class Once<T: Sendable>: Sendable {
    private let state = Mutex<Task<T, Error>?>(nil)
    private let make: @Sendable () -> Task<T, Error>

    init(_ make: @escaping @Sendable () -> Task<T, Error>) {
        self.make = make
    }

    var value: Task<T, Error> {
        state.withLock { t in
            if let t { return t }
            let made = make()
            t = made
            return made
        }
    }

    var started: Task<T, Error>? { state.withLock { $0 } }
}

/// Looks words up and translates. Cancel the calling task to stop (the card was closed).
public struct Lookup: Sendable {
    public var fetch: HTTPFetch

    public init(fetch: @escaping HTTPFetch = urlSessionFetch) {
        self.fetch = fetch
    }

    /// A JSON answer; nil when the service says there's no such thing (404).
    func getJson(_ url: String, headers: [String: String] = [:], timeout: TimeInterval = TIMEOUT) async throws -> (JSONValue?, Data?) {
        // The card was closed: nothing more is sent.
        if Task.isCancelled { throw LookupError("Cancelled") }
        guard let u = URL(string: url) else { throw LookupError("Bad address") }
        var req = URLRequest(url: u, timeoutInterval: timeout)
        for (k, v) in headers { req.setValue(v, forHTTPHeaderField: k) }
        let data: Data
        let status: Int
        do {
            (data, status) = try await fetch(req)
        } catch let e as LookupError {
            throw e
        } catch {
            // The request itself failed: no connection, or it took too long.
            throw LookupError(String(describing: error), offline: true)
        }
        if status == 404 { return (nil, nil) }
        if !(200...299).contains(status) { throw LookupError("HTTP \(status)") }
        // A sign-in or "unusual traffic" page instead of an answer.
        guard let v = JSONValue.parse(data) else { throw LookupError("Not JSON") }
        return (v, data)
    }

    /// TDK's entry for a word (nil: TDK has no such word), asked again once if
    /// the first request fails or hangs; the first answer is used. Throws when
    /// neither got one.
    func askTdk(_ w: String) async throws -> Definition? {
        enum Outcome: Sendable {
            case answer(Result<JSONValue?, LookupError>)
            case again
        }
        let url = tdkUrl(w)
        return try await withThrowingTaskGroup(of: Outcome.self) { group in
            var started = 0
            func start() {
                started += 1
                group.addTask {
                    do { return .answer(.success(try await self.getJson(url, headers: IDENTIFIED, timeout: TDK_TIMEOUT).0)) } catch let e as LookupError {
                        return .answer(.failure(e))
                    } catch {
                        return .answer(.failure(LookupError(String(describing: error), offline: true)))
                    }
                }
            }
            start()
            group.addTask {
                try? await Task.sleep(for: TDK_AGAIN)
                return .again
            }
            var failed = 0
            while let next = try await group.next() {
                switch next {
                case .again:
                    if started < 2 && !Task.isCancelled { start() }
                case .answer(.success(let json)):
                    group.cancelAll()
                    return parseTdk(json)
                case .answer(.failure(let e)):
                    failed += 1
                    if Task.isCancelled || failed == 2 {
                        group.cancelAll()
                        throw e
                    }
                    // Failed before the second went out: it goes now.
                    if started < 2 { start() }
                }
            }
            throw LookupError("No connection", offline: true)
        }
    }

    /// Definitions of a word in a book of language `lang` (unknown: the
    /// language Google detects). Returns nil when no dictionary knows it;
    /// throws LookupError when none could be reached.
    public func defineWord(_ text: String, lang: String? = nil) async throws -> Definition? {
        let word = cleanWord(text)
        if word.isEmpty { return nil }
        let reached = Mutex(false)
        // Google, asked once: the word's language when the book doesn't say, its
        // short translation, and its own dictionary as a fallback.
        let googleUrl = gtxUrl(word, "en", ["t", "md"], named: true)
        let google = Once {
            Task { () throws -> JSONValue? in
                do {
                    let json = try await self.getJson(googleUrl).0
                    reached.withLock { $0 = true }
                    return json
                } catch {
                    if Task.isCancelled { throw error }
                    return nil
                }
            }
        }
        defer { google.started?.cancel() }
        @Sendable func askGoogle() async throws -> JSONValue? {
            let task = google.value
            return try await withTaskCancellationHandler { try await task.value } onCancel: { task.cancel() }
        }
        let language: String?
        if let l = normaliseLanguage(lang) { language = l } else { language = normaliseLanguage(parseGoogleGloss(try await askGoogle()).from) }
        /// Google's translation of the word, when it says something the word doesn't.
        @Sendable func gloss() async throws -> String? {
            guard let g = parseGoogleGloss(try await askGoogle()).gloss, fold(g) != fold(word) else { return nil }
            return g
        }
        let me = self
        @Sendable func wiktionary(_ w: String, _ only: Bool) async throws -> Definition? {
            do {
                let (_, data) = try await me.getJson(wiktionaryUrl(w), headers: ["Accept": "application/json"].merging(IDENTIFIED) { a, _ in a })
                let def = parseWiktionary(w, data, language, only: only)
                reached.withLock { $0 = true }
                return def
            } catch {
                if Task.isCancelled { throw error }
                return nil
            }
        }

        if language == "tr" {
            let lower = lowerWord(word, "tr")
            let stems = turkishStems(lower)
            // Asked meanwhile: the English entry for the word as it is, and Google's translation of it.
            async let asIs = try? wiktionary(lower, true)
            let meaningTask = Task { try? await gloss() }
            defer { meaningTask.cancel() }
            // TDK: the word, or else the word it comes from (TDK only lists base
            // words), one at a time: a burst of requests is what TDK's server is
            // likeliest to leave unanswered.
            var turkish: Definition?
            do {
                for w in [lower] + stems {
                    turkish = try await askTdk(w)
                    reached.withLock { $0 = true }
                    if turkish != nil { break }
                }
            } catch {
                if Task.isCancelled { throw error }
                // TDK out of reach for now: the English meaning stands alone.
            }
            // The English meaning: Wiktionary's Turkish entry for the base word, or the word, or a word it may come from.
            let base = turkish.flatMap { $0.word != lower ? $0.word : nil }
            var english: Definition? = nil
            if let base { english = try await wiktionary(base, true) }
            if english == nil { english = await asIs ?? nil }
            if english == nil && turkish == nil {
                let others = (word != lower ? [word] : []) + stems.prefix(2)
                let found = try await withThrowingTaskGroup(of: (Int, Definition?).self) { group in
                    for (i, w) in others.enumerated() { group.addTask { (i, try await wiktionary(w, true)) } }
                    var all = [Definition?](repeating: nil, count: others.count)
                    for try await (i, d) in group { all[i] = d }
                    return all
                }
                english = found.lazy.compactMap { $0 }.first
            }
            let g = await meaningTask.value ?? nil
            if Task.isCancelled { throw LookupError("Cancelled") }
            if english == nil, let g { english = glossOnly(word, g) }
            // Google's translation of the very word, unless it is already the English meaning shown.
            let extra = g != nil && english?.source != .google ? g : nil
            if var t = turkish {
                if let english { t.english = english }
                if let extra { t.gloss = extra }
                return t
            }
            if var e = english {
                if let extra { e.gloss = extra }
                return e
            }
            if !reached.withLock({ $0 }) { throw LookupError("No connection", offline: true) }
            return nil
        }

        let lower = lowerWord(word, language)
        for w in word == lower ? [word] : [word, lower] {
            if let def = try await wiktionary(w, false) { return def }
        }
        if let def = parseGoogleDefinitions(word, try await askGoogle()) { return def }
        if let g = try await gloss() { return glossOnly(word, g) }
        if !reached.withLock({ $0 }) { throw LookupError("No connection", offline: true) }
        return nil
    }

    private func viaGoogle(_ all: String, _ to: String) async throws -> Translation {
        let q = fitForRequest(all)
        guard let t = parseTranslation(try await getJson(gtxUrl(q, to, ["t"])).0) else { throw LookupError("Empty translation") }
        return Translation(text: t.text, from: t.from, partial: q.utf16.count < all.utf16.count ? true : nil, source: .google)
    }

    private func viaMyMemory(_ all: String, _ to: String) async throws -> Translation {
        let chars = { (s: String) in s.utf16.count }
        let q = fitForRequest(all, max: MYMEMORY_TOTAL, size: chars)
        var parts: [String] = []
        var from: String?
        var rest = q
        while !rest.isEmpty {
            let piece = fitForRequest(rest, max: MYMEMORY_PIECE, size: chars)
            rest = rest.jsSlice(piece.utf16.count).jsTrimmedStart
            let url = "https://api.mymemory.translated.net/get?langpair=autodetect%7C\(encodeURIComponent(to))&q=\(encodeURIComponent(piece))"
            guard let t = parseMyMemory(try await getJson(url).0) else { throw LookupError("Empty translation") }
            parts.append(t.text)
            if from == nil { from = t.from }
        }
        if parts.isEmpty { throw LookupError("Empty translation") }
        return Translation(text: parts.joined(separator: " "), from: from, partial: q.utf16.count < all.utf16.count ? true : nil, source: .myMemory)
    }

    /// Translate a selection. Google Translate first: the best translations, but
    /// no official API, and it turns away addresses it thinks send too many
    /// requests. When it fails, MyMemory (official, free, a daily limit) takes over.
    public func translateText(_ text: String, to: String) async throws -> Translation {
        let all = wellFormed(text.replacingOccurrences(of: "\u{AD}", with: "").jsTrimmed)
        do {
            return try await viaGoogle(all, to)
        } catch {
            if Task.isCancelled { throw error }
            return try await viaMyMemory(all, to)
        }
    }
}

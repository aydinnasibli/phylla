import Foundation

// A book's language as a two-letter code ('en', 'tr'): what hyphenation,
// look-up and the page's Turkish typography go by. Books name it in many
// ways ('tr-TR', 'tur', 'Turkish'), and TXT files not at all, so it is also
// guessed from the text.

/// Three-letter (ISO 639-2) codes of the languages the app is likely to meet.
private let THREE: [String: String] = [
    "eng": "en", "tur": "tr", "aze": "az", "rus": "ru", "ukr": "uk", "bel": "be", "bul": "bg", "kaz": "kk", "uzb": "uz", "deu": "de",
    "ger": "de", "fra": "fr", "fre": "fr", "spa": "es", "ita": "it", "por": "pt", "pol": "pl", "nld": "nl", "dut": "nl", "swe": "sv",
    "ces": "cs", "cze": "cs", "slk": "sk", "slo": "sk", "ell": "el", "gre": "el", "ara": "ar", "fas": "fa", "per": "fa", "heb": "he",
    "zho": "zh", "chi": "zh", "jpn": "ja", "kor": "ko",
]

/// Language names, in English and in the language itself.
private let NAMES: [String: String] = [
    "english": "en", "turkish": "tr", "türkçe": "tr", "turkce": "tr", "azerbaijani": "az", "azərbaycan": "az", "russian": "ru",
    "русский": "ru", "ukrainian": "uk", "українська": "uk", "german": "de", "deutsch": "de", "french": "fr", "français": "fr",
    "spanish": "es", "español": "es", "italian": "it", "italiano": "it", "portuguese": "pt", "português": "pt", "polish": "pl",
    "polski": "pl", "dutch": "nl", "nederlands": "nl",
]

/// The two-letter code for a language tag or name ('tr-TR', 'tur',
/// 'Turkish', 'TR' → 'tr'), or nil if it isn't one.
public func normaliseLanguage(_ tag: String?) -> String? {
    guard let tag else { return nil }
    let t = tag.jsTrimmed.lowercased()
    if t.isEmpty { return nil }
    let head = String(t.unicodeScalars.prefix(while: { $0 != "-" && $0 != "_" && !($0.value < 0x10000 && isJSSpace(UInt16($0.value))) }))
    if head.unicodeScalars.count == 2 && head.unicodeScalars.allSatisfy({ $0 >= "a" && $0 <= "z" }) { return head }
    return THREE[head] ?? NAMES[head] ?? NAMES[t]
}

/// Common short words, which make up a large share of any running text.
private let WORDS: [(String, Set<String>)] = [
    ("en", Set("the and of to a in is that it was he for with as his on be at by i you her she had not but".split(separator: " ").map(String.init))),
    // With the spellings of text typed without Turkish letters (icin, cok).
    ("tr", Set("ve bir bu da de ne için ile ama çok gibi daha o ben sen ki mi diye kadar her şey değil icin cok sey degil".split(separator: " ").map(String.init))),
    ("az", Set("və bir bu da də nə üçün ilə amma çox kimi daha o mən sən ki hər şey deyil".split(separator: " ").map(String.init))),
    ("de", Set("der die und in den von zu das mit sich des auf für ist im nicht ein eine als auch es".split(separator: " ").map(String.init))),
    ("fr", Set("de la le et les des en un une du est que pour dans qui pas au il elle ne".split(separator: " ").map(String.init))),
    ("es", Set("de la que el en y los del se las por un una para con no es al lo como".split(separator: " ").map(String.init))),
    ("it", Set("di che il la per un non in una sono mi ho lo ma ha le si gli con del".split(separator: " ").map(String.init))),
    ("pt", Set("de que não o a do da em um para é com uma os no se na por mais as dos".split(separator: " ").map(String.init))),
    ("ru", Set("и в не на я что он с как а то это по но она к у из за так же от".split(separator: " ").map(String.init))),
    ("uk", Set("і в не на що я він з як а та це по але вона до у із за так же від".split(separator: " ").map(String.init))),
]

/// Letters of the alphabets WORDS uses (Latin, Greek, Cyrillic): a book's words are runs of them.
@inline(__always) private func isWordLetter(_ v: UInt32) -> Bool {
    (v >= 0x61 && v <= 0x7A) || v == 0x27 || (v >= 0xC0 && v <= 0xD6) || (v >= 0xD8 && v <= 0xF6) || (v >= 0xF8 && v <= 0x24F)
        || (v >= 0x370 && v <= 0x3FF) || (v >= 0x400 && v <= 0x52F)
}

/// The sample's words, in lower case.
private func wordsOf(_ sample: String) -> [String] {
    var out = [String]()
    var cur = String.UnicodeScalarView()
    for s in sample.lowercased().unicodeScalars {
        if isWordLetter(s.value) {
            cur.append(s)
        } else if !cur.isEmpty {
            out.append(String(cur))
            cur = String.UnicodeScalarView()
        }
    }
    if !cur.isEmpty { out.append(String(cur)) }
    return out
}

/// The language of a sample of a book's text, from its letters and its most
/// common words; nil when the sample is too short or unclear. Only
/// tells apart the languages in WORDS. `clear`: only a guess the text leaves
/// no doubt about (twice the evidence), e.g. to overrule a book's metadata.
public func guessLanguage(_ sample: String, clear: Bool = false) -> String? {
    var latin = 0
    var cyrillic = 0
    var turkic = 0
    var schwa = 0
    for s in sample.unicodeScalars {
        let v = s.value
        if (v >= 0x41 && v <= 0x5A) || (v >= 0x61 && v <= 0x7A) || (v >= 0xC0 && v <= 0x24F) { latin += 1 }
        if v >= 0x400 && v <= 0x4FF { cyrillic += 1 }
        // Letters only Turkish (and Azerbaijani) use among Latin alphabets: ı İ ğ Ğ ş Ş.
        if v == 0x131 || v == 0x130 || v == 0x11F || v == 0x11E || v == 0x15F || v == 0x15E { turkic += 1 }
        // ə: Azerbaijani, not Turkish.
        if v == 0x259 || v == 0x18F { schwa += 1 }
    }
    if latin + cyrillic < 200 { return nil }
    let k = clear ? 2.0 : 1.0
    // Turkish prose has ı ğ ş in about one letter in twelve; an English book
    // that names a few Turkish places, far fewer. Below this the words decide.
    if latin > cyrillic && Double(turkic) > Double(latin) * 0.02 * k { return Double(schwa) > Double(latin) * 0.004 ? "az" : "tr" }
    let words = wordsOf(sample)
    if words.count < 40 { return nil }
    var best: String?
    var bestShare = 0.0
    var second = 0.0
    for (lang, set) in WORDS {
        if (lang == "ru" || lang == "uk") != (cyrillic > latin) { continue }
        var n = 0
        for w in words where set.contains(w) { n += 1 }
        let share = Double(n) / Double(words.count)
        if share > bestShare {
            second = bestShare
            bestShare = share
            best = lang
        } else if share > second {
            second = share
        }
    }
    // Running text in any of these languages is a fifth or more common words.
    if clear && bestShare < second * 1.5 { return nil }
    return bestShare >= 0.12 * (clear ? 1.5 : 1) ? best : nil
}

/// A book's language: what its metadata says (normalised), unless its text
/// clearly says otherwise (tools often stamp every book "en"); guessed from
/// the text when the metadata says nothing.
public func bookLanguage(_ declared: String?, _ sample: String) -> String? {
    let named = normaliseLanguage(declared)
    let clear = guessLanguage(sample, clear: true)
    if let clear, clear != named { return clear }
    return named ?? guessLanguage(sample)
}

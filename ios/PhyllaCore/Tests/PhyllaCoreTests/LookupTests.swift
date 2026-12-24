import Foundation
import Testing
@testable import PhyllaCore

private func json(_ text: String) -> JSONValue { JSONValue.parse(text)! }

@Suite struct InAppDictionary {
    @Test func cleansTheSelectedWord() {
        #expect(cleanWord("“Whale,”") == "Whale")
        #expect(cleanWord("(hy\u{AD}phen)…") == "hyphen")
        #expect(cleanWord("Ölməz!") == "Ölməz")
        #expect(cleanWord("—") == "")
    }

    @Test func keepsOnlyTheTextOfWiktionaryDefinitions() {
        #expect(
            stripHtml(#"A <a rel="mw:WikiLink" href="/wiki/large">large</a> &amp; <i>marine</i>&#160;mammal &#x2014; see"#)
                == "A large & marine mammal — see")
    }

    @Test func prefersTheEntryInTheBooksLanguageThenEnglish() {
        let data = Data(
            #"{"en":[{"partOfSpeech":"Noun","language":"English","definitions":[{"definition":"greeting"}]}],"az":[{"partOfSpeech":"Interjection","language":"Azerbaijani","definitions":[{"definition":"<b>hello</b>","parsedExamples":[{"example":"Salam, dost!"}]},{"definition":""}]}]}"#
                .utf8)
        #expect(
            parseWiktionary("salam", data, "az")
                == Definition(
                    word: "salam", language: "Azerbaijani", senses: [Sense(pos: "Interjection", defs: [.init(text: "hello", example: "Salam, dost!")])],
                    source: .wiktionary))
        #expect(parseWiktionary("salam", data, "fr")?.language == "English")
        #expect(parseWiktionary("salam", data)?.language == "English")
        #expect(parseWiktionary("x", Data(#"{"en":[{"definitions":[{"definition":""}]}]}"#.utf8)) == nil)
        #expect(parseWiktionary("x", Data("null".utf8)) == nil)
        #expect(parseWiktionary("x", nil) == nil)
        // No entry in the book's language nor English: the first one the answer lists.
        #expect(parseWiktionary("x", Data(#"{"sq":[{"language":"Albanian","definitions":[{"definition":"a"}]}],"tr":[{"language":"Turkish","definitions":[{"definition":"b"}]}]}"#.utf8))?.language == "Albanian")
    }

    @Test func readsGooglesDictionaryAnswer() {
        let j = json(
            #"{"sentences":[{"trans":"whales","orig":"whales"}],"definitions":[{"pos":"noun","entry":[{"gloss":"a very large marine mammal","example":"a blue whale"}],"base_form":"whale"}]}"#
        )
        #expect(
            parseGoogleDefinitions("whales", j)
                == Definition(word: "whale", senses: [Sense(pos: "noun", defs: [.init(text: "a very large marine mammal", example: "a blue whale")])], source: .google))
        #expect(parseGoogleDefinitions("x", json(#"{"sentences":[]}"#)) == nil)
        #expect(parseGoogleDefinitions("x", json("[]")) == nil)
    }

    @Test func joinsTranslatedSentencesAndReadsTheDetectedLanguage() {
        // A real answer from the service.
        let j = json(#"[[["Hello world. ","Salam dünya. ",null,null,10],["I am reading a book.","Kitab oxuyuram.",null,null,10]],null,"az"]"#)
        #expect(parseTranslation(j) == RawTranslation(text: "Hello world. I am reading a book.", from: "az"))
        #expect(parseTranslation(.string("<html>")) == nil)
        #expect(parseTranslation(json(#"[[],null,"en"]"#)) == nil)
    }

    @Test func longSelectionsAreCutToWhatOneRequestCanCarryAtASentence() {
        let short = "Короткий текст."
        #expect(fitForRequest(short) == short)
        // Cyrillic takes 6 characters per letter in the address: 4000 letters would be 24 000.
        let long = "Это предложение. ".repeated(240)
        let cut = fitForRequest(long)
        #expect(encodeURIComponent(cut).utf8.count <= MAX_ENCODED)
        #expect(cut.hasSuffix("предложение."))
        #expect(long.hasPrefix(cut))
        // Emoji (surrogate pairs) are never cut in half.
        let emoji = "😀".repeated(2000)
        let fit = fitForRequest(emoji)
        #expect(!fit.unicodeScalars.contains("\u{FFFD}") && emoji.hasPrefix(fit))
    }

    @Test func encodesAsEncodeURIComponentDoes() {
        #expect(encodeURIComponent("a b&c/ğ!~*'()") == "a%20b%26c%2F%C4%9F!~*'()")
    }

    @Test func turkishStemsEndingsTrimmedSoftenedConsonantsHardenedVerbStemsAsInfinitives() {
        #expect(turkishStems("evlerinden").contains("ev"))
        #expect(turkishStems("kitabı").first == "kitap")
        #expect(turkishStems("geliyordu").contains("gelmek"))
        #expect(turkishStems("kızlarımızın").contains("kız"))
        #expect(turkishStems("ev").isEmpty)
    }

    @Test func aYorVerbIsLookedUpAsItsOwnVerb() {
        let cases = [
            ("okuyor", "okumak"), ("okuyorum", "okumak"), ("yaşıyor", "yaşamak"), ("arıyor", "aramak"), ("taşıyor", "taşımak"), ("uyuyor", "uyumak"),
            ("yıkıyor", "yıkamak"), ("istiyorum", "istemek"), ("diyor", "demek"), ("gidiyor", "gitmek"),
        ]
        for (form, verb) in cases { #expect(turkishStems(form).contains(verb), "\(form)") }
        // After a verb ending, only verbs: never the bare stem, which may be another word.
        #expect(!turkishStems("okuyor").contains("ok"))
        #expect(!turkishStems("yaşıyor").contains("yaş"))
    }

    @Test func textWrittenDecomposedKeepsItsLastLetter() {
        #expect(Array(cleanWord("kuş".decomposedStringWithCanonicalMapping).utf16) == Array("kuş".utf16))
        #expect(lowerWord("IŞIK", "tr") == "ışık")
        #expect(lowerWord("İstanbul", "en") == "istanbul")
    }

    @Test func aCharacterCodeBeyondTheLastOneIsShownAsWritten() {
        #expect(stripHtml("a &#1114112; b &#x110000; c &#233;") == "a &#1114112; b &#x110000; c é")
    }

    @Test func readsTdksAnswerAndItsNotFound() {
        #expect(parseTdk(json(#"{"error":"Sonuç bulunamadı"}"#)) == nil)
        #expect(
            parseTdk(FakeNet.tdk["gelmek"].map(json))
                == Definition(word: "gelmek", language: "Turkish", senses: [Sense(pos: "nesnesiz", defs: [.init(text: "Ulaşmak, varmak")])], source: .tdk))
    }
}

// MARK: - Look Up on the network (a fake one shaped like the real answers, captured live)

private struct Offline: Error {}

private func sense(_ language: String, _ definition: String) -> String {
    #"[{"partOfSpeech":"Noun","language":"\#(language)","definitions":[{"definition":"\#(definition)"}]}]"#
}

/// A fake network answering as Wiktionary, TDK and Google do.
final class FakeNet: Sendable {
    struct Call: Sendable {
        var host: String
        var q: String
        var headers: [String: String]
    }

    /// en.wiktionary's REST definitions: exact titles only; "insan" lists Albanian first.
    static let wikt: [String: String] = [
        "ışık": #"{"tr":\#(sense("Turkish", "light (electromagnetic wave)"))}"#,
        "insan": #"{"sq":\#(sense("Albanian", "person, human")),"tr":\#(sense("Turkish", "human"))}"#,
        "kuş": #"{"tr":\#(sense("Turkish", "bird"))}"#,
        "ev": #"{"az":\#(sense("Azerbaijani", "house")),"tr":\#(sense("Turkish", "house, home"))}"#,
        "serendipity": #"{"en":\#(sense("English", "a happy accident"))}"#,
    ]
    /// TDK: base words only, case-sensitive, verbs as infinitives; { error } when there's nothing.
    static let tdk: [String: String] = [
        "ev":
            #"[{"madde":"ev","anlamlarListe":[{"anlam":"Bir kimsenin veya ailenin içinde yaşadığı yer","ozelliklerListe":[{"tur":"3","tam_adi":"isim"}]},{"anlam":"► aile","orneklerListe":[{"ornek":"Evine bağlı bir adam."}],"ozelliklerListe":[{"tur":"4","tam_adi":"mecaz"}]}]}]"#,
        "ışık": #"[{"madde":"ışık","anlamlarListe":[{"anlam":"Cisimleri görmeyi sağlayan fiziksel enerji","ozelliklerListe":[{"tur":"3","tam_adi":"isim"}]}]}]"#,
        "insan": #"[{"madde":"insan","anlamlarListe":[{"anlam":"Düşünme ve konuşma yeteneği olan canlı","ozelliklerListe":[{"tur":"3","tam_adi":"isim"}]}]}]"#,
        "gelmek": #"[{"madde":"gelmek","anlamlarListe":[{"anlam":"Ulaşmak, varmak","ozelliklerListe":[{"tur":"3","tam_adi":"nesnesiz"}]}]}]"#,
        "kitap": #"[{"madde":"kitap","anlamlarListe":[{"anlam":"Ciltli veya ciltsiz olarak bir araya getirilmiş basılı veya yazılı kâğıt yaprakların bütünü"}]}]"#,
        "okumak":
            #"[{"madde":"okumak","anlamlarListe":[{"anlam":"Yazılı bir metni sesli veya sessiz olarak dile çevirmek","ozelliklerListe":[{"tur":"3","tam_adi":"nesnesiz"}]}]}]"#,
        "ok": #"[{"madde":"ok","anlamlarListe":[{"anlam":"Yayla atılan, ucu sivri, ince, uzun çubuk","ozelliklerListe":[{"tur":"3","tam_adi":"isim"}]}]}]"#,
        "ılık": #"[{"madde":"ılık","anlamlarListe":[{"anlam":"Soğukla sıcak arası, ne soğuk ne sıcak","ozelliklerListe":[{"tur":"3","tam_adi":"sıfat"}]}]}]"#,
        "damla": #"[{"madde":"damla","anlamlarListe":[{"anlam":"Sıvının yuvarlak parçası &#99999999;","ozelliklerListe":[{"tur":"3","tam_adi":"isim"}]}]}]"#,
    ]
    /// Google's dt=md answer for a Turkish word: no dictionary, only its translation and detected language.
    static let gloss: [String: String] = ["evlerinden": "from their homes", "işık": "Light", "ışık": "Light", "insan": "human", "geldiler": "they came"]

    let tdkUp: Bool
    let wikimediaUp: Bool
    /// What the n-th request to TDK (from 1) does instead of answering: "fail" or "hang".
    let tdkOddity: [Int: String]
    let calls = Shared<[Call]>([])

    init(tdk: Bool = true, wikimedia: Bool = true, tdkOddity: [Int: String] = [:]) {
        tdkUp = tdk
        wikimediaUp = wikimedia
        self.tdkOddity = tdkOddity
    }

    var lookup: Lookup { Lookup(fetch: { try await self.answer($0) }) }

    func hosts(_ host: String) -> [Call] { calls.value.filter { $0.host == host } }

    private func answer(_ req: URLRequest) async throws -> (Data, Int) {
        let url = req.url!
        let host = url.host ?? ""
        let items = URLComponents(url: url, resolvingAgainstBaseURL: false)?.queryItems ?? []
        let q =
            host == "en.wiktionary.org"
            ? (url.path.split(separator: "/").last.map(String.init) ?? "").replacingOccurrences(of: "_", with: " ")
            : (items.first { $0.name == "ara" }?.value ?? items.first { $0.name == "q" }?.value ?? "")
        let n = calls.update { c in
            c.append(Call(host: host, q: q, headers: req.allHTTPHeaderFields ?? [:]))
            return c.filter { $0.host == host }.count
        }
        let ok = { (s: String) in (Data(s.utf8), 200) }
        switch host {
        case "en.wiktionary.org":
            if !wikimediaUp { throw Offline() }
            // Wikimedia turns away requests without a proper User-Agent.
            if !(req.value(forHTTPHeaderField: "User-Agent") ?? "").contains("Phylla/") { return (Data(#"{"title":"Please set a user-agent"}"#.utf8), 403) }
            return FakeNet.wikt[q].map(ok) ?? (Data(#"{"type":"not_found"}"#.utf8), 404)
        case "sozluk.gov.tr":
            if !tdkUp { throw Offline() }
            switch tdkOddity[n] {
            case "fail": throw Offline()
            case "hang":
                try await Task.sleep(for: .seconds(60))
                throw Offline()
            default: return ok(FakeNet.tdk[q] ?? #"{"error":"Sonuç bulunamadı"}"#)
            }
        case "translate.googleapis.com":
            let l = q.lowercased()
            let src = ["ı", "ş", "ğ", "i̇", "evler", "insan", "gel"].contains { l.contains($0) } || q.contains("İ") ? "tr" : "en"
            let trans = FakeNet.gloss[lowerWord(q, "tr")] ?? q
            var out = ""
            writeJSONString(trans, to: &out)
            return ok(#"{"sentences":[{"trans":\#(out)}],"src":"\#(src)"}"#)
        default:
            throw Offline()
        }
    }
}

@Suite struct LookingUpWords {
    @Test func wiktionaryIsAskedWithAUserAgentOfTheAppsOwn() async throws {
        let net = FakeNet()
        #expect(try await net.lookup.defineWord("serendipity", lang: "en")?.senses[0].defs[0].text == "a happy accident")
        #expect(net.calls.value[0].headers["User-Agent"] == USER_AGENT)
    }

    @Test func aTurkishWordGetsTdksTurkishDefinitionWithTheEnglishMeaningUnderIt() async throws {
        let net = FakeNet()
        let def = try #require(try await net.lookup.defineWord("Işık", lang: "tr-TR"))
        #expect(def.word == "ışık" && def.source == .tdk)
        #expect(def.english?.word == "ışık" && def.english?.source == .wiktionary)
        #expect(def.english?.senses.first?.defs.first?.text == "light (electromagnetic wave)")
        #expect(def.senses[0] == Sense(pos: "isim", defs: [.init(text: "Cisimleri görmeyi sağlayan fiziksel enerji")]))
        #expect(net.hosts("sozluk.gov.tr").first?.headers["User-Agent"] == USER_AGENT)
    }

    @Test func anInflectedWordIsLookedUpAsTheWordItComesFrom() async throws {
        let net = FakeNet()
        let def = try #require(try await net.lookup.defineWord("evlerinden,", lang: "tr"))
        #expect(def.word == "ev" && def.source == .tdk && def.gloss == "from their homes")
        #expect(def.english?.senses.first?.defs.first?.text == "house, home")
        // Usage labels and examples come along.
        #expect(def.senses[0].defs[1] == .init(text: "(mecaz) ► aile", example: "Evine bağlı bir adam."))
        // A few requests at most.
        #expect(net.hosts("sozluk.gov.tr").count <= 5)
    }

    @Test func aVerbFormIsLookedUpAsItsInfinitive() async throws {
        let def = try #require(try await FakeNet().lookup.defineWord("Geldiler", lang: "tr"))
        // Wiktionary has no entry for it here: Google's translation of the form is the English meaning.
        #expect(def.word == "gelmek" && def.source == .tdk)
        #expect(def.english?.source == .google && def.english?.senses.first?.defs.first?.text == "they came")
    }

    @Test func lookUpOnOkuyorumShowsOkumakNotOk() async throws {
        #expect(try await FakeNet().lookup.defineWord("okuyorum", lang: "tr")?.word == "okumak")
    }

    @Test func withTdkOutOfReachWiktionarysTurkishEntryFoundTheTurkishWay() async throws {
        let net = FakeNet(tdk: false)
        let insan = try #require(try await net.lookup.defineWord("İnsan", lang: "tr"))
        #expect(insan.word == "insan" && insan.language == "Turkish" && insan.source == .wiktionary)
        #expect(try await net.lookup.defineWord("Işık", lang: "tr")?.word == "ışık")
        // An inflected word Wiktionary doesn't have: Google's translation instead of "No dictionary entry".
        let ev = try #require(try await net.lookup.defineWord("evlerinden", lang: "tr"))
        #expect(ev.senses.first?.defs.first?.text == "from their homes" || ev.gloss == "from their homes")
    }

    @Test func tdkNotAnsweringOnceIsAskedAgain() async throws {
        // The first request fails outright.
        let failing = FakeNet(tdkOddity: [1: "fail"])
        let a = try #require(try await failing.lookup.defineWord("ılık", lang: "tr"))
        #expect(a.word == "ılık" && a.source == .tdk)
        #expect(failing.hosts("sozluk.gov.tr").count == 2)

        // The first request is left unanswered: a second goes out after a moment, and its answer is used.
        let hanging = FakeNet(tdkOddity: [1: "hang"])
        let started = Date()
        let b = try #require(try await hanging.lookup.defineWord("ılık", lang: "tr"))
        #expect(b.word == "ılık" && b.source == .tdk)
        #expect(Date().timeIntervalSince(started) < 5)
    }

    @Test func tdkOutOfReachAskedTwiceAtMostAndTheEnglishMeaningShown() async throws {
        let net = FakeNet(tdk: false)
        let def = try #require(try await net.lookup.defineWord("evlerinden", lang: "tr"))
        #expect(net.hosts("sozluk.gov.tr").count == 2)
        #expect(def.senses.first?.defs.first?.text == "from their homes" || def.gloss == "from their homes")
    }

    @Test func aBookWithNoLanguageTheWordsLanguageAsGoogleDetectsIt() async throws {
        #expect(try await FakeNet(tdk: false).lookup.defineWord("insan")?.language == "Turkish")
    }

    @Test func nothingReachableSaysTheresNoConnection() async {
        let lookup = Lookup(fetch: { _ in throw Offline() })
        await #expect(throws: LookupError("No connection", offline: true)) { try await lookup.defineWord("ışık", lang: "tr") }
    }

    @Test func noRequestGoesOutAfterTheCardWasClosed() async {
        let hosts = Shared<[String]>([])
        let lookup = Lookup(fetch: { req in
            hosts.update { $0.append(req.url!.host!) }
            // Wiktionary answers with nothing usable, and the person closes the card meanwhile.
            withUnsafeCurrentTask { $0?.cancel() }
            return (Data("{}".utf8), 200)
        })
        let card = Task { try await lookup.defineWord("serendipity", lang: "en") }
        _ = try? await card.value
        #expect(hosts.value == ["en.wiktionary.org"])
    }

    @Test func aDamagedEntryDoesntLeaveTheLookUpWaiting() async throws {
        let def = try #require(try await FakeNet().lookup.defineWord("damla", lang: "tr"))
        #expect(def.word == "damla" && def.source == .tdk && def.senses.first?.defs.first?.text == "Sıvının yuvarlak parçası &#99999999;")
    }
}

// MARK: - translation

private enum Reply: Sendable {
    case body(String, Int = 200)
    case offline
}

private func memory(_ text: String, _ from: String = "en") -> Reply {
    var t = ""
    writeJSONString(text, to: &t)
    return .body(#"{"responseStatus":200,"quotaFinished":false,"responseData":{"translatedText":\#(t),"detectedLanguage":"\#(from)"}}"#)
}

private let googleOk = Reply.body(#"[[["Привет мир.","Hello world.",null,null,10]],null,"en"]"#)
private let blocked = Reply.body("<html><title>Sorry...</title>unusual traffic</html>", 429)

private final class Translator: Sendable {
    let calls = Shared<[URL]>([])
    let google: Reply
    let myMemory: @Sendable (String) -> Reply

    init(_ google: Reply, _ myMemory: @escaping @Sendable (String) -> Reply = { memory("[ru] \($0)") }) {
        self.google = google
        self.myMemory = myMemory
    }

    var lookup: Lookup {
        Lookup(fetch: { req in
            let url = req.url!
            self.calls.update { $0.append(url) }
            let q = URLComponents(url: url, resolvingAgainstBaseURL: false)?.queryItems?.first { $0.name == "q" }?.value ?? ""
            switch url.host == "translate.googleapis.com" ? self.google : self.myMemory(q) {
            case .offline: throw Offline()
            case .body(let text, let status): return (Data(text.utf8), status)
            }
        })
    }

    var viaMyMemory: [URL] { calls.value.filter { $0.host == "api.mymemory.translated.net" } }

    func param(_ url: URL, _ name: String) -> String? { URLComponents(url: url, resolvingAgainstBaseURL: false)?.queryItems?.first { $0.name == name }?.value }
}

@Suite struct Translating {
    @Test func usesGoogleTranslateWhenItAnswers() async throws {
        let t = Translator(googleOk)
        #expect(try await t.lookup.translateText("Hello world.", to: "ru") == Translation(text: "Привет мир.", from: "en", source: .google))
        #expect(t.viaMyMemory.isEmpty)
    }

    @Test func fallsBackToMyMemoryWhenGoogleBlocksTheAppAnswersAWebPageOrIsUnreachable() async throws {
        for google in [blocked, .body("<html>sign in</html>"), .offline] {
            let t = Translator(google)
            #expect(try await t.lookup.translateText("Hello world.", to: "ru") == Translation(text: "[ru] Hello world.", from: "en", source: .myMemory))
            #expect(t.param(t.viaMyMemory[0], "langpair") == "autodetect|ru")
        }
    }

    @Test func sendsALongSelectionToMyMemoryInPiecesItAccepts() async throws {
        let t = Translator(blocked)
        let long = "The sea was calm that night and nobody spoke. ".repeated(60).jsTrimmed
        let r = try await t.lookup.translateText(long, to: "ru")
        let pieces = t.viaMyMemory.map { t.param($0, "q")! }
        #expect(pieces.count > 1)
        for p in pieces {
            #expect(p.jsLength <= MYMEMORY_PIECE)
            #expect(p.hasSuffix("spoke."))
        }
        #expect(pieces.joined(separator: " ").jsLength <= MYMEMORY_TOTAL)
        #expect(long.hasPrefix(pieces.joined(separator: " ")))
        #expect(r.partial == true)
        #expect(r.text == pieces.map { "[ru] \($0)" }.joined(separator: " "))
    }

    @Test func neverShowsMyMemorysErrorMessagesAsATranslation() async {
        let quota = #"{"responseStatus":429,"quotaFinished":true,"responseData":{"translatedText":"MYMEMORY WARNING: YOU USED ALL AVAILABLE FREE TRANSLATIONS FOR TODAY."}}"#
        let tooLong = #"{"responseStatus":"403","responseData":{"translatedText":"QUERY LENGTH LIMIT EXCEEDED. MAX ALLOWED QUERY : 500 CHARS"}}"#
        for reply in [quota, tooLong] {
            let t = Translator(blocked) { _ in .body(reply) }
            await #expect(throws: LookupError.self) { try await t.lookup.translateText("Hello world.", to: "ru") }
            #expect(parseMyMemory(JSONValue.parse(reply)) == nil)
        }
    }

    @Test func reportsNoConnectionWhenNeitherServiceCanBeReached() async {
        let t = Translator(.offline) { _ in .offline }
        await #expect {
            try await t.lookup.translateText("Hello world.", to: "ru")
        } throws: { ($0 as? LookupError)?.offline == true }
    }

    @Test func doesNotTryMyMemoryAfterTheCardWasClosed() async {
        let t = Translator(.offline)
        let lookup = t.lookup
        let card = Task {
            withUnsafeCurrentTask { $0?.cancel() }
            return try await lookup.translateText("Hello world.", to: "ru")
        }
        await #expect(throws: LookupError.self) { try await card.value }
        #expect(t.viaMyMemory.isEmpty)
    }
}

@Suite struct TranslateTarget {
    @Test func rememberedPerBookLanguage() {
        let chosen = ["en": "tr", "tr": "en"]
        #expect(translateTarget("en-GB", chosen, "", "tr") == "tr")
        #expect(translateTarget("tur", chosen, "", "tr") == "en")
    }

    @Test func nothingChosenYetNeverTheBooksOwnLanguage() {
        #expect(translateTarget("tr", [:], "", "tr") == "en")
        #expect(translateTarget("en", [:], "", "tr") == "tr")
        #expect(translateTarget("en", [:], "", "en") == "tr")
        #expect(translateTarget(nil, [:], "", "en") == "en")
    }

    @Test func theOneChoiceOlderVersionsKeptForAllBooksStillCounts() {
        #expect(translateTarget("en", [:], "tr", "en") == "tr")
        #expect(translateTarget("tr", [:], "tr", "tr") == "en")
        #expect(translateTarget("ru", [:], "zh-CN", "en") == "zh-CN")
    }
}

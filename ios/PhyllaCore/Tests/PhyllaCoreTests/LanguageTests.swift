import Testing

@testable import PhyllaCore

private let TURKISH =
    "Ağaçların gölgesinde oturan yaşlı adam, İstanbul’un eski sokaklarını düşünüyordu. Işık yavaş yavaş kayboluyor, "
    + "deniz kıyısındaki evlerin pencerelerinde lambalar yanıyordu. Çocukluğunda bu sokaklarda koşar, arkadaşlarıyla "
    + "saklambaç oynardı. Şimdi her şey değişmişti ama denizin kokusu hâlâ aynıydı. Bir süre daha oturdu, sonra "
    + "kalkıp ağır adımlarla evine doğru yürüdü. Kapının önünde durdu ve gökyüzüne baktı; yıldızlar birer birer çıkıyordu."
private let ENGLISH =
    "It is a truth universally acknowledged, that a single man in possession of a good fortune, must be in want of a wife. "
    + "However little known the feelings or views of such a man may be on his first entering a neighbourhood, this truth is "
    + "so well fixed in the minds of the surrounding families, that he is considered the rightful property of some one or "
    + "other of their daughters. \"My dear Mr. Bennet,\" said his lady to him one day, \"have you heard that Netherfield Park is let at last?\""
private let RUSSIAN =
    "Все счастливые семьи похожи друг на друга, каждая несчастливая семья несчастлива по-своему. Все смешалось в доме "
    + "Облонских. Жена узнала, что муж был в связи с бывшею в их доме француженкою-гувернанткой, и объявила мужу, что не "
    + "может жить с ним в одном доме. Положение это продолжалось уже третий день и мучительно чувствовалось и самими супругами."

private func paras(_ text: String, _ n: Int = 8) -> String { "<p>\(text)</p>".repeated(n) }

@Suite struct LanguageTagTests {
    @Test func twoLetterCodesFromTagsThreeLetterCodesAndNames() {
        #expect(normaliseLanguage("tr-TR") == "tr")
        #expect(normaliseLanguage("TR") == "tr")
        #expect(normaliseLanguage("tur") == "tr")
        #expect(normaliseLanguage("Turkish") == "tr")
        #expect(normaliseLanguage("Türkçe") == "tr")
        #expect(normaliseLanguage("en_US") == "en")
        #expect(normaliseLanguage("eng") == "en")
        #expect(normaliseLanguage("rus") == "ru")
    }

    @Test func nothingForEmptyOrUnknownTags() {
        #expect(normaliseLanguage(nil) == nil)
        #expect(normaliseLanguage("") == nil)
        #expect(normaliseLanguage("  ") == nil)
        #expect(normaliseLanguage("klingon") == nil)
        #expect(normaliseLanguage("constructor") == nil)
    }
}

@Suite struct GuessLanguageTests {
    @Test func turkishFromTheLettersOnlyTurkishUses() {
        #expect(guessLanguage(TURKISH) == "tr")
    }

    @Test func englishAndRussianFromTheirCommonWords() {
        #expect(guessLanguage(ENGLISH) == "en")
        #expect(guessLanguage(RUSSIAN) == "ru")
    }

    @Test func anEnglishBookWithAFewTurkishNamesIsStillEnglish() {
        #expect(guessLanguage("\(ENGLISH) They met in İstanbul, near Beşiktaş. \(ENGLISH)") == "en")
    }

    @Test func noGuessFromTooLittleText() {
        #expect(guessLanguage("Merhaba dünya") == nil)
    }
}

@Suite struct BookLanguageTests {
    @Test func theMetadatasNormalisedUnlessTheTextClearlySaysOtherwise() {
        #expect(bookLanguage("tur", TURKISH) == "tr")
        #expect(bookLanguage("en-US", ENGLISH) == "en")
        // Tools stamp books "en" whatever they are.
        #expect(bookLanguage("en", "\(TURKISH) \(TURKISH)") == "tr")
        #expect(bookLanguage("tr", "\(ENGLISH) They met in İstanbul. \(ENGLISH)") == "en")
        // Not enough text to overrule it.
        #expect(bookLanguage("de", "Merhaba dünya") == "de")
        #expect(bookLanguage(nil, RUSSIAN) == "ru")
        #expect(bookLanguage("", "Hi") == nil)
    }

    @Test func isInTheManifest() throws {
        #expect(try ingestBytes(enc("\(TURKISH)\n\n".repeated(5)), "k.txt").manifest.lang == "tr")
        let en = makeEpub(EpubParts(chapters: [("a.xhtml", xhtml(paras(ENGLISH)))], metadata: "<dc:title>T</dc:title><dc:language>eng</dc:language>"))
        #expect(try ingestBytes(en, "x.epub").manifest.lang == "en")
        let tr = makeEpub(EpubParts(chapters: [("a.xhtml", xhtml(paras(TURKISH)))], metadata: "<dc:title>T</dc:title><dc:language>en</dc:language>"))
        #expect(try ingestBytes(tr, "x.epub").manifest.lang == "tr")
        let fb2 =
            "<?xml version=\"1.0\" encoding=\"utf-8\"?><FictionBook><description><title-info><lang>tur</lang></title-info></description><body><section>\(paras(TURKISH, 3))</section></body></FictionBook>"
        #expect(try ingestBytes(enc(fb2), "k.fb2").manifest.lang == "tr")
    }
}

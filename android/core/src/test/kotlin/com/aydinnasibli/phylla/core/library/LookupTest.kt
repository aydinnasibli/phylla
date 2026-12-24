package com.aydinnasibli.phylla.core.library

import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonElement
import org.junit.jupiter.api.Test
import org.junit.jupiter.api.assertThrows
import java.io.IOException
import java.net.URLDecoder
import java.text.Normalizer
import java.util.Collections
import java.util.concurrent.CountDownLatch
import java.util.concurrent.TimeUnit
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertNotNull
import kotlin.test.assertNull
import kotlin.test.assertTrue

private fun j(s: String): JsonElement = Json.parseToJsonElement(s)

/** The query of an address, decoded. (Not through URI: MyMemory's "autodetect|ru" isn't a valid URI, though servers take it.) */
internal fun queryOf(url: String): Map<String, String> =
    url.substringAfter('?', "").split('&').filter { '=' in it }.associate { p ->
        val i = p.indexOf('=')
        URLDecoder.decode(p.substring(0, i), Charsets.UTF_8) to URLDecoder.decode(p.substring(i + 1), Charsets.UTF_8)
    }

internal fun hostOf(url: String): String = url.substringAfter("://").substringBefore('/')

class LookupParsingTest {
    @Test
    fun `cleans the selected word`() {
        assertEquals("Whale", cleanWord("“Whale,”"))
        assertEquals("hyphen", cleanWord("(hy­phen)…"))
        assertEquals("Ölməz", cleanWord("Ölməz!"))
        assertEquals("", cleanWord("—"))
    }

    @Test
    fun `keeps only the text of Wiktionary definitions`() {
        assertEquals(
            "A large & marine mammal — see",
            stripHtml("A <a rel=\"mw:WikiLink\" href=\"/wiki/large\">large</a> &amp; <i>marine</i>&#160;mammal &#x2014; see"),
        )
    }

    @Test
    fun `prefers the entry in the book's language, then English`() {
        val json = j(
            """{"en":[{"partOfSpeech":"Noun","language":"English","definitions":[{"definition":"greeting"}]}],
            "az":[{"partOfSpeech":"Interjection","language":"Azerbaijani","definitions":[{"definition":"<b>hello</b>","parsedExamples":[{"example":"Salam, dost!"}]},{"definition":""}]}]}""",
        )
        assertEquals(
            Definition("salam", "Azerbaijani", listOf(Sense("Interjection", listOf(Def("hello", "Salam, dost!")))), DefinitionSource.WIKTIONARY),
            parseWiktionary("salam", json, "az"),
        )
        assertEquals("English", parseWiktionary("salam", json, "fr")?.language)
        assertEquals("English", parseWiktionary("salam", json)?.language)
        assertNull(parseWiktionary("x", j("""{"en":[{"definitions":[{"definition":""}]}]}""")))
        assertNull(parseWiktionary("x", null))
    }

    @Test
    fun `reads Google's dictionary answer`() {
        val json = j("""{"sentences":[{"trans":"whales","orig":"whales"}],"definitions":[{"pos":"noun","entry":[{"gloss":"a very large marine mammal","example":"a blue whale"}],"base_form":"whale"}]}""")
        assertEquals(
            Definition("whale", senses = listOf(Sense("noun", listOf(Def("a very large marine mammal", "a blue whale")))), source = DefinitionSource.GOOGLE),
            parseGoogleDefinitions("whales", json),
        )
        assertNull(parseGoogleDefinitions("x", j("""{"sentences":[]}""")))
        assertNull(parseGoogleDefinitions("x", j("[]")))
    }

    @Test
    fun `joins translated sentences and reads the detected language`() {
        // A real answer from the service.
        val json = j("""[[["Hello world. ","Salam dünya. ",null,null,10],["I am reading a book.","Kitab oxuyuram.",null,null,10]],null,"az"]""")
        assertEquals(Translated("Hello world. I am reading a book.", "az"), parseTranslation(json))
        assertNull(parseTranslation(j("\"<html>\"")))
        assertNull(parseTranslation(j("""[[],null,"en"]""")))
    }

    @Test
    fun `long selections are cut to what one request can carry, at a sentence`() {
        val short = "Короткий текст."
        assertEquals(short, fitForRequest(short))
        // Cyrillic takes 6 characters per letter in the address: 4000 letters would be 24 000.
        val long = "Это предложение. ".repeat(240)
        val cut = fitForRequest(long)
        assertTrue(encodeUriComponent(cut).length <= MAX_ENCODED)
        assertTrue(cut.endsWith("предложение."))
        assertTrue(long.startsWith(cut))
        // Emoji (surrogate pairs) are never cut in half.
        val emoji = fitForRequest("😀".repeat(2000))
        assertFalse(Character.isHighSurrogate(emoji.last()))
        assertEquals(emoji, wellFormed(emoji))
    }

    @Test
    fun `encodes as JavaScript's encodeURIComponent does`() {
        assertEquals("a%20b%2Fc!~*'()%C3%A7%F0%9F%98%80", encodeUriComponent("a b/c!~*'()ç😀"))
    }

    @Test
    fun `broken characters from a damaged book can still be sent`() {
        assertEquals("a�b�c😀", wellFormed("a\uD800b\uDC00c😀"))
    }

    @Test
    fun `text written decomposed keeps its last letter`() {
        assertEquals("kuş", cleanWord(Normalizer.normalize("kuş", Normalizer.Form.NFD)))
        assertEquals("ışık", lowerWord("IŞIK", "tr"))
        assertEquals("istanbul", lowerWord("İstanbul", "en"))
    }

    @Test
    fun `turkishStems - endings trimmed, softened consonants hardened, verb stems as infinitives`() {
        assertTrue("ev" in turkishStems("evlerinden"))
        assertEquals("kitap", turkishStems("kitabı")[0])
        assertTrue("gelmek" in turkishStems("geliyordu"))
        assertTrue("kız" in turkishStems("kızlarımızın"))
        assertEquals(emptyList(), turkishStems("ev"))
    }

    @Test
    fun `a -yor verb is looked up as its own verb`() {
        val cases = listOf(
            "okuyor" to "okumak", // not okmak, nor ok (an arrow)
            "okuyorum" to "okumak",
            "yaşıyor" to "yaşamak", // not yaş (age)
            "arıyor" to "aramak",
            "taşıyor" to "taşımak", // not taşmak (to overflow)
            "uyuyor" to "uyumak", // not uymak (to conform)
            "yıkıyor" to "yıkamak", // not yıkmak (to demolish)
            "istiyorum" to "istemek",
            "diyor" to "demek",
            "gidiyor" to "gitmek",
        )
        for ((form, verb) in cases) assertTrue(verb in turkishStems(form), "$form: ${turkishStems(form)}")
        // After a verb ending, only verbs: never the bare stem, which may be another word.
        assertFalse("ok" in turkishStems("okuyor"))
        assertFalse("yaş" in turkishStems("yaşıyor"))
    }

    @Test
    fun `a character code beyond the last one is shown as written`() {
        assertEquals("a &#1114112; b &#x110000; c é", stripHtml("a &#1114112; b &#x110000; c &#233;"))
    }

    @Test
    fun `reads TDK's answer, and its not found`() {
        assertNull(parseTdk(j("""{"error":"Sonuç bulunamadı"}""")))
        assertEquals(
            Definition("gelmek", "Turkish", listOf(Sense("nesnesiz", listOf(Def("Ulaşmak, varmak")))), DefinitionSource.TDK),
            parseTdk(j(TDK.getValue("gelmek"))),
        )
    }
}

// ---------- Look Up on the network (a fake one shaped like the real answers, captured live) ----------

private fun sense(language: String, definition: String) = """[{"partOfSpeech":"Noun","language":"$language","definitions":[{"definition":"$definition"}]}]"""

/** en.wiktionary's REST definitions: exact titles only ("işık" and "i̇nsan" are 404); "insan" lists Albanian first. */
private val WIKT = mapOf(
    "ışık" to """{"tr":${sense("Turkish", "light (electromagnetic wave)")}}""",
    "insan" to """{"sq":${sense("Albanian", "person, human")},"tr":${sense("Turkish", "human")}}""",
    "kuş" to """{"tr":${sense("Turkish", "bird")}}""",
    "ev" to """{"az":${sense("Azerbaijani", "house")},"tr":${sense("Turkish", "house, home")}}""",
    "serendipity" to """{"en":${sense("English", "a happy accident")}}""",
)

/** TDK: base words only, case-sensitive, verbs as infinitives; { error } when there's nothing. */
private val TDK = mutableMapOf(
    "ev" to """[{"madde":"ev","anlamlarListe":[{"anlam":"Bir kimsenin veya ailenin içinde yaşadığı yer","ozelliklerListe":[{"tur":"3","tam_adi":"isim"}]},{"anlam":"► aile","orneklerListe":[{"ornek":"Evine bağlı bir adam."}],"ozelliklerListe":[{"tur":"4","tam_adi":"mecaz"}]}]}]""",
    "ışık" to """[{"madde":"ışık","anlamlarListe":[{"anlam":"Cisimleri görmeyi sağlayan fiziksel enerji","ozelliklerListe":[{"tur":"3","tam_adi":"isim"}]}]}]""",
    "insan" to """[{"madde":"insan","anlamlarListe":[{"anlam":"Düşünme ve konuşma yeteneği olan canlı","ozelliklerListe":[{"tur":"3","tam_adi":"isim"}]}]}]""",
    "gelmek" to """[{"madde":"gelmek","anlamlarListe":[{"anlam":"Ulaşmak, varmak","ozelliklerListe":[{"tur":3,"tam_adi":"nesnesiz"}]}]}]""",
    "kitap" to """[{"madde":"kitap","anlamlarListe":[{"anlam":"Ciltli veya ciltsiz olarak bir araya getirilmiş basılı veya yazılı kâğıt yaprakların bütünü"}]}]""",
)

/** Google's dt=md answer for a Turkish word: no dictionary, only its translation and detected language. */
private val GLOSS = mapOf("evlerinden" to "from their homes", "işık" to "Light", "ışık" to "Light", "insan" to "human", "geldiler" to "they came")
private val TURKISH_LOOKING = Regex("[ışğİ]|evler|insan|gel", RegexOption.IGNORE_CASE)

private class Call(val host: String, val q: String, val headers: Map<String, String>)

private class FakeNetwork(val tdk: Boolean = true, val wikimedia: Boolean = true) : Http {
    val calls: MutableList<Call> = Collections.synchronizedList(ArrayList())
    /** Called before answering; may throw or block. */
    @Volatile
    var before: (Call, Cancel?) -> Unit = { _, _ -> }

    override fun get(url: String, headers: Map<String, String>, timeoutMs: Int, cancel: Cancel?): HttpResponse {
        val host = hostOf(url)
        val q = if (host == "en.wiktionary.org") URLDecoder.decode(url.substringBefore('?').substringAfterLast('/'), Charsets.UTF_8).replace('_', ' ') else queryOf(url).let { it["ara"] ?: it["q"] ?: "" }
        val call = Call(host, q, headers)
        calls.add(call)
        before(call, cancel)
        return when (host) {
            "en.wiktionary.org" -> {
                if (!wikimedia) throw IOException("Network request failed")
                // Wikimedia turns away requests without a proper User-Agent (Android's default is okhttp's).
                if (headers["User-Agent"]?.contains("Phylla/") != true) HttpResponse(403, """{"title":"Please set a user-agent"}""")
                else WIKT[q]?.let { HttpResponse(200, it) } ?: HttpResponse(404, """{"type":"not_found"}""")
            }
            "sozluk.gov.tr" -> {
                if (!tdk) throw IOException("Network request failed")
                HttpResponse(200, TDK[q] ?: """{"error":"Sonuç bulunamadı"}""")
            }
            "translate.googleapis.com" -> {
                val trans = GLOSS[lowerWord(q, "tr")] ?: q
                HttpResponse(200, """{"sentences":[{"trans":"$trans","orig":"$q"}],"src":"${if (TURKISH_LOOKING.containsMatchIn(q)) "tr" else "en"}"}""")
            }
            else -> throw IOException("Network request failed")
        }
    }
}

class LookupNetworkTest {
    private fun look(net: Http) = Lookup(net)

    @Test
    fun `Wiktionary is asked with a User-Agent of the app's own (else Wikimedia answers 403)`() {
        val net = FakeNetwork()
        assertEquals("a happy accident", look(net).defineWord("serendipity", "en")?.senses?.get(0)?.defs?.get(0)?.text)
        assertEquals(USER_AGENT, net.calls.first { it.host == "en.wiktionary.org" }.headers["User-Agent"])
    }

    @Test
    fun `a Turkish word gets TDK's Turkish definition with the English meaning under it`() {
        val net = FakeNetwork()
        val def = look(net).defineWord("Işık", "tr-TR")!!
        assertEquals("ışık", def.word)
        assertEquals(DefinitionSource.TDK, def.source)
        assertEquals("ışık", def.english?.word)
        assertEquals(DefinitionSource.WIKTIONARY, def.english?.source)
        assertEquals("light (electromagnetic wave)", def.english?.senses?.get(0)?.defs?.get(0)?.text)
        assertEquals(Sense("isim", listOf(Def("Cisimleri görmeyi sağlayan fiziksel enerji"))), def.senses[0])
        assertEquals(USER_AGENT, net.calls.first { it.host == "sozluk.gov.tr" }.headers["User-Agent"])
    }

    @Test
    fun `an inflected word is looked up as the word it comes from, with Google's translation of the form itself`() {
        val net = FakeNetwork()
        val def = look(net).defineWord("evlerinden,", "tr")!!
        assertEquals("ev", def.word)
        assertEquals(DefinitionSource.TDK, def.source)
        assertEquals("from their homes", def.gloss)
        assertEquals("house, home", def.english?.senses?.get(0)?.defs?.get(0)?.text)
        // Usage labels and examples come along.
        assertEquals(Def("(mecaz) ► aile", "Evine bağlı bir adam."), def.senses[0].defs[1])
        // A few requests at most.
        assertTrue(net.calls.count { it.host == "sozluk.gov.tr" } <= 5)
    }

    @Test
    fun `a verb form is looked up as its infinitive`() {
        val def = look(FakeNetwork()).defineWord("Geldiler", "tr")!!
        assertEquals("gelmek", def.word)
        assertEquals(DefinitionSource.TDK, def.source)
        // Wiktionary has no entry for it here: Google's translation of the form is the English meaning.
        assertEquals(DefinitionSource.GOOGLE, def.english?.source)
        assertEquals("they came", def.english?.senses?.get(0)?.defs?.get(0)?.text)
    }

    @Test
    fun `Look Up on okuyorum shows TDK's okumak, not ok (an arrow), though TDK has both`() {
        TDK["okumak"] = """[{"madde":"okumak","anlamlarListe":[{"anlam":"Yazılı bir metni sesli veya sessiz olarak dile çevirmek","ozelliklerListe":[{"tur":"3","tam_adi":"nesnesiz"}]}]}]"""
        TDK["ok"] = """[{"madde":"ok","anlamlarListe":[{"anlam":"Yayla atılan, ucu sivri, ince, uzun çubuk","ozelliklerListe":[{"tur":"3","tam_adi":"isim"}]}]}]"""
        try {
            assertEquals("okumak", look(FakeNetwork()).defineWord("okuyorum", "tr")?.word)
        } finally {
            TDK.remove("okumak")
            TDK.remove("ok")
        }
    }

    @Test
    fun `with TDK out of reach - Wiktionary's Turkish entry, found the Turkish way`() {
        val l = look(FakeNetwork(tdk = false))
        val insan = l.defineWord("İnsan", "tr")!!
        assertEquals(listOf("insan", "Turkish", DefinitionSource.WIKTIONARY), listOf(insan.word, insan.language, insan.source))
        assertEquals("ışık", l.defineWord("Işık", "tr")?.word)
        // An inflected word Wiktionary doesn't have: Google's translation instead of "No dictionary entry".
        assertTrue(l.defineWord("evlerinden", "tr").toString().contains("from their homes"))
    }

    @Test
    fun `TDK not answering once doesn't lose the Turkish definition - it is asked again`() {
        TDK["ılık"] = """[{"madde":"ılık","anlamlarListe":[{"anlam":"Soğukla sıcak arası, ne soğuk ne sıcak","ozelliklerListe":[{"tur":"3","tam_adi":"sıfat"}]}]}]"""
        try {
            // The first request fails outright.
            var tdkCalls = 0
            val failing = FakeNetwork()
            failing.before = { c, _ -> if (c.host == "sozluk.gov.tr" && ++tdkCalls == 1) throw IOException("Network request failed") }
            val def = look(failing).defineWord("ılık", "tr")!!
            assertEquals(listOf("ılık", DefinitionSource.TDK), listOf(def.word, def.source))
            assertEquals(2, tdkCalls)

            // The first request is left unanswered: a second goes out after a moment, and its answer is used.
            var hanging = 0
            val silent = FakeNetwork()
            silent.before = { c, cancel ->
                if (c.host == "sozluk.gov.tr" && ++hanging == 1) {
                    val stopped = CountDownLatch(1)
                    cancel?.onCancel { stopped.countDown() }
                    stopped.await(30, TimeUnit.SECONDS)
                    throw IOException("Aborted")
                }
            }
            val started = System.currentTimeMillis()
            val again = look(silent).defineWord("ılık", "tr")!!
            assertEquals(listOf("ılık", DefinitionSource.TDK), listOf(again.word, again.source))
            assertTrue(System.currentTimeMillis() - started < 5000)
        } finally {
            TDK.remove("ılık")
        }
    }

    @Test
    fun `TDK out of reach - asked twice at most, its base words not tried one by one, and the English meaning shown`() {
        val net = FakeNetwork(tdk = false)
        val def = look(net).defineWord("evlerinden", "tr")
        assertEquals(2, net.calls.count { it.host == "sozluk.gov.tr" })
        assertTrue(def.toString().contains("from their homes"))
    }

    @Test
    fun `a book with no language - the word's language as Google detects it`() {
        assertEquals("Turkish", look(FakeNetwork(tdk = false)).defineWord("insan")?.language)
    }

    @Test
    fun `nothing reachable - says there's no connection`() {
        val e = assertThrows<LookupError> { look { _, _, _, _ -> throw IOException("Network request failed") }.defineWord("ışık", "tr") }
        assertTrue(e.offline)
    }

    @Test
    fun `no request goes out after the card was closed`() {
        val card = Cancel()
        val hosts = Collections.synchronizedList(ArrayList<String>())
        val net = Http { url, _, _, _ ->
            hosts.add(hostOf(url))
            // Wiktionary answers with nothing usable, and the person closes the card meanwhile.
            card.cancel()
            HttpResponse(200, "{}")
        }
        runCatching { look(net).defineWord("serendipity", "en", card) }
        assertEquals(listOf("en.wiktionary.org"), hosts)
    }

    @Test
    fun `a damaged character code doesn't leave the look-up waiting`() {
        TDK["damla"] = """[{"madde":"damla","anlamlarListe":[{"anlam":"Sıvının yuvarlak parçası &#99999999;","ozelliklerListe":[{"tur":"3","tam_adi":"isim"}]}]}]"""
        try {
            val def = look(FakeNetwork()).defineWord("damla", "tr")
            assertNotNull(def)
            assertEquals(listOf("damla", DefinitionSource.TDK, "Sıvının yuvarlak parçası &#99999999;"), listOf(def.word, def.source, def.senses[0].defs[0].text))
        } finally {
            TDK.remove("damla")
        }
    }
}

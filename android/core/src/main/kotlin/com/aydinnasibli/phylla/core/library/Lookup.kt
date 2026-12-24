// Definitions and translations shown inside the app. No keys: definitions come
// from Wiktionary (every language, explained in English), with Google's
// dictionary as a fallback; Turkish words also from the Turkish Language
// Association's dictionary (TDK), in Turkish, with the English meaning under
// it. Translations come from Google Translate, with MyMemory as a fallback.
//
// The answers are read by pure functions (parse*), tested on captured
// answers; Lookup does the asking, blocking, so callers run it off the main
// thread.
package com.aydinnasibli.phylla.core.library

import com.aydinnasibli.phylla.core.engine.collapseSpaces
import com.aydinnasibli.phylla.core.engine.fold
import com.aydinnasibli.phylla.core.engine.hasNonSpace
import com.aydinnasibli.phylla.core.engine.jsTrim
import com.aydinnasibli.phylla.core.engine.jsTrimStart
import com.aydinnasibli.phylla.core.engine.normaliseLanguage
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonElement
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import java.text.Normalizer
import java.util.concurrent.CompletableFuture
import java.util.concurrent.CompletionException
import java.util.concurrent.ExecutionException
import java.util.concurrent.ExecutorService
import java.util.concurrent.Executors
import java.util.concurrent.TimeUnit
import java.util.concurrent.TimeoutException
import java.util.concurrent.atomic.AtomicBoolean

data class Def(val text: String, val example: String? = null)

data class Sense(
    /** Part of speech: "Noun", "Verb", ... */
    val pos: String,
    val defs: List<Def>,
)

enum class DefinitionSource(val label: String) { WIKTIONARY("Wiktionary"), GOOGLE("Google"), TDK("TDK") }

data class Definition(
    val word: String,
    /** Language the entry is for, e.g. "English". */
    val language: String? = null,
    val senses: List<Sense>,
    val source: DefinitionSource,
    /** Under a Turkish definition: what the word means in English. */
    val english: Definition? = null,
    /** Google's short translation of the very word selected ("evlerinden": "from their homes"). */
    val gloss: String? = null,
)

enum class TranslationSource(val label: String) { GOOGLE("Google Translate"), MYMEMORY("MyMemory") }

data class Translation(
    val text: String,
    /** Detected source language code. */
    val from: String? = null,
    /** Only the beginning of a long selection was translated. */
    val partial: Boolean = false,
    /** The service that translated it, credited under the translation. */
    val source: TranslationSource,
)

/** A translation as a service's answer gives it. */
data class Translated(val text: String, val from: String? = null)

data class Language(val code: String, val name: String)

/** Languages offered as translation targets. */
val LANGUAGES: List<Language> = listOf(
    Language("en", "English"),
    Language("az", "Azərbaycan"),
    Language("tr", "Türkçe"),
    Language("ru", "Русский"),
    Language("uk", "Українська"),
    Language("de", "Deutsch"),
    Language("fr", "Français"),
    Language("es", "Español"),
    Language("it", "Italiano"),
    Language("pt", "Português"),
    Language("pl", "Polski"),
    Language("nl", "Nederlands"),
    Language("ka", "ქართული"),
    Language("kk", "Қазақ"),
    Language("uz", "Oʻzbek"),
    Language("fa", "فارسی"),
    Language("ar", "العربية"),
    Language("zh-CN", "中文"),
    Language("ja", "日本語"),
    Language("ko", "한국어"),
)

/**
 * The language to translate a book's text into: the one chosen for books in
 * its language (`chosen`, "" for books whose language isn't known); else the
 * one chosen by older versions for all books, the phone's, English or
 * Turkish, whichever isn't the book's own (Turkish into Turkish says nothing).
 */
fun translateTarget(bookLang: String?, chosen: Map<String, String>, legacy: String, phone: String): String {
    val from = normaliseLanguage(bookLang) ?: ""
    chosen[from]?.takeIf { it.isNotEmpty() }?.let { return it }
    val target = listOf(legacy, phone, "en", "tr").firstOrNull { it.isNotEmpty() && normaliseLanguage(it) != from }
    return LANGUAGES.firstOrNull { it.code == target || it.code.take(2) == target }?.code ?: target ?: "en"
}

fun languageName(code: String?): String? {
    if (code.isNullOrEmpty()) return null
    val c = code.lowercase()
    return LANGUAGES.firstOrNull { it.code.lowercase() == c || it.code.take(2) == c.take(2) }?.name
}

private const val TIMEOUT_MS = 12000

/**
 * Who is asking, sent to Wikimedia and TDK. Wikimedia refuses requests
 * without a real User-Agent ("Please set a user-agent", 403), and an Android
 * app's requests otherwise go out as Java's or okhttp's; the Api-User-Agent
 * header alone isn't taken instead.
 */
const val USER_AGENT = "Phylla/1.0 (https://github.com/aydinnasibli/phylla; personal e-book reader)"
private val IDENTIFIED = mapOf("User-Agent" to USER_AGENT, "Api-User-Agent" to USER_AGENT)

/** Thrown when there is no connection (`offline`) or the service didn't answer properly. */
class LookupError(message: String, val offline: Boolean = false) : Exception(message)

// ---------- reading the answers ----------

private val SOFT = Regex("[\\u00AD\\u200B]")
private val LEADING_NON_WORD = Regex("^[^\\p{L}\\p{N}]+")
private val TRAILING_NON_WORD = Regex("[^\\p{L}\\p{M}\\p{N}]+$")

/** The word to look up from a selection: composed, no punctuation around it (a final accent stays: "kuş" written decomposed). */
fun cleanWord(text: String): String {
    var s = Normalizer.normalize(text, Normalizer.Form.NFC)
    s = SOFT.replace(s, "")
    s = LEADING_NON_WORD.replace(s, "")
    s = TRAILING_NON_WORD.replace(s, "")
    return jsTrim(collapseSpaces(s))
}

/**
 * A word in lower case as its language writes it: Turkish (and Azerbaijani)
 * I is ı and İ is i ("Işık" -> "ışık", "İnsan" -> "insan"; a plain lower case
 * gives "işık" and "i̇nsan", which no dictionary has).
 */
fun lowerWord(word: String, lang: String? = null): String {
    val turkic = lang == "tr" || lang == "az"
    return (if (turkic) word.replace('I', 'ı') else word).replace('İ', 'i').lowercase()
}

private val ENTITIES = mapOf("amp" to "&", "lt" to "<", "gt" to ">", "quot" to "\"", "apos" to "'", "nbsp" to " ", "#39" to "'")
private val TAG = Regex("<[^>]*>")
private val ENTITY = Regex("&(#\\d+|#x[0-9a-f]+|\\w+);", RegexOption.IGNORE_CASE)

/** Wiktionary returns small bits of HTML; keep only the text. */
fun stripHtml(html: String): String {
    val noTags = TAG.replace(html, "")
    val decoded = ENTITY.replace(noTags) { m ->
        val e = m.groupValues[1]
        ENTITIES[e]?.let { return@replace it }
        if (e[0] == '#') {
            val n = if (e.length > 1 && (e[1] == 'x' || e[1] == 'X')) e.substring(2).toLongOrNull(16) else e.substring(1).toLongOrNull()
            // Beyond the last code point (a damaged entry): kept as written.
            if (n != null && n <= 0x10ffff) String(Character.toChars(n.toInt())) else m.value
        } else {
            m.value
        }
    }
    return jsTrim(collapseSpaces(decoded))
}

/**
 * Read Wiktionary's answer, preferring the entry in the book's language, then
 * English. `only`: that language's entry or nothing.
 */
fun parseWiktionary(word: String, json: JsonElement?, lang: String? = null, only: Boolean = false): Definition? {
    val byLang = json as? JsonObject ?: return null
    val codes = byLang.keys.filter { byLang[it] is JsonArray }
    val want = normaliseLanguage(lang)
    val code = (if (want != null) codes.firstOrNull { it == want } else null)
        ?: (if (only) null else codes.firstOrNull { it == "en" } ?: codes.firstOrNull())
        ?: return null
    val entries = byLang[code] as JsonArray
    val senses = ArrayList<Sense>()
    for (s in entries) {
        val so = s.obj() ?: continue
        val defs = so["definitions"].list().mapNotNull { d ->
            val o = d.obj() ?: return@mapNotNull null
            val text = stripHtml(o["definition"].str() ?: "")
            if (text.isEmpty()) return@mapNotNull null
            val ex = o["parsedExamples"].list().firstOrNull()?.obj()?.get("example").str() ?: o["examples"].list().firstOrNull().str()
            Def(text, if (!ex.isNullOrEmpty()) stripHtml(ex) else null)
        }
        if (defs.isNotEmpty()) senses.add(Sense(so["partOfSpeech"].str() ?: "", defs.take(6)))
    }
    if (senses.isEmpty()) return null
    return Definition(word = word, language = entries.firstOrNull().obj()?.get("language").str(), senses = senses, source = DefinitionSource.WIKTIONARY)
}

/**
 * Google's dictionary (dt=md with dj=1, named fields):
 * { definitions: [{ pos, entry: [{ gloss, example? }], base_form? }] }.
 */
fun parseGoogleDefinitions(word: String, json: JsonElement?): Definition? {
    val list = json.obj()?.get("definitions") as? JsonArray ?: return null
    val senses = ArrayList<Sense>()
    var base: String? = null
    for (d in list) {
        val o = d.obj() ?: continue
        val entry = o["entry"] as? JsonArray ?: continue
        if (base == null) base = o["base_form"].str()
        val defs = entry.mapNotNull { e -> e.obj()?.get("gloss").str()?.takeIf { it.isNotEmpty() }?.let { Def(it, e.obj()?.get("example").str()) } }
        if (defs.isNotEmpty()) senses.add(Sense(o["pos"].str() ?: "", defs.take(6)))
    }
    if (senses.isEmpty()) return null
    return Definition(word = base ?: word, senses = senses, source = DefinitionSource.GOOGLE)
}

data class Gloss(val gloss: String? = null, val from: String? = null)

/** Google's answer with named fields (dj=1): the short translation of the word and the language it detected. */
fun parseGoogleGloss(json: JsonElement?): Gloss {
    val j = json.obj() ?: return Gloss()
    val sentences = j["sentences"] as? JsonArray
    val gloss = sentences?.joinToString("") { it.obj()?.get("trans").str() ?: "" }?.let(::jsTrim) ?: ""
    return Gloss(gloss.ifEmpty { null }, j["src"].str())
}

/**
 * TDK's dictionary (sozluk.gov.tr/gts, unofficial): a list of entries, one
 * per word of that spelling, [{ madde, anlamlarListe: [{ anlam,
 * orneklerListe?: [{ ornek }], ozelliklerListe?: [{ tur, tam_adi }] }] }],
 * or { error } when there's none. Part of speech is the feature of type 3,
 * usage (mecaz, eskimiş...) of type 4.
 */
fun parseTdk(json: JsonElement?): Definition? {
    val list = json as? JsonArray ?: return null
    class Group(val pos: String, val defs: ArrayList<Def> = ArrayList())
    val senses = ArrayList<Group>()
    var word: String? = null
    for (entry in list) {
        val e = entry.obj() ?: continue
        val meanings = e["anlamlarListe"] as? JsonArray ?: continue
        if (word == null) word = e["madde"].str()
        var sense: Group? = null
        for (a in meanings) {
            val ao = a.obj() ?: continue
            val anlam = ao["anlam"].str()?.takeIf { hasNonSpace(it) } ?: continue
            val features = ao["ozelliklerListe"].list()
            // String(f.tur): TDK writes the type as a string or a number.
            fun named(tur: String) = features.mapNotNull { f ->
                val fo = f.obj() ?: return@mapNotNull null
                val t = (fo["tur"] as? JsonPrimitive)?.content
                if (t == tur) fo["tam_adi"].str() else null
            }
            val pos = named("3").joinToString(", ")
            // A new part of speech starts a new group; meanings without one belong to the one before.
            if (sense == null || (pos.isNotEmpty() && pos != sense.pos)) {
                sense = Group(pos)
                senses.add(sense)
            }
            val usage = named("4")
            val example = ao["orneklerListe"].list().firstNotNullOfOrNull { it.obj()?.get("ornek").str() }
            val text = stripHtml(anlam)
            sense.defs.add(Def(if (usage.isNotEmpty()) "(${usage.joinToString(", ")}) $text" else text, example?.takeIf { it.isNotEmpty() }?.let(::stripHtml)))
        }
    }
    val kept = senses.filter { it.defs.isNotEmpty() }.map { Sense(it.pos, it.defs.take(8)) }
    if (word == null || kept.isEmpty()) return null
    return Definition(word = word, language = "Turkish", senses = kept, source = DefinitionSource.TDK)
}

/** Read Google Translate's answer: [[[translated, original, ...], ...], null, "from", ...]. */
fun parseTranslation(json: JsonElement?): Translated? {
    val a = json as? JsonArray ?: return null
    val parts = a.getOrNull(0) as? JsonArray ?: return null
    val text = jsTrim(parts.joinToString("") { p -> (p as? JsonArray)?.getOrNull(0).str() ?: "" })
    if (text.isEmpty()) return null
    return Translated(text, a.getOrNull(2).str())
}

/**
 * Read MyMemory's answer. Its errors (text too long, daily limit used up)
 * come back as a "translation" with another responseStatus: null then.
 */
fun parseMyMemory(json: JsonElement?): Translated? {
    val j = json.obj() ?: return null
    // Number(responseStatus): it comes as 200 or as "403".
    val status = (j["responseStatus"] as? JsonPrimitive)?.content?.trim()?.toDoubleOrNull()
    if (status != 200.0 || j["quotaFinished"].bool() == true) return null
    val data = j["responseData"].obj()
    val text = data?.get("translatedText").str()?.let(::jsTrim) ?: ""
    if (text.isEmpty()) return null
    return Translated(text, data?.get("detectedLanguage").str())
}

// ---------- addresses ----------

private const val UNRESERVED = "ABCDEFGHIJKLMNOPQRSTUVWXYZabcdefghijklmnopqrstuvwxyz0123456789-_.!~*'()"

/** JavaScript's encodeURIComponent; a broken surrogate pair is sent as U+FFFD. */
fun encodeUriComponent(s: String): String {
    val sb = StringBuilder(s.length * 3)
    var i = 0
    while (i < s.length) {
        val c = s[i]
        if (UNRESERVED.indexOf(c) >= 0) {
            sb.append(c)
            i++
            continue
        }
        val cp: Int
        if (Character.isHighSurrogate(c) && i + 1 < s.length && Character.isLowSurrogate(s[i + 1])) {
            cp = Character.toCodePoint(c, s[i + 1])
            i += 2
        } else {
            cp = if (Character.isSurrogate(c)) 0xFFFD else c.code
            i++
        }
        for (b in String(Character.toChars(cp)).toByteArray(Charsets.UTF_8)) {
            sb.append('%').append("0123456789ABCDEF"[(b.toInt() shr 4) and 15]).append("0123456789ABCDEF"[b.toInt() and 15])
        }
    }
    return sb.toString()
}

/** Length of encodeUriComponent(s), without making it. */
private fun encodedLength(s: String): Int {
    var n = 0
    var i = 0
    while (i < s.length) {
        val c = s[i]
        when {
            UNRESERVED.indexOf(c) >= 0 -> n += 1
            c.code < 0x80 -> n += 3
            c.code < 0x800 -> n += 6
            Character.isHighSurrogate(c) && i + 1 < s.length && Character.isLowSurrogate(s[i + 1]) -> {
                n += 12
                i++
            }
            else -> n += 9
        }
        i++
    }
    return n
}

private fun gtx(q: String, to: String, dt: List<String>, named: Boolean = false) =
    "https://translate.googleapis.com/translate_a/single?client=gtx&sl=auto&tl=${encodeUriComponent(to)}&${dt.joinToString("&") { "dt=$it" }}${if (named) "&dj=1" else ""}&q=${encodeUriComponent(q)}"

private fun wiktionaryUrl(w: String) = "https://en.wiktionary.org/api/rest_v1/page/definition/${encodeUriComponent(w.replace(' ', '_'))}"
private fun tdkUrl(w: String) = "https://sozluk.gov.tr/gts?ara=${encodeUriComponent(w)}"

// ---------- Turkish base words ----------

/**
 * Turkish endings, as patterns: A is a or e, I is ı, i, u or ü, D is d or t,
 * C is c or ç (vowel harmony and consonant assimilation). Verb endings leave a
 * verb stem, looked up as its infinitive ("geldi" -> gel -> gelmek).
 */
private const val VERB_ENDINGS =
    "Iyordu Iyorum Iyorsun Iyoruz Iyorlar Iyor yor mIyor AcAktI AcAğIm AcAğIz AcAk yAcAk mAyAcAk mAlIydI mAlI mIştI mIş mAmIş DIlAr DIğImIz DIğInI DIğIm DIğI DIm DIn DIk DInIz DI mAdI " +
        "ArAk yArAk IncA yIncA Ip yIp Abil yAbil mAz mAk mAsI mA sA An yAn Ar Ir r"
private const val NOUN_ENDINGS =
    "lArInDAn lArInDA lArInA lArInI lArIn lArI lAr ImIzIn ImIzDAn ImIzDA ImIzA ImIz InIzIn InIzDAn InIzDA InIz mIz nIz " +
        "InDAn nDAn DAn InDA nDA DA InA nA yA A InI nI yI sI I InIn nIn In Im m ylA lA DIr ki CA lIk sIz lI CI yken ken ydI ymIş ysA"

private fun expand(pattern: String): List<String> {
    val choices = mapOf('A' to listOf("a", "e"), 'I' to listOf("ı", "i", "u", "ü"), 'D' to listOf("d", "t"), 'C' to listOf("c", "ç"))
    var out = listOf("")
    for (c in pattern) out = out.flatMap { o -> (choices[c] ?: listOf(c.toString())).map { o + it } }
    return out
}

/** All endings, longest first, with whether they leave a verb stem. */
private val ENDINGS: List<Pair<String, Boolean>> by lazy {
    (VERB_ENDINGS.split(' ').flatMap { p -> expand(p).map { it to true } } + NOUN_ENDINGS.split(' ').flatMap { p -> expand(p).map { it to false } })
        .sortedByDescending { it.first.length }
}

private const val VOWELS = "aeıioöuüâîû"
private const val BACK_VOWELS = "aıouâû"

private fun hasVowel(s: String) = s.any { it in VOWELS }

/** The infinitive of a verb stem: -mak after a back vowel, -mek after a front one. */
private fun infinitive(stem: String): String {
    val v = stem.lastOrNull { it in VOWELS }
    return stem + if (v != null && v in BACK_VOWELS) "mak" else "mek"
}

/** p, ç, t, k at the end of a word become b, c, d, ğ before an ending: back again ("kitabı" -> kitap). */
private fun hardened(stem: String): String? {
    val to = when (stem.lastOrNull()) {
        'b' -> 'p'; 'c' -> 'ç'; 'd' -> 't'; 'ğ' -> 'k'; 'g' -> 'k'
        else -> return null
    }
    return stem.dropLast(1) + to
}

/** Most base words tried for an inflected one (TDK only knows base words). */
private const val MAX_STEMS = 4

/**
 * The verb stems an ending may have left, most likely first. -(I)yor takes
 * the stem's own last vowel: "okuyor" is oku-, "yaşıyor" yaşa- (a and e turn
 * into ı and i before it), "diyor" de-, and "geliyor" gel-, with the vowel
 * only joining. A softened last consonant is hardened again ("gidiyor": git-).
 */
private fun verbStems(stem: String, ending: String): List<String> {
    val out = ArrayList<String>()
    val v = if (ending.length >= 4 && ending[0] in "ıiuü" && ending.startsWith("yor", 1)) ending[0] else null
    if (v != null) {
        if (v == 'ı' || v == 'i') out.add(stem + if (v == 'ı') 'a' else 'e')
        out.add(stem + v)
    } else if (ending.startsWith("yor") && (stem.endsWith('ı') || stem.endsWith('i'))) {
        out.add(stem.dropLast(1) + if (stem.endsWith('ı')) 'a' else 'e')
    }
    out.add(stem)
    hardened(stem)?.let(out::add)
    return out
}

/**
 * Words a Turkish word may come from, most likely first: its endings trimmed
 * one after another ("evlerinden" -> ev; "kızlarımızın" -> kızlarımız, kızlar,
 * kız), softened consonants hardened again; after a verb ending only verbs,
 * as infinitives ("okuyorum" -> okumak, never "ok", an arrow).
 */
fun turkishStems(word: String): List<String> {
    val out = ArrayList<String>()
    fun add(w: String?) {
        if (w != null && w != word && w !in out) out.add(w)
    }
    var stem = word
    var peel = 0
    while (peel < 3 && out.size < MAX_STEMS) {
        val found = ENDINGS.firstOrNull { (e) -> stem.endsWith(e) && stem.length - e.length >= 2 && hasVowel(stem.substring(0, stem.length - e.length)) } ?: break
        val (ending, verb) = found
        stem = stem.substring(0, stem.length - ending.length)
        if (verb) {
            for (v in verbStems(stem, ending)) add(infinitive(v))
            break
        }
        add(hardened(stem))
        add(stem)
        peel++
    }
    return out.take(MAX_STEMS)
}

// ---------- requests ----------

/**
 * Longest text sent in one request, counted as it travels in the address
 * (a Cyrillic letter takes 6 characters there, a Chinese one 9): servers
 * refuse addresses much longer than this.
 */
const val MAX_ENCODED = 6000

/** Text with any broken surrogate pairs (from a damaged book) replaced, so it can be sent. */
fun wellFormed(text: String): String {
    val sb = StringBuilder(text.length)
    var i = 0
    while (i < text.length) {
        val c = text[i]
        if (Character.isHighSurrogate(c)) {
            if (i + 1 < text.length && Character.isLowSurrogate(text[i + 1])) {
                sb.append(c).append(text[i + 1])
                i += 2
                continue
            }
            sb.append('�')
        } else {
            sb.append(if (Character.isLowSurrogate(c)) '�' else c)
        }
        i++
    }
    return sb.toString()
}

/**
 * The beginning of `text` that fits in one request, cut at a sentence (or a
 * space) when it doesn't all fit. `size` measures a piece of text; by default
 * its length in the address.
 */
fun fitForRequest(text: String, max: Int = MAX_ENCODED, size: (String) -> Int = ::encodedLength): String {
    if (size(text) <= max) return text
    // Never end on the first half of a pair: that can't be encoded.
    fun end(n: Int) = if (n > 0 && Character.isHighSurrogate(text[n - 1])) n - 1 else n
    // Longest prefix that fits, then back to the last sentence end or space in it.
    var lo = 0
    var hi = text.length
    while (lo < hi) {
        val mid = (lo + hi + 1) / 2
        if (size(text.substring(0, end(mid))) <= max) lo = mid else hi = mid - 1
    }
    lo = end(lo)
    val head = text.substring(0, lo)
    val sentence = maxOf(head.lastIndexOf(". "), head.lastIndexOf("! "), head.lastIndexOf("? "), head.lastIndexOf("。"))
    if (sentence > lo / 2.0) return head.substring(0, sentence + 1)
    val space = head.lastIndexOf(' ')
    return if (space > lo / 2.0) head.substring(0, space) else head
}

/** MyMemory takes at most 500 characters per request... */
const val MYMEMORY_PIECE = 500
/** ...and 5,000 a day without an account: a long selection sends only its beginning. */
const val MYMEMORY_TOTAL = 1500

/** TDK is unofficial and sometimes slow: not waited for as long as the others. */
private const val TDK_TIMEOUT_MS = 7000
/**
 * TDK's server now and then leaves a connection unanswered (it answers the
 * next one at once): a second request goes out when the first hasn't
 * answered after this long, or failed.
 */
private const val TDK_AGAIN_MS = 2500L

private val SOFT_HYPHEN = Regex("\\u00AD")

/** A definition that is only Google's short translation of the word. */
private fun glossOnly(word: String, gloss: String) = Definition(word, senses = listOf(Sense("", listOf(Def(gloss)))), source = DefinitionSource.GOOGLE)

private fun <T> CompletableFuture<T>.await(): T = try {
    join()
} catch (e: CompletionException) {
    throw e.cause ?: e
}

/**
 * Looking words up and translating, over `http`. Every call blocks until the
 * answer is in (several requests go out at once where that is faster);
 * `cancel` (the card was closed) stops what's still to be sent.
 */
class Lookup(
    private val http: Http = UrlConnectionHttp(),
    private val executor: ExecutorService = Executors.newCachedThreadPool { r -> Thread(r, "phylla-lookup").apply { isDaemon = true } },
) : AutoCloseable {
    private fun getJson(url: String, headers: Map<String, String>, cancel: Cancel?, timeout: Int = TIMEOUT_MS): JsonElement? {
        // The card was closed: nothing more is sent.
        if (cancel?.isCancelled == true) throw LookupError("Cancelled")
        val res = try {
            http.get(url, headers, timeout, cancel)
        } catch (e: Exception) {
            // No connection, or it took too long.
            throw e as? LookupError ?: LookupError(e.toString(), offline = true)
        }
        if (res.status == 404) return null
        if (res.status !in 200..299) throw LookupError("HTTP ${res.status}")
        // A sign-in or "unusual traffic" page instead of an answer.
        return parseJsonOrNull(res.body) ?: throw LookupError("Not JSON")
    }

    private fun <T> async(job: () -> T): CompletableFuture<T> = CompletableFuture.supplyAsync(job, executor)

    /**
     * TDK's entry for a word (null: TDK has no such word), asked again once if
     * the first request fails or hangs; the first answer is used. Throws when
     * neither got one.
     */
    private fun askTdk(w: String, cancel: Cancel?): Definition? {
        val result = CompletableFuture<Definition?>()
        val lock = Any()
        val tries = ArrayList<Cancel>()
        var failed = 0
        fun finish(value: Definition?, error: Throwable?) {
            synchronized(lock) {
                if (result.isDone) return
                if (error != null) result.completeExceptionally(error) else result.complete(value)
                tries.forEach { it.cancel() }
            }
        }
        fun start() {
            val ctl = Cancel()
            synchronized(lock) { tries.add(ctl) }
            val stop = cancel?.onCancel { ctl.cancel() }
            executor.execute {
                try {
                    val json = getJson(tdkUrl(w), IDENTIFIED, ctl, TDK_TIMEOUT_MS)
                    // An answer that can't be read fails the look-up instead of leaving it waiting forever.
                    val def = try {
                        parseTdk(json)
                    } catch (e: Exception) {
                        finish(null, LookupError("TDK: $e"))
                        return@execute
                    }
                    finish(def, null)
                } catch (e: Exception) {
                    var again = false
                    synchronized(lock) {
                        failed++
                        if (cancel?.isCancelled == true || failed == 2) finish(null, e)
                        // Failed before the second went out: it goes now.
                        else if (tries.size < 2) again = true
                    }
                    if (again) start()
                } finally {
                    stop?.close()
                }
            }
        }
        start()
        try {
            return result.get(TDK_AGAIN_MS, TimeUnit.MILLISECONDS)
        } catch (_: TimeoutException) {
            var again = false
            synchronized(lock) { if (!result.isDone && tries.size < 2) again = true }
            if (again) start()
        } catch (e: ExecutionException) {
            throw e.cause ?: e
        }
        return result.await()
    }

    /**
     * Definitions of a word in a book of language `lang` (unknown: the language
     * Google detects). Returns null when no dictionary knows it; throws
     * LookupError when none could be reached.
     */
    fun defineWord(text: String, lang: String? = null, cancel: Cancel? = null): Definition? {
        val word = cleanWord(text)
        if (word.isEmpty()) return null
        val reached = AtomicBoolean(false)
        // Google, asked once: the word's language when the book doesn't say, its
        // short translation, and its own dictionary as a fallback.
        var google: CompletableFuture<JsonElement?>? = null
        val googleLock = Any()
        fun askGoogle(): CompletableFuture<JsonElement?> = synchronized(googleLock) {
            google ?: async {
                try {
                    getJson(gtx(word, "en", listOf("t", "md"), true), emptyMap(), cancel).also { reached.set(true) }
                } catch (e: LookupError) {
                    if (cancel?.isCancelled == true) throw e
                    null
                }
            }.also { google = it }
        }
        val language = normaliseLanguage(lang) ?: normaliseLanguage(parseGoogleGloss(askGoogle().await()).from)
        /** Google's translation of the word, when it says something the word doesn't. */
        fun gloss(): String? {
            val g = parseGoogleGloss(askGoogle().await()).gloss
            return if (g != null && fold(g) != fold(word)) g else null
        }
        fun wiktionary(w: String, only: Boolean): Definition? = try {
            val def = parseWiktionary(w, getJson(wiktionaryUrl(w), mapOf("Accept" to "application/json") + IDENTIFIED, cancel), language, only)
            reached.set(true)
            def
        } catch (e: LookupError) {
            if (cancel?.isCancelled == true) throw e
            null
        }

        if (language == "tr") {
            val lower = lowerWord(word, "tr")
            val stems = turkishStems(lower)
            // Asked meanwhile: the English entry for the word as it is, and Google's translation of it.
            val asIs = async { runCatching { wiktionary(lower, true) }.getOrNull() }
            val meaning = async { runCatching { gloss() }.getOrNull() }
            // TDK: the word, or else the word it comes from (TDK only lists base words),
            // one at a time: a burst of requests is what TDK's server is likeliest to leave unanswered.
            var turkish: Definition? = null
            try {
                for (w in listOf(lower) + stems) {
                    turkish = askTdk(w, cancel)
                    reached.set(true)
                    if (turkish != null) break
                }
            } catch (e: Exception) {
                if (cancel?.isCancelled == true) throw e as? LookupError ?: LookupError("Cancelled")
                // TDK out of reach for now: the English meaning stands alone.
            }
            // The English meaning: Wiktionary's Turkish entry for the base word, or the word, or a word it may come from.
            val base = turkish?.word?.takeIf { it != lower }
            var english = (if (base != null) wiktionary(base, true) else null) ?: asIs.await()
            if (english == null && turkish == null) {
                val others = (if (word != lower) listOf(word) else emptyList()) + stems.take(2)
                english = others.map { w -> async { wiktionary(w, true) } }.map { it.await() }.firstOrNull { it != null }
            }
            val g = meaning.await()
            if (cancel?.isCancelled == true) throw LookupError("Cancelled")
            if (english == null && g != null) english = glossOnly(word, g)
            // Google's translation of the very word, unless it is already the English meaning shown.
            val extra = if (g != null && english?.source != DefinitionSource.GOOGLE) g else null
            if (turkish != null) return turkish.copy(english = english ?: turkish.english, gloss = extra ?: turkish.gloss)
            if (english != null) return english.copy(gloss = extra ?: english.gloss)
            if (!reached.get()) throw LookupError("No connection", offline = true)
            return null
        }

        val lower = lowerWord(word, language)
        for (w in linkedSetOf(word, lower)) {
            wiktionary(w, false)?.let { return it }
        }
        parseGoogleDefinitions(word, askGoogle().await())?.let { return it }
        gloss()?.let { return glossOnly(word, it) }
        if (!reached.get()) throw LookupError("No connection", offline = true)
        return null
    }

    private fun viaGoogle(all: String, to: String, cancel: Cancel?): Translation {
        val q = fitForRequest(all)
        val t = parseTranslation(getJson(gtx(q, to, listOf("t")), emptyMap(), cancel)) ?: throw LookupError("Empty translation")
        return Translation(t.text, t.from, q.length < all.length, TranslationSource.GOOGLE)
    }

    private fun viaMyMemory(all: String, to: String, cancel: Cancel?): Translation {
        val chars = { s: String -> s.length }
        val q = fitForRequest(all, MYMEMORY_TOTAL, chars)
        val parts = ArrayList<String>()
        var from: String? = null
        var rest = q
        while (rest.isNotEmpty()) {
            val piece = fitForRequest(rest, MYMEMORY_PIECE, chars)
            rest = jsTrimStart(rest.substring(piece.length))
            val url = "https://api.mymemory.translated.net/get?langpair=autodetect|${encodeUriComponent(to)}&q=${encodeUriComponent(piece)}"
            val t = parseMyMemory(getJson(url, emptyMap(), cancel)) ?: throw LookupError("Empty translation")
            parts.add(t.text)
            if (from == null) from = t.from
        }
        if (parts.isEmpty()) throw LookupError("Empty translation")
        return Translation(parts.joinToString(" "), from, q.length < all.length, TranslationSource.MYMEMORY)
    }

    /**
     * Translate a selection. Google Translate first: the best translations, but
     * no official API, and it turns away addresses it thinks send too many
     * requests. When it fails, MyMemory (official, free, a daily limit) takes over.
     */
    fun translateText(text: String, to: String, cancel: Cancel? = null): Translation {
        val all = wellFormed(jsTrim(SOFT_HYPHEN.replace(text, "")))
        return try {
            viaGoogle(all, to, cancel)
        } catch (e: LookupError) {
            if (cancel?.isCancelled == true) throw e
            viaMyMemory(all, to, cancel)
        }
    }

    override fun close() {
        executor.shutdownNow()
    }
}

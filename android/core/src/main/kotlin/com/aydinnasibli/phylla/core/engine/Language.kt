// A book's language as a two-letter code ("en", "tr"): what hyphenation,
// look-up and the page's Turkish typography go by. Books name it in many
// ways ("tr-TR", "tur", "Turkish"), and TXT files not at all, so it is also
// guessed from the text.
package com.aydinnasibli.phylla.core.engine

/** Three-letter (ISO 639-2) codes of the languages the app is likely to meet. */
private val THREE = mapOf(
    "eng" to "en", "tur" to "tr", "aze" to "az", "rus" to "ru", "ukr" to "uk", "bel" to "be", "bul" to "bg",
    "kaz" to "kk", "uzb" to "uz", "deu" to "de", "ger" to "de", "fra" to "fr", "fre" to "fr", "spa" to "es",
    "ita" to "it", "por" to "pt", "pol" to "pl", "nld" to "nl", "dut" to "nl", "swe" to "sv", "ces" to "cs",
    "cze" to "cs", "slk" to "sk", "slo" to "sk", "ell" to "el", "gre" to "el", "ara" to "ar", "fas" to "fa",
    "per" to "fa", "heb" to "he", "zho" to "zh", "chi" to "zh", "jpn" to "ja", "kor" to "ko",
)

/** Language names, in English and in the language itself. */
private val NAMES = mapOf(
    "english" to "en", "turkish" to "tr", "türkçe" to "tr", "turkce" to "tr", "azerbaijani" to "az",
    "azərbaycan" to "az", "russian" to "ru", "русский" to "ru", "ukrainian" to "uk", "українська" to "uk",
    "german" to "de", "deutsch" to "de", "french" to "fr", "français" to "fr", "spanish" to "es",
    "español" to "es", "italian" to "it", "italiano" to "it", "portuguese" to "pt", "português" to "pt",
    "polish" to "pl", "polski" to "pl", "dutch" to "nl", "nederlands" to "nl",
)

/**
 * The two-letter code for a language tag or name ("tr-TR", "tur",
 * "Turkish", "TR" → "tr"), or null if it isn't one.
 */
fun normaliseLanguage(tag: String?): String? {
    val t = tag?.let { jsTrim(it).lowercase() }
    if (t.isNullOrEmpty()) return null
    var cut = 0
    while (cut < t.length && t[cut] != '-' && t[cut] != '_' && !isJsSpace(t[cut])) cut++
    val head = t.substring(0, cut)
    if (head.length == 2 && head[0] in 'a'..'z' && head[1] in 'a'..'z') return head
    return THREE[head] ?: NAMES[head] ?: NAMES[t]
}

/** Common short words, which make up a large share of any running text. */
private val WORDS: List<Pair<String, Set<String>>> = listOf(
    "en" to "the and of to a in is that it was he for with as his on be at by i you her she had not but",
    // With the spellings of text typed without Turkish letters (icin, cok).
    "tr" to "ve bir bu da de ne için ile ama çok gibi daha o ben sen ki mi diye kadar her şey değil icin cok sey degil",
    "az" to "və bir bu da də nə üçün ilə amma çox kimi daha o mən sən ki hər şey deyil",
    "de" to "der die und in den von zu das mit sich des auf für ist im nicht ein eine als auch es",
    "fr" to "de la le et les des en un une du est que pour dans qui pas au il elle ne",
    "es" to "de la que el en y los del se las por un una para con no es al lo como",
    "it" to "di che il la per un non in una sono mi ho lo ma ha le si gli con del",
    "pt" to "de que não o a do da em um para é com uma os no se na por mais as dos",
    "ru" to "и в не на я что он с как а то это по но она к у из за так же от",
    "uk" to "і в не на що я він з як а та це по але вона до у із за так же від",
).map { (lang, words) -> lang to words.split(' ').toHashSet() }

// Letters of the alphabets WORDS uses (Latin, Greek, Cyrillic), as runs: a book's words.
private fun isWordChar(c: Char): Boolean =
    (c in 'a'..'z') || c == '\'' || (c in 'À'..'Ö') || (c in 'Ø'..'ö') ||
        (c in 'ø'..'ɏ') || (c in 'Ͱ'..'Ͽ') || (c in 'Ѐ'..'ԯ')

/** The sample's words, in lower case. */
private fun wordsOf(sample: String): List<String> {
    val s = sample.lowercase()
    val out = ArrayList<String>()
    var i = 0
    while (i < s.length) {
        if (!isWordChar(s[i])) {
            i++
            continue
        }
        val start = i
        while (i < s.length && isWordChar(s[i])) i++
        out.add(s.substring(start, i))
    }
    return out
}

/**
 * The language of a sample of a book's text, from its letters and its most
 * common words; null when the sample is too short or unclear. Only tells
 * apart the languages in WORDS. `clear`: only a guess the text leaves no
 * doubt about (twice the evidence), e.g. to overrule a book's metadata.
 */
fun guessLanguage(sample: String, clear: Boolean = false): String? {
    var latin = 0
    var cyrillic = 0
    // Letters only Turkish (and Azerbaijani) use among Latin alphabets: ı İ ğ Ğ ş Ş.
    var turkic = 0
    // ə: Azerbaijani, not Turkish.
    var schwa = 0
    for (c in sample) {
        if ((c in 'A'..'Z') || (c in 'a'..'z') || (c in 'À'..'ɏ')) latin++
        if (c in 'Ѐ'..'ӿ') cyrillic++
        if (c == 'ı' || c == 'İ' || c == 'ğ' || c == 'Ğ' || c == 'ş' || c == 'Ş') turkic++
        if (c == 'ə' || c == 'Ə') schwa++
    }
    if (latin + cyrillic < 200) return null
    val k = if (clear) 2 else 1
    // Turkish prose has ı ğ ş in about one letter in twelve; an English book
    // that names a few Turkish places, far fewer. Below this the words decide.
    if (latin > cyrillic && turkic > latin * 0.02 * k) return if (schwa > latin * 0.004) "az" else "tr"
    val words = wordsOf(sample)
    if (words.size < 40) return null
    var best: String? = null
    var bestShare = 0.0
    var second = 0.0
    for ((lang, set) in WORDS) {
        if ((lang == "ru" || lang == "uk") != (cyrillic > latin)) continue
        var n = 0
        for (w in words) if (w in set) n++
        val share = n.toDouble() / words.size
        if (share > bestShare) {
            second = bestShare
            bestShare = share
            best = lang
        } else if (share > second) second = share
    }
    // Running text in any of these languages is a fifth or more common words.
    if (clear && bestShare < second * 1.5) return null
    return if (bestShare >= 0.12 * (if (clear) 1.5 else 1.0)) best else null
}

/**
 * A book's language: what its metadata says (normalised), unless its text
 * clearly says otherwise (tools often stamp every book "en"); guessed from
 * the text when the metadata says nothing.
 */
fun bookLanguage(declared: String?, sample: String): String? {
    val named = normaliseLanguage(declared)
    val clear = guessLanguage(sample, true)
    if (clear != null && clear != named) return clear
    return named ?: guessLanguage(sample)
}

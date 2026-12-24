// Hyphenation by inserting soft hyphens (U+00AD) at the break points the
// language's TeX patterns allow. Both iOS and Android only break a word at a
// soft hyphen (and then draw a hyphen there), so this gives the same result
// on both, in any language we have patterns for.
//
// The word splitting and Liang's algorithm are a port of the hyphen package
// (hyphen.js, ISC licence, see shared/assets/hyphenation/LICENSE-hyphen.txt)
// as the TypeScript reader used it (hyphenChar U+00AD, minWordLength 6,
// html: false), quirks included: the same text must break at the same places
// on both platforms, and stored drawn offsets depend on it.
package com.aydinnasibli.phylla.core.reader

import com.aydinnasibli.phylla.core.engine.guessLanguage
import com.aydinnasibli.phylla.core.engine.isJsSpace
import com.aydinnasibli.phylla.core.engine.normaliseLanguage
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonElement
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.int
import kotlinx.serialization.json.jsonArray
import kotlinx.serialization.json.jsonPrimitive
import java.io.File
import java.io.InputStream
import java.util.concurrent.ConcurrentHashMap

/**
 * The app's bundled shared assets (shared/assets: hyphenation/, fonts/,
 * reader/), by path relative to them. On Android: `AssetSource { context.assets.open(it) }`,
 * null (or an exception) for a file that isn't there.
 */
fun interface AssetSource {
    fun open(path: String): InputStream?
}

/** Shared assets from a folder (tests, tools). */
class DirectoryAssets(private val dir: File) : AssetSource {
    override fun open(path: String): InputStream? {
        val f = File(dir, path)
        return if (f.isFile) f.inputStream() else null
    }
}

/** Where hyphenation patterns come from: set once by the app before any book is drawn. */
object Hyphenation {
    @Volatile
    private var source: AssetSource? = null
    private val loaded = ConcurrentHashMap<String, Hyphenator>()
    /** Languages whose patterns couldn't be read: not tried again until the assets change. */
    private val missing: MutableSet<String> = ConcurrentHashMap.newKeySet()

    var assets: AssetSource?
        get() = source
        set(value) {
            source = value
            loaded.clear()
            missing.clear()
        }

    /** Patterns are only read when a book in that language is drawn. */
    internal fun hyphenator(lang: String): Hyphenator? {
        loaded[lang]?.let { return it }
        val file = PATTERN_FILES[lang] ?: return null
        val src = source ?: return null
        if (lang in missing) return null
        return synchronized(this) {
            loaded[lang] ?: try {
                val text = src.open("hyphenation/$file.json")?.use { it.readBytes().toString(Charsets.UTF_8) }
                if (text == null) {
                    missing.add(lang)
                    null
                } else {
                    Hyphenator.parse(text).also { loaded[lang] = it }
                }
            } catch (_: Exception) {
                missing.add(lang)
                null
            }
        }
    }
}

/** Pattern files (shared/assets/hyphenation/<name>.json) by language. */
private val PATTERN_FILES = mapOf(
    "en" to "en", "ru" to "ru", "uk" to "uk", "be" to "be", "bg" to "bg", "de" to "de", "fr" to "fr",
    "es" to "es", "it" to "it", "pt" to "pt", "pl" to "pl", "nl" to "nl", "sv" to "sv", "cs" to "cs", "tr" to "tr",
)

/** Languages without their own patterns that read well with a close relative's. */
private val ALIASES = mapOf("az" to "tr", "kk" to "ru", "ky" to "ru", "tt" to "ru", "ba" to "ru", "sk" to "cs")
private val CYRILLIC = setOf("ru", "uk", "be", "bg")

private enum class Script { CYRILLIC, LATIN }

private fun scriptOf(text: String): Script? {
    var cyr = 0
    var lat = 0
    val n = minOf(text.length, 400)
    for (i in 0 until n) {
        val c = text[i].code
        if (c in 0x400..0x4ff) cyr++
        else if ((c in 65..90) || (c in 97..122) || (c in 0xc0..0x24f)) lat++
    }
    if (cyr == 0 && lat == 0) return null
    return if (cyr > lat) Script.CYRILLIC else Script.LATIN
}

/**
 * Which patterns to use for a block: the book's language ('tr', 'tr-TR',
 * 'tur', 'Turkish') when it fits the block's script; for a book that doesn't
 * say, the language of the block's text when it can be told; otherwise a
 * guess from the script.
 */
fun pickLanguage(bookLang: String?, text: String): String? {
    val script = scriptOf(text) ?: return null
    var lang = normaliseLanguage(bookLang) ?: guessLanguage(text) ?: ""
    lang = ALIASES[lang] ?: lang
    if (lang in PATTERN_FILES && (lang in CYRILLIC) == (script == Script.CYRILLIC)) return lang
    return if (script == Script.CYRILLIC) "ru" else "en"
}

/** Languages whose dotless I and dotted İ are separate letters (I is the capital of ı, İ of i). */
private val TURKIC = setOf("tr", "az")

/**
 * The text in lower case, letter for letter (the same length): the patterns
 * are matched in lower case, and lowercasing it whole would turn İ into two
 * characters (i and a dot) outside a Turkish phone and shift every break
 * after it ("İst-anb-ul"). Turkish I is lowercased to ı.
 */
private fun lowerLetters(text: String, lang: String): String {
    val turkic = lang in TURKIC
    val out = CharArray(text.length)
    for (i in text.indices) {
        val c = text[i]
        out[i] = when {
            c == 'İ' -> 'i'
            c == 'I' && turkic -> 'ı'
            else -> Character.toLowerCase(c)
        }
    }
    return String(out)
}

/** Positions in `text` before which a soft hyphen may go (ascending). */
fun hyphenPoints(text: String, lang: String): IntArray {
    val h = Hyphenation.hyphenator(lang) ?: return IntArray(0)
    return try {
        h.points(lowerLetters(text, lang))
    } catch (_: Exception) {
        IntArray(0)
    }
}

private const val SHY = '\u00AD'
private const val MIN_WORD_LENGTH = 6
/** No character: the end of the text (hyphen.js's ""). */
private const val NONE = -1

/** hyphen.js's isNotLetter: a space, or ASCII punctuation, digits and symbols but the apostrophe, or U+2013..U+203C. */
private fun isNotLetter(c: Int): Boolean {
    if (c == NONE) return false
    if (isJsSpace(c.toChar())) return true
    if (c == 0x27) return false
    return (c in 0x21..0x40) || (c in 0x5B..0x60) || (c in 0x7B..0x7E) || (c in 0x2013..0x203C)
}

/** A node of the pattern trie: letters going on, and the levels of the pattern ending here (-1: none). */
internal class TrieNode(val next: Map<Char, TrieNode>?, val levels: Int)

/**
 * A language's patterns: [levels table, trie, exceptions] as the hyphen
 * package's pattern modules hold them. Words already hyphenated are kept
 * (as the package does), so a book's words are worked out once.
 */
internal class Hyphenator(
    private val levelsTable: Array<IntArray>,
    private val trie: TrieNode,
    exceptions: Map<String, IntArray>,
) {
    /** Word -> the word with soft hyphens in. */
    private val cache = HashMap<String, String>()
    /** Word in lower case -> its break markers. */
    private val markers = HashMap<String, IntArray>(exceptions)

    init {
        for ((word, m) in exceptions) cache[word] = insertChar(word, m)
    }

    /** The soft hyphens hyphen.js puts in `text`, as positions in it (any already there count as well). */
    @Synchronized
    fun points(text: String): IntArray {
        val out = IntBuilder()
        var o = 0
        fun emit(s: CharSequence) {
            for (k in 0 until s.length) if (s[k] == SHY) out.add(o) else o++
        }
        // The text reader: accum0 is text[seg, acc), accum text[acc, end).
        var seg = 0
        var acc = 0
        var skip = false
        fun resolve(end: Int) {
            emit(text.subSequence(seg, acc))
            if (end > acc) emit(word(text.substring(acc, end)))
            seg = end
            acc = end
        }
        val n = text.length
        for (i in 0 until n) {
            val c1 = text[i].code
            val c2 = if (i + 1 < n) text[i + 1].code else NONE
            val end = i + 1
            // The hyphen character verifier: a word that already has soft hyphens is left as it is.
            if (skip) {
                if (!isNotLetter(c1) && isNotLetter(c2)) {
                    acc = end
                    skip = false
                }
            } else if (!isNotLetter(c1) && c2 == SHY.code) {
                skip = true
            }
            if (!skip) {
                if (isNotLetter(c1) && !isNotLetter(c2)) acc = end
                if (!isNotLetter(c1) && isNotLetter(c2)) {
                    if (end - acc >= MIN_WORD_LENGTH) {
                        resolve(end)
                        continue
                    }
                    acc = end
                }
            }
            if (c2 == NONE) {
                if (end - acc < MIN_WORD_LENGTH || skip) acc = end
                resolve(end)
            }
        }
        return out.toArray()
    }

    private fun word(w: String): String {
        cache[w]?.let { return it }
        val lowered = lowerSameLength(w)
        val m = markers.getOrPut(lowered) { hyphenateWord(w.length, lowered) }
        val h = insertChar(w, m)
        cache[w] = h
        return h
    }

    private fun lowerSameLength(w: String): String {
        val out = CharArray(w.length)
        for (i in w.indices) out[i] = Character.toLowerCase(w[i])
        return String(out)
    }

    private fun hyphenateWord(length: Int, lowered: String): IntArray {
        val levels = IntArray(length + 1)
        // hyphen.js grows its array when a pattern writes past the end (those values are NaN),
        // which moves the two places it clears at the end.
        var size = length + 1
        val dotted = ".$lowered."
        val dn = dotted.length
        var p = 0
        while (dn - p >= 3) {
            // The slices at the dot and at the first letter both start at entity 0.
            val entity = if (p == 0) 0 else p - 1
            var node: TrieNode = trie
            var q = p
            while (q < dn) {
                val child = node.next?.get(dotted[q]) ?: break
                node = child
                q++
                if (child.levels < 0) continue
                val pl = levelsTable[child.levels]
                for (k in pl.indices) {
                    val j = entity + k
                    if (j < levels.size) levels[j] = maxOf(pl[k], levels[j]) else if (j + 1 > size) size = j + 1
                }
            }
            p++
        }
        for (j in intArrayOf(0, 1, size - 1, size - 2)) if (j in levels.indices) levels[j] = 0
        val out = IntBuilder()
        for (i in levels.indices) if (levels[i] and 1 == 1) out.add(i)
        return out.toArray()
    }

    private fun insertChar(text: String, markers: IntArray): String {
        if (markers.isEmpty()) return text
        // Clamped as JS's slice is: an exception's marker can lie past its word's end
        // (Russian "перемежаться"), which leaves a soft hyphen after the word.
        val n = text.length
        val sb = StringBuilder(n + markers.size)
        var from = 0
        for (m in markers) {
            val to = minOf(m, n)
            if (to > from) sb.append(text, from, to)
            sb.append(SHY)
            from = maxOf(from, to)
        }
        sb.append(text, from, n)
        return sb.toString()
    }

    companion object {
        fun parse(json: String): Hyphenator {
            val root = Json.parseToJsonElement(json).jsonArray
            val table = root[0].jsonArray.map { row -> row.jsonArray.map { it.jsonPrimitive.int }.toIntArray() }.toTypedArray()
            val trie = TrieNode(children(root[1] as JsonObject), -1)
            val exceptions = HashMap<String, IntArray>()
            (root.getOrNull(2) as? JsonObject)?.forEach { (word, m) -> exceptions[word] = m.jsonArray.map { it.jsonPrimitive.int }.toIntArray() }
            return Hyphenator(table, trie, exceptions)
        }

        private fun children(o: JsonObject): Map<Char, TrieNode> {
            val out = HashMap<Char, TrieNode>(o.size * 2)
            // Letters are looked up one UTF-16 unit at a time: longer keys can never match.
            for ((k, v) in o) if (k.length == 1) node(v)?.let { out[k[0]] = it }
            return out
        }

        private fun node(v: JsonElement): TrieNode? = when (v) {
            is JsonObject -> TrieNode(children(v), -1)
            is JsonArray -> TrieNode((v[0] as? JsonObject)?.let { children(it) }, v[1].jsonPrimitive.int)
            is JsonPrimitive -> TrieNode(null, v.int)
        }
    }
}

/** A growing list of ints without boxing. */
internal class IntBuilder {
    private var a = IntArray(8)
    var size = 0
        private set

    fun add(v: Int) {
        if (size == a.size) a = a.copyOf(size * 2)
        a[size++] = v
    }

    fun toArray(): IntArray = a.copyOf(size)
}

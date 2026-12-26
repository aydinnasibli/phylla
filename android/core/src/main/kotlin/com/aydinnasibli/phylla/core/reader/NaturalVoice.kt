// Listen mode's own voice (Supertonic's "Man 1"), the parts that aren't the
// phone's: what a sentence looks like to the model, how its sound is cut, and
// the voice's files, fetched once and kept.
package com.aydinnasibli.phylla.core.reader

import com.aydinnasibli.phylla.core.library.freeSpaceOf
import com.aydinnasibli.phylla.core.library.isNoSpace
import kotlinx.serialization.Serializable
import java.io.File
import java.io.FileOutputStream
import java.io.IOException
import java.net.HttpURLConnection
import java.net.URL
import java.security.MessageDigest
import java.text.Normalizer
import kotlin.math.abs
import kotlin.math.roundToInt

const val VOICE_RATE = 44_100

/** The languages the voice speaks. */
val VOICE_LANGS = setOf(
    "en", "ko", "ja", "ar", "bg", "cs", "da", "de", "el", "es", "et", "fi", "fr", "hi", "hr", "hu",
    "id", "it", "lt", "lv", "nl", "pl", "pt", "ro", "ru", "sk", "sl", "sv", "tr", "uk", "vi",
)

/** "en-GB" as the voice calls it, null when it doesn't speak it. */
fun voiceLang(code: String): String? = code.lowercase().substringBefore('-').substringBefore('_').takeIf { it in VOICE_LANGS }

// ---------- what is said ----------

/** The model was made for no more than this at once. */
private const val MAX_SEGMENT = 300

/** A piece cut where a reader would breathe, when it's too long to be said at once. */
fun voiceSegments(text: String): List<IntRange> {
    val out = ArrayList<IntRange>()
    var s = 0
    while (text.length - s > MAX_SEGMENT) {
        val cut = s + MAX_SEGMENT
        val e = (s + MAX_SEGMENT / 3 until cut).lastOrNull { text[it] in ",;:—–" && !text[it + 1].isLetterOrDigit() }?.plus(1)
            ?: (s + 1 until cut).lastOrNull { text[it] == ' ' }?.plus(1)
            ?: if (text[cut - 1].isHighSurrogate()) cut - 1 else cut
        out += s until e
        s = e
    }
    if (s < text.length) out += s until text.length
    return out
}

private val SPACES = Regex("\\s+")
private val BEFORE_MARK = Regex(" ([,.!?;:])")
private val ENDS = Regex("[.!?;:,'\")\\]}…。」』】〉》›»]$")

/** The text as the model takes it. */
fun voiceText(text: String, lang: String): String {
    val t = StringBuilder()
    for (c in Normalizer.normalize(text, Normalizer.Form.NFKD)) {
        when (c) {
            '–', '—', '‑', '‐', '―', '−' -> t.append('-')
            '“', '”', '„', '«', '»' -> t.append('"')
            '‘', '’', '‚', '´', '`' -> t.append('\'')
            '_', '[', ']', '|', '/', '#', '→', '←', '\\', '*', '~', '<', '>' -> t.append(' ')
            '@' -> t.append(" at ")
            else -> t.append(c)
        }
    }
    var s = t.toString().replace("e.g.,", "for example,").replace("i.e.,", "that is,")
    s = BEFORE_MARK.replace(SPACES.replace(s, " "), "$1").trim()
    if (!ENDS.containsMatchIn(s)) s += "."
    return "<$lang>$s</$lang>"
}

/** The model's numbers for a text; characters it doesn't know are left out. `index`: its own table, by UTF-16 unit. */
fun voiceIds(prepared: String, index: IntArray): LongArray =
    prepared.mapNotNull { c -> index.getOrNull(c.code)?.takeIf { it >= 0 }?.toLong() }.toLongArray()

// ---------- its sound ----------

private const val QUIET = 0.01f

/** The sound without the silence around it (the model leaves half a second on both sides), but for a breath. */
fun trimSilence(sound: FloatArray, rate: Int = VOICE_RATE): FloatArray {
    val first = sound.indexOfFirst { abs(it) > QUIET }
    if (first < 0) return FloatArray(0)
    val last = sound.indexOfLast { abs(it) > QUIET }
    return sound.copyOfRange(maxOf(0, first - rate / 25), minOf(sound.size, last + 1 + rate / 10))
}

/** Silence before a piece, in seconds. */
fun voicePause(newParagraph: Boolean): Double = if (newParagraph) 0.55 else 0.2

/** The start of the word being said, `part` (0 to 1) of the way through `text`: the model doesn't tell, so by length. */
fun wordAt(text: String, part: Double): Int {
    if (text.isEmpty()) return 0
    var k = (text.length * part).toInt().coerceIn(0, text.length - 1)
    while (k > 0 && !text[k - 1].isWhitespace()) k--
    return k
}

enum class VoicePace { FINE, TOO_SLOW_AT_THIS_SPEED, TOO_SLOW }

/** Whether the phone makes speech as fast as it's played. `made`: seconds of speech so far, in `took` seconds. */
fun voicePace(made: Double, took: Double, speed: Double): VoicePace = when {
    // Too early to tell.
    made < 15 || took <= 0 -> VoicePace.FINE
    made / took < 1.15 -> VoicePace.TOO_SLOW
    made / took < speed * 1.1 -> VoicePace.TOO_SLOW_AT_THIS_SPEED
    else -> VoicePace.FINE
}

// ---------- its files ----------

@Serializable
data class VoiceFile(val name: String, val size: Long, val sha256: String) {
    /** Its name on the phone. */
    val local get() = name.substringAfterLast('/')
}

/** Where the voice is (shared/assets/voice.json). No address: this build has only the phone's voices. */
@Serializable
data class VoiceConfig(val id: String = "", val url: String = "", val files: List<VoiceFile> = emptyList()) {
    val on get() = id.isNotEmpty() && url.startsWith("https://") && files.isNotEmpty()
    val size get() = files.sumOf { it.size }
}

enum class VoiceProblem(val message: String) {
    OFFLINE("Couldn’t get the voice. Check the internet connection and try again: it goes on from where it stopped."),
    SPACE("There isn’t enough free space on the phone for the voice. Free some up and try again."),
    DAMAGED("The voice came out damaged. Please try again."),
    CANCELLED("Stopped."),
}

class VoiceError(val problem: VoiceProblem) : Exception(problem.name.lowercase())

fun interface RangeFetch {
    /** Bytes `from` to `to` (included) of `url`. Throws IOException when they don't come. */
    fun get(url: String, from: Long, to: Long): ByteArray
}

class UrlConnectionRange : RangeFetch {
    override fun get(url: String, from: Long, to: Long): ByteArray {
        val c = URL(url).openConnection() as HttpURLConnection
        try {
            c.connectTimeout = 20_000
            c.readTimeout = 20_000
            c.setRequestProperty("Range", "bytes=$from-$to")
            // Compressed, the ranges would be of something else.
            c.setRequestProperty("Accept-Encoding", "identity")
            val status = c.responseCode
            // Small files may come whole.
            if (status != 206 && !(status == 200 && from == 0L)) throw IOException("HTTP $status")
            return c.inputStream.use { it.readBytes() }
        } finally {
            c.disconnect()
        }
    }
}

private const val PART = 4L * 1024 * 1024
private const val SPARE_BYTES = 50L * 1024 * 1024
private const val TRIES = 3

/** The voice's files under `root`/voices. */
class VoicePack(private val root: File, val config: VoiceConfig, private val part: Long = PART) {
    val dir = File(root, "voices/${config.id}")

    private fun file(f: VoiceFile) = File(dir, f.local)
    private fun partial(f: VoiceFile) = File(dir, "${f.local}.part")

    /** Files get their name only once they're whole and right. */
    fun ready(): Boolean = config.on && config.files.all { file(it).length() == it.size }

    /** Bytes here so far. */
    fun have(): Long = config.files.sumOf { f -> if (file(f).length() == f.size) f.size else partial(f).length().coerceAtMost(f.size) }

    /** Fetch what's missing (blocking), going on from where it stopped. Throws VoiceError. */
    fun fetch(http: RangeFetch, cancelled: () -> Boolean = { false }, wait: (Long) -> Unit = Thread::sleep, progress: (Double) -> Unit = {}) {
        try {
            dir.mkdirs()
            // An older voice isn't used any more.
            dir.parentFile?.listFiles()?.forEach { if (it.name != dir.name) it.deleteRecursively() }
            if (freeSpaceOf(dir) < config.size - have() + SPARE_BYTES) throw VoiceError(VoiceProblem.SPACE)
            progress(have().toDouble() / config.size)
            for (f in config.files) if (file(f).length() != f.size) fetch(f, http, cancelled, wait, progress)
        } catch (e: IOException) {
            throw VoiceError(if (isNoSpace(e)) VoiceProblem.SPACE else VoiceProblem.OFFLINE)
        }
    }

    private fun fetch(f: VoiceFile, http: RangeFetch, cancelled: () -> Boolean, wait: (Long) -> Unit, progress: (Double) -> Unit) {
        val p = partial(f)
        if (p.length() > f.size) p.delete()
        while (p.length() < f.size) {
            val from = p.length()
            val to = minOf(from + part, f.size) - 1
            val bytes = attempt(cancelled, wait) {
                http.get(config.url + f.name, from, to).also { if (it.size.toLong() != to - from + 1) throw IOException("${it.size} bytes") }
            }
            FileOutputStream(p, true).use { it.write(bytes) }
            progress(have().toDouble() / config.size)
        }
        if (sha256(p) != f.sha256) {
            p.delete()
            throw VoiceError(VoiceProblem.DAMAGED)
        }
        if (!p.renameTo(file(f))) throw IOException("Couldn't rename")
    }

    private fun attempt(cancelled: () -> Boolean, wait: (Long) -> Unit, get: () -> ByteArray): ByteArray {
        var tried = 0
        while (true) {
            if (cancelled()) throw VoiceError(VoiceProblem.CANCELLED)
            try {
                return get()
            } catch (e: IOException) {
                if (++tried >= TRIES) throw e
                wait(1000L * tried)
            }
        }
    }

    fun delete() {
        File(root, "voices").deleteRecursively()
    }
}

private fun sha256(f: File): String {
    val md = MessageDigest.getInstance("SHA-256")
    f.inputStream().use { input ->
        val buf = ByteArray(256 * 1024)
        while (true) {
            val n = input.read(buf)
            if (n < 0) break
            md.update(buf, 0, n)
        }
    }
    return md.digest().joinToString("") { "%02x".format(it) }
}

/** "194 MB". */
fun voiceSize(bytes: Long): String = "${(bytes / 1_000_000.0).roundToInt()} MB"

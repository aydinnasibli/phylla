// Streaming text decoders. Books arrive in whatever encoding the author's
// tool produced (lots of FB2/TXT files are still windows-1251, Turkish ones
// windows-1254), and we decode them a slice at a time so a huge file never
// has to sit in memory as one string.
package com.aydinnasibli.phylla.core.engine

enum class Encoding(val label: String) {
    UTF_8("utf-8"),
    UTF_16LE("utf-16le"),
    UTF_16BE("utf-16be"),
    WINDOWS_1251("windows-1251"),
    WINDOWS_1252("windows-1252"),
    WINDOWS_1254("windows-1254"),
    KOI8_R("koi8-r"),
}

interface StreamDecoder {
    /** Decode the next slice. Incomplete multi-byte sequences are carried over. */
    fun decode(bytes: ByteArray): String

    /** Flush anything still buffered. */
    fun end(): String
}

// Characters for bytes 0x80..0xFF, 4 hex digits each. (The tables browsers
// use, so files decode exactly as they did in the TypeScript app.)
private val TABLES = mapOf(
    Encoding.WINDOWS_1251 to
        "04020403201a0453201e20262020202120ac203004092039040a040c040b040f045220182019201c201d202220132014fffd21220459203a045a045c045b045f00a0040e045e040800a4049000a600a7040100a9040400ab00ac00ad00ae040700b000b104060456049100b500b600b704512116045400bb04580405045504570410041104120413041404150416041704180419041a041b041c041d041e041f0420042104220423042404250426042704280429042a042b042c042d042e042f0430043104320433043404350436043704380439043a043b043c043d043e043f0440044104420443044404450446044704480449044a044b044c044d044e044f",
    Encoding.WINDOWS_1252 to
        "20acfffd201a0192201e20262020202102c62030016020390152fffd017dfffdfffd20182019201c201d20222013201402dc21220161203a0153fffd017e017800a000a100a200a300a400a500a600a700a800a900aa00ab00ac00ad00ae00af00b000b100b200b300b400b500b600b700b800b900ba00bb00bc00bd00be00bf00c000c100c200c300c400c500c600c700c800c900ca00cb00cc00cd00ce00cf00d000d100d200d300d400d500d600d700d800d900da00db00dc00dd00de00df00e000e100e200e300e400e500e600e700e800e900ea00eb00ec00ed00ee00ef00f000f100f200f300f400f500f600f700f800f900fa00fb00fc00fd00fe00ff",
    // Turkish. ISO-8859-9 is the same outside 0x80..0x9F, which it leaves to control characters.
    Encoding.WINDOWS_1254 to
        "20acfffd201a0192201e20262020202102c62030016020390152fffdfffdfffdfffd20182019201c201d20222013201402dc21220161203a0153fffdfffd017800a000a100a200a300a400a500a600a700a800a900aa00ab00ac00ad00ae00af00b000b100b200b300b400b500b600b700b800b900ba00bb00bc00bd00be00bf00c000c100c200c300c400c500c600c700c800c900ca00cb00cc00cd00ce00cf011e00d100d200d300d400d500d600d700d800d900da00db00dc0130015e00df00e000e100e200e300e400e500e600e700e800e900ea00eb00ec00ed00ee00ef011f00f100f200f300f400f500f600f700f800f900fa00fb00fc0131015f00ff",
    Encoding.KOI8_R to
        "25002502250c251025142518251c2524252c2534253c258025842588258c2590259125922593232025a02219221a22482264226500a0232100b000b200b700f725502551255204512553255425552556255725582559255a255b255c255d255e255f25602561040125622563256425652566256725682569256a256b256c00a9044e0430043104460434043504440433044504380439043a043b043c043d043e043f044f044004410442044304360432044c044b04370448044d04490447044a042e0410041104260414041504240413042504180419041a041b041c041d041e041f042f042004210422042304160412042c042b04170428042d04290427042a",
)

private val parsedTables = java.util.concurrent.ConcurrentHashMap<Encoding, CharArray>()

private fun table(enc: Encoding): CharArray = parsedTables.getOrPut(enc) {
    val hex = TABLES.getValue(enc)
    val t = CharArray(256)
    for (i in 0 until 128) t[i] = i.toChar()
    for (i in 0 until 128) t[128 + i] = hex.substring(i * 4, i * 4 + 4).toInt(16).toChar()
    t
}

private class SingleByteDecoder(enc: Encoding) : StreamDecoder {
    private val t = table(enc)
    override fun decode(bytes: ByteArray): String {
        val out = CharArray(bytes.size)
        for (i in bytes.indices) out[i] = t[bytes[i].toInt() and 0xff]
        return String(out)
    }

    override fun end() = ""
}

class Utf8Decoder : StreamDecoder {
    private var carry: ByteArray? = null

    override fun decode(bytes: ByteArray): String {
        var b = bytes
        carry?.let {
            b = it + bytes
            carry = null
        }
        // Leave a trailing incomplete sequence for the next call.
        var end = b.size
        var back = 1
        while (back <= 3 && end - back >= 0) {
            val x = b[end - back].toInt() and 0xff
            if ((x and 0xc0) != 0x80) {
                val need = if (x >= 0xf0) 4 else if (x >= 0xe0) 3 else if (x >= 0xc0) 2 else 1
                if (need > back) {
                    carry = b.copyOfRange(end - back, b.size)
                    end -= back
                }
                break
            }
            back++
        }
        return decodeUtf8(b, 0, end)
    }

    override fun end(): String {
        val c = carry ?: return ""
        carry = null
        return decodeUtf8(c, 0, c.size)
    }
}

/**
 * UTF-8 as browsers decode it: a broken sequence becomes one U+FFFD and the
 * byte that broke it starts afresh, so a stray byte never swallows the
 * letter after it.
 */
fun decodeUtf8(bytes: ByteArray, start: Int = 0, end: Int = bytes.size): String {
    val codes = CharArray(end - start)
    var n = 0
    var i = start
    fun u(k: Int) = bytes[k].toInt() and 0xff
    while (i < end) {
        val b = u(i++)
        if (b < 0x80) {
            codes[n++] = b.toChar()
        } else if (b in 0xc2 until 0xe0 && i < end && (u(i) and 0xc0) == 0x80) {
            codes[n++] = (((b and 0x1f) shl 6) or (u(i++) and 0x3f)).toChar()
        } else if (b in 0xe0 until 0xf0 && i + 1 < end && (u(i) and 0xc0) == 0x80 && (u(i + 1) and 0xc0) == 0x80 &&
            (b != 0xe0 || u(i) >= 0xa0) && (b != 0xed || u(i) < 0xa0)
        ) {
            codes[n++] = (((b and 0x0f) shl 12) or ((u(i) and 0x3f) shl 6) or (u(i + 1) and 0x3f)).toChar()
            i += 2
        } else if (b in 0xf0 until 0xf5) {
            // Four bytes, or as many as are well-formed before one breaks the sequence.
            val lo = if (b == 0xf0) 0x90 else 0x80
            val hi = if (b == 0xf4) 0x8f else 0xbf
            if (i < end && u(i) in lo..hi) {
                if (i + 1 < end && (u(i + 1) and 0xc0) == 0x80) {
                    if (i + 2 < end && (u(i + 2) and 0xc0) == 0x80) {
                        val cp = (((b and 0x07) shl 18) or ((u(i) and 0x3f) shl 12) or ((u(i + 1) and 0x3f) shl 6) or (u(i + 2) and 0x3f)) - 0x10000
                        codes[n++] = (0xd800 + (cp shr 10)).toChar()
                        codes[n++] = (0xdc00 + (cp and 0x3ff)).toChar()
                        i += 3
                    } else {
                        codes[n++] = '�'
                        i += 2
                    }
                } else {
                    codes[n++] = '�'
                    i++
                }
            } else {
                codes[n++] = '�'
            }
        } else {
            // A broken two- or three-byte sequence: one U+FFFD for the bytes that fit, then start afresh.
            if (b in 0xe0 until 0xf0 && i < end && u(i) >= (if (b == 0xe0) 0xa0 else 0x80) && u(i) <= (if (b == 0xed) 0x9f else 0xbf)) i++
            codes[n++] = '�'
        }
    }
    return String(codes, 0, n)
}

private class Utf16Decoder(private val le: Boolean) : StreamDecoder {
    private var carry = -1

    override fun decode(bytes: ByteArray): String {
        var b = bytes
        if (carry >= 0) {
            b = ByteArray(bytes.size + 1)
            b[0] = carry.toByte()
            System.arraycopy(bytes, 0, b, 1, bytes.size)
            carry = -1
        }
        val pairs = b.size shr 1
        if (b.size and 1 != 0) carry = b[b.size - 1].toInt() and 0xff
        val out = CharArray(pairs)
        for (i in 0 until pairs) {
            val x = b[i * 2].toInt() and 0xff
            val y = b[i * 2 + 1].toInt() and 0xff
            out[i] = (if (le) x or (y shl 8) else (x shl 8) or y).toChar()
        }
        return String(out)
    }

    override fun end() = ""
}

fun createDecoder(enc: Encoding): StreamDecoder = when (enc) {
    Encoding.UTF_8 -> Utf8Decoder()
    Encoding.UTF_16LE -> Utf16Decoder(true)
    Encoding.UTF_16BE -> Utf16Decoder(false)
    else -> SingleByteDecoder(enc)
}

// Encoding names as files write them, with everything but letters and digits
// left out ("ISO_8859-9" -> "iso88599"): the labels browsers accept.
private val LABELS: Map<String, Encoding> = buildMap {
    for ((enc, names) in listOf(
        Encoding.UTF_8 to "utf8 unicode11utf8 unicode20utf8 xunicode20utf8",
        Encoding.UTF_16LE to "utf16 utf16le unicode ucs2 iso10646ucs2 csunicode unicodefeff",
        Encoding.UTF_16BE to "utf16be unicodefffe",
        Encoding.WINDOWS_1251 to "windows1251 cp1251 xcp1251 win1251",
        Encoding.WINDOWS_1252 to "windows1252 cp1252 xcp1252 win1252 iso88591 iso885911987 latin1 l1 usascii ascii ansix341968 cp819 ibm819 csisolatin1 isoir100",
        Encoding.WINDOWS_1254 to "windows1254 cp1254 xcp1254 win1254 iso88599 iso885991989 latin5 l5 isoir148 csisolatin5",
        Encoding.KOI8_R to "koi8r koi8 koi cskoi8r koi8u koi8ru",
    )) {
        for (n in names.split(' ')) put(n, enc)
    }
}

/** The encoding an encoding label names; null if it isn't one we know. */
fun normalizeEncoding(label: String?): Encoding? {
    if (label.isNullOrEmpty()) return null
    val sb = StringBuilder()
    for (c in label.lowercase()) if (c in 'a'..'z' || c in '0'..'9') sb.append(c)
    return LABELS[sb.toString()]
}

data class Bom(val enc: Encoding, val skip: Int)

fun detectBom(bytes: ByteArray): Bom? {
    fun u(i: Int) = if (i < bytes.size) bytes[i].toInt() and 0xff else -1
    if (u(0) == 0xef && u(1) == 0xbb && u(2) == 0xbf) return Bom(Encoding.UTF_8, 3)
    if (u(0) == 0xff && u(1) == 0xfe) return Bom(Encoding.UTF_16LE, 2)
    if (u(0) == 0xfe && u(1) == 0xff) return Bom(Encoding.UTF_16BE, 2)
    return null
}

/** What a sample of bytes looks like, for guessing its encoding. */
private class ByteStats {
    var bytes = 0
    /** Bytes 0x80 and up. */
    var high = 0
    /** ASCII letters. */
    var latin = 0
    /** High bytes in runs of three or more: Cyrillic words in a one-byte encoding. */
    var runs = 0
    /** Well-formed UTF-8 multi-byte sequences, and bytes that can't be UTF-8. */
    var utf8 = 0
    var bad = 0
    var zeroEven = 0
    var zeroOdd = 0
    val counts = IntArray(256)
}

/**
 * Add a sample to the stats, in one pass. One cut from the middle of a file
 * (`mid`) may start inside a UTF-8 sequence; any sample may end inside one.
 * Neither counts as bad.
 */
private fun addSample(s: ByteStats, bytes: ByteArray, mid: Boolean = false, from: Int = 0, to: Int = bytes.size) {
    val n = to
    val counts = s.counts
    var i = from
    if (mid) while (i < n && i - from < 3 && (bytes[i].toInt() and 0xc0) == 0x80) i++
    if (s.bytes == 0) {
        for (j in from until minOf(n, from + 4096)) {
            if (bytes[j].toInt() != 0) continue
            if ((j - from) and 1 != 0) s.zeroOdd++ else s.zeroEven++
        }
    }
    s.bytes += n - i
    var run = 0
    // UTF-8: continuation bytes still needed, and the range the next one must be in.
    var need = 0
    var lo = 0x80
    var hi = 0xbf
    while (i < n) {
        val b = bytes[i].toInt() and 0xff
        i++
        if (need != 0) {
            if (b in lo..hi) {
                lo = 0x80
                hi = 0xbf
                if (--need == 0) s.utf8++
                s.high++
                counts[b]++
                run++
                continue
            }
            // Broken off: this byte starts afresh.
            s.bad++
            need = 0
            lo = 0x80
            hi = 0xbf
        }
        if (b < 0x80) {
            if (run >= 3) s.runs += run
            run = 0
            if ((b or 32) - 97 in 0 until 26) s.latin++
            continue
        }
        s.high++
        counts[b]++
        run++
        when (b) {
            in 0xc2..0xdf -> need = 1
            in 0xe0..0xef -> {
                need = 2
                if (b == 0xe0) lo = 0xa0 else if (b == 0xed) hi = 0x9f
            }
            in 0xf0..0xf4 -> {
                need = 3
                if (b == 0xf0) lo = 0x90 else if (b == 0xf4) hi = 0x8f
            }
            else -> s.bad++
        }
    }
    if (run >= 3) s.runs += run
}

/**
 * Plausibly UTF-8: no bytes that can't be, or so few next to the well-formed
 * multi-byte characters that they're damage (a stray byte pasted in) rather
 * than another encoding.
 */
private fun isUtf8(s: ByteStats) = s.bad == 0 || s.bad * 8 <= s.utf8

/** Clearly UTF-8 whatever a declaration says (files saved as UTF-8 but labelled Latin-1 are common). */
private fun surelyUtf8(s: ByteStats) = s.utf8 >= 4 && s.bad * 8 <= s.utf8

/** In windows-1254 these bytes are ğ Ğ ı İ ş Ş; in windows-1252 the rarely used ð Ð ý Ý þ Þ. */
private fun looksTurkish(s: ByteStats): Boolean {
    val c = s.counts
    val tr = c[0xd0] + c[0xdd] + c[0xde] + c[0xf0] + c[0xfd] + c[0xfe]
    // Icelandic (the other language using ð ý þ) also has plenty of æ á ó ú, which Turkish never uses.
    val icelandic = c[0xe6] + c[0xe1] + c[0xf3] + c[0xfa]
    return tr >= 3 && tr > s.high * 0.2 && icelandic < s.high * 0.1
}

private fun singleByte(s: ByteStats): Encoding {
    val c = s.counts
    // Cyrillic text in a one-byte encoding: most letters are high bytes, and
    // they come in whole words. Turkish or French text has a high byte here
    // and there among plain letters.
    val share = s.high.toDouble() / maxOf(1, s.high + s.latin)
    if (share > 0.4 || (share > 0.15 && s.runs > s.high * 0.5)) {
        // Lower case is more common: 0xE0..0xFF in windows-1251, 0xC0..0xDF in koi8-r.
        var upperHalf = 0
        var lowerHalf = 0
        for (b in 0xc0 until 0xe0) lowerHalf += c[b]
        for (b in 0xe0..0xff) upperHalf += c[b]
        return if (upperHalf >= lowerHalf) Encoding.WINDOWS_1251 else Encoding.KOI8_R
    }
    return if (looksTurkish(s)) Encoding.WINDOWS_1254 else Encoding.WINDOWS_1252
}

private fun utf16(s: ByteStats): Encoding? {
    // UTF-16 without BOM: lots of zero bytes in alternating positions.
    val lim = minOf(s.bytes, 4096).toDouble()
    if (s.zeroOdd > lim / 4 && s.zeroEven < lim / 50) return Encoding.UTF_16LE
    if (s.zeroEven > lim / 4 && s.zeroOdd < lim / 50) return Encoding.UTF_16BE
    return null
}

private fun guess(s: ByteStats): Encoding = utf16(s) ?: if (isUtf8(s)) Encoding.UTF_8 else singleByte(s)

/** Plausible UTF-8 throughout (a sequence cut off at the very end is allowed). */
fun looksLikeUtf8(bytes: ByteArray): Boolean {
    val s = ByteStats()
    addSample(s, bytes)
    return s.bad == 0
}

/**
 * Best guess for plain text without a BOM, from its start and, for a big
 * file, samples from further in (a file can open with pages of plain ASCII).
 */
fun sniffEncoding(sample: ByteArray, more: List<ByteArray> = emptyList()): Encoding {
    detectBom(sample)?.let { return it.enc }
    val s = ByteStats()
    addSample(s, sample)
    for (m in more) addSample(s, m, true)
    return guess(s)
}

data class DeclaredEncodings(val xml: String?, val meta: String?)

private val XML_DECL = Regex("^$JS_SPACE_CLASS*<\\?xml[^>]*encoding$JS_SPACE_CLASS*=$JS_SPACE_CLASS*[\"']([^\"']+)[\"']")
private val META_CHARSET = Regex("<meta${JS_B}[^>]*?charset$JS_SPACE_CLASS*=$JS_SPACE_CLASS*[\"']?$JS_SPACE_CLASS*([A-Za-z0-9._:-]+)", RegexOption.IGNORE_CASE)

/** The encoding labels markup declares near its start: `<?xml encoding>`, and an HTML `<meta charset>`. */
fun declaredEncodings(head: ByteArray): DeclaredEncodings {
    // Latin-1 view of the first bytes, zero bytes of UTF-16 dropped.
    val s = latin1(head, 0, minOf(head.size, 2048)).replace("\u0000", "")
    return DeclaredEncodings(XML_DECL.find(s)?.groupValues?.get(1), META_CHARSET.find(s)?.groupValues?.get(1))
}

private fun wide(e: Encoding?) = e == Encoding.UTF_16LE || e == Encoding.UTF_16BE

/**
 * Plainly not UTF-8: many bytes that can't be UTF-8, and far more of them
 * than well-formed characters. `whole`: the sample is all the rest of the
 * file, so a few are enough.
 */
private fun plainlyNotUtf8(s: ByteStats, whole: Boolean) =
    s.bad > s.utf8 * 8 && (s.bad >= 16 || (whole && s.bad >= 3 && s.utf8 == 0))

/**
 * The encoding of an XML or HTML file, from what it declares and a sample
 * of its bytes from the first one above ASCII on. A one-byte encoding its
 * XML declaration names holds unless the bytes are plainly UTF-8 (Turkish
 * labelled Latin-1 is read as Turkish). Otherwise it's UTF-8, as XML has it,
 * unless the bytes are plainly not; then a <meta charset> (which XHTML
 * doesn't go by) or a guess from the bytes says which one-byte encoding.
 */
private fun markupChoice(xml: Encoding?, meta: Encoding?, s: ByteStats, whole: Boolean): Encoding {
    fun turkish(e: Encoding) = if (e == Encoding.WINDOWS_1252 && looksTurkish(s)) Encoding.WINDOWS_1254 else e
    if (xml != null && xml != Encoding.UTF_8 && !wide(xml)) return if (surelyUtf8(s)) Encoding.UTF_8 else turkish(xml)
    if (!plainlyNotUtf8(s, whole)) return Encoding.UTF_8
    return if (meta != null && meta != Encoding.UTF_8 && !wide(meta)) turkish(meta) else singleByte(s)
}

/**
 * A decoder for markup that chooses its encoding from the file: a BOM, its
 * declarations, and the bytes themselves.
 */
class MarkupDecoder(private val probe: Int = 16 * 1024) : StreamDecoder {
    /** Bytes held back: the first ones, until the declarations can be read; then the sample being judged. */
    private val held = ArrayList<ByteArray>()
    private var heldBytes = 0
    private var started = false
    private var judging = false
    private var xml: Encoding? = null
    private var meta: Encoding? = null
    private var d: StreamDecoder? = null

    /** The encoding chosen, once it has been. */
    var encoding: Encoding? = null
        private set

    override fun decode(bytes: ByteArray): String {
        d?.let { return it.decode(bytes) }
        if (!started) {
            hold(bytes)
            return if (heldBytes >= 2048) start() else ""
        }
        if (judging) {
            hold(bytes)
            return if (heldBytes >= probe) judge(false) else ""
        }
        return ascii(bytes)
    }

    override fun end(): String {
        val sb = StringBuilder()
        if (!started) sb.append(start())
        if (d == null) sb.append(judge(true))
        sb.append(d!!.end())
        return sb.toString()
    }

    private fun hold(bytes: ByteArray) {
        held.add(bytes)
        heldBytes += bytes.size
    }

    private fun take(): ByteArray {
        val all = if (held.size == 1) held[0] else concatBytes(held, heldBytes)
        held.clear()
        heldBytes = 0
        return all
    }

    private fun use(enc: Encoding, bytes: ByteArray): String {
        encoding = enc
        val dec = createDecoder(enc)
        d = dec
        return dec.decode(bytes)
    }

    private fun start(): String {
        started = true
        val all = take()
        detectBom(all)?.let { return use(it.enc, all.copyOfRange(it.skip, all.size)) }
        // UTF-16 without a BOM: markup starts with "<" or a space, so one of the first two bytes is zero.
        if ((all.isNotEmpty() && all[0].toInt() == 0) || (all.size > 1 && all[1].toInt() == 0)) {
            val s = ByteStats()
            addSample(s, all, to = minOf(all.size, 4096))
            utf16(s)?.let { return use(it, all) }
        }
        val labels = declaredEncodings(all)
        xml = normalizeEncoding(labels.xml)
        meta = normalizeEncoding(labels.meta)
        return ascii(all)
    }

    /** ASCII passes through; from the first byte above it, the bytes are held to choose the encoding by. */
    private fun ascii(bytes: ByteArray): String {
        var at = 0
        while (at < bytes.size && bytes[at] >= 0) at++
        val text = latin1(bytes, 0, at)
        if (at == bytes.size) return text
        judging = true
        hold(if (at == 0) bytes else bytes.copyOfRange(at, bytes.size))
        return text + (if (heldBytes >= probe) judge(false) else "")
    }

    private fun judge(whole: Boolean): String {
        val sample = take()
        val x = xml
        if (x == null || x == Encoding.UTF_8 || wide(x)) {
            // Nearly always: UTF-8, read as such without a hitch. Only damage calls for a closer look.
            val dec = createDecoder(Encoding.UTF_8)
            val text = dec.decode(sample)
            if (text.indexOf('�') < 0) {
                encoding = Encoding.UTF_8
                d = dec
                return text
            }
            val s = ByteStats()
            addSample(s, sample)
            val enc = markupChoice(x, meta, s, whole)
            if (enc == Encoding.UTF_8) {
                encoding = enc
                d = dec
                return text
            }
            return use(enc, sample)
        }
        val s = ByteStats()
        addSample(s, sample)
        return use(markupChoice(x, meta, s, whole), sample)
    }
}

/** A whole small XML or HTML file (package, contents, stylesheet) as text. */
fun decodeMarkup(bytes: ByteArray): String {
    val d = MarkupDecoder(Int.MAX_VALUE)
    return d.decode(bytes) + d.end()
}

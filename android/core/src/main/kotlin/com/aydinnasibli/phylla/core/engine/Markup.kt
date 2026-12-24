// A small, forgiving, streaming XML/HTML tokenizer. Feed it string slices of
// any size; it emits tags and text as soon as they are complete. It never
// builds a DOM, so a 100 MB chapter costs no more memory than a 100 KB one.
// Malformed markup (common in ebooks) degrades to text instead of throwing.
package com.aydinnasibli.phylla.core.engine

import java.util.regex.Pattern

interface MarkupHandler {
    fun open(name: String, attrs: Map<String, String>, selfClosing: Boolean)
    fun close(name: String)
    fun text(text: String)

    /** The content of a <style> or <script> element, as is (no tags, no entities), in pieces. */
    fun raw(text: String) {}
}

// The HTML 4 named entities (as HTML5 decodes them), and a few later ones
// ebooks use. Names are case-sensitive: &Omega; is Ω, &omega; is ω.
private val ENTITIES: Map<String, String> = buildMap {
    // Latin-1: &nbsp; to &yuml; are U+00A0..U+00FF in order.
    ("nbsp iexcl cent pound curren yen brvbar sect uml copy ordf laquo not shy reg macr deg plusmn sup2 sup3 acute micro para " +
        "middot cedil sup1 ordm raquo frac14 frac12 frac34 iquest Agrave Aacute Acirc Atilde Auml Aring AElig Ccedil Egrave Eacute " +
        "Ecirc Euml Igrave Iacute Icirc Iuml ETH Ntilde Ograve Oacute Ocirc Otilde Ouml times Oslash Ugrave Uacute Ucirc Uuml Yacute " +
        "THORN szlig agrave aacute acirc atilde auml aring aelig ccedil egrave eacute ecirc euml igrave iacute icirc iuml eth ntilde " +
        "ograve oacute ocirc otilde ouml divide oslash ugrave uacute ucirc uuml yacute thorn yuml")
        .split(' ').forEachIndexed { i, name -> put(name, (0xa0 + i).toChar().toString()) }
    // Greek: &Alpha; to &Omega; and &alpha; to &omega; follow the Unicode order (there's no capital final sigma).
    "Alpha Beta Gamma Delta Epsilon Zeta Eta Theta Iota Kappa Lambda Mu Nu Xi Omicron Pi Rho - Sigma Tau Upsilon Phi Chi Psi Omega"
        .split(' ').forEachIndexed { i, name ->
            if (name != "-") {
                put(name, (0x391 + i).toChar().toString())
                put(name.lowercase(), (0x3b1 + i).toChar().toString())
            }
        }
    for (pair in (
        "quot:22 amp:26 apos:27 lt:3c gt:3e QUOT:22 AMP:26 LT:3c GT:3e COPY:a9 REG:ae " +
            "OElig:152 oelig:153 Scaron:160 scaron:161 Yuml:178 fnof:192 circ:2c6 tilde:2dc sigmaf:3c2 thetasym:3d1 upsih:3d2 piv:3d6 " +
            "ensp:2002 emsp:2003 thinsp:2009 hairsp:200a ZeroWidthSpace:200b zwnj:200c zwj:200d lrm:200e rlm:200f hyphen:2010 " +
            "ndash:2013 mdash:2014 horbar:2015 lsquo:2018 rsquo:2019 sbquo:201a ldquo:201c rdquo:201d bdquo:201e dagger:2020 Dagger:2021 " +
            "bull:2022 hellip:2026 permil:2030 prime:2032 Prime:2033 lsaquo:2039 rsaquo:203a oline:203e frasl:2044 euro:20ac " +
            "image:2111 weierp:2118 real:211c trade:2122 alefsym:2135 frac13:2153 frac23:2154 frac15:2155 frac16:2159 frac18:215b " +
            "frac38:215c frac58:215d frac78:215e larr:2190 uarr:2191 rarr:2192 darr:2193 harr:2194 crarr:21b5 lArr:21d0 uArr:21d1 " +
            "rArr:21d2 dArr:21d3 hArr:21d4 forall:2200 part:2202 exist:2203 empty:2205 nabla:2207 isin:2208 notin:2209 ni:220b " +
            "prod:220f sum:2211 minus:2212 lowast:2217 radic:221a prop:221d infin:221e ang:2220 and:2227 or:2228 cap:2229 cup:222a " +
            "int:222b there4:2234 sim:223c cong:2245 asymp:2248 ne:2260 equiv:2261 le:2264 ge:2265 sub:2282 sup:2283 nsub:2284 " +
            "sube:2286 supe:2287 oplus:2295 otimes:2297 perp:22a5 sdot:22c5 lceil:2308 rceil:2309 lfloor:230a rfloor:230b " +
            "lang:27e8 rang:27e9 loz:25ca spades:2660 clubs:2663 hearts:2665 diams:2666"
        ).split(' ')) {
        val (name, hex) = pair.split(':')
        put(name, hex.toInt(16).toChar().toString())
    }
}

// &#128; to &#159; name the windows-1252 characters there, as old HTML meant them (&#150; is an en dash).
private val C1 = "20ac 81 201a 192 201e 2026 2020 2021 2c6 2030 160 2039 152 8d 17d 8f 90 2018 2019 201c 201d 2022 2013 2014 2dc 2122 161 203a 153 9d 17e 178"
    .split(' ').map { it.toInt(16) }

private val ENTITY_RE = Pattern.compile("&(#[xX][0-9a-fA-F]+|#[0-9]+|[a-zA-Z][a-zA-Z0-9]*);")

fun decodeEntities(s: String): String {
    if (s.indexOf('&') == -1) return s
    val m = ENTITY_RE.matcher(s)
    if (!m.find()) return s
    val sb = StringBuilder(s.length)
    var last = 0
    do {
        sb.append(s, last, m.start())
        val e = m.group(1)
        if (e[0] == '#') {
            val hex = e.length > 1 && (e[1] == 'x' || e[1] == 'X')
            var cp = (if (hex) e.substring(2).toLongOrNull(16) else e.substring(1).toLongOrNull(10)) ?: Long.MAX_VALUE
            if (cp in 0x80..0x9f) cp = C1[(cp - 0x80).toInt()].toLong()
            if (cp == 0L || cp > 0x10ffff || cp in 0xd800..0xdfff) sb.append('�') else sb.appendCodePoint(cp.toInt())
        } else {
            val v = ENTITIES[e]
            if (v != null) sb.append(v) else sb.append(m.group())
        }
        last = m.end()
    } while (m.find())
    sb.append(s, last, s.length)
    return sb.toString()
}

private val ATTR_RE = Pattern.compile(
    "([^\\t\\n\\u000B\\f\\r \\u00A0\\u1680\\u2000-\\u200A\\u2028\\u2029\\u202F\\u205F\\u3000\\uFEFF=/\"']+)" +
        "(?:$JS_SPACE_CLASS*=$JS_SPACE_CLASS*(?:\"([^\"]*)\"|'([^']*)'|([^\\t\\n\\u000B\\f\\r \\u00A0\\u1680\\u2000-\\u200A\\u2028\\u2029\\u202F\\u205F\\u3000\\uFEFF\"'>]+)))?",
)

/** Elements whose content is raw text that must not be tokenized: HTML's (FB2 has none, its <style> holds text). */
val HTML_RAW_TEXT: Set<String> = setOf("script", "style")

// Tags longer than this (an image embedded as a data: URI, a huge SVG path)
// aren't buffered: the tag is skipped up to its closing '>'.
private const val MAX_TAG = 64 * 1024

private fun localName(qname: String): String {
    val i = qname.indexOf(':')
    return (if (i >= 0) qname.substring(i + 1) else qname).lowercase()
}

private class Until(val end: String, val text: Boolean)

/** `rawText`: the elements whose content isn't markup (see HTML_RAW_TEXT). */
class MarkupTokenizer(private val h: MarkupHandler, private val rawText: Set<String> = HTML_RAW_TEXT) {
    private var buf = ""
    private var pos = 0
    /** Inside <script>/<style>: matches its closing tag (any case, optional namespace prefix). */
    private var raw: Pattern? = null
    /** Skipping an oversized tag: the quote character we're inside, or 0; null when not skipping. */
    private var skipping: Int? = null
    /**
     * Inside a comment, CDATA section or declaration: what ends it, and whether
     * its content is text. Searched for as the input arrives, so one that never
     * ends costs no more than reading past it.
     */
    private var until: Until? = null

    fun feed(chunk: String) {
        buf = if (pos < buf.length) buf.substring(pos) + chunk else chunk
        pos = 0
        run(false)
    }

    fun end() {
        run(true)
        buf = ""
        pos = 0
    }

    private fun emitText(s: String) {
        if (s.isNotEmpty()) h.text(decodeEntities(s))
    }

    private fun run(final: Boolean) {
        val buf = this.buf
        val len = buf.length
        var pos = this.pos
        loop@ while (pos < len) {
            val rawP = raw
            if (rawP != null) {
                // Searched in place: lowercasing the buffer can change its length (Turkish İ).
                val m = rawP.matcher(buf)
                val found = m.find(pos)
                // Keep enough to see a closing tag cut in half by the next chunk.
                val stop = if (found) m.start() else if (final) len else maxOf(pos, len - 64)
                if (stop > pos) h.raw(buf.substring(pos, stop))
                pos = stop
                if (!found) break
                raw = null
                continue
            }
            val u = until
            if (u != null) {
                val at = buf.indexOf(u.end, pos)
                // Keep what could be the start of the end marker cut off by the next chunk.
                val stop = if (at >= 0) at else if (final) len else maxOf(pos, len - u.end.length + 1)
                if (u.text && stop > pos) h.text(buf.substring(pos, stop))
                pos = stop
                if (at < 0) break
                pos += u.end.length
                until = null
                continue
            }
            val sk = skipping
            if (sk != null) {
                var quote = sk
                var i = pos
                while (i < len) {
                    val c = buf[i].code
                    if (quote != 0) {
                        if (c == quote) quote = 0
                    } else if (c == 34 || c == 39) {
                        quote = c
                    } else if (c == 62) {
                        break
                    }
                    i++
                }
                if (i == len) {
                    skipping = quote
                    pos = len
                    break
                }
                skipping = null
                pos = i + 1
                continue
            }
            val lt = buf.indexOf('<', pos)
            if (lt == -1) {
                if (final) {
                    emitText(buf.substring(pos))
                    pos = len
                } else {
                    // Hold back a possibly cut-off entity like "&mda".
                    var cut = len
                    val amp = buf.lastIndexOf('&')
                    if (amp >= pos && len - amp < 12 && buf.indexOf(';', amp) == -1) cut = amp
                    emitText(buf.substring(pos, cut))
                    pos = cut
                }
                break
            }
            if (lt > pos) {
                emitText(buf.substring(pos, lt))
                pos = lt
            }
            if (pos + 1 >= len) {
                if (final) {
                    h.text("<")
                    pos = len
                }
                break
            }
            val next = buf[pos + 1].code
            if (next == 33 || next == 63) {
                // Wait for enough input to tell a comment or CDATA section from other declarations.
                if (!final && len - pos < 9 &&
                    ("<!--".startsWith(buf.substring(pos, minOf(len, pos + 4))) || "<![CDATA[".startsWith(buf.substring(pos)))
                ) {
                    break
                }
                if (buf.startsWith("<!--", pos)) {
                    until = Until("-->", false)
                    pos += 4
                } else if (buf.startsWith("<![CDATA[", pos)) {
                    until = Until("]]>", true)
                    pos += 9
                } else {
                    // <!DOCTYPE ...>, <?xml ...?>
                    until = Until(">", false)
                    pos += 2
                }
                continue
            }
            val isTagStart = next == 47 || (next in 65..90) || (next in 97..122) || next == 95 || next > 127
            if (!isTagStart) {
                h.text("<")
                pos++
                continue
            }
            val end = findTagEnd(buf, pos + 1)
            if (end == -2) {
                h.text("<")
                pos++
                continue
            }
            if (end == -1) {
                if (final) {
                    h.text("<")
                    pos++
                    continue
                }
                if (len - pos > MAX_TAG) {
                    skipping = 0
                    pos++
                    continue
                }
                break
            }
            tag(buf.substring(pos + 1, end))
            pos = end + 1
        }
        this.pos = pos
    }

    private fun tag(innerIn: String) {
        var inner = innerIn
        if (inner.isNotEmpty() && inner[0] == '/') {
            val rest = jsTrim(inner.substring(1))
            var k = 0
            while (k < rest.length && !isJsSpace(rest[k])) k++
            val name = localName(rest.substring(0, k))
            if (name.isNotEmpty()) h.close(name)
            return
        }
        var selfClosing = false
        if (inner.endsWith("/")) {
            selfClosing = true
            inner = inner.substring(0, inner.length - 1)
        }
        var k = 0
        while (k < inner.length && !isJsSpace(inner[k]) && inner[k] != '/' && inner[k] != '>') k++
        if (k == 0) return
        val qname = inner.substring(0, k)
        val name = localName(qname)
        val attrs = LinkedHashMap<String, String>()
        val rest = inner.substring(k)
        if (hasNonSpace(rest)) {
            val m = ATTR_RE.matcher(rest)
            while (m.find()) {
                attrs[m.group(1).lowercase()] = decodeEntities(m.group(2) ?: m.group(3) ?: m.group(4) ?: "")
            }
        }
        h.open(name, attrs, selfClosing)
        if (selfClosing) {
            h.close(name)
        } else if (name in rawText) {
            raw = Pattern.compile(
                "</(?:[^\\t\\n\\u000B\\f\\r \\u00A0\\u1680\\u2000-\\u200A\\u2028\\u2029\\u202F\\u205F\\u3000\\uFEFF>/:]+:)?" +
                    Pattern.quote(name) + "(?=[\\t\\n\\u000B\\f\\r \\u00A0\\u1680\\u2000-\\u200A\\u2028\\u2029\\u202F\\u205F\\u3000\\uFEFF>/])",
                Pattern.CASE_INSENSITIVE or Pattern.UNICODE_CASE,
            )
        }
    }
}

/** Index of the '>' closing the tag, -1 if not buffered yet, -2 if it isn't a tag. */
private fun findTagEnd(buf: String, from: Int): Int {
    var quote = 0
    for (i in from until buf.length) {
        val c = buf[i].code
        if (quote != 0) {
            if (c == quote) quote = 0
        } else if (c == 34 || c == 39) {
            quote = c
        } else if (c == 62) {
            return i
        } else if (c == 60) {
            // A new tag started before this one closed: the '<' we saw was text.
            return -2
        }
    }
    return -1
}

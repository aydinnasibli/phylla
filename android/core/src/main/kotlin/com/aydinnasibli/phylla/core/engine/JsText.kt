// String helpers that behave exactly like the JavaScript the formats were
// first written in: JS's \s and trim() know more spaces than Java's regex \s,
// and stored offsets depend on the same characters being dropped.
package com.aydinnasibli.phylla.core.engine

/** JavaScript's \s: ASCII whitespace, NBSP, the Unicode spaces, line/paragraph separators and the BOM. */
fun isJsSpace(c: Char): Boolean = when (c) {
    ' ', '\t', '\n', '\u000B', '\u000C', '\r', ' ', ' ', ' ', ' ', ' ', ' ', '　', '﻿' -> true
    else -> c in ' '..' '
}

/** String.prototype.trim(). */
fun jsTrim(s: String): String {
    var a = 0
    var b = s.length
    while (a < b && isJsSpace(s[a])) a++
    while (b > a && isJsSpace(s[b - 1])) b--
    return if (a == 0 && b == s.length) s else s.substring(a, b)
}

fun jsTrimStart(s: String): String {
    var a = 0
    while (a < s.length && isJsSpace(s[a])) a++
    return if (a == 0) s else s.substring(a)
}

fun jsTrimEnd(s: String): String {
    var b = s.length
    while (b > 0 && isJsSpace(s[b - 1])) b--
    return if (b == s.length) s else s.substring(0, b)
}

/** s.replace(/\s+/g, ' '). */
fun collapseSpaces(s: String): String {
    var i = 0
    while (i < s.length && !(isJsSpace(s[i]) && (s[i] != ' ' || (i + 1 < s.length && isJsSpace(s[i + 1]))))) i++
    if (i == s.length) return s
    val sb = StringBuilder(s.length)
    sb.append(s, 0, i)
    var inSpace = false
    while (i < s.length) {
        val c = s[i++]
        if (isJsSpace(c)) {
            if (!inSpace) sb.append(' ')
            inSpace = true
        } else {
            sb.append(c)
            inSpace = false
        }
    }
    return sb.toString()
}

/** /\S/.test(s). */
fun hasNonSpace(s: String): Boolean {
    for (c in s) if (!isJsSpace(c)) return true
    return false
}

/** The JavaScript regex \s as a Java regex class, for patterns ported from JS. */
const val JS_SPACE_CLASS = "[\\t\\n\\u000B\\f\\r \\u00A0\\u1680\\u2000-\\u200A\\u2028\\u2029\\u202F\\u205F\\u3000\\uFEFF]"

/** JS Math.round: halves round up (towards +infinity), unlike Kotlin's roundToInt for negatives. */
fun jsRound(x: Double): Long = kotlin.math.floor(x + 0.5).toLong()

/**
 * A number as JavaScript prints it (`${n}`): 2 not 2.0, 0.0001 not 1.0E-4.
 * CSS and HTML built for the page must read the same as the TypeScript made them.
 */
fun jsNum(d: Double): String {
    if (d.isNaN()) return "NaN"
    if (d.isInfinite()) return if (d > 0) "Infinity" else "-Infinity"
    if (d == kotlin.math.floor(d) && kotlin.math.abs(d) < 1e21) return if (d == 0.0) "0" else d.toLong().toString()
    val a = kotlin.math.abs(d)
    if (a >= 1e-7 && a < 1e21) return java.math.BigDecimal(d.toString()).stripTrailingZeros().toPlainString()
    return d.toString().replace("E", "e").let { if (it.contains("e-")) it else it.replace("e", "e+") }
}

fun jsNum(n: Int): String = n.toString()

private const val JS_WORD = "[A-Za-z0-9_]"

/** JavaScript's \b: a boundary between an ASCII word character and anything else (Java 17's \b counts all letters). */
const val JS_B = "(?:(?<!$JS_WORD)(?=$JS_WORD)|(?<=$JS_WORD)(?!$JS_WORD))"

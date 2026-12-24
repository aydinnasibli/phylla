// Numbers read and written the way the TypeScript reader did, so text built
// here (labels, CSS, HTML, JSON for the page) reads the same.
package com.aydinnasibli.phylla.core.reader

import com.aydinnasibli.phylla.core.engine.jsNum
import com.aydinnasibli.phylla.core.engine.jsTrim
import kotlinx.serialization.json.JsonNull
import kotlinx.serialization.json.JsonPrimitive
import java.math.BigDecimal
import java.math.RoundingMode

/** Number.prototype.toFixed: the exact binary value rounded half away from zero (so 1.005 is "1.00"). */
fun jsToFixed(x: Double, digits: Int): String {
    if (!x.isFinite()) return jsNum(x)
    // JS keeps the sign of a negative that rounds to zero ("-0.0"), but not of -0 itself.
    if (x < 0) return "-" + jsToFixed(-x, digits)
    return BigDecimal(x).setScale(digits, RoundingMode.HALF_UP).toPlainString()
}

private val DECIMAL = Regex("^[+-]?(?:\\d+\\.?\\d*|\\.\\d+)(?:[eE][+-]?\\d+)?$")
private val HEX = Regex("^0[xX][0-9a-fA-F]+$")

/** Number(s) for a string: blank is 0, anything that isn't a number is NaN. */
fun jsNumber(s: String): Double {
    val t = jsTrim(s)
    if (t.isEmpty()) return 0.0
    if (DECIMAL.matches(t)) return t.toDouble()
    if (HEX.matches(t)) return t.substring(2).toBigInteger(16).toDouble()
    return when (t) {
        "Infinity", "+Infinity" -> Double.POSITIVE_INFINITY
        "-Infinity" -> Double.NEGATIVE_INFINITY
        else -> Double.NaN
    }
}

/** A JSON number as JSON.stringify writes it: whole numbers without ".0". */
fun jsonNum(d: Double): JsonPrimitive =
    when {
        // JSON.stringify writes NaN and Infinity as null.
        !d.isFinite() -> JsonNull
        d == kotlin.math.floor(d) && kotlin.math.abs(d) < 9.007199254740992E15 -> JsonPrimitive(d.toLong())
        else -> JsonPrimitive(d)
    }

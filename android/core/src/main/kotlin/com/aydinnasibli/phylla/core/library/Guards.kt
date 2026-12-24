// Shape checks for what is read back from the phone's files (readJson's
// `valid`) and from picked files: JSON of the wrong shape is treated as
// damaged instead of reaching code that expects, say, an array.
package com.aydinnasibli.phylla.core.library

import com.aydinnasibli.phylla.core.engine.jsNum
import kotlinx.serialization.ExperimentalSerializationApi
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonElement
import kotlinx.serialization.json.JsonNull
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.JsonUnquotedLiteral
import kotlinx.serialization.json.booleanOrNull
import kotlinx.serialization.json.doubleOrNull

val isRecord: (JsonElement) -> Boolean = { it is JsonObject }
val isList: (JsonElement) -> Boolean = { it is JsonArray }

internal fun JsonElement?.obj(): JsonObject? = this as? JsonObject
internal fun JsonElement?.list(): List<JsonElement> = (this as? JsonArray) ?: emptyList()

/** A JSON string (not a number or boolean written as one). */
internal fun JsonElement?.str(): String? = (this as? JsonPrimitive)?.takeIf { it.isString }?.content

/** A finite JSON number. */
internal fun JsonElement?.num(): Double? = (this as? JsonPrimitive)?.takeIf { !it.isString }?.doubleOrNull?.takeIf { it.isFinite() }

internal fun JsonElement?.bool(): Boolean? = (this as? JsonPrimitive)?.takeIf { !it.isString }?.booleanOrNull

/** A whole number >= 0 (a block index or offset). */
internal fun JsonElement?.index(): Int? = num()?.takeIf { it >= 0 && it == kotlin.math.floor(it) && it <= Int.MAX_VALUE }?.toInt()

/**
 * The same JSON with numbers written as JavaScript writes them (19, not 19.0;
 * 12000000, not 1.2E7), for files read by the other platforms' apps.
 */
@OptIn(ExperimentalSerializationApi::class)
fun jsNumbers(e: JsonElement): JsonElement = when (e) {
    is JsonObject -> JsonObject(e.mapValues { jsNumbers(it.value) })
    is JsonArray -> JsonArray(e.map { jsNumbers(it) })
    is JsonPrimitive -> {
        val c = e.content
        if (e.isString || (c.indexOf('.') < 0 && c.indexOf('E') < 0 && c.indexOf('e') < 0)) e
        else c.toDoubleOrNull()?.let { JsonUnquotedLiteral(jsNum(it)) } ?: e
    }
}

/**
 * Text parsed as JSON, or null when it isn't JSON. The parser takes a bare
 * word ("<html>", a sign-in page's start) as a literal; JSON.parse doesn't.
 */
fun parseJsonOrNull(text: String): JsonElement? {
    val e = try {
        AppJson.parseToJsonElement(text)
    } catch (_: Exception) {
        return null
    }
    if (e is JsonPrimitive && !e.isString && e !is JsonNull && e.booleanOrNull == null && e.content.toDoubleOrNull() == null) return null
    return e
}

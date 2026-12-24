// The page size measured for each layout a book was read in (see
// PageNumbers.kt), kept in books/<id>/pages.json: the same settings give the
// same page numbers every time the book is opened. The library deletes the
// file when the book is converted again.
package com.aydinnasibli.phylla.core.reader

import com.aydinnasibli.phylla.core.library.readJson
import com.aydinnasibli.phylla.core.library.saveJson
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.doubleOrNull
import kotlinx.serialization.json.intOrNull
import java.io.File

/** Layouts remembered per book: plenty for the settings anyone switches between. */
private const val KEEP = 40

/** Where a book's page sizes are kept, in its folder (Storage.bookDir). */
fun pageSizesFile(bookDir: File): File = File(bookDir, "pages.json")

/**
 * The page sizes saved for a book, layout key -> weight a page holds, most
 * recently measured last. `weight`: the book's total weight now, if it's
 * complete: sizes saved for other contents (a book that changed) start over.
 */
fun loadPageSizes(file: File, weight: Double? = null): LinkedHashMap<String, Double> {
    val s = try {
        readJson(file) as? JsonObject
    } catch (_: Exception) {
        null
    }
    val out = LinkedHashMap<String, Double>()
    if (s == null || (s["v"] as? JsonPrimitive)?.intOrNull != 1) return out
    val layouts = s["layouts"] as? JsonObject ?: return out
    val saved = (s["weight"] as? JsonPrimitive)?.takeIf { !it.isString }?.doubleOrNull
    if (weight != null && saved != null && kotlin.math.abs(saved - weight) > 0.5) return out
    for ((k, v) in layouts) {
        val n = (v as? JsonPrimitive)?.takeIf { !it.isString }?.doubleOrNull
        if (n != null && n > 0) out[k] = n
    }
    return out
}

/** Save the page sizes (the last KEEP). */
fun savePageSizes(file: File, sizes: Map<String, Double>, weight: Double? = null) {
    val entries = sizes.entries.toList().takeLast(KEEP)
    val json = buildJsonObject {
        put("v", JsonPrimitive(1))
        if (weight != null) put("weight", jsonNum(weight))
        put("layouts", buildJsonObject { for ((k, v) in entries) put(k, jsonNum(v)) })
    }
    try {
        saveJson(file, json)
    } catch (_: Exception) {
        // Not saved: the numbers are measured again next time.
    }
}

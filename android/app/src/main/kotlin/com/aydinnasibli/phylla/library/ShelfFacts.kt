// What a book needs to stand on a shelf and the library doesn't keep: how
// long it is (its manifest says) and its cover's colour. Worked out once in
// the background and kept in the cache folder; until then a spine is of
// middling width, in the colour of its generated cover.
package com.aydinnasibli.phylla.library

import androidx.compose.foundation.layout.width
import androidx.compose.runtime.mutableStateMapOf
import androidx.compose.ui.graphics.toArgb
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import androidx.core.graphics.scale
import com.aydinnasibli.phylla.PhyllaApp
import com.aydinnasibli.phylla.core.library.BookEntry
import com.aydinnasibli.phylla.core.library.BookStatus
import com.aydinnasibli.phylla.core.library.spineColor
import com.aydinnasibli.phylla.core.library.spineWidth
import java.io.File
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import org.json.JSONObject

object ShelfFacts {
    /** `engine` and `cover`: the conversion and cover it was worked out from. */
    private data class Fact(val chars: Int?, val color: Int?, val engine: Int?, val cover: String?)

    private val facts = mutableStateMapOf<String, Fact>()
    private var working = false
    private var read = false
    private val file get() = File(PhyllaApp.get().cacheDir, "shelf.json")

    fun width(b: BookEntry): Dp = spineWidth(facts[b.id]?.chars, b.title).dp

    /** 0xRRGGBB */
    fun color(b: BookEntry): Int = facts[b.id]?.color ?: (coverColor(b.id).toArgb() and 0xFFFFFF)

    fun chars(id: String): Int? = facts[id]?.chars

    /** Work out what isn't known yet. */
    fun look(books: List<BookEntry>) {
        if (working) return
        working = true
        val app = PhyllaApp.get()
        app.scope.launch {
            try {
                if (!read) {
                    read = true
                    facts.putAll(withContext(Dispatchers.IO) { load() })
                }
                val todo = books.filter { b -> b.status == BookStatus.READY && facts[b.id].let { it == null || it.engine != b.engine || it.cover != b.coverFile } }
                if (todo.isEmpty()) return@launch
                for (b in todo) {
                    facts[b.id] = withContext(Dispatchers.IO) {
                        val chars = runCatching { app.lib.library.loadManifest(b.id)?.totalChars }.getOrNull()
                        Fact(chars, app.lib.library.coverFile(b)?.let(::pixels)?.let(::spineColor), b.engine, b.coverFile)
                    }
                }
                val kept = app.lib.books().map { it.id }.toSet()
                facts.keys.filter { it !in kept }.forEach(facts::remove)
                val all = facts.toMap()
                withContext(Dispatchers.IO) { save(all) }
            } finally {
                working = false
            }
            // Books that came meanwhile.
            look(app.lib.books())
        }
    }

    private fun load(): Map<String, Fact> = runCatching {
        val all = JSONObject(file.readText())
        all.keys().asSequence().associateWith { id ->
            val o = all.getJSONObject(id)
            fun int(k: String) = if (o.has(k)) o.getInt(k) else null
            Fact(int("chars"), int("color"), int("engine"), if (o.has("cover")) o.getString("cover") else null)
        }
    }.getOrDefault(emptyMap())

    private fun save(all: Map<String, Fact>) {
        val out = JSONObject()
        for ((id, f) in all) out.put(id, JSONObject().putOpt("chars", f.chars).putOpt("color", f.color).putOpt("engine", f.engine).putOpt("cover", f.cover))
        // Only a cache: a full phone does without.
        runCatching { file.writeText(out.toString()) }
    }

    /** A cover drawn very small, as 0xRRGGBB. */
    private fun pixels(cover: File): List<Int>? = runCatching {
        val big = decodeCover(cover, 36) ?: return null
        val small = big.scale(24, 36)
        IntArray(24 * 36).also { small.getPixels(it, 0, 24, 0, 0, 24, 36) }.map { it and 0xFFFFFF }
    }.getOrNull()
}

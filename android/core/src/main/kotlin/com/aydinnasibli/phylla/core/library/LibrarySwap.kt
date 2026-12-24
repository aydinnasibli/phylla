// A book's new conversion (by a newer converter, complete in next/) put in
// place of its old one, its marks and reading place moved along (Remap.kt).
// The swap is planned in next/commit.json first, so that a swap cut short by
// the app being killed is finished at the next start (PhyllaLibrary.load).
package com.aydinnasibli.phylla.core.library

import com.aydinnasibli.phylla.core.engine.Block
import com.aydinnasibli.phylla.core.engine.BookFormat
import com.aydinnasibli.phylla.core.engine.ChunkFile
import com.aydinnasibli.phylla.core.engine.ChunkStart
import com.aydinnasibli.phylla.core.engine.ENGINE_VERSION
import com.aydinnasibli.phylla.core.engine.EngineJson
import com.aydinnasibli.phylla.core.engine.ImageRef
import com.aydinnasibli.phylla.core.engine.Manifest
import com.aydinnasibli.phylla.core.engine.Position
import kotlinx.serialization.Serializable
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonElement
import kotlinx.serialization.json.JsonObject
import java.io.File

/** Read access to a conversion in `root` (a book's folder or its next/). */
fun conversionAt(root: File, m: Manifest): Conversion = object : Conversion {
    override val chunks: List<ChunkStart> = m.chunks
    override val totalBlocks = m.totalBlocks
    override val totalChars = m.totalChars
    override fun read(chunk: Int): List<Block> =
        EngineJson.decodeFromString(ChunkFile.serializer(), File(root, "c/$chunk.json").readText(Charsets.UTF_8)).b
}

/** Write a manifest the way the converter's output is written (absent fields left out). */
internal fun writeManifest(file: File, m: Manifest) = writeJsonText(file, EngineJson.encodeToString(Manifest.serializer(), m))

/** The file name of a manifest's cover picture, when it was extracted to a file. */
internal fun coverOf(m: Manifest): String? = m.cover?.let { (m.images[it] as? ImageRef.File)?.file }

enum class SwapResult { DONE, OPEN, BUSY }

/** The changes a swap makes to the book's entry. */
@Serializable
internal data class SwapPatch(
    val position: Position? = null,
    val percent: Double? = null,
    /** Null when the title was edited by hand (kept). */
    val title: String? = null,
    val author: String? = null,
    val format: BookFormat? = null,
    /** The new conversion's cover; null: none. */
    val coverFile: String? = null,
)

/** What finishSwap() does, saved before it starts so that it can be finished after a restart. */
@Serializable
internal data class SwapPlan(
    /** Converter versions of the conversion replaced and of the one taking over. */
    val from: Int? = null,
    val to: Int,
    val annotations: Annotations,
    val patch: SwapPatch,
    /** The marks (marksKey) and reading place the plan was made from, and the marks it makes. */
    val basis: String,
    val place: Position? = null,
    val result: String,
)

private val isPlan: (JsonElement) -> Boolean = { v ->
    val o = v.obj()
    o != null && o["to"].num() != null && o["basis"].str() != null && o["result"].str() != null && o["patch"] is JsonObject &&
        o["annotations"].obj()?.let { it["highlights"] is JsonArray && it["bookmarks"] is JsonArray } == true
}

/** A book's marks as one value, to tell whether they are still what a plan was made from. */
internal fun marksKey(a: Annotations): String {
    fun lines(list: List<JsonElement>) = list.map { x -> JsonObject((x as JsonObject).toSortedMap()).toString() }.sorted().joinToString("\n")
    val h = a.highlights.map { AppJson.encodeToJsonElement(Highlight.serializer(), it) }
    val b = a.bookmarks.map { AppJson.encodeToJsonElement(Bookmark.serializer(), it) }
    return hashBytes("${lines(h)}\n--\n${lines(b)}".toByteArray(Charsets.UTF_8))
}

class LibrarySwap(
    private val storage: Storage,
    private val library: LibraryStore,
    private val annotations: AnnotationsStore,
) {
    /** Read access to a book's conversion (for finding its marks by their text), if it has one. */
    fun bookConversion(id: String, m: Manifest? = library.loadManifest(id)): Conversion? = m?.let { conversionAt(storage.bookDir(id), it) }

    /** The reader's page numbers for a book (reader-owned), worked out for the conversion it has. */
    fun pagesFile(id: String) = File(storage.bookDir(id), "pages.json")

    /** Delete a file written by writeJson and its saved copies; unlike removeJson(), a failure throws. */
    private fun deleteSaved(file: File) {
        for (f in savedCopies(file) + file) if (f.exists() && !f.delete()) throw java.io.IOException("Couldn’t delete ${f.name}")
    }

    /**
     * Keep a copy of a book's annotations as they are, just before they are
     * moved off conversion version `v` (annotations.v1.json).
     */
    fun keepAnnotations(id: String, v: Int?) {
        try {
            val ann = File(storage.bookDir(id), "annotations.json")
            if (ann.exists()) ann.copyTo(File(storage.bookDir(id), "annotations.v${v ?: 1}.json"), overwrite = true)
        } catch (_: Exception) {
            // the copy is a precaution; the marks themselves move on
        }
    }

    /** The conversion in next/, if one by this converter is complete there (its manifest is written last). */
    fun finishedNext(id: String): Manifest? = readManifest(File(storage.nextDir(id), "manifest.json"))?.takeIf { it.v == ENGINE_VERSION }

    fun dropNext(id: String) {
        try {
            val d = storage.nextDir(id)
            if (d.exists()) d.deleteRecursively()
        } catch (_: Exception) {
            // tried again next time
        }
    }

    private fun planFile(id: String) = File(storage.nextDir(id), "commit.json")

    private fun dropPlan(id: String) = removeJson(planFile(id))

    /**
     * Put a book's new conversion (complete in next/) in place of its old one,
     * its marks moved along. Marks are found on both conversions first; the
     * swap itself is done in one go after checking that nothing changed
     * meanwhile. Not while the book is open (OPEN: once it's closed).
     */
    fun swapIn(id: String, m: Manifest, pause: () -> Unit): SwapResult {
        val fresh = conversionAt(storage.nextDir(id), m)
        repeat(3) {
            val book = library.getBook(id) ?: return SwapResult.DONE
            if (library.isBookOpen(id) || library.swapsAreHeld()) return SwapResult.OPEN
            val ann = annotations.get(id)
            val old = library.loadManifest(id)
            val set = ownMarks(old?.let { conversionAt(storage.bookDir(id), it) }, ann, book.position, book.percent, pause)
            val moved = moveMarks(set, fresh, m.toc, pause)
            synchronized(library.swapLock) {
                val now = library.getBook(id) ?: return SwapResult.DONE
                if (library.isBookOpen(id) || library.swapsAreHeld()) return SwapResult.OPEN
                // A note edited or the place saved meanwhile: found again with the change.
                if (annotations.get(id) !== ann || now.position != book.position) return@repeat
                val place = movedPlace(now, set, moved)
                val result = withMoved(ann, set, moved)
                val plan = SwapPlan(
                    from = old?.v ?: now.engine,
                    to = m.v,
                    annotations = result,
                    patch = SwapPatch(
                        position = place?.position,
                        percent = place?.percent,
                        title = if (now.titleEdited == true) null else m.title,
                        author = if (now.titleEdited == true) null else m.author,
                        format = m.format,
                        coverFile = coverOf(m),
                    ),
                    basis = marksKey(ann),
                    place = now.position,
                    result = marksKey(result),
                )
                // The manifest is complete (it may still be the .tmp of a save cut short): in place under its name.
                val nm = File(storage.nextDir(id), "manifest.json")
                if (!nm.exists()) writeManifest(nm, m)
                writeJson(planFile(id), SwapPlan.serializer(), plan)
                if (finishSwap(id)) return SwapResult.DONE
            }
        }
        // Its marks keep changing (edited in Highlights & notes): another time.
        return SwapResult.BUSY
    }

    /**
     * Carry out a swap planned in next/commit.json. Every step can run again: the
     * app may close at any point, and this runs again at the next start before
     * anything reads the book. Once the library says the book has the new
     * conversion, the rest was done before, so a plan is never carried out twice;
     * and it is only carried out on the marks and place it was made from (or
     * once its marks are saved): a plan that couldn't be carried out, followed
     * by more reading and new marks, is dropped and made again from those.
     * False: there was no plan to carry out.
     */
    fun finishSwap(id: String): Boolean = synchronized(library.swapLock) {
        val plan = readJson(planFile(id), SwapPlan.serializer(), isPlan) ?: return false
        val book = library.getBook(id)
        if (book != null && book.engine != plan.to) {
            val dir = storage.bookDir(id)
            val next = storage.nextDir(id)
            val marks = marksKey(annotations.get(id))
            // Saved before the app closed: the rest follows.
            val saved = marks == plan.result
            if (!saved && (marks != plan.basis || book.position != plan.place)) {
                dropPlan(id)
                return false
            }
            if (!saved) {
                keepAnnotations(id, plan.from)
                try {
                    // The moved marks first: if they can't be saved (the phone is full),
                    // nothing else has changed, and the plan is made again another time.
                    annotations.replace(id, plan.annotations)
                } catch (e: Exception) {
                    dropPlan(id)
                    throw e
                }
            }
            for (name in listOf("c", "img")) {
                val fresh = File(next, name)
                if (!fresh.exists()) continue
                val old = File(dir, name)
                if (old.exists() && !old.deleteRecursively()) throw java.io.IOException("Couldn’t replace the book’s $name folder")
                if (!fresh.renameTo(old)) throw java.io.IOException("Couldn’t move the new $name folder into place")
            }
            val nm = File(next, "manifest.json")
            if (nm.exists()) {
                // The old manifest's saved copies must not be read for the new chunks.
                for (f in savedCopies(storage.manifestFile(id))) if (f.exists()) f.delete()
                val dest = storage.manifestFile(id)
                if (!nm.renameTo(dest)) {
                    nm.copyTo(dest, overwrite = true)
                    nm.delete()
                }
            }
            deleteSaved(pagesFile(id))
            val p = plan.patch
            library.updateBook(id) { b ->
                b.copy(
                    position = p.position ?: b.position,
                    percent = if (p.position != null) p.percent else b.percent,
                    title = p.title ?: b.title,
                    author = p.author ?: b.author,
                    format = p.format ?: b.format,
                    coverFile = p.coverFile,
                    upgradeFailed = null,
                    engine = plan.to,
                )
            }
            library.flush()
        }
        // Done: the plan goes first (with its saved copies), so it can't be carried out again.
        dropPlan(id)
        dropNext(id)
        true
    }
}

// Where books live on the phone, and the file adapters the engine uses.
//
//   <root>/library.json            the shelf
//   <root>/settings.json           reader settings
//   <root>/books/<id>/source.<ext> the original file
//   <root>/books/<id>/manifest.json
//   <root>/books/<id>/c/<n>.json   chunks
//   <root>/books/<id>/img/...      extracted images
//   <root>/books/<id>/next/...     a conversion by a newer converter, until it takes over
//
// <root> is the app's documents folder, passed in by the app (Context.filesDir).
package com.aydinnasibli.phylla.core.library

import com.aydinnasibli.phylla.core.engine.BookSink
import com.aydinnasibli.phylla.core.engine.ChunkInfo
import kotlinx.serialization.KSerializer
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonElement
import kotlinx.serialization.json.JsonNull
import java.io.File
import java.util.Base64
import java.util.Collections

/**
 * JSON for the app's own files (library, settings, annotations, backups):
 * every field written, keys from other versions ignored.
 */
val AppJson: Json = Json {
    ignoreUnknownKeys = true
    encodeDefaults = true
    explicitNulls = false
    isLenient = false
}

class Storage(val root: File) {
    fun file(name: String) = File(root, name)

    val booksDir: File get() = File(root, "books")

    fun bookDir(id: String) = File(booksDir, id)

    /** Where a book is converted again (manifest.json, c/, img/) while it is read as it was. */
    fun nextDir(id: String) = File(bookDir(id), "next")

    fun chunkFile(id: String, index: Int) = File(bookDir(id), "c/$index.json")

    fun imageFile(id: String, name: String) = File(bookDir(id), "img/$name")

    fun manifestFile(id: String) = File(bookDir(id), "manifest.json")
}

private val UNSAFE = Regex("[^A-Za-z0-9._-]")
private const val MAX_NAME = 100

/**
 * A file name for an image from its name inside the book: safe characters
 * only, never a path. A name that had to change gets a hash of the original,
 * so "a/b.png" and "a_b.png" in one EPUB don't share a file.
 */
fun safeImageName(key: String): String {
    val safe = UNSAFE.replace(key, "_")
    return if (safe == key && safe.length <= MAX_NAME) safe else "${safe.take(MAX_NAME)}-${hashBytes(key.toByteArray(Charsets.UTF_8))}"
}

fun ensureDir(d: File) {
    if (!d.isDirectory) d.mkdirs()
}

/** Writes a conversion into `root` (the book's folder, or its next/ folder when converting it again). */
class FileSink(root: File, private val onChunk: ((Int, ChunkInfo) -> Unit)? = null) : BookSink {
    private val chunks = File(root, "c")
    private val images = File(root, "img")

    init {
        ensureDir(chunks)
        ensureDir(images)
    }

    override fun writeChunk(index: Int, json: String, info: ChunkInfo) {
        File(chunks, "$index.json").writeText(json, Charsets.UTF_8)
        onChunk?.invoke(index, info)
    }

    override fun writeImage(name: String, data: ByteArray) {
        File(images, name).writeBytes(data)
    }

    override fun writeImageBase64(name: String, base64: String) {
        File(images, name).writeBytes(decodeBase64Lenient(base64))
    }
}

/** Base64 as books carry it: padding optional, anything after the first '=' ignored. */
fun decodeBase64Lenient(s: String): ByteArray {
    val eq = s.indexOf('=')
    var body = if (eq >= 0) s.substring(0, eq) else s
    // A lone trailing character holds less than a byte.
    if (body.length % 4 == 1) body = body.substring(0, body.length - 1)
    return Base64.getDecoder().decode(body)
}

private fun sibling(file: File, suffix: String) = File(file.parentFile, file.name + suffix)

/**
 * The copies writeJson() keeps beside a file: the previous version (.bak),
 * a new one not yet in place (.tmp), and a damaged one kept aside (.unreadable).
 */
fun savedCopies(file: File): List<File> = listOf(".bak", ".tmp", ".unreadable").map { sibling(file, it) }

/** Files found unreadable by readJson(), kept aside rather than made the backup when next saved. */
private val unreadable: MutableSet<String> = Collections.synchronizedSet(HashSet())

private fun tryRead(file: File, valid: ((JsonElement) -> Boolean)?): JsonElement? = try {
    if (!file.isFile) {
        null
    } else {
        val v = AppJson.parseToJsonElement(file.readText(Charsets.UTF_8))
        if (v !is JsonNull && (valid == null || valid(v))) v else null
    }
} catch (_: Exception) {
    null
}

/**
 * Read a JSON file written by writeJson(). If the app died mid-save or the
 * file got damaged, fall back to the newest good copy: the new version
 * waiting in .tmp, then the previous version in .bak. `valid`: what the file
 * must hold; JSON of another shape counts as damaged.
 */
fun readJson(file: File, valid: ((JsonElement) -> Boolean)? = null): JsonElement? {
    tryRead(file, valid)?.let { return it }
    if (file.exists()) unreadable.add(file.absolutePath)
    return tryRead(sibling(file, ".tmp"), valid) ?: tryRead(sibling(file, ".bak"), valid)
}

/** readJson, decoded; a file that doesn't decode counts as damaged too. */
fun <T> readJson(file: File, serializer: KSerializer<T>, valid: ((JsonElement) -> Boolean)? = null): T? {
    val check: (JsonElement) -> Boolean = { e ->
        (valid == null || valid(e)) && runCatching { AppJson.decodeFromJsonElement(serializer, e) }.isSuccess
    }
    val e = readJson(file, check) ?: return null
    return AppJson.decodeFromJsonElement(serializer, e)
}

/**
 * Save JSON without ever leaving a half-written file: write a temporary file,
 * keep the previous version as .bak, then move the new one into place. A
 * file that couldn't be read is kept as .unreadable instead (it may hold
 * more than the copy read in its place), and the good .bak stays.
 */
fun writeJsonText(file: File, json: String) {
    file.parentFile?.let { ensureDir(it) }
    val tmp = sibling(file, ".tmp")
    tmp.writeText(json, Charsets.UTF_8)
    if (file.exists()) {
        try {
            if (unreadable.remove(file.absolutePath)) file.copyTo(sibling(file, ".unreadable"), overwrite = true)
            else file.copyTo(sibling(file, ".bak"), overwrite = true)
        } catch (_: Exception) {
            // a missing backup is not fatal
        }
    }
    if (!tmp.renameTo(file)) {
        file.delete()
        if (!tmp.renameTo(file)) {
            tmp.copyTo(file, overwrite = true)
            tmp.delete()
        }
    }
}

fun writeJson(file: File, value: JsonElement) = writeJsonText(file, AppJson.encodeToString(JsonElement.serializer(), value))

fun <T> writeJson(file: File, serializer: KSerializer<T>, value: T) = writeJsonText(file, AppJson.encodeToString(serializer, value))

/**
 * Delete a JSON file written by writeJson() with its saved copies: deleting
 * only the file would let readJson() bring back its previous version. The
 * copies go first, so a delete cut short leaves the file as it was.
 */
fun removeJson(file: File) {
    unreadable.remove(file.absolutePath)
    for (f in savedCopies(file) + file) {
        try {
            if (f.exists()) f.delete()
        } catch (_: Exception) {
            // gone with the book's folder anyway
        }
    }
}

/**
 * writeJson for app state saved from timers and taps: a failed save (storage
 * full, file locked) must not crash the app. Returns whether it was saved.
 */
fun <T> saveJson(file: File, serializer: KSerializer<T>, value: T): Boolean = try {
    writeJson(file, serializer, value)
    true
} catch (_: Exception) {
    false
}

fun saveJson(file: File, value: JsonElement): Boolean = try {
    writeJson(file, value)
    true
} catch (_: Exception) {
    false
}

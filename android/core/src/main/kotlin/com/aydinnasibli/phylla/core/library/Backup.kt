// A backup of what the person made in the app, as one JSON file to keep
// anywhere (Files, a drive, a message to oneself) and restore on any phone,
// Android or iPhone: highlights, notes and bookmarks, reading places,
// finished marks, edited titles, collections, reading stats and settings.
// Not the books: a book's data waits until the same file is added again
// (Restore.kt). The file is the TypeScript app's format, key for key, so
// backups move between the apps.
package com.aydinnasibli.phylla.core.library

import com.aydinnasibli.phylla.core.engine.ENGINE_VERSION
import com.aydinnasibli.phylla.core.engine.Manifest
import com.aydinnasibli.phylla.core.engine.Position
import com.aydinnasibli.phylla.core.engine.hasNonSpace
import com.aydinnasibli.phylla.core.engine.normaliseLanguage
import kotlinx.serialization.Serializable
import kotlinx.serialization.json.JsonElement
import kotlinx.serialization.json.JsonObject
import java.io.File

const val BACKUP_KIND = "phylla-backup"

@Serializable
data class Backup(
    val kind: String = BACKUP_KIND,
    val version: Int = 1,
    val createdAt: Long,
    val build: Int,
    val settings: JsonObject,
    val sort: SortKey? = null,
    val view: ViewMode? = null,
    /** Collection names. */
    val collections: List<String>,
    /** Local date -> milliseconds read. */
    val days: Map<String, Double>,
    val books: List<SavedBook>,
)

data class BackupReport(
    val backup: Backup,
    /** Titles of books left out: without their file (or its fingerprint) another phone can't tell which book they are. */
    val skipped: List<String>,
)

data class RestoreResult(
    /** Books on this phone that got their data back. */
    val applied: Int,
    /** Titles of books whose data waits for their file to be added. */
    val waiting: List<String>,
    /** Titles of books whose data couldn't be saved (the phone is full): restoring again later puts it back. */
    val failed: List<String>,
)

/** The backup as the file to save or share. */
fun backupJson(backup: Backup): String = jsNumbers(AppJson.encodeToJsonElement(Backup.serializer(), backup)).toString()

// ---------- reading a backup: any file can be picked, so every field is checked ----------

private fun positionOf(v: JsonElement?): Position? {
    val o = v.obj() ?: return null
    val b = o["b"].index() ?: return null
    val off = o["o"].index() ?: return null
    return Position(b, off)
}

/** Longest text kept in an anchor (a long highlight's own text is the highlight's). */
private const val ANCHOR_TEXT = 4000

private fun anchorsOf(v: JsonElement?, ann: Annotations): Map<String, SavedAnchor>? {
    val o = v.obj() ?: return null
    val keys = HashSet<String>().apply {
        add("place")
        ann.highlights.forEach { add("h${it.id}") }
        ann.bookmarks.forEach { add("m${it.id}") }
    }
    val out = LinkedHashMap<String, SavedAnchor>()
    for ((key, raw) in o) {
        val a = raw.obj() ?: continue
        if (key !in keys) continue
        val at = a["at"].num()?.takeIf { it in 0.0..1.0 }
        val b = a["b"].index()
        val off = a["o"].index()
        if (at == null && (b == null || off == null)) continue
        fun text(k: String, max: Int) = a[k].str()?.let { if (it.length > max) it.substring(0, max) else it }
        out[key] = SavedAnchor(
            at = at,
            b = if (at == null) b else null,
            o = if (at == null) off else null,
            text = text("text", ANCHOR_TEXT),
            before = text("before", 200),
            after = text("after", 200),
        )
    }
    return out.ifEmpty { null }
}

/** One book of a backup (or of restore.json), checked field by field; null if unusable. */
internal fun savedBookOf(v: JsonElement?): SavedBook? {
    val o = v.obj() ?: return null
    val fp = o["fp"].str()?.takeIf { it.isNotEmpty() } ?: return null
    val pos = positionOf(o["position"])
    val ann = annotationsOf(o["annotations"])
    return SavedBook(
        fp = fp,
        title = o["title"].str() ?: "",
        author = o["author"].str() ?: "",
        titleEdited = if (o["titleEdited"].bool() == true) true else null,
        engine = o["engine"].num()?.toInt(),
        position = pos,
        percent = if (pos != null) o["percent"].num()?.coerceIn(0.0, 1.0) else null,
        finished = if (o["finished"].bool() == true) true else null,
        finishedAt = if (o["finished"].bool() == true) o["finishedAt"].num()?.toLong() else null,
        unshared = if (o["unshared"].bool() == true) true else null,
        openedAt = o["openedAt"].num()?.toLong(),
        collections = o["collections"].list().mapNotNull { it.str() },
        annotations = ann,
        anchors = anchorsOf(o["anchors"], ann),
        lang = o["lang"].str()?.let(::normaliseLanguage),
        stats = o["stats"].obj()?.let { s ->
            val ms = s["ms"].num()?.takeIf { it >= 0 } ?: return@let null
            val sMs = s["sMs"].num()
            val sChars = s["sChars"].num()
            if (sMs != null && sChars != null) BookStats(ms, sMs = sMs, sChars = sChars) else BookStats(ms)
        },
    )
}

private val DAY = Regex("^\\d{4}-\\d{2}-\\d{2}$")

/** A backup made by this app (or the TypeScript or Swift one), checked field by field; null for anything else. */
fun parseBackup(text: String): Backup? {
    val raw = parseJsonOrNull(text).obj() ?: return null
    // Any "-backup" kind: backups made under the app's earlier name still open.
    if (raw["kind"].str()?.endsWith("-backup") != true || raw["version"].num() != 1.0) return null
    val days = LinkedHashMap<String, Double>()
    raw["days"].obj()?.forEach { (d, ms) -> ms.num()?.takeIf { it >= 0 && DAY.matches(d) }?.let { days[d] = it } }
    return Backup(
        createdAt = raw["createdAt"].num()?.toLong() ?: 0,
        build = raw["build"].num()?.toInt() ?: 0,
        settings = raw["settings"].obj() ?: JsonObject(emptyMap()),
        sort = SortKey.of(raw["sort"].str()),
        view = ViewMode.of(raw["view"].str()),
        collections = raw["collections"].list().mapNotNull { c -> c.str()?.takeIf { hasNonSpace(it) } },
        days = days,
        books = raw["books"].list().mapNotNull(::savedBookOf),
    )
}

/** Bigger than any backup this app makes (thousands of highlights are a few MB): not read at all. */
const val MAX_BACKUP_BYTES = 50L * 1024 * 1024

/** The picked file is too big to be a backup. */
class BackupTooBig : Exception("This file is too big to be a backup.")

/** Read a picked file as a backup; `size` is what the picker says, if anything. Throws BackupTooBig. */
fun readBackupFile(file: File, size: Long? = null): Backup? {
    val n = size?.takeIf { it > 0 } ?: file.length()
    if (n > MAX_BACKUP_BYTES) throw BackupTooBig()
    return parseBackup(file.readText(Charsets.UTF_8))
}

/** Read a picked backup from a stream (a content:// file), refusing one bigger than any backup. */
fun readBackupStream(input: java.io.InputStream): Backup? {
    val bytes = input.use { it.readNBytes((MAX_BACKUP_BYTES + 1).toInt()) }
    if (bytes.size > MAX_BACKUP_BYTES) throw BackupTooBig()
    return parseBackup(String(bytes, Charsets.UTF_8))
}

/** Making and restoring backups, across the app's stores. */
class Backups(
    private val settings: SettingsStore,
    private val collections: CollectionsStore,
    private val stats: StatsStore,
    private val annotations: AnnotationsStore,
    private val library: LibraryStore,
    private val swap: LibrarySwap,
    private val queue: LibraryQueue,
    private val restore: RestoreStore,
    private val build: Int,
    private val clock: () -> Long = System::currentTimeMillis,
) {
    /**
     * Where a book's marks are in its conversion, with their text and the text
     * around them, so that a phone with another conversion of the book (another
     * converter version) finds them all the same. Highlights' own text is left
     * out: it is the highlight's.
     */
    private fun anchorsFor(b: BookEntry, ann: Annotations, manifest: Manifest): Map<String, SavedAnchor>? {
        if (ann.highlights.isEmpty() && ann.bookmarks.isEmpty() && b.position == null) return null
        return try {
            val conv = swap.bookConversion(b.id, manifest) ?: return null
            val anchors = anchorsOn(conv, marksOf(ann.highlights, ann.bookmarks, b.position))
            val own = ann.highlights.associate { "h${it.id}" to it.text }
            anchors.mapValues { (key, a) -> SavedAnchor(a.at, a.b, a.o, if (own[key] == a.text) null else a.text, a.before, a.after) }
        } catch (_: Exception) {
            null // the block numbers and texts are still there
        }
    }

    /** A backup of everything; no book's new conversion is swapped in while it is made. Blocking: run it off the main thread. */
    fun createBackupReport(now: Long = clock()): BackupReport = queue.withoutSwaps { makeBackup(now) }

    fun createBackup(now: Long = clock()): Backup = createBackupReport(now).backup

    private fun makeBackup(now: Long): BackupReport {
        val shelves = collections.get()
        val names = shelves.collections.associate { it.id to it.name }
        val st = stats.get()
        val books = ArrayList<SavedBook>()
        val skipped = ArrayList<String>()
        for (b in library.books()) {
            // Without a readable file there's nothing to recognise the book by later.
            val fp = library.fingerprintBook(b)
            if (fp == null) {
                skipped.add(b.title.ifEmpty { "Untitled" })
                continue
            }
            val ann = annotations.get(b.id)
            // One conversion's manifest for both its version and the anchors read from it.
            val manifest = if (b.status == BookStatus.READY) library.loadManifest(b.id) else null
            val anchors = manifest?.let { anchorsFor(b, ann, it) }
            books.add(
                SavedBook(
                    fp = fp,
                    title = b.title,
                    author = b.author,
                    titleEdited = if (b.titleEdited == true) true else null,
                    engine = manifest?.v,
                    position = b.position,
                    percent = if (b.position != null) b.percent else null,
                    finished = if (b.finished == true) true else null,
                    finishedAt = if (b.finished == true) b.finishedAt else null,
                    unshared = if (b.unshared == true) true else null,
                    openedAt = b.openedAt,
                    collections = (b.collections ?: emptyList()).mapNotNull { names[it] },
                    annotations = ann,
                    anchors = anchors,
                    lang = b.lang,
                    stats = st.books[b.id],
                ),
            )
        }
        val backup = Backup(
            createdAt = now,
            build = build,
            settings = AppJson.encodeToJsonElement(ReaderSettings.serializer(), settings.get()) as JsonObject,
            sort = shelves.sort,
            view = shelves.view,
            collections = shelves.collections.map { it.name },
            days = st.days,
            books = books,
        )
        return BackupReport(backup, skipped)
    }

    /**
     * Put a backup's data back. Annotations are added to what's here; reading
     * places return where the backup's are newer; collections, the library's
     * view and the reader settings come back as they were.
     */
    fun restoreBackup(backup: Backup): RestoreResult {
        settings.replace(sanitizeSettings(backup.settings, settings.get()))
        backup.sort?.let(collections::setSort)
        backup.view?.let(collections::setView)
        val ids = LinkedHashMap<String, String>()
        for (name in (backup.collections + backup.books.flatMap { it.collections }).distinct()) ids[name] = collections.collectionNamed(name).id
        stats.mergeDays(backup.days)

        val here = HashMap<String, String>()
        for (b in library.books()) library.fingerprintBook(b)?.let { here[it] = b.id }
        val waiting = ArrayList<SavedBook>()
        val failed = ArrayList<String>()
        var applied = 0
        for (saved in backup.books) {
            val local = saved.copy(collections = saved.collections.mapNotNull { ids[it] })
            val book = here[saved.fp]?.let(library::getBook)
            if (book == null) {
                waiting.add(local)
                continue
            }
            // The converter version of this phone's conversion of the book: the backup's block numbers are only good for that one.
            val converted = if (book.status == BookStatus.READY) book.engine ?: library.loadManifest(book.id)?.v else ENGINE_VERSION
            try {
                restore.applySaved(book.id, book, local, converted, queue::queueMarks)?.let { library.updateBook(book.id, it) }
                applied++
            } catch (_: Exception) {
                // Its marks couldn't be saved to be placed (the phone is full); the others go on.
                failed.add(saved.title.ifEmpty { "Untitled" })
            }
        }
        val title = { w: SavedBook -> w.title.ifEmpty { "Untitled" } }
        if (waiting.isNotEmpty() && !restore.addPending(waiting)) failed.addAll(waiting.map(title))
        library.flush()
        return RestoreResult(applied, waiting.map(title), failed)
    }
}

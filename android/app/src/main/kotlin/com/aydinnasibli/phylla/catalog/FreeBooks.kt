// The free books' state in the app: the catalog (read the first time it's
// needed), covers from the network, and books being downloaded.
package com.aydinnasibli.phylla.catalog

import android.content.Context
import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.util.LruCache
import androidx.compose.runtime.getValue
import androidx.compose.runtime.key
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import com.aydinnasibli.phylla.PhyllaApp
import com.aydinnasibli.phylla.core.library.BookEntry
import com.aydinnasibli.phylla.core.library.BookStatus
import com.aydinnasibli.phylla.core.library.Catalog
import com.aydinnasibli.phylla.core.library.CatalogBook
import com.aydinnasibli.phylla.core.library.IncomingFile
import com.aydinnasibli.phylla.core.library.SharedFileResult
import com.aydinnasibli.phylla.core.library.USER_AGENT
import com.aydinnasibli.phylla.core.library.sharedFileProblem
import com.aydinnasibli.phylla.nav.Nav
import com.aydinnasibli.phylla.nav.Route
import com.aydinnasibli.phylla.ui.Alerts
import java.io.File
import java.io.IOException
import java.net.HttpURLConnection
import java.net.URL
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.cancel
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.launch
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.Semaphore
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.sync.withPermit
import kotlinx.coroutines.withContext

private const val TIMEOUT_MS = 20_000

object FreeBooks {
    private var loaded: Catalog? = null
    private val loading = Mutex()
    private val jobs = HashMap<Int, Job>()

    /** Books on their way, by number: how much has arrived (0–1). */
    var progress by mutableStateOf<Map<Int, Double>>(emptyMap())
        private set

    /** The book tapped, in the sheet over any screen. */
    var picked by mutableStateOf<CatalogBook?>(null)

    suspend fun catalog(context: Context): Catalog = loading.withLock {
        loaded ?: withContext(Dispatchers.IO) { Catalog.read(context.assets.open("catalog/gutenberg.bin")) }.also { loaded = it }
    }

    fun onShelf(books: List<BookEntry>, book: CatalogBook): BookEntry? = books.firstOrNull { it.fileName == book.fileName }

    fun cancel(id: Int) {
        jobs[id]?.cancel()
    }

    /** Download a book and put it on the shelf; `open`: read it at once, unless the person has gone elsewhere meanwhile. */
    fun add(book: CatalogBook, open: Boolean) {
        if (book.id in progress) return
        val app = PhyllaApp.get()
        val from = Nav.top
        progress = progress + (book.id to 0.0)
        jobs[book.id] = app.scope.launch {
            val file = File(app.cacheDir, "free-${book.id}.epub")
            try {
                val res = withContext(Dispatchers.IO) {
                    download(book.epubUrl, file) { p -> withContext(Dispatchers.Main) { progress = progress + (book.id to p) } }
                    app.lib.importSharedFile(IncomingFile.of(file, book.fileName)).also { r ->
                        // Until it's converted (and says its own title) it has the catalog's.
                        if (r is SharedFileResult.Book && !r.duplicate) {
                            app.lib.updateBook(r.book.id) { if (it.status == BookStatus.PROCESSING) it.copy(title = book.title, author = book.author) else it }
                        }
                    }
                }
                if (res is SharedFileResult.Book) {
                    if (open && Nav.top == from) {
                        picked = null
                        Nav.openReader(res.book.id)
                    }
                } else {
                    sharedFileProblem(res)?.let { Alerts.alert(it.title, it.message) }
                }
            } catch (e: CancellationException) {
                throw e
            } catch (_: IOException) {
                Alerts.alert("Couldn’t get this book", "Check the internet connection and try again.")
            } finally {
                progress = progress - book.id
                jobs.remove(book.id)
                file.delete()
            }
        }
    }

    private suspend fun download(url: String, dest: File, onProgress: suspend (Double) -> Unit) {
        val c = URL(url).openConnection() as HttpURLConnection
        try {
            c.connectTimeout = TIMEOUT_MS
            c.readTimeout = TIMEOUT_MS
            c.setRequestProperty("User-Agent", USER_AGENT)
            if (c.responseCode !in 200..299) throw IOException("HTTP ${c.responseCode}")
            val total = c.contentLengthLong
            var written = 0L
            var shown = 0
            c.inputStream.use { input ->
                dest.outputStream().use { out ->
                    val buf = ByteArray(64 * 1024)
                    while (true) {
                        currentCoroutineContext().ensureActive()
                        val n = input.read(buf)
                        if (n < 0) break
                        out.write(buf, 0, n)
                        written += n
                        val pct = if (total > 0) (written * 100 / total).toInt() else 0
                        if (pct != shown) {
                            shown = pct
                            onProgress(pct / 100.0)
                        }
                    }
                }
            }
            if (total > 0 && written != total) throw IOException("Cut short")
        } finally {
            c.disconnect()
        }
    }

    // ---------- covers ----------

    private val covers = object : LruCache<Int, Bitmap>(12 * 1024 * 1024) {
        override fun sizeOf(key: Int, value: Bitmap) = value.byteCount
    }
    private val lanes = Semaphore(4)

    fun cachedCover(id: Int): Bitmap? = covers.get(id)

    /** The book's cover, kept in the cache folder; null when there's none or no connection. */
    suspend fun cover(context: Context, book: CatalogBook): Bitmap? = covers.get(book.id) ?: withContext(Dispatchers.IO) {
        lanes.withPermit {
            val dir = File(context.cacheDir, "free-covers")
            val file = File(dir, "${book.id}.jpg")
            try {
                if (!file.exists()) {
                    dir.mkdirs()
                    val part = File(dir, "${book.id}.part")
                    download(book.coverUrl, part) {}
                    part.renameTo(file)
                }
                BitmapFactory.decodeFile(file.path)?.also { covers.put(book.id, it) }
            } catch (_: IOException) {
                null
            }
        }
    }

    fun browse() = Nav.pushOnce(Route.Catalog)
}

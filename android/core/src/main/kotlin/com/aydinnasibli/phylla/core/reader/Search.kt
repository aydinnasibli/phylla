// Full-text search over a converted book, chunk by chunk in the background.
// Results stream in as they're found, so the first hits in a 100 MB book show
// up immediately while the rest is still being searched.
//
// Capitals, accents and the Turkish dotted and dotless i make no difference
// ("ilik" finds "ILIK" and "ılık"), and offsets in the folded text (engine
// fold()) are offsets in the book's.
package com.aydinnasibli.phylla.core.reader

import com.aydinnasibli.phylla.core.engine.Block
import com.aydinnasibli.phylla.core.engine.blockText
import com.aydinnasibli.phylla.core.engine.collapseSpaces
import com.aydinnasibli.phylla.core.engine.fold
import com.aydinnasibli.phylla.core.engine.jsTrim
import java.text.Normalizer
import java.util.concurrent.Callable
import java.util.concurrent.ExecutorService
import java.util.concurrent.Executors

data class Hit(
    val b: Int,
    /** Offset of the match in the block's text. */
    val o: Int,
    val len: Int,
    val before: String,
    val match: String,
    val after: String,
)

const val MAX_HITS = 1000
private const val CONTEXT = 40

/** All matches of an already-folded query in one block. */
fun findInBlock(block: Block, b: Int, q: String, out: MutableList<Hit>, limit: Int) {
    if (block.r == null) return
    val text = blockText(block)
    val hay = fold(text)
    var i = hay.indexOf(q)
    while (i >= 0 && out.size < limit) {
        val from = maxOf(0, i - CONTEXT)
        val to = minOf(text.length, i + q.length + CONTEXT)
        out.add(
            Hit(
                b = b,
                o = i,
                len = q.length,
                before = (if (from > 0) "…" else "") + collapseSpaces(text.substring(from, i)),
                match = text.substring(i, i + q.length),
                after = collapseSpaces(text.substring(i + q.length, to)) + (if (to < text.length) "…" else ""),
            ),
        )
        i = hay.indexOf(q, i + q.length)
    }
}

data class SearchProgress(
    val hits: List<Hit>,
    /** Fraction of chunks searched. */
    val done: Double,
    val finished: Boolean,
)

/** The query as matched: typed text is composed (NFC), as the book's is, and folded. */
fun searchQuery(query: String): String = fold(Normalizer.normalize(jsTrim(query), Normalizer.Form.NFC))

/**
 * Search the chunks of a book on the caller's thread (a background one),
 * reporting hits as they're found (at most every `everyMs`) and once more,
 * finished, at the end. `chunkJson(i)` is chunk i's file; a missing or
 * damaged chunk is skipped, the rest of the book still searched. Stops
 * without a last report once `cancelled()`.
 */
fun searchChunks(
    chunkCount: Int,
    chunkStart: (Int) -> Int,
    chunkJson: (Int) -> String,
    query: String,
    onUpdate: (SearchProgress) -> Unit,
    cancelled: () -> Boolean = { false },
    now: () -> Long = System::currentTimeMillis,
    everyMs: Long = 150,
) {
    val q = searchQuery(query)
    if (q.length < 2) {
        onUpdate(SearchProgress(emptyList(), 1.0, true))
        return
    }
    val hits = ArrayList<Hit>()
    var lastPublish = 0L
    var i = 0
    while (i < chunkCount && !cancelled() && hits.size < MAX_HITS) {
        // A window of chunks is searched on several cores at once (reading, parsing and folding a chunk
        // cost about the same, so no one step is worth speeding up alone); hits are kept in book order.
        val end = minOf(chunkCount, i + WINDOW)
        val found = searchPool.invokeAll(
            (i until end).map { c ->
                Callable {
                    if (cancelled()) return@Callable emptyList<Hit>()
                    // Every chunk is parsed: matching the raw JSON would miss words split across style
                    // runs, like a bold first letter. A missing or damaged chunk is skipped.
                    val blocks = try {
                        parseChunk(chunkJson(c))
                    } catch (_: Exception) {
                        return@Callable emptyList<Hit>()
                    }
                    val out = ArrayList<Hit>()
                    val first = chunkStart(c)
                    var k = 0
                    while (k < blocks.size && out.size < MAX_HITS) {
                        findInBlock(blocks[k], first + k, q, out, MAX_HITS)
                        k++
                    }
                    out
                }
            },
        )
        if (cancelled()) return
        for (f in found) {
            for (h in f.get()) if (hits.size < MAX_HITS) hits.add(h)
        }
        i = end
        val t = now()
        if (t - lastPublish > everyMs) {
            lastPublish = t
            onUpdate(SearchProgress(hits.toList(), i.toDouble() / chunkCount, false))
        }
    }
    if (!cancelled()) onUpdate(SearchProgress(hits, 1.0, true))
}

private const val WINDOW = 32

private val searchPool: ExecutorService by lazy {
    val n = Runtime.getRuntime().availableProcessors().coerceIn(1, 4)
    Executors.newFixedThreadPool(n) { r -> Thread(r, "phylla-search").apply { isDaemon = true } }
}

/** Search a book's chunk files (see searchChunks). */
fun searchBook(book: BookData, query: String, onUpdate: (SearchProgress) -> Unit, cancelled: () -> Boolean = { false }) =
    searchChunks(book.chunkCount, { book.chunkStart(it) }, { book.chunkFile(it).readText(Charsets.UTF_8) }, query, onUpdate, cancelled)

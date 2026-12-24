// The free books people can add from inside the app: Project Gutenberg's
// catalog, carried in the app (shared/assets/catalog/gutenberg.bin, made by
// shared/catalog/build_catalog.py) and searched on the phone. Only a book
// someone picks, and the covers shown, come from the network.
package com.aydinnasibli.phylla.core.library

import com.aydinnasibli.phylla.core.engine.fold
import java.io.InputStream
import java.text.Normalizer
import java.util.zip.Inflater
import java.util.zip.InflaterInputStream

data class CatalogBook(val id: Int, val title: String, val author: String, val lang: String) {
    /** The book's name on the shelf's side: how a book added from here is known again. */
    val fileName get() = "pg$id.epub"
    val epubUrl get() = "https://www.gutenberg.org/ebooks/$id.epub3.images"
    val coverUrl get() = "https://www.gutenberg.org/cache/epub/$id/pg$id.cover.medium.jpg"
}

data class CatalogShelf(val name: String, val books: List<CatalogBook>)

class Catalog(private val text: String) {
    /** `text` folded, character for character (see fold). */
    private val folded = fold(text)

    /** Where each book's line starts, best known books first; then the end of the text. */
    private val lines: IntArray
    val shelves: List<CatalogShelf>

    val size get() = lines.size - 1

    init {
        val starts = ArrayList<Int>()
        val heads = ArrayList<Pair<String, List<Int>>>()
        var at = 0
        while (at < text.length) {
            val end = text.indexOf('\n', at).let { if (it < 0) text.length else it }
            if (text[at] == '#') {
                val parts = text.substring(at + 1, end).split('\t')
                if (parts.size == 2) heads.add(parts[0] to parts[1].split(',').mapNotNull { it.toIntOrNull() })
            } else if (end > at) {
                starts.add(at)
            }
            at = end + 1
        }
        starts.add(text.length + 1)
        lines = starts.toIntArray()

        // Books on shelves come first in the file, so they're soon found.
        val wanted = heads.flatMap { it.second }.toSet()
        val found = HashMap<Int, CatalogBook>()
        var i = 0
        while (i < lines.size - 1 && found.size < wanted.size) {
            parse(i)?.let { if (it.id in wanted) found[it.id] = it }
            i++
        }
        shelves = heads.map { (name, ids) -> CatalogShelf(name, ids.mapNotNull { found[it] }) }.filter { it.books.isNotEmpty() }
    }

    private fun parse(line: Int): CatalogBook? {
        val f = text.substring(lines[line], lines[line + 1] - 1).split('\t')
        if (f.size != 4) return null
        return CatalogBook(f[0].toIntOrNull() ?: return null, f[1], f[2], f[3])
    }

    private fun lineAt(i: Int): Int = java.util.Arrays.binarySearch(lines, i).let { if (it >= 0) it else -it - 2 }

    /**
     * Books whose title and author hold every word of `query`: titles starting
     * with it first, then the best known; ones holding it as whole words come
     * before ones where it's a part of others ("poe": Poe before "Poems").
     */
    fun search(query: String, limit: Int = 60): List<CatalogBook> {
        val words = fold(Normalizer.normalize(query, Normalizer.Form.NFC)).split(SPACES).filter { it.isNotEmpty() }
        // The longest word is in the fewest books.
        val rare = words.maxByOrNull { it.length } ?: return emptyList()
        val whole = words.joinToString(" ")
        val ranks = List(4) { ArrayList<Int>() }
        var hit = folded.indexOf(rare, lines[0])
        while (hit >= 0 && ranks[0].size < limit) {
            val l = lineAt(hit)
            val line = folded.substring(lines[l], lines[l + 1] - 1)
            // Title and author only, not the number and the language.
            val part = line.substring(line.indexOf('\t') + 1, line.lastIndexOf('\t'))
            if (words.all { it in part }) {
                val starts = part.startsWith(whole)
                val rank = when {
                    starts && !inWord(part, whole.length) -> 0
                    words.all { holdsWord(part, it) } -> 1
                    starts -> 2
                    else -> 3
                }
                if (ranks[rank].size < limit) ranks[rank].add(l)
            }
            hit = if (lines[l + 1] < folded.length) folded.indexOf(rare, lines[l + 1]) else -1
        }
        return ranks.flatten().take(limit).mapNotNull(::parse)
    }

    private fun inWord(text: String, i: Int) = i in text.indices && text[i].isLetterOrDigit()

    private fun holdsWord(text: String, word: String): Boolean {
        var i = text.indexOf(word)
        while (i >= 0) {
            if (!inWord(text, i - 1) && !inWord(text, i + word.length)) return true
            i = text.indexOf(word, i + 1)
        }
        return false
    }

    companion object {
        private val SPACES = Regex("\\s+")

        /** The catalog file (raw deflate). Throws IOException if it can't be read. */
        fun read(packed: InputStream): Catalog =
            InflaterInputStream(packed, Inflater(true)).use { Catalog(String(it.readBytes(), Charsets.UTF_8)) }
    }
}

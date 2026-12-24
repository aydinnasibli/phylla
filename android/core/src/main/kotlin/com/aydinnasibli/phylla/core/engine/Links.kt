// Links inside a book, for the EPUB and FB2 converters: where each element
// id is, and where the links that aren't notes go (Manifest.anchors and
// Manifest.anchorOffsets). Which links are notes each format decides itself.
package com.aydinnasibli.phylla.core.engine

class LinkTargets {
    /** Where each id is (the first time it's seen): its block, and its exact place when it's inside the text (a note's mark). */
    private val block = HashMap<String, Int>()
    private val place = HashMap<String, MarkedPlace>()
    val anchors = LinkedHashMap<String, Int>()
    val anchorOffsets = LinkedHashMap<String, Int>()

    fun has(key: String): Boolean = block.containsKey(key)

    /** The id `key` is in block `b`, at `place` (BookWriter.mark) when that isn't the block's start. Only the first time counts. */
    fun see(key: String, b: Int, place: MarkedPlace?) {
        if (block.containsKey(key)) return
        block[key] = b
        if (place != null) this.place[key] = place
    }

    /** The block the id is in, if it has been seen. */
    fun blockOf(key: String): Int? = place[key]?.b ?: block[key]

    /** Link `key` goes to block `b`: to the id's own place there when it's inside that block's text. */
    fun anchor(key: String, b: Int) {
        val p = place[key]
        anchors[key] = b
        if (p != null && p.b == b && p.o > 0) anchorOffsets[key] = p.o
    }

    /** Link `key` goes to where its id is, if the id is in the book's `total` blocks. */
    fun anchorAtId(key: String, total: Int) {
        val b = blockOf(key)
        if (b != null && b < total) anchor(key, b)
    }
}

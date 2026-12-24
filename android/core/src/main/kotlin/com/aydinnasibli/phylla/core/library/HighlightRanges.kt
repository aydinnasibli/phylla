// Range arithmetic for highlights inside one block. Pure, so it is tested
// without the app.
package com.aydinnasibli.phylla.core.library

import com.aydinnasibli.phylla.core.engine.jsTrim
import com.aydinnasibli.phylla.core.engine.jsTrimStart

interface Ranged<T : Ranged<T>> {
    val id: String
    val b: Int
    val s: Int
    val e: Int
    /** The highlighted text: the block text from s to e. */
    val text: String
    val note: String?

    /** This item with another id, range, text and note, everything else kept. */
    fun withRange(id: String, s: Int, e: Int, text: String, note: String?): T
}

/**
 * Remove [s, e) of block `b` from every highlight. Highlights inside the range
 * disappear; ones overlapping an edge are trimmed (and lose the spaces left at
 * their cut ends); one spanning the whole range is split in two: the right
 * part gets `newId()`, and the note stays with the left one (it would be
 * shown twice otherwise).
 */
fun <T : Ranged<T>> cutRange(list: List<T>, b: Int, s: Int, e: Int, newId: () -> String): List<T> {
    val out = ArrayList<T>()
    for (h in list) {
        if (h.b != b || h.e <= s || e <= h.s) {
            out.add(h)
            continue
        }
        // What's left of a highlight, without the spaces at its ends (none if only spaces).
        fun part(from: Int, to: Int, id: String): T? {
            val t = h.text.substring((from - h.s).coerceIn(0, h.text.length), (to - h.s).coerceIn(0, h.text.length).coerceAtLeast((from - h.s).coerceIn(0, h.text.length)))
            val lead = t.length - jsTrimStart(t).length
            val kept = jsTrim(t)
            return if (kept.isNotEmpty()) h.withRange(id, from + lead, from + lead + kept.length, kept, h.note) else null
        }
        val left = if (h.s < s) part(h.s, s, h.id) else null
        val right = if (e < h.e) part(e, h.e, if (left != null) newId() else h.id) else null
        if (left != null) out.add(left)
        if (right != null) out.add(if (left != null) right.withRange(right.id, right.s, right.e, right.text, null) else right)
    }
    return out
}

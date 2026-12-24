// Friends and reading together: what the server sends, what of the shelf is
// shared, and matching a book read together with the reader's own copy (the
// same file, or another edition found by its title and author; notes on it
// are found by the text they're about). Pure; FriendsApi talks to the server.
package com.aydinnasibli.phylla.core.social

import com.aydinnasibli.phylla.core.engine.Position
import com.aydinnasibli.phylla.core.engine.fold
import com.aydinnasibli.phylla.core.library.Anchor
import com.aydinnasibli.phylla.core.library.BookEntry
import com.aydinnasibli.phylla.core.library.BookStatus
import com.aydinnasibli.phylla.core.library.Conversion
import com.aydinnasibli.phylla.core.library.Highlight
import com.aydinnasibli.phylla.core.library.Located
import com.aydinnasibli.phylla.core.library.Mark
import com.aydinnasibli.phylla.core.library.anchorsOn
import com.aydinnasibli.phylla.core.library.isFinished
import com.aydinnasibli.phylla.core.library.locate
import kotlinx.serialization.Serializable
import kotlin.math.roundToInt

@Serializable
data class Me(val id: String, val name: String, val sharing: Boolean = false)

@Serializable
data class Person(val id: String, val name: String)

/** A book as friends see it. `id`: its id on its owner's phone. */
@Serializable
data class SharedBook(
    val id: String,
    val title: String,
    val author: String = "",
    val fp: String? = null,
    val percent: Double = 0.0,
    val finished: Boolean = false,
    /** Last read, or finished (ms). */
    val at: Long = 0,
)

/** `now`: the book they're reading, if they share their shelf. */
@Serializable
data class Friend(val id: String, val name: String, val since: Long = 0, val now: SharedBook? = null)

@Serializable
data class Member(val id: String, val name: String, val joined: Boolean = false, val percent: Double = 0.0, val at: Long = 0)

/** A book read together. `joined`: this person has said yes. */
@Serializable
data class Reading(
    val id: String,
    val title: String,
    val author: String = "",
    val fp: String? = null,
    val by: String,
    val joined: Boolean = false,
    val created: Long = 0,
    val members: List<Member> = emptyList(),
)

/** Everything the Friends screen shows. `me`: null until a name is picked. */
@Serializable
data class FriendsHome(
    val me: Me? = null,
    val friends: List<Friend> = emptyList(),
    val blocked: List<Person> = emptyList(),
    val readings: List<Reading> = emptyList(),
)

const val NOTE = "note"
const val REACTION = "reaction"
const val HIGHLIGHT = "highlight"

/** Offered on a passage, in this order. */
val REACTIONS = listOf("❤️", "😂", "😮", "😢", "🔥")

/** A note or reaction on a passage, or a friend's highlight (its `body` is the colour). `locked`: further on than read so far; the server sends neither its text nor the passage. */
@Serializable
data class ReadingNote(
    val id: String,
    val by: String,
    val kind: String = NOTE,
    val body: String = "",
    val quote: String = "",
    val before: String = "",
    val after: String = "",
    /** How far into the book the passage ends (0..1). */
    val at: Double = 0.0,
    val made: Long = 0,
    val locked: Boolean = false,
)

@Serializable
data class ReadingDetail(
    val id: String,
    val members: List<Member> = emptyList(),
    val notes: List<ReadingNote> = emptyList(),
    /** The others' highlights. */
    val highlights: List<ReadingNote> = emptyList(),
)

@Serializable
data class FriendShelf(val sharing: Boolean = false, val books: List<SharedBook> = emptyList())

/** A note written and not sent yet. */
@Serializable
data class WaitingNote(val reading: String, val note: ReadingNote)

/** Whether this person's highlights in a reading are shown to the others: ones made `since` (ms). */
@Serializable
data class HighlightShare(
    val on: Boolean = true,
    val since: Long = 0,
    /** What the server has, by highlight (see highlightChanges). */
    val sent: Map<String, String> = emptyMap(),
    /** Turned off, or on again: what the server still has goes first. */
    val clear: Boolean = false,
)

/** What the phone keeps between starts (friends.json), so the screens work offline. */
@Serializable
data class FriendsSaved(
    val home: FriendsHome? = null,
    val details: Map<String, ReadingDetail> = emptyMap(),
    /** The shared books the server has; null: not known, all are sent again. */
    val sent: Map<String, SharedBook>? = null,
    val waiting: List<WaitingNote> = emptyList(),
    /** Own copies picked by hand, by reading. */
    val copies: Map<String, String> = emptyMap(),
    /** The furthest read, by reading. */
    val reached: Map<String, Double> = emptyMap(),
    /** Sharing highlights, by reading joined. */
    val shares: Map<String, HighlightShare> = emptyMap(),
    /** This person knows that friends see their highlights. */
    val highlightsTold: Boolean = false,
)

// ---------- the shelf shared ----------

/** What of the shelf friends see: books started or finished, without those hidden from friends. */
fun sharedShelf(books: List<BookEntry>): List<SharedBook> =
    books.filter { it.unshared != true && it.status != BookStatus.ERROR && ((it.percent ?: 0.0) > 0 || isFinished(it)) }.map { b ->
        val done = isFinished(b)
        // In whole percents: sent again only when that changes.
        val percent = if (done) 1.0 else ((b.percent ?: 0.0).coerceIn(0.0, 1.0) * 100).roundToInt() / 100.0
        SharedBook(b.id, b.title, b.author, b.fp, percent, done, if (done) b.finishedAt ?: b.openedAt else b.openedAt)
    }

data class ShelfChanges(val changed: List<SharedBook>, val gone: List<String>, val whole: Boolean) {
    val none get() = !whole && changed.isEmpty() && gone.isEmpty()
}

fun shelfChanges(sent: Map<String, SharedBook>?, now: List<SharedBook>): ShelfChanges {
    if (sent == null) return ShelfChanges(now, emptyList(), true)
    val ids = now.map { it.id }.toSet()
    return ShelfChanges(now.filter { sent[it.id] != it }, sent.keys.filter { it !in ids }, false)
}

// ---------- the same book ----------

/** A title to compare: letters and digits only, without case, accents or anything in brackets. */
fun titleKey(title: String): String = fold(title.replace(Regex("[(\\[][^)\\]]*[)\\]]"), " ")).filter { it.isLetterOrDigit() }

private fun nameWords(author: String): Set<String> = fold(author).split(Regex("[^\\p{L}\\p{N}]+")).filter { it.length >= 3 }.toSet()

/** The same book in any edition: the same title, and a name in common if both have an author ("Austen, Jane", "Jane Austen"). */
fun sameWork(titleA: String, authorA: String, titleB: String, authorB: String): Boolean {
    val key = titleKey(titleA)
    if (key.isEmpty() || key != titleKey(titleB)) return false
    val a = nameWords(authorA)
    val b = nameWords(authorB)
    return a.isEmpty() || b.isEmpty() || a.any { it in b }
}

/** This phone's copy of a book: the same file if it's here, else another edition. */
fun findCopy(books: List<BookEntry>, title: String, author: String, fp: String?): BookEntry? =
    books.firstOrNull { fp != null && it.fp == fp } ?: books.filter { sameWork(it.title, it.author, title, author) }.maxByOrNull { it.openedAt }

/** The copy a reading is read in: the one picked by hand, or the one found. */
fun copyFor(books: List<BookEntry>, reading: Reading, copies: Map<String, String>): BookEntry? =
    copies[reading.id]?.let { id -> books.firstOrNull { it.id == id } } ?: findCopy(books, reading.title, reading.author, reading.fp)

// ---------- notes on a passage ----------

private const val MAX_QUOTE = 600
private const val MAX_HIGHLIGHT = 2000
private const val AROUND = 48

/** The passage a note is about, to find it again in another copy: its text, and a little of the text around it. */
data class Passage(val quote: String, val before: String, val after: String, val at: Double)

private fun cutText(text: String, most: Int): String =
    if (text.length <= most) text else text.take(most).let { if (it.last().isHighSurrogate()) it.dropLast(1) else it }

/** `text`: the text selected, from `a` to `z`; `textOf`: a block's text; `at`: how far into the book `z` is. */
fun passageOf(text: String, a: Position, z: Position, at: Double, textOf: (Int) -> String): Passage {
    val first = textOf(a.b)
    val last = textOf(z.b)
    val cut = text.length > MAX_QUOTE
    return Passage(
        cutText(text, MAX_QUOTE),
        first.take(a.o.coerceIn(0, first.length)).takeLast(AROUND),
        if (cut) "" else last.drop(z.o.coerceIn(0, last.length)).take(AROUND),
        at.coerceIn(0.0, 1.0),
    )
}

/** Where open notes are in this copy (blocking: reads the book). Ones whose passage isn't in it are left out. */
fun placeNotes(conv: Conversion, notes: List<ReadingNote>): Map<String, Located> =
    locate(conv, notes.filter { !it.locked && it.quote.isNotEmpty() }.associate { it.id to Anchor(at = it.at, text = it.quote, before = it.before, after = it.after) })
        .filterValues { it.found }

/** Whether a note's passage is on the page from `pos` to `end` (where the next page starts). */
fun onPage(at: Located, pos: Position, end: Position?): Boolean {
    val startsBefore = if (end == null) at.b == pos.b else at.b < end.b || (at.b == end.b && at.o < end.o)
    return startsBefore && (at.endB > pos.b || (at.endB == pos.b && at.endO > pos.o))
}

// ---------- highlights shared ----------

/** As many of a person's highlights as the server keeps for one reading: the latest. */
const val MAX_SHARED_HIGHLIGHTS = 1000

/** Every reading joined shares highlights, from when this phone first knows of it: earlier ones were made for oneself. */
fun withShares(s: FriendsSaved, now: Long): FriendsSaved {
    val joined = (s.home?.readings ?: emptyList()).filter { it.joined }.map { it.id }
    return s.copy(shares = joined.associateWith { s.shares[it] ?: HighlightShare(since = now) })
}

data class HighlightChanges(val changed: List<Highlight>, val gone: List<String>, val whole: Boolean) {
    val none get() = !whole && changed.isEmpty() && gone.isEmpty()
}

/** What `HighlightShare.sent` keeps of a highlight: sent again when it changes. */
fun highlightKey(h: Highlight): String = "${h.b}:${h.s}:${h.e}:${h.color.code}"

/** What to tell the server, for a book's highlights as they are now. */
fun highlightChanges(share: HighlightShare, highlights: List<Highlight>): HighlightChanges {
    val now = if (share.on) highlights.filter { it.createdAt >= share.since }.sortedBy { it.createdAt }.takeLast(MAX_SHARED_HIGHLIGHTS) else emptyList()
    if (share.clear) return HighlightChanges(now, emptyList(), true)
    val ids = now.map { it.id }.toSet()
    return HighlightChanges(now.filter { share.sent[it.id] != highlightKey(it) }, share.sent.keys.filter { it !in ids }.sorted(), false)
}

/** A highlight as it's sent: without the note its owner may have added to it. */
@Serializable
data class SharedHighlight(val id: String, val color: String, val quote: String, val before: String, val after: String, val at: Double)

/** `highlights` with the text around them (blocking: reads the book). Ones that can't be read now are left out. */
fun sharedHighlights(conv: Conversion, highlights: List<Highlight>): List<SharedHighlight> {
    val anchors = anchorsOn(conv, highlights.map { Mark(it.id, it.b, it.s, it.e, it.text) })
    return highlights.mapNotNull { h ->
        val a = anchors[h.id] ?: return@mapNotNull null
        val start = a.at ?: return@mapNotNull null
        val quote = cutText(a.text, MAX_HIGHLIGHT)
        if (quote.isBlank()) return@mapNotNull null
        val end = start + (h.e - h.s).toDouble() / maxOf(1, conv.totalChars)
        SharedHighlight(h.id, h.color.code, quote, a.before ?: "", if (quote.length < a.text.length) "" else a.after ?: "", end.coerceIn(0.0, 1.0))
    }
}

// ---------- invitations ----------

private val CODE = Regex("[A-HJ-NP-Z2-9]{10}")

/** "ABCDE-FGHJK". */
fun showCode(code: String): String = if (code.length == 10) "${code.take(5)}-${code.drop(5)}" else code

/** The code in what was typed, pasted or opened: a code, an invitation's link, or its whole message. */
fun inviteCode(text: String): String? {
    val t = text.trim().uppercase()
    val plain = t.filterNot { it == '-' || it.isWhitespace() }
    if (CODE.matches(plain)) return plain
    return Regex("(?:#|PHYLLA://INVITE/)([A-HJ-NP-Z2-9]{10})(?![A-Z0-9])").find(t)?.groupValues?.get(1)
        ?: Regex("(?<![A-Z0-9])([A-HJ-NP-Z2-9]{5})-([A-HJ-NP-Z2-9]{5})(?![A-Z0-9])").find(t)?.let { it.groupValues[1] + it.groupValues[2] }
}

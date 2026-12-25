// Comments and reactions on the highlights shared in a book read together,
// as the phone shows them: the server's with the ones still waiting, and
// which are new. Pure.
package com.aydinnasibli.phylla.core.social

import com.aydinnasibli.phylla.core.library.Highlight
import kotlinx.serialization.Serializable

/** On `owner`'s highlight `ref` (its id on their phone). A reaction's body is its emoji. */
@Serializable
data class Comment(
    val id: String,
    val by: String,
    val owner: String,
    val ref: String,
    val kind: String = NOTE,
    val body: String = "",
    val made: Long = 0,
)

/** A comment written and not sent yet. */
@Serializable
data class WaitingComment(val reading: String, val comment: Comment)

private fun Comment.replaces(c: Comment) = kind == REACTION && c.kind == REACTION && by == c.by && owner == c.owner && ref == c.ref

/** A reading's comments, the oldest first: the server's, and ones not sent yet (a reaction waiting takes the place of the one before). */
fun commentsIn(s: FriendsSaved, reading: String): List<Comment> {
    val sent = s.details[reading]?.comments ?: emptyList()
    val ids = sent.map { it.id }.toSet()
    val waiting = s.commentsWaiting.filter { it.reading == reading && it.comment.id !in ids }.map { it.comment }
    return (sent.filter { c -> waiting.none { it.replaces(c) } } + waiting).sortedBy { it.made }
}

fun List<Comment>.on(owner: String, ref: String): List<Comment> = filter { it.owner == owner && it.ref == ref }

/** A comment added to the ones waiting: one reaction each on a highlight. */
fun withWaiting(s: FriendsSaved, w: WaitingComment): FriendsSaved =
    s.copy(commentsWaiting = s.commentsWaiting.filterNot { it.reading == w.reading && w.comment.replaces(it.comment) } + w)

/** A comment gone, sent or not. */
fun withoutComment(s: FriendsSaved, reading: String, id: String): FriendsSaved = s.copy(
    commentsWaiting = s.commentsWaiting.filter { it.comment.id != id },
    details = s.details[reading]?.let { d -> s.details + (reading to d.copy(comments = d.comments.filter { it.id != id })) } ?: s.details,
)

/** A reading as the server has it now. The first time, what's there already isn't new. */
fun withDetail(s: FriendsSaved, d: ReadingDetail): FriendsSaved {
    val ids = d.comments.map { it.id }.toSet()
    val seen = s.commentsSeen[d.id]?.intersect(ids) ?: ids
    return s.copy(details = s.details + (d.id to d), commentsSeen = s.commentsSeen + (d.id to seen))
}

/** Comments the others wrote that this person hasn't seen. */
fun newComments(s: FriendsSaved, reading: String, me: String?): List<Comment> {
    val seen = s.commentsSeen[reading] ?: return emptyList()
    return s.details[reading]?.comments?.filter { it.by != me && it.id !in seen } ?: emptyList()
}

fun withSeen(s: FriendsSaved, reading: String, ids: Collection<String>): FriendsSaved =
    if (ids.isEmpty()) s else s.copy(commentsSeen = s.commentsSeen + (reading to (s.commentsSeen[reading] ?: emptySet()) + ids))

/** "Mia commented on your highlight". Reactions beside comments go unsaid. */
fun commentNews(new: List<Comment>, me: String?, nameOf: (String) -> String): String {
    val news = new.filter { it.kind != REACTION }.ifEmpty { new }
    val one = news.singleOrNull()
    if (one == null) {
        val by = news.map { it.by }.distinct()
        return "${news.size} new ${if (news[0].kind == REACTION) "reactions" else "comments"}" + if (by.size == 1) " from ${nameOf(by[0])}" else ""
    }
    val whose = if (one.owner == me) "your highlight" else "a highlight"
    return if (one.kind == REACTION) "${nameOf(one.by)} reacted ${one.body} to $whose" else "${nameOf(one.by)} commented on $whose"
}

/** "2 comments ❤️🔥"; empty when there's nothing. */
fun commentCount(comments: List<Comment>): String {
    val notes = comments.count { it.kind != REACTION }
    val said = if (notes == 0) "" else "$notes ${if (notes == 1) "comment" else "comments"}"
    val reactions = comments.filter { it.kind == REACTION }.map { it.body }.distinct().joinToString("")
    return listOf(said, reactions).filter { it.isNotEmpty() }.joinToString(" ")
}

/** Whether the others are shown this highlight of one's own, or will be once it's sent. */
fun isShared(s: FriendsSaved, reading: String, h: Highlight): Boolean {
    val share = s.shares[reading] ?: return false
    return share.on && (s.highlightsTold && h.createdAt >= share.since || h.id in commentedOn(s, reading))
}

/** One's own highlights with comments on them: the others have these, also when this phone signed in only afterwards. */
fun commentedOn(s: FriendsSaved, reading: String): Set<String> {
    val me = s.home?.me?.id ?: return emptySet()
    return s.details[reading]?.comments.orEmpty().filter { it.owner == me }.map { it.ref }.toSet()
}

/** Sharing turned off in a reading: comments on this person's highlights there go with them. */
fun withoutOwnComments(s: FriendsSaved, reading: String, me: String?): FriendsSaved = s.copy(
    commentsWaiting = s.commentsWaiting.filterNot { it.reading == reading && it.comment.owner == me },
    details = s.details[reading]?.let { d -> s.details + (reading to d.copy(comments = d.comments.filter { it.owner != me })) } ?: s.details,
)

private const val MINUTE = 60_000L
private const val HOUR = 60 * MINUTE
private const val DAY = 24 * HOUR

/** "12 min ago"; null from a week on: a date says it better. */
fun agoText(made: Long, now: Long): String? {
    val ms = now - made
    return when {
        ms < MINUTE -> "just now"
        ms < HOUR -> "${ms / MINUTE} min ago"
        ms < DAY -> "${ms / HOUR} h ago"
        ms < 2 * DAY -> "yesterday"
        ms < 7 * DAY -> "${ms / DAY} days ago"
        else -> null
    }
}

package com.aydinnasibli.phylla.core.social

import com.aydinnasibli.phylla.core.library.Highlight
import com.aydinnasibli.phylla.core.library.HighlightColor
import org.junit.jupiter.api.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertTrue

class CommentsTest {
    private fun said(id: String, by: String = "mia", owner: String = "me", ref: String = "h", kind: String = NOTE, body: String = "x", made: Long = 0) =
        Comment(id, by, owner, ref, kind, body, made)

    private fun saved(vararg c: Comment) = FriendsSaved(details = mapOf("r" to ReadingDetail("r", comments = c.toList())), commentsSeen = mapOf("r" to emptySet()))

    @Test
    fun `shows comments waiting after the ones sent, one reaction each`() {
        var s = saved(said("a", made = 2), said("b", by = "me", kind = REACTION, body = "😂", made = 1))
        s = withWaiting(s, WaitingComment("r", said("c", by = "me", kind = REACTION, body = "🔥", made = 3)))
        s = withWaiting(s, WaitingComment("r", said("d", by = "me", kind = REACTION, body = "❤️", made = 4)))
        s = withWaiting(s, WaitingComment("r", said("e", by = "me", made = 5)))
        assertEquals(listOf("a", "d", "e"), commentsIn(s, "r").map { it.id })
        assertEquals(listOf("a", "d", "e"), commentsIn(s, "r").on("me", "h").map { it.id })
        assertEquals(emptyList(), commentsIn(s, "r").on("mia", "h"))
        assertEquals(listOf("d", "e"), commentsIn(withoutComment(s, "r", "a"), "r").map { it.id })
        // Sent meanwhile: not shown twice.
        s = withDetail(s, ReadingDetail("r", comments = listOf(said("e", by = "me", made = 5))))
        assertEquals(listOf("d", "e"), commentsIn(s, "r").map { it.id })
        assertEquals(emptyList(), commentsIn(withoutOwnComments(s, "r", "me"), "r"))
    }

    @Test
    fun `tells what's new, but not what was there the first time`() {
        var s = withDetail(FriendsSaved(), ReadingDetail("r", comments = listOf(said("a"))))
        assertEquals(emptyList(), newComments(s, "r", "me"))
        s = withDetail(s, ReadingDetail("r", comments = listOf(said("a"), said("b"), said("c", by = "me"))))
        assertEquals(listOf("b"), newComments(s, "r", "me").map { it.id })
        s = withSeen(s, "r", listOf("b"))
        assertEquals(emptyList(), newComments(s, "r", "me"))
        s = withDetail(s, ReadingDetail("r"))
        assertEquals(emptySet(), s.commentsSeen["r"])
    }

    @Test
    fun `says what's new and how much there is`() {
        val name = { id: String -> if (id == "mia") "Mia" else "Leo" }
        assertEquals("Mia commented on your highlight", commentNews(listOf(said("a")), "me", name))
        assertEquals("Mia commented on a highlight", commentNews(listOf(said("a", owner = "mia")), "me", name))
        assertEquals("Mia reacted 🔥 to your highlight", commentNews(listOf(said("a", kind = REACTION, body = "🔥")), "me", name))
        assertEquals("2 new comments from Mia", commentNews(listOf(said("a"), said("b")), "me", name))
        assertEquals("Mia commented on your highlight", commentNews(listOf(said("a"), said("b", kind = REACTION, body = "❤️")), "me", name))
        assertEquals("2 new reactions from Mia", commentNews(listOf(said("a", kind = REACTION, body = "🔥"), said("b", kind = REACTION, body = "❤️")), "me", name))
        assertEquals("2 new comments", commentNews(listOf(said("a"), said("b", by = "leo")), "me", name))
        assertEquals("", commentCount(emptyList()))
        assertEquals("1 comment", commentCount(listOf(said("a"))))
        assertEquals("2 comments ❤️🔥", commentCount(listOf(said("a"), said("b"), said("c", kind = REACTION, body = "❤️"), said("d", kind = REACTION, body = "🔥"), said("e", kind = REACTION, body = "🔥"))))
    }

    @Test
    fun `knows which of one's highlights the others see`() {
        val h = Highlight("h", 0, 0, 4, HighlightColor.BLUE, "text", createdAt = 10)
        val s = FriendsSaved(shares = mapOf("r" to HighlightShare(since = 10)), highlightsTold = true)
        assertTrue(isShared(s, "r", h))
        assertFalse(isShared(s, "r", h.copy(createdAt = 9)))
        assertFalse(isShared(s, "other", h))
        assertFalse(isShared(s.copy(highlightsTold = false), "r", h))
        assertFalse(isShared(s.copy(shares = mapOf("r" to HighlightShare(on = false))), "r", h))
    }

    @Test
    fun `keeps highlights with comments shared after signing in again`() {
        val h = Highlight("h", 0, 0, 4, HighlightColor.BLUE, "text", createdAt = 10)
        val plain = h.copy(id = "plain")
        val share = HighlightShare(since = 20)
        val s = saved(said("a"), said("b", by = "me", owner = "mia", ref = "plain")).copy(home = FriendsHome(Me("me", "Leo")), shares = mapOf("r" to share))
        assertEquals(setOf("h"), commentedOn(s, "r"))
        assertTrue(isShared(s, "r", h))
        assertFalse(isShared(s, "r", plain))
        assertEquals(listOf(h), highlightChanges(share, listOf(h, plain), commentedOn(s, "r")).changed)
        assertFalse(isShared(s.copy(shares = mapOf("r" to HighlightShare(on = false, since = 20))), "r", h))
    }

    @Test
    fun `says how long ago`() {
        val h = 3_600_000L
        assertEquals("just now", agoText(1000, 0))
        assertEquals("12 min ago", agoText(0, h / 5))
        assertEquals("3 h ago", agoText(0, 3 * h))
        assertEquals("yesterday", agoText(0, 30 * h))
        assertEquals("4 days ago", agoText(0, 100 * h))
        assertEquals(null, agoText(0, 200 * h))
    }
}

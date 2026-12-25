package com.aydinnasibli.phylla.core.social

import com.aydinnasibli.phylla.core.engine.Block
import com.aydinnasibli.phylla.core.engine.BlockKind
import com.aydinnasibli.phylla.core.engine.ChunkStart
import com.aydinnasibli.phylla.core.engine.Position
import com.aydinnasibli.phylla.core.engine.Run
import com.aydinnasibli.phylla.core.engine.blockLength
import com.aydinnasibli.phylla.core.library.AppJson
import com.aydinnasibli.phylla.core.library.BookEntry
import com.aydinnasibli.phylla.core.library.BookStatus
import com.aydinnasibli.phylla.core.library.Conversion
import com.aydinnasibli.phylla.core.library.Highlight
import com.aydinnasibli.phylla.core.library.HighlightColor
import com.aydinnasibli.phylla.core.library.HttpResponse
import com.aydinnasibli.phylla.core.library.Located
import java.io.IOException
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFailsWith
import kotlin.test.assertFalse
import kotlin.test.assertNull
import kotlin.test.assertTrue

class FriendsTest {
    private fun book(id: String, title: String, author: String = "", percent: Double? = null, fp: String? = null) =
        BookEntry(id = id, title = title, author = author, fileName = "", sourceName = "s", size = 1, addedAt = 1, openedAt = 5, status = BookStatus.READY, progress = 1.0, percent = percent, fp = fp)

    @Test
    fun `shares books started and not hidden`() {
        val shelf = sharedShelf(
            listOf(
                book("a", "Started", percent = 0.123),
                book("b", "New"),
                book("c", "Hidden", percent = 0.5).copy(unshared = true),
                book("d", "Done", percent = 0.4).copy(finished = true, finishedAt = 9),
            ),
        )
        assertEquals(listOf(SharedBook("a", "Started", percent = 0.12, at = 5), SharedBook("d", "Done", percent = 1.0, finished = true, at = 9)), shelf)
    }

    @Test
    fun `sends only what changed`() {
        val a = SharedBook("a", "A", percent = 0.1)
        val b = SharedBook("b", "B")
        assertTrue(shelfChanges(null, listOf(a)).whole)
        assertTrue(shelfChanges(mapOf("a" to a), listOf(a)).none)
        assertEquals(ShelfChanges(listOf(a.copy(percent = 0.2)), listOf("b"), false), shelfChanges(mapOf("a" to a, "b" to b), listOf(a.copy(percent = 0.2))))
    }

    @Test
    fun `finds the same book in another edition`() {
        assertTrue(sameWork("Pride and Prejudice", "Jane Austen", "PRIDE AND PREJUDICE (Penguin Classics)", "Austen, Jane"))
        assertTrue(sameWork("Émile", "", "Emile", "Rousseau"))
        assertFalse(sameWork("Dune", "Frank Herbert", "Dune: Messiah", "Frank Herbert"))
        assertFalse(sameWork("Poems", "Emily Dickinson", "Poems", "Robert Frost"))
        val books = listOf(book("x", "Emma", "Jane Austen"), book("y", "Other", fp = "1:2:3"))
        assertEquals("y", findCopy(books, "Emma", "Jane Austen", "1:2:3")?.id)
        assertEquals("x", findCopy(books, "Emma", "Jane Austen", "9:9:9")?.id)
        val r = Reading("r", "Emma", "Jane Austen", by = "me")
        assertEquals("y", copyFor(books, r, mapOf("r" to "y"))?.id)
        assertEquals("x", copyFor(books, r, mapOf("r" to "removed"))?.id)
    }

    private fun mark(id: String, s: Int, e: Int, made: Long, color: HighlightColor = HighlightColor.YELLOW) = Highlight(id, 1, s, e, color, "own", "private", null, made)

    @Test
    fun `shares highlights from when a reading is joined`() {
        val home = FriendsHome(readings = listOf(Reading("r", "A", by = "x", joined = true), Reading("asked", "B", by = "x")))
        val s = withShares(FriendsSaved(home), 10)
        assertEquals(mapOf("r" to HighlightShare(since = 10)), s.shares)
        assertEquals(10, withShares(s, 20).shares["r"]?.since)
        val old = mark("old", 0, 3, 9)
        val new = mark("new", 4, 8, 11)
        assertEquals(HighlightChanges(listOf(new), emptyList(), false), highlightChanges(s.shares.getValue("r"), listOf(old, new)))
    }

    @Test
    fun `sends highlights changed and taken away`() {
        val a = mark("a", 0, 5, 1)
        val b = mark("b", 6, 9, 2)
        val share = HighlightShare(sent = mapOf("a" to highlightKey(a), "b" to highlightKey(b)))
        assertTrue(highlightChanges(share, listOf(a, b)).none)
        val pink = mark("a", 0, 5, 1, HighlightColor.PINK)
        assertEquals(HighlightChanges(listOf(pink), listOf("b"), false), highlightChanges(share, listOf(pink)))
        assertEquals(HighlightChanges(emptyList(), emptyList(), true), highlightChanges(HighlightShare(on = false, clear = true), listOf(a)))
        assertTrue(highlightChanges(HighlightShare(on = false), listOf(a)).none)
    }

    private fun conversion(paras: List<String>): Conversion {
        val blocks = paras.map { Block(BlockKind.P, r = listOf(Run(it))) }
        return object : Conversion {
            override val chunks = listOf(ChunkStart(0, 0))
            override val totalBlocks = blocks.size
            override val totalChars = blocks.sumOf { blockLength(it) }
            override fun read(chunk: Int) = blocks
        }
    }

    @Test
    fun `a shared highlight is found in another edition, without its note`() {
        val filler = List(30) { "Paragraph number $it of the filler text." }
        val story = "It was a bright cold day in April, and the clocks were striking."
        val h = Highlight("h", 0, 9, 24, HighlightColor.GREEN, "bright cold day", "private", null, 1)
        val sent = sharedHighlights(conversion(listOf(story) + filler), listOf(h)).single()
        assertEquals("bright cold day", sent.quote)
        assertEquals("It was a ", sent.before)
        assertEquals("green", sent.color)
        assertFalse(AppJson.encodeToString(SharedHighlight.serializer(), sent).contains("private"))
        val n = ReadingNote("n", "f", HIGHLIGHT, "green", sent.quote, sent.before, sent.after, sent.at)
        val at = placeNotes(conversion(listOf("Contents", "One", story) + filler), listOf(n)).getValue("n")
        assertEquals(Triple(2, 9, 24), Triple(at.b, at.o, at.endO))
    }

    @Test
    fun `reads what an earlier version kept`() {
        val s = AppJson.decodeFromString(FriendsSaved.serializer(), """{"details":{"r":{"id":"r","members":[],"notes":[]}},"waiting":[],"copies":{},"reached":{}}""")
        assertTrue(s.shares.isEmpty() && !s.highlightsTold && s.details.getValue("r").highlights.isEmpty())
    }

    @Test
    fun `reads a code from what was typed or opened`() {
        assertEquals("ABCDE23456", inviteCode(" abcde-23456 "))
        assertEquals("ABCDE23456", inviteCode("https://x.org/i/#ABCDE23456"))
        assertEquals("ABCDE23456", inviteCode("phylla://invite/ABCDE23456"))
        assertEquals("ABCDE23456", inviteCode("Let’s read together on Phylla. The code is ABCDE-23456."))
        assertNull(inviteCode("Let’s read together"))
        assertEquals("ABCDE-23456", showCode("ABCDE23456"))
    }

    @Test
    fun `knows which notes are on the page`() {
        val at = Located(3, 10, 3, 20, 0, true)
        assertTrue(onPage(at, Position(3, 0), Position(4, 0)))
        assertTrue(onPage(at, Position(3, 15), Position(4, 0)))
        assertFalse(onPage(at, Position(3, 20), Position(4, 0)))
        assertFalse(onPage(at, Position(2, 0), Position(3, 10)))
    }
}

class FriendsApiTest {
    private class Memory(var value: String? = null) : SessionStore {
        override fun read() = value
        override fun write(value: String?) {
            this.value = value
        }
    }

    private val store = Memory()
    private val sent = ArrayList<Pair<String, String>>()
    private val answers = ArrayDeque<HttpResponse>()
    private var clock = 0L
    private fun api() = FriendsApi(ServerConfig("https://s.test", "k"), store, { _, url, _, body ->
        sent += url.removePrefix("https://s.test/") to body
        answers.removeFirstOrNull() ?: throw IOException()
    }, { clock })

    private fun session(n: Int) = HttpResponse(200, """{"access_token":"a$n","refresh_token":"r$n","expires_in":3600}""")

    @Test
    fun `makes an account and renews the session`() {
        val api = api()
        assertFailsWith<FriendsError> { api.createAccount("ana", "me@x.org", "short") }
        assertTrue(sent.isEmpty())
        answers += HttpResponse(204, "")
        answers += HttpResponse(200, """{"id":"u","identities":[{"provider":"email"}]}""")
        api.createAccount("ana", " me@x.org ", "long enough")
        assertEquals("me@x.org", api.waitingFor)
        assertFalse(api.resetting)
        assertFalse("long enough" in store.value!!)
        answers += session(1)
        answers += HttpResponse(422, """{"error_code":"same_password"}""")
        api.enterCode("123 456")
        assertEquals(listOf("rest/v1/rpc/check_username", "auth/v1/signup", "auth/v1/verify", "auth/v1/user"), sent.map { it.first })
        assertTrue("123456" in sent[2].second && "\"type\":\"email\"" in sent[2].second)
        assertTrue(api.signedIn && !api.needsPassword)
        assertNull(api.waitingFor)
        assertEquals("ana", api.username)

        // After an hour, and after a restart.
        clock = 3_600_000
        answers += session(2)
        answers += HttpResponse(200, """{"me":{"id":"u","name":"ana","sharing":true},"friends":[{"id":"f","name":"ben","now":null}]}""")
        val later = api()
        assertEquals("ben", later.home().friends.single().name)
        assertEquals("auth/v1/token?grant_type=refresh_token", sent[4].first)
        assertEquals("ana", later.username)
    }

    @Test
    fun `asks for a password when the one typed is gone`() {
        store.value = """{"email":"me@x.org","username":"ana"}"""
        val api = api()
        answers += session(1)
        api.enterCode("1")
        assertTrue(api.signedIn && api.needsPassword)
    }

    @Test
    fun `says when an email has an account`() {
        answers += HttpResponse(204, "")
        answers += HttpResponse(200, """{"id":"x","identities":[]}""")
        val api = api()
        assertFailsWith<FriendsError> { api.createAccount("ana", "me@x.org", "long enough") }
        assertNull(api.waitingFor)
    }

    @Test
    fun `signs in with a username or an email`() {
        val api = api()
        answers += HttpResponse(200, "null")
        assertEquals("That username, email or password isn’t right.", assertFailsWith<FriendsError> { api.signIn("ana", "wrong") }.message)
        answers += HttpResponse(200, "\"me@x.org\"")
        answers += session(1)
        api.signIn(" Ana ", "right")
        assertEquals("auth/v1/token?grant_type=password", sent.last().first)
        assertTrue("me@x.org" in sent.last().second)
        assertTrue(api.signedIn && !api.needsPassword)

        api.startOver()
        answers += session(1)
        api.signIn("me@x.org", "right")
        assertEquals(4, sent.size)
        assertTrue(api.signedIn)
    }

    @Test
    fun `sends the code again to an account never confirmed`() {
        val api = api()
        answers += HttpResponse(400, """{"error_code":"email_not_confirmed"}""")
        answers += HttpResponse(200, "{}")
        api.signIn("me@x.org", "right pass")
        assertEquals("auth/v1/resend", sent.last().first)
        assertEquals("me@x.org", api.waitingFor)
        assertFalse(api.signedIn)
    }

    @Test
    fun `chooses a new password`() {
        val api = api()
        answers += HttpResponse(200, "{}")
        api.forgotPassword("me@x.org")
        assertTrue(api.resetting)
        answers += session(1)
        api.enterCode("12345678")
        assertTrue("\"type\":\"recovery\"" in sent.last().second)
        assertTrue(api.needsPassword && api().needsPassword)
        answers += HttpResponse(200, "{}")
        answers += HttpResponse(204, "")
        api.choosePassword("long enough")
        assertEquals(listOf("auth/v1/user", "auth/v1/logout?scope=others"), sent.takeLast(2).map { it.first })
        assertTrue(api.signedIn && !api.needsPassword)
    }

    @Test
    fun `signs in with Google`() {
        val api = api()
        answers += HttpResponse(200, """{"access_token":"a","refresh_token":"r","expires_in":3600}""")
        api.enterGoogle("who", "secret")
        assertEquals("auth/v1/token?grant_type=id_token", sent.last().first)
        assertTrue("\"nonce\":\"secret\"" in sent.last().second && "\"provider\":\"google\"" in sent.last().second)
        assertTrue(api.signedIn)
        assertEquals("2bb80d537b1da3e38bd30361aa855686bde0eacd7162fef6a25fe97bf527a25b", nonceHash("secret"))
    }

    @Test
    fun `says what the server said, and forgets a session that ended`() {
        store.value = """{"access":"a","refresh":"r","expiresAt":9999999}"""
        val api = api()
        answers += HttpResponse(400, """{"code":"P0001","message":"Pick a friend."}""")
        assertEquals("Pick a friend.", assertFailsWith<FriendsError> { api.home() }.message)
        assertEquals(FriendsError.Kind.OFFLINE, assertFailsWith<FriendsError> { api.home() }.kind)
        assertTrue(api.signedIn)
        answers += HttpResponse(401, "{}")
        answers += HttpResponse(400, "{}")
        assertEquals(FriendsError.Kind.SIGNED_OUT, assertFailsWith<FriendsError> { api.home() }.kind)
        assertFalse(api.signedIn)
        assertNull(store.value)
    }

    @Test
    fun `reads the others' highlights`() {
        store.value = """{"access":"a","refresh":"r","expiresAt":9999999}"""
        answers += HttpResponse(204, "")
        api().putHighlights("r1", listOf(SharedHighlight("h", "pink", "q", "", "", 0.5)), listOf("g"), false)
        assertEquals("""{"p_reading":"r1","p_highlights":[{"id":"h","color":"pink","quote":"q","before":"","after":"","at":0.5}],"p_gone":["g"],"p_whole":false}""", sent.single().second)
        answers += HttpResponse(200, """{"id":"r1","notes":[],"highlights":[{"id":"h","by":"f","kind":"highlight","body":"pink","quote":"q","at":0.5,"locked":false},{"id":"i","by":"f","kind":"highlight","at":0.9,"locked":true}]}""")
        val d = api().readOn("r1", null, null)
        assertEquals(listOf(HIGHLIGHT, HIGHLIGHT), d.highlights.map { it.kind })
        assertTrue(d.highlights[0].body == "pink" && d.highlights[1].locked)
    }

    @Test
    fun `sends a comment and reads the comments`() {
        store.value = """{"access":"a","refresh":"r","expiresAt":9999999}"""
        answers += HttpResponse(200, """{"id":"r1","highlights":[{"id":"x","ref":"h","by":"f","kind":"highlight","at":0.5}],"comments":[{"id":"c","by":"m","owner":"f","ref":"h","kind":"reaction","body":"🔥","made":5}]}""")
        val c = Comment("c", "m", "f", "h", REACTION, "🔥", 5)
        val d = api().addComment(WaitingComment("r1", c))
        assertEquals("add_comment", sent.single().first.substringAfterLast('/'))
        assertEquals("""{"p_id":"c","p_reading":"r1","p_owner":"f","p_highlight":"h","p_kind":"reaction","p_body":"🔥"}""", sent.single().second)
        assertEquals(listOf(c), d.comments)
        assertEquals("h", d.highlights.single().ref)
    }

    @Test
    fun `sends every argument, also the empty ones`() {
        store.value = """{"access":"a","refresh":"r","expiresAt":9999999}"""
        answers += HttpResponse(200, """{"id":"r1","notes":[{"id":"n","by":"f","at":0.9,"locked":true}]}""")
        val d = api().readOn("r1", null, null)
        assertTrue(d.notes.single().locked)
        assertEquals("""{"p_reading":"r1","p_percent":null,"p_reached":null}""", sent.single().second)
    }
}

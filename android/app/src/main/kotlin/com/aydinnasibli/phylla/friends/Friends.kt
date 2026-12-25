// The friends features' state: who is signed in, friends, books read
// together, and what waits to be sent. Kept in friends.json, so the screens
// work offline. State changes on the main thread; one request at a time, in
// order, so an older answer never replaces a newer one.
package com.aydinnasibli.phylla.friends

import android.content.Context
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import com.aydinnasibli.phylla.PhyllaApp
import com.aydinnasibli.phylla.core.library.AppJson
import com.aydinnasibli.phylla.core.library.BookEntry
import com.aydinnasibli.phylla.core.library.conversionAt
import com.aydinnasibli.phylla.core.library.isFinished
import com.aydinnasibli.phylla.core.library.readJson
import com.aydinnasibli.phylla.core.library.removeJson
import com.aydinnasibli.phylla.core.library.saveJson
import com.aydinnasibli.phylla.core.library.Highlight
import com.aydinnasibli.phylla.core.social.Comment
import com.aydinnasibli.phylla.core.social.FriendShelf
import com.aydinnasibli.phylla.core.social.FriendsApi
import com.aydinnasibli.phylla.core.social.FriendsError
import com.aydinnasibli.phylla.core.social.FriendsHome
import com.aydinnasibli.phylla.core.social.FriendsSaved
import com.aydinnasibli.phylla.core.social.HighlightShare
import com.aydinnasibli.phylla.core.social.NOTE
import com.aydinnasibli.phylla.core.social.REACTION
import com.aydinnasibli.phylla.core.social.Reading
import com.aydinnasibli.phylla.core.social.ReadingDetail
import com.aydinnasibli.phylla.core.social.ReadingNote
import com.aydinnasibli.phylla.core.social.ServerConfig
import com.aydinnasibli.phylla.core.social.SessionStore
import com.aydinnasibli.phylla.core.social.WaitingComment
import com.aydinnasibli.phylla.core.social.commentedOn
import com.aydinnasibli.phylla.core.social.commentsIn
import com.aydinnasibli.phylla.core.social.copyFor
import com.aydinnasibli.phylla.core.social.highlightChanges
import com.aydinnasibli.phylla.core.social.highlightKey
import com.aydinnasibli.phylla.core.social.inviteCode
import com.aydinnasibli.phylla.core.social.isShared
import com.aydinnasibli.phylla.core.social.newComments
import com.aydinnasibli.phylla.core.social.on
import com.aydinnasibli.phylla.core.social.sharedHighlights
import com.aydinnasibli.phylla.core.social.sharedShelf
import com.aydinnasibli.phylla.core.social.shelfChanges
import com.aydinnasibli.phylla.core.social.showCode
import com.aydinnasibli.phylla.core.social.signInSecret
import com.aydinnasibli.phylla.core.social.withDetail
import com.aydinnasibli.phylla.core.social.withSeen
import com.aydinnasibli.phylla.core.social.withShares
import com.aydinnasibli.phylla.core.social.withWaiting
import com.aydinnasibli.phylla.core.social.withoutComment
import com.aydinnasibli.phylla.core.social.withoutOwnComments
import com.aydinnasibli.phylla.nav.Nav
import com.aydinnasibli.phylla.nav.Tab
import com.aydinnasibli.phylla.platform.Share
import com.aydinnasibli.phylla.ui.AlertButton
import com.aydinnasibli.phylla.ui.Alerts
import com.aydinnasibli.phylla.ui.ButtonStyle
import java.util.UUID
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.Job
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext

object Friends {
    /** This build has a server (shared/assets/server.json): without one, nothing of friends shows. */
    var on by mutableStateOf(false)
        private set
    /** Google sign-in is set up on the server. */
    var google by mutableStateOf(false)
        private set
    var signedIn by mutableStateOf(false)
        private set

    /** The address a code was sent to, for a new account or ([resetting]) a forgotten password. */
    var waitingFor by mutableStateOf<String?>(null)
        private set
    var resetting by mutableStateOf(false)
        private set

    /** Signed in, with a password still to choose. */
    var needsPassword by mutableStateOf(false)
        private set
    var saved by mutableStateOf(FriendsSaved())
        private set

    /** Something the person asked for is on its way. */
    var busy by mutableStateOf(false)
        private set

    /** Why the last look at the server failed, until one works. */
    var trouble by mutableStateOf<String?>(null)
        private set

    /** An invitation opened, to answer once signed in. */
    var invite by mutableStateOf<String?>(null)
        private set

    val home: FriendsHome? get() = saved.home
    val meId: String? get() = home?.me?.id

    private lateinit var api: FriendsApi
    private var invitePage = ""
    private var googleClient = ""
    private val app get() = PhyllaApp.get()
    private val file get() = app.lib.storage.file("friends.json")
    private val started = CompletableDeferred<Unit>()
    private val line = Mutex()

    /** Goes up when someone signs out: an answer still on its way is for nobody then. */
    private var person = 0
    private var sending = false
    private val highlightLine = Mutex()
    private val commentLine = Mutex()
    private var highlightsSoon: Job? = null

    @OptIn(ExperimentalCoroutinesApi::class)
    private val disk = Dispatchers.IO.limitedParallelism(1)

    fun start(context: Context) {
        app.scope.launch {
            val prefs = context.getSharedPreferences("friends", Context.MODE_PRIVATE)
            val kept = withContext(disk) {
                val config = runCatching {
                    context.assets.open("server.json").use { AppJson.decodeFromString(ServerConfig.serializer(), String(it.readBytes(), Charsets.UTF_8)) }
                }.getOrDefault(ServerConfig())
                if (!config.on) return@withContext null
                invitePage = config.invitePage
                googleClient = config.googleWeb
                api = FriendsApi(
                    config,
                    object : SessionStore {
                        override fun read() = prefs.getString("session", null)
                        override fun write(value: String?) {
                            prefs.edit().apply { if (value == null) remove("session") else putString("session", value) }.commit()
                        }
                    },
                )
                readJson(file, FriendsSaved.serializer()) ?: FriendsSaved()
            } ?: return@launch
            on = true
            google = googleClient.isNotEmpty()
            look()
            if (signedIn) saved = withShares(kept, System.currentTimeMillis())
            started.complete(Unit)
            app.lib.annotations.subscribe { app.scope.launch { highlightsChanged() } }
        }
    }

    private fun look() {
        signedIn = api.signedIn
        waitingFor = api.waitingFor
        resetting = api.resetting
        needsPassword = api.needsPassword
    }

    private fun change(patch: (FriendsSaved) -> FriendsSaved) {
        val next = patch(saved)
        if (next == saved) return
        saved = next
        app.scope.launch(disk) { saveJson(file, FriendsSaved.serializer(), next) }
    }

    private fun forget() {
        person++
        saved = FriendsSaved()
        trouble = null
        app.scope.launch(disk) { removeJson(file) }
        look()
    }

    /** One request, off the main thread, after the ones before it. */
    private suspend fun <T> ask(work: (FriendsApi) -> T): T {
        started.await()
        val who = person
        val answer = line.withLock {
            if (who != person) throw FriendsError("Sign in first.", FriendsError.Kind.SIGNED_OUT)
            withContext(Dispatchers.IO) { runCatching { work(api) } }
        }
        if (who != person) throw FriendsError("Sign in first.", FriendsError.Kind.SIGNED_OUT)
        answer.onFailure { if (it is FriendsError && it.kind == FriendsError.Kind.SIGNED_OUT) forget() }
        return answer.getOrThrow()
    }

    /** Something the person asked for: they're told if it fails. */
    private fun act(then: () -> Unit = {}, work: suspend () -> Unit) {
        if (busy) return
        busy = true
        app.scope.launch {
            try {
                work()
                busy = false
                then()
            } catch (e: FriendsError) {
                look()
                Alerts.alert(if (e.kind == FriendsError.Kind.OFFLINE) "No connection" else "Friends", e.message)
            } finally {
                busy = false
            }
        }
    }

    /** Something done by the way: it's tried again another time. */
    private fun quietly(work: suspend () -> Unit) {
        app.scope.launch {
            try {
                work()
            } catch (_: FriendsError) {
            }
        }
    }

    private fun take(h: FriendsHome) = change { s ->
        val here = h.readings.map { it.id }.toSet()
        val next = s.copy(
            home = h,
            details = s.details.filterKeys { it in here },
            copies = s.copies.filterKeys { it in here },
            reached = s.reached.filterKeys { it in here },
            waiting = s.waiting.filter { it.reading in here },
            commentsWaiting = s.commentsWaiting.filter { it.reading in here },
            commentsSeen = s.commentsSeen.filterKeys { it in here },
            sent = if (h.me?.sharing == true) s.sent else null,
        )
        withShares(next, System.currentTimeMillis())
    }

    // ---------- signing in ----------

    /** `login`: a username or an email. */
    fun signIn(login: String, password: String) = act {
        ask { it.signIn(login, password) }
        look()
        if (signedIn) entered()
    }

    fun createAccount(username: String, email: String, password: String) = act { ask { it.createAccount(username, email, password) }; look() }

    fun forgotPassword(email: String) = act { ask { it.forgotPassword(email) }; look() }

    fun sendCodeAgain() = act {
        ask { it.sendCodeAgain() }
        Alerts.alert("Code sent", "We sent a new code. The one before no longer works.")
    }

    fun enterCode(code: String) = act { ask { it.enterCode(code) }; entered() }

    fun choosePassword(password: String) = act { ask { it.choosePassword(password) }; look() }

    fun enterWithGoogle(activity: Context) = act {
        val secret = signInSecret()
        askGoogle(activity, googleClient, secret)?.let { token ->
            ask { it.enterGoogle(token, secret) }
            entered()
        }
    }

    private suspend fun entered() {
        look()
        val h = ask { it.home() }
        // The account is new: the username asked for is theirs now, unless someone was faster.
        val name = api.username
        val named = if (h.me == null && name != null) {
            try {
                ask { it.setProfile(name, false) }
            } catch (_: FriendsError) {
                null
            }
        } else {
            null
        }
        take(named ?: h)
        settle()
    }

    fun startOver() {
        app.scope.launch {
            withContext(Dispatchers.IO) { api.startOver() }
            look()
        }
    }

    fun signOut() {
        app.scope.launch {
            withContext(Dispatchers.IO) { api.signOut() }
            forget()
        }
    }

    fun deleteAccount() = act {
        ask { it.deleteAccount() }
        forget()
    }

    fun setProfile(name: String, sharing: Boolean) = act {
        take(ask { it.setProfile(name, sharing) })
        syncShelf()
    }

    // ---------- kept in step ----------

    /** Look at the server again: at opening the app or a friends screen. */
    fun refresh() {
        if (!signedIn) return
        app.scope.launch {
            try {
                take(ask { it.home() })
                trouble = null
                settle()
            } catch (e: FriendsError) {
                trouble = e.message
            }
        }
    }

    /** Send what's waiting. */
    private suspend fun settle() {
        if (home?.me == null) return
        sendNotes()
        syncShelf()
        syncHighlights()
        sendComments()
    }

    /** The shelf changed: a book was read or finished, hidden or shown. */
    fun shelfChanged() = quietly { syncShelf() }

    private suspend fun syncShelf() {
        if (home?.me?.sharing != true) return
        // Not before the library is read: an empty shelf would take every book off the server.
        app.loading.join()
        val now = sharedShelf(app.lib.books())
        val changes = shelfChanges(saved.sent, now)
        if (changes.none) return
        ask { it.putShelf(changes) }
        change { it.copy(sent = now.associateBy { b -> b.id }) }
    }

    // ---------- friends ----------

    fun sendInvite(context: Context) = act {
        val code = ask { it.makeInvite() }
        val how = if (invitePage.isEmpty()) "In Phylla, open Friends and enter this code: ${showCode(code)}" else "$invitePage#$code\n\nOr in Phylla, open Friends and enter this code: ${showCode(code)}"
        Share.text(context, "Let’s read together on Phylla.\n\n$how\n\nIt works once, for 14 days.", "Read together on Phylla")
    }

    /** An invitation's link, or a code typed. */
    fun openInvite(text: String) {
        val code = inviteCode(text)
        if (code == null) {
            Alerts.alert("That isn’t an invitation", "An invitation code has 10 letters and numbers, like ABCDE-23456.")
            return
        }
        invite = code
        app.scope.launch {
            started.await()
            Nav.show(Tab.FRIENDS)
        }
    }

    /** Asked by the Friends screen, once there's a name to be friends under. */
    fun answerInvite() {
        val code = invite ?: return
        if (busy) return
        invite = null
        act {
            val name = ask { it.inviteFrom(code) }
            Alerts.alert(
                "Be friends with $name?",
                "You’ll be able to read books together. If you share your shelf, $name will see it.",
                listOf(AlertButton("Not now", ButtonStyle.CANCEL), AlertButton("Be friends") { act { take(ask { it.acceptInvite(code) }) } }),
            )
        }
    }

    suspend fun shelfOf(friend: String): FriendShelf = ask { it.friendShelf(friend) }

    fun remove(friend: String, block: Boolean, then: () -> Unit = {}) = act(then) { take(ask { it.removeFriend(friend, block) }) }

    fun unblock(user: String) = act { take(ask { it.unblock(user) }) }

    fun report(user: String, note: String?, reason: String) = act({ Alerts.alert("Report sent", "Thank you. We’ll look at it.") }) { ask { it.report(user, note, reason) } }

    // ---------- reading together ----------

    fun startReading(title: String, author: String, fp: String?, friends: List<String>, then: (String) -> Unit) {
        var id = ""
        act({ then(id) }) {
            val (made, h) = ask { it.startReading(title, author, fp, friends) }
            id = made
            take(h)
        }
    }

    fun inviteToReading(reading: String, friends: List<String>, then: () -> Unit) = act(then) { take(ask { it.inviteToReading(reading, friends) }) }

    fun answerReading(reading: String, join: Boolean, then: () -> Unit = {}) = act(then) { take(ask { it.answerReading(reading, join) }) }

    fun reading(id: String): Reading? = home?.readings?.firstOrNull { it.id == id }

    fun copyOf(r: Reading, books: List<BookEntry>): BookEntry? = copyFor(books, r, saved.copies)

    fun pickCopy(reading: String, book: String) = change { it.copy(copies = it.copies + (reading to book)) }

    /** The readings joined that this book is read in. */
    fun readingsOf(book: String): List<Reading> {
        val joined = home?.readings?.filter { it.joined } ?: return emptyList()
        if (joined.isEmpty()) return emptyList()
        val books = app.lib.books()
        return joined.filter { copyFor(books, it, saved.copies)?.id == book }
    }

    /** A reading's notes: the server's, and ones not sent yet. */
    fun notesOf(reading: String): List<ReadingNote> {
        val sent = saved.details[reading]?.notes ?: emptyList()
        val ids = sent.map { it.id }.toSet()
        return (sent + saved.waiting.filter { it.reading == reading && it.note.id !in ids }.map { it.note }).sortedBy { it.at }
    }

    /** Its notes, and the others' highlights. */
    fun passagesOf(reading: String): List<ReadingNote> = (notesOf(reading) + (saved.details[reading]?.highlights ?: emptyList())).sortedBy { it.at }

    fun reachedIn(reading: String): Double = saved.reached[reading] ?: 0.0

    fun nameOf(user: String): String = when {
        user == meId -> "You"
        else -> home?.friends?.firstOrNull { it.id == user }?.name ?: home?.readings?.firstNotNullOfOrNull { r -> r.members.firstOrNull { it.id == user }?.name } ?: "Someone"
    }

    /** This phone's reader is here in the book. */
    fun readOn(book: String, percent: Double, reached: Double) {
        for (r in readingsOf(book)) {
            val far = maxOf(reachedIn(r.id), percent, reached)
            change { it.copy(reached = it.reached + (r.id to far)) }
            quietly {
                heard(ask { it.readOn(r.id, percent, far) })
                // The server answers again: what was made while it didn't goes now.
                sendNotes()
                syncHighlights()
                sendComments()
            }
        }
    }

    /** A book was closed, its place saved. */
    fun closed(book: String) {
        if (!signedIn) return
        val e = app.lib.getBook(book) ?: return
        val percent = if (isFinished(e)) 1.0 else e.percent ?: 0.0
        readOn(book, percent, percent)
        shelfChanged()
        quietly { syncHighlights() }
    }

    /** Look at a reading again without moving on in it. */
    fun lookAt(reading: String) = quietly { heard(ask { it.readOn(reading, null, null) }) }

    private fun heard(d: ReadingDetail) = change { s ->
        // Left meanwhile.
        if (s.home?.readings?.none { it.id == d.id } != false) return@change s
        withDetail(s, d).copy(
            home = s.home?.copy(readings = s.home!!.readings.map { if (it.id == d.id) it.copy(members = d.members) else it }),
        )
    }

    /** Notes an earlier version left waiting. */
    private suspend fun sendNotes() {
        // One at a time; a note added meanwhile is taken along.
        if (sending) return
        sending = true
        try {
            val tried = mutableSetOf<String>()
            while (true) {
                val w = saved.waiting.firstOrNull { it.note.id !in tried } ?: return
                tried += w.note.id
                try {
                    val d = ask { it.addNote(w) }
                    heard(d)
                    change { s -> s.copy(waiting = s.waiting.filter { it.note.id != w.note.id }) }
                } catch (e: FriendsError) {
                    when (e.kind) {
                        FriendsError.Kind.REFUSED -> {
                            change { s -> s.copy(waiting = s.waiting.filter { it.note.id != w.note.id }) }
                            Alerts.alert(if (w.note.kind == NOTE) "Your note wasn’t sent" else "Your reaction wasn’t sent", e.message)
                        }
                        FriendsError.Kind.TROUBLE -> {}
                        else -> return
                    }
                }
            }
        } finally {
            sending = false
        }
    }

    // ---------- highlights shared ----------

    fun sharesHighlights(reading: String): Boolean = saved.shares[reading]?.on == true

    /** Turned on: ones made from now on. Turned off: the others no longer see any. */
    fun shareHighlights(reading: String, on: Boolean) {
        change { s ->
            val next = s.copy(shares = s.shares + (reading to HighlightShare(on, System.currentTimeMillis(), clear = true)), highlightsTold = true)
            withoutOwnComments(next, reading, meId)
        }
        quietly { syncHighlights() }
    }

    /** A highlight was made, changed or taken away, somewhere. */
    private fun highlightsChanged() {
        if (!signedIn || saved.shares.isEmpty()) return
        highlightsSoon?.cancel()
        highlightsSoon = app.scope.launch {
            // Several come one after another.
            delay(if (saved.highlightsTold) 2000 else 300)
            quietly {
                if (!saved.highlightsTold) askToShare()
                syncHighlights()
            }
        }
    }

    /** The first highlight others would see: nothing is sent before the person knows. */
    private fun askToShare() {
        val books = app.lib.books()
        val r = home?.readings?.firstOrNull { r ->
            val copy = copyOf(r, books)
            val share = saved.shares[r.id]
            copy != null && share != null && highlightChanges(share, app.lib.annotations.get(copy.id).highlights).changed.isNotEmpty()
        } ?: return
        Alerts.alert(
            "Share your highlights?",
            "You’re reading this book with ${withWhom(r)}. Highlights you make in it show up for them once they get that far, and you can all comment on them. Notes only for you stay private. You can turn this off on the book’s page in Friends.",
            listOf(
                AlertButton("Don’t share", ButtonStyle.CANCEL) { shareHighlights(r.id, false) },
                AlertButton("Share") {
                    change { it.copy(highlightsTold = true) }
                    quietly { syncHighlights() }
                },
            ),
        )
    }

    /** The server's copy of this person's highlights, brought in step. */
    private suspend fun syncHighlights() = highlightLine.withLock {
        app.loading.join()
        for (id in saved.shares.keys.toList()) {
            val r = reading(id) ?: continue
            val share = saved.shares[id] ?: continue
            if (share.on && !saved.highlightsTold) continue
            val copy = copyOf(r, app.lib.books())
            // No copy here now: what was shared stays.
            if (copy == null && !share.clear) continue
            val changes = highlightChanges(share, copy?.let { app.lib.annotations.get(it.id).highlights } ?: emptyList(), commentedOn(saved, id))
            if (changes.none) continue
            val going = if (copy == null || changes.changed.isEmpty()) {
                emptyList()
            } else {
                withContext(Dispatchers.IO) {
                    val m = app.lib.library.loadManifest(copy.id)
                    if (m == null) null else runCatching { sharedHighlights(conversionAt(app.lib.storage.bookDir(copy.id), m), changes.changed) }.getOrNull()
                } ?: continue
            }
            if (going.isEmpty() && changes.gone.isEmpty() && !changes.whole) continue
            try {
                ask { it.putHighlights(id, going, changes.gone, changes.whole) }
            } catch (e: FriendsError) {
                // Refused for this one book (left meanwhile): the others still go.
                if (e.kind == FriendsError.Kind.REFUSED) continue
                throw e
            }
            val ids = going.map { it.id }.toSet()
            val now = changes.changed.filter { it.id in ids }.associate { it.id to highlightKey(it) }
            change { s ->
                val latest = s.shares[id]
                // Turned off or on meanwhile: that comes next.
                if (latest?.since != share.since || latest.on != share.on) return@change s
                s.copy(shares = s.shares + (id to latest.copy(sent = if (changes.whole) now else latest.sent - changes.gone.toSet() + now, clear = false)))
            }
        }
    }

    fun deleteNote(reading: String, id: String) {
        if (saved.waiting.any { it.note.id == id }) {
            change { s -> s.copy(waiting = s.waiting.filter { it.note.id != id }) }
            // It may be on its way already.
            quietly { ask { it.deleteNote(id) } }
            return
        }
        act {
            ask { it.deleteNote(id) }
            change { s ->
                val d = s.details[reading] ?: return@change s
                s.copy(details = s.details + (reading to d.copy(notes = d.notes.filter { it.id != id })))
            }
        }
    }

    // ---------- comments on highlights ----------

    fun commentsIn(reading: String): List<Comment> = commentsIn(saved, reading)

    fun commentsOn(reading: String, owner: String, ref: String): List<Comment> = commentsIn(saved, reading).on(owner, ref)

    /** The readings whose people see this highlight of one's own. */
    fun sharedIn(book: String, h: Highlight): List<Reading> = readingsOf(book).filter { isShared(saved, it.id, h) }

    /** What friends and this person said on one's own highlights, by highlight, wherever they're shared. */
    fun commentsOnMine(): Map<String, List<Comment>> {
        val me = meId ?: return emptyMap()
        return saved.shares.keys.flatMap { commentsIn(saved, it) }.filter { it.owner == me }.groupBy { it.ref }
    }

    fun commentsOnMine(ref: String): List<Comment> = commentsOnMine()[ref] ?: emptyList()

    fun newIn(reading: String): List<Comment> = newComments(saved, reading, meId)

    fun seen(reading: String, comments: List<Comment>) = change { withSeen(it, reading, comments.map { c -> c.id }) }

    fun addComment(reading: String, owner: String, ref: String, body: String, kind: String = NOTE) {
        val me = meId ?: return
        val c = Comment(UUID.randomUUID().toString(), me, owner, ref, kind, body.trim(), System.currentTimeMillis())
        change { withWaiting(it, WaitingComment(reading, c)) }
        quietly {
            // The highlight goes first: a comment is on one the server has.
            if (owner == me) syncHighlights()
            sendComments()
        }
    }

    /** One reaction each: another takes its place, the same again takes it back. */
    fun react(reading: String, owner: String, ref: String, emoji: String) {
        val had = commentsOn(reading, owner, ref).firstOrNull { it.by == meId && it.kind == REACTION }
        if (had?.body == emoji) deleteComment(reading, had.id) else addComment(reading, owner, ref, emoji, REACTION)
    }

    fun deleteComment(reading: String, id: String) {
        val unsent = saved.commentsWaiting.any { it.comment.id == id }
        val gone = { change { withoutComment(it, reading, id) } }
        if (!unsent) {
            act {
                ask { it.deleteComment(id) }
                gone()
            }
            return
        }
        gone()
        // It may be on its way already.
        quietly {
            ask { it.deleteComment(id) }
            gone()
        }
    }

    private suspend fun sendComments() = commentLine.withLock {
        val tried = mutableSetOf<String>()
        while (true) {
            val w = saved.commentsWaiting.firstOrNull { it.comment.id !in tried } ?: return@withLock
            tried += w.comment.id
            val drop = { change { s -> s.copy(commentsWaiting = s.commentsWaiting.filter { it.comment.id != w.comment.id }) } }
            if (w.comment.owner == meId && w.comment.ref !in (saved.shares[w.reading]?.sent ?: emptyMap())) {
                // Deleted meanwhile; else it's still to be sent.
                val copy = reading(w.reading)?.let { copyOf(it, app.lib.books()) }
                if (copy != null && app.lib.annotations.get(copy.id).highlights.none { it.id == w.comment.ref }) drop()
                continue
            }
            try {
                heard(ask { it.addComment(w) })
                drop()
            } catch (e: FriendsError) {
                when (e.kind) {
                    FriendsError.Kind.REFUSED -> {
                        drop()
                        Alerts.alert(if (w.comment.kind == REACTION) "Your reaction wasn’t sent" else "Your comment wasn’t sent", e.message)
                    }
                    FriendsError.Kind.TROUBLE -> {}
                    else -> return@withLock
                }
            }
        }
    }
}

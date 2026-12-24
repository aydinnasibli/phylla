// A friend's shelf, a book read together, and picking who to read with.
package com.aydinnasibli.phylla.friends

import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.RowScope
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.asPaddingValues
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.navigationBars
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.LazyListScope
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.key
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.drawBehind
import androidx.compose.ui.draw.rotate
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.PathEffect
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.semantics.heading
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextDecoration
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.aydinnasibli.phylla.PhyllaApp
import com.aydinnasibli.phylla.cards.LineButton
import com.aydinnasibli.phylla.cards.WideButton
import com.aydinnasibli.phylla.core.library.BookEntry
import com.aydinnasibli.phylla.core.library.isFinished
import com.aydinnasibli.phylla.core.library.stableHash
import com.aydinnasibli.phylla.core.social.Friend
import com.aydinnasibli.phylla.core.social.FriendShelf
import com.aydinnasibli.phylla.core.social.FriendsError
import com.aydinnasibli.phylla.core.social.HIGHLIGHT
import com.aydinnasibli.phylla.core.social.Member
import com.aydinnasibli.phylla.core.social.Person
import com.aydinnasibli.phylla.core.social.REACTION
import com.aydinnasibli.phylla.core.social.Reading
import com.aydinnasibli.phylla.core.social.ReadingNote
import com.aydinnasibli.phylla.core.social.SharedBook
import com.aydinnasibli.phylla.core.social.findCopy
import com.aydinnasibli.phylla.library.inBackground
import com.aydinnasibli.phylla.looking.SmallHeading
import com.aydinnasibli.phylla.nav.Nav
import com.aydinnasibli.phylla.nav.Route
import com.aydinnasibli.phylla.nav.Tab
import com.aydinnasibli.phylla.ui.Action
import com.aydinnasibli.phylla.ui.AlertButton
import com.aydinnasibli.phylla.ui.Alerts
import com.aydinnasibli.phylla.ui.AppColors
import com.aydinnasibli.phylla.ui.ButtonStyle
import com.aydinnasibli.phylla.ui.Dialogs
import com.aydinnasibli.phylla.ui.Feedback
import com.aydinnasibli.phylla.ui.HeaderButton
import com.aydinnasibli.phylla.ui.Icon
import com.aydinnasibli.phylla.ui.QuoteFont
import com.aydinnasibli.phylla.ui.STICKY
import com.aydinnasibli.phylla.ui.STICKY_INK
import com.aydinnasibli.phylla.ui.ScreenBar
import com.aydinnasibli.phylla.ui.Tap
import com.aydinnasibli.phylla.ui.WALL
import com.aydinnasibli.phylla.ui.appColors
import com.aydinnasibli.phylla.ui.columnPadding
import com.aydinnasibli.phylla.ui.rememberStore
import com.aydinnasibli.phylla.ui.tap
import kotlin.math.max
import kotlin.math.min

@Composable
private fun Page(title: String, right: @Composable RowScope.() -> Unit = {}, foot: (@Composable () -> Unit)? = null, list: LazyListScope.() -> Unit) {
    val c = appColors()
    val column = columnPadding(WALL)
    val bottom = WindowInsets.navigationBars.asPaddingValues().calculateBottomPadding()
    Column(Modifier.fillMaxSize().background(c.bg)) {
        ScreenBar(title, right)
        LazyColumn(Modifier.weight(1f).fillMaxWidth(), contentPadding = PaddingValues(start = column.left, end = column.right, top = 12.dp, bottom = if (foot == null) bottom + 48.dp else 24.dp), content = list)
        if (foot != null) Box(Modifier.padding(start = column.left, end = column.right, top = 10.dp, bottom = bottom + 10.dp)) { foot() }
    }
}

private fun LazyListScope.middle(content: @Composable () -> Unit) = item {
    Box(Modifier.fillMaxWidth().heightIn(min = 260.dp).padding(20.dp), contentAlignment = Alignment.Center) { content() }
}

@Composable
private fun Quiet(text: String, c: AppColors) = Text(text, color = c.secondary, fontSize = 17.sp, lineHeight = 23.sp, textAlign = TextAlign.Center)

// ---------- a friend ----------

@Composable
fun FriendScreen(id: String) {
    val c = appColors()
    val lib = PhyllaApp.get().lib
    val books = rememberStore(lib.library) { lib.books() }
    val friend = Friends.home?.friends?.firstOrNull { it.id == id }
    var shelf by remember(id) { mutableStateOf<FriendShelf?>(null) }
    var failed by remember(id) { mutableStateOf<String?>(null) }
    LaunchedEffect(id) {
        try {
            shelf = Friends.shelfOf(id)
        } catch (e: FriendsError) {
            failed = e.message
        }
    }
    val name = friend?.name ?: "Friend"
    Page(name, { if (friend != null) HeaderButton("ellipsis-horizontal", c.text, "More", { personMenu(id, name) { if (Nav.top == Route.Friend(id)) Nav.back() } }) }) {
        val s = shelf
        val problem = failed
        when {
            friend == null -> middle { Quiet("You’re no longer friends on Phylla.", c) }
            problem != null -> middle { Quiet(problem, c) }
            s == null -> middle { CircularProgressIndicator(color = c.secondary) }
            !s.sharing -> middle { Quiet("$name doesn’t share a shelf. You can still read a book together: pick one in your library.", c) }
            s.books.isEmpty() -> middle { Quiet("Nothing on $name’s shelf yet.", c) }
            else -> {
                val (done, now) = s.books.partition { it.finished }
                if (now.isNotEmpty()) {
                    item { SmallHeading("Reading", c) }
                    items(now, key = { "n${it.id}" }) { SharedRow(it, findCopy(books, it.title, it.author, it.fp), id, name, c) }
                }
                if (done.isNotEmpty()) {
                    item { SmallHeading("Finished", c) }
                    items(done, key = { "d${it.id}" }) { SharedRow(it, findCopy(books, it.title, it.author, it.fp), id, name, c) }
                }
            }
        }
    }
}

@Composable
private fun SharedRow(b: SharedBook, mine: BookEntry?, friend: String, name: String, c: AppColors) {
    val menu = {
        Dialogs.showActions(
            b.title,
            listOfNotNull(
                mine?.let { Action("Open my copy", "book-outline") { Nav.openReader(it.id) } },
                Action("Read together with $name", "people-outline") {
                    Friends.startReading(b.title, b.author, b.fp, listOf(friend)) { Nav.push(Route.Together(it)) }
                },
            ),
        )
    }
    Card(c, Modifier.padding(bottom = 8.dp)) {
        CardRow(menu) {
            SharedCover(b, mine, 40.dp)
            Column(Modifier.weight(1f)) {
                Text(b.title, color = c.text, fontSize = 18.sp, fontWeight = FontWeight.SemiBold, maxLines = 2, overflow = TextOverflow.Ellipsis)
                val under = listOfNotNull(if (b.finished) null else percentText(b.percent), if (mine != null) "In your library" else null, b.author.ifEmpty { null })
                Text(under.joinToString(", "), color = c.secondary, fontSize = 16.sp, maxLines = 1, overflow = TextOverflow.Ellipsis)
            }
        }
    }
}

// ---------- a book read together ----------

@Composable
fun TogetherScreen(id: String) {
    val c = appColors()
    val lib = PhyllaApp.get().lib
    val books = rememberStore(lib.library) { lib.books() }
    val r = Friends.reading(id)
    val joined = r?.joined == true
    LaunchedEffect(id, joined) { if (joined) Friends.lookAt(id) }
    val copy = r?.let { Friends.copyOf(it, books) }
    val foot: (@Composable () -> Unit)? = if (joined && copy != null) {
        { WideButton(if ((copy.percent ?: 0.0) > 0 && !isFinished(copy)) "Continue" else "Open book", c) { Nav.openReader(copy.id) } }
    } else {
        null
    }
    Page("", { if (r != null && joined) HeaderButton("ellipsis-horizontal", c.text, "More", { togetherMenu(r, books) }) }, foot) {
        if (r == null) {
            middle { Quiet("This is no longer being read together.", c) }
            return@Page
        }
        item {
            Row(Modifier.padding(bottom = 24.dp), verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(18.dp)) {
                ReadingCover(r, copy, 76.dp)
                Column(verticalArrangement = Arrangement.spacedBy(5.dp)) {
                    Text(r.title, color = c.text, fontSize = 26.sp, lineHeight = 31.sp, fontWeight = FontWeight.Bold, modifier = Modifier.semantics { heading() })
                    val who = when {
                        !joined -> r.author
                        r.members.size < 2 -> "You"
                        r.members.size == 2 -> "You and ${withWhom(r)}"
                        else -> "You, ${withWhom(r)}"
                    }
                    if (who.isNotEmpty()) Text(who, color = c.secondary, fontSize = 17.sp)
                }
            }
            if (!joined) {
                Text(
                    "${Friends.nameOf(r.by)} wants to read this with you. If you join, everyone here sees how far you are in this book, your highlights in it, and the notes you leave for them.",
                    color = c.text, fontSize = 18.sp, lineHeight = 25.sp,
                )
                WideButton("Join", c, Modifier.padding(top = 20.dp)) { Friends.answerReading(id, true) }
                LineButton("No thanks", c, Modifier.padding(top = 4.dp)) { Friends.answerReading(id, false) { if (Nav.top == Route.Together(id)) Nav.back() } }
                SmallHeading("Readers", c)
            } else if (copy == null) {
                Column(Modifier.padding(bottom = 24.dp).fillMaxWidth().background(c.card, RoundedCornerShape(20.dp)).padding(18.dp)) {
                    Text(
                        "You don’t have this book yet. Add it to your library, or ask ${withWhom(r)} to send you the file. Another edition works too.",
                        color = c.text, fontSize = 17.sp, lineHeight = 23.sp,
                    )
                    if (books.isNotEmpty()) {
                        Tap({ pickCopy(r, books) }, Modifier.heightIn(min = 44.dp)) { Text("It’s in my library under another name", color = c.text, fontSize = 17.sp, fontWeight = FontWeight.SemiBold, textDecoration = TextDecoration.Underline) }
                    }
                }
            }
            if (joined) {
                val shares = Friends.sharesHighlights(id)
                Card(c, Modifier.padding(bottom = 28.dp)) {
                    SwitchRow(
                        "Share my highlights",
                        if (shares) "The others see highlights you make in this book once they get that far. Notes you add to them stay private." else "Turn this on and the others see the highlights you make from then on.",
                        shares, c,
                    ) { Friends.shareHighlights(id, it) }
                }
            }
            TheLine(r, c)
            if (joined && Friends.notesOf(id).isEmpty()) {
                Text(
                    "Select some text while reading and tap Share to leave a note or a reaction for the others.",
                    color = c.secondary, fontSize = 17.sp, lineHeight = 23.sp, modifier = Modifier.padding(top = 20.dp),
                )
            }
        }
    }
}

/** What's on the line down a book read together. */
private sealed interface Stop {
    data class Person(val m: Member) : Stop
    data class Left(val n: ReadingNote) : Stop

    /** Notes and highlights still ahead, next to each other. */
    data class Locked(val notes: List<ReadingNote>) : Stop
}

private fun stopsOf(r: Reading): List<Stop> {
    val people = r.members.filter { it.joined || !r.joined }.map { Triple(it.percent, 0, Stop.Person(it) as Stop) }
    val notes = (if (r.joined) Friends.passagesOf(r.id) else emptyList()).map { Triple(it.at, 1, if (it.locked) Stop.Locked(listOf(it)) else Stop.Left(it)) }
    val out = ArrayList<Stop>()
    for ((_, _, s) in (people + notes).sortedWith(compareBy({ it.first }, { it.second }))) {
        val last = out.lastOrNull()
        if (s is Stop.Locked && last is Stop.Locked) out[out.size - 1] = Stop.Locked(last.notes + s.notes) else out.add(s)
    }
    return if (r.joined) out + r.members.filter { !it.joined }.map { Stop.Person(it) } else out
}

/** The book as a line down the page: everyone where they are, and the notes where they were left. */
@Composable
private fun TheLine(r: Reading, c: AppColors) {
    Column(
        Modifier.fillMaxWidth().drawBehind {
            val pad = 18.dp.toPx()
            if (size.height > 2 * pad) drawRect(c.board, Offset(14.dp.toPx(), pad), Size(12.dp.toPx(), size.height - 2 * pad))
        },
        verticalArrangement = Arrangement.spacedBy(18.dp),
    ) {
        for (s in stopsOf(r)) {
            when (s) {
                is Stop.Person -> PersonStop(s.m, c)
                is Stop.Left -> if (s.n.kind == HIGHLIGHT) HighlightStop(r.id, s.n, c) else Sticky(r.id, s.n)
                is Stop.Locked -> LockedStop(s, c)
            }
        }
    }
}

@Composable
private fun PersonStop(m: Member, c: AppColors) {
    val me = m.id == Friends.meId
    Row(
        (if (me) Modifier else Modifier.tap({ personMenu(m.id, m.name) }, Feedback.CARD)).fillMaxWidth().heightIn(min = 44.dp).semantics(mergeDescendants = true) {},
        verticalAlignment = Alignment.CenterVertically,
    ) {
        // A gap in the line around each face.
        Box(Modifier.size(40.dp).drawBehind { drawCircle(c.bg, size.width / 2 + 4.dp.toPx()) }) { Initial(m.id, m.name) }
        Text(if (me) "You" else m.name, color = c.text, fontSize = 20.sp, fontWeight = FontWeight.Bold, maxLines = 1, overflow = TextOverflow.Ellipsis, modifier = Modifier.weight(1f).padding(start = 18.dp, end = 8.dp))
        Text(if (!m.joined) "Invited" else if (m.percent >= 1) "Finished" else percentText(m.percent), color = c.secondary, fontSize = 17.sp)
    }
}

@Composable
private fun Sticky(reading: String, n: ReadingNote) {
    Row(
        Modifier.padding(start = 64.dp).widthIn(max = 420.dp).fillMaxWidth().rotate(if (stableHash(n.id) % 2 == 0L) -1.2f else 1f).background(STICKY),
        verticalAlignment = Alignment.Top,
    ) {
        Column(Modifier.weight(1f).padding(start = 16.dp, top = 14.dp, bottom = 14.dp).semantics(mergeDescendants = true) {}, verticalArrangement = Arrangement.spacedBy(6.dp)) {
            Text(n.body, color = STICKY_INK, fontSize = if (n.kind == REACTION) 26.sp else 19.sp, fontWeight = FontWeight.SemiBold)
            if (n.quote.isNotEmpty()) Text("“${n.quote}”", color = STICKY_INK, fontFamily = QuoteFont, fontSize = 15.sp, lineHeight = 22.sp, maxLines = 3, overflow = TextOverflow.Ellipsis)
            val waiting = Friends.saved.waiting.any { it.note.id == n.id }
            Text("${Friends.nameOf(n.by)}, ${if (waiting) "not sent yet" else percentText(n.at)}", color = STICKY_INK, fontSize = 15.sp)
        }
        Tap({ noteMenu(reading, n) }, Modifier.size(44.dp), label = "More") { Icon("ellipsis-horizontal", 18.dp, STICKY_INK) }
    }
}

@Composable
private fun HighlightStop(reading: String, n: ReadingNote, c: AppColors) {
    Row(Modifier.padding(start = 64.dp).widthIn(max = 420.dp).fillMaxWidth(), verticalAlignment = Alignment.Top) {
        Column(Modifier.weight(1f).semantics(mergeDescendants = true) {}, verticalArrangement = Arrangement.spacedBy(6.dp)) {
            HighlightedText(n, c)
            Text("${Friends.nameOf(n.by)}, ${percentText(n.at)}", color = c.secondary, fontSize = 15.sp, modifier = Modifier.padding(start = 14.dp))
        }
        Tap({ noteMenu(reading, n) }, Modifier.size(44.dp), label = "More") { Icon("ellipsis-horizontal", 18.dp, c.secondary) }
    }
}

@Composable
private fun LockedStop(s: Stop.Locked, c: AppColors) {
    Row(
        Modifier.padding(start = 64.dp).widthIn(max = 420.dp).fillMaxWidth().heightIn(min = 52.dp).drawBehind {
            val w = 2.dp.toPx()
            drawRect(c.secondary, Offset(w / 2, w / 2), Size(size.width - w, size.height - w), style = Stroke(w, pathEffect = PathEffect.dashPathEffect(floatArrayOf(6.dp.toPx(), 5.dp.toPx()))))
        }.padding(horizontal = 16.dp, vertical = 10.dp),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(10.dp),
    ) {
        Icon("lock-closed-outline", 18.dp, c.secondary)
        val what = if (s.notes.size > 1) "${s.notes.size} ${passageWord(s.notes)}, the next opens" else if (s.notes[0].kind == HIGHLIGHT) "A highlight opens" else "A note opens"
        Text("$what at ${percentText(s.notes[0].at)}", color = c.secondary, fontSize = 17.sp)
    }
}

@Composable
fun LockedLine(count: Int, at: Double, c: AppColors) {
    Row(Modifier.padding(horizontal = 4.dp, vertical = 12.dp), verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(8.dp)) {
        Icon("lock-closed-outline", 16.dp, c.secondary)
        Text(if (count == 1) "1 more, at ${percentText(at)}" else "$count more further on, the next at ${percentText(at)}", color = c.secondary, fontSize = 16.sp)
    }
}

private fun pickCopy(r: Reading, books: List<BookEntry>) =
    Dialogs.showActions("Which one is it?", books.sortedByDescending { it.openedAt }.map { b -> Action(b.title, "book-outline") { Friends.pickCopy(r.id, b.id) } })

private fun togetherMenu(r: Reading, books: List<BookEntry>) {
    val started = r.by == Friends.meId
    Dialogs.showActions(
        r.title,
        listOfNotNull(
            if (started) Action("Invite another friend", "person-add-outline") { Nav.push(Route.PickFriends(r.title, r.author, r.fp, r.id)) } else null,
            if (books.isNotEmpty()) Action("Use another copy of this book", "book-outline") { pickCopy(r, books) } else null,
            Action(if (started) "Stop reading together" else "Leave", "log-out-outline", destructive = true) {
                Alerts.alert(
                    if (started) "Stop reading together?" else "Leave?",
                    if (started) "It ends for everyone, and all the notes on it are deleted. Everyone’s book stays." else "The notes you left here are deleted. Your book stays.",
                    listOf(
                        AlertButton("Cancel", ButtonStyle.CANCEL),
                        AlertButton(if (started) "Stop" else "Leave", ButtonStyle.DESTRUCTIVE) { Friends.answerReading(r.id, false) { if (Nav.top == Route.Together(r.id)) Nav.back() } },
                    ),
                )
            },
        ),
    )
}

// ---------- who to read with ----------

/** Start reading a book together, or (`reading`) invite others to one. */
@Composable
fun PickFriendsScreen(route: Route.PickFriends) {
    val c = appColors()
    val context = LocalContext.current
    var picked by rememberSaveable { mutableStateOf(emptyList<String>()) }
    val already = route.reading?.let { Friends.reading(it) }?.members?.map { it.id }?.toSet() ?: emptySet()
    val friends = Friends.home?.friends?.filter { it.id !in already } ?: emptyList()
    LaunchedEffect(Unit) { Friends.refresh() }
    Page("Read with") {
        item { Text(route.title, color = c.text, fontSize = 26.sp, lineHeight = 31.sp, fontWeight = FontWeight.Bold, modifier = Modifier.padding(bottom = 14.dp)) }
        if (friends.isEmpty()) {
            item { Text(if (already.isEmpty()) "Invite a friend first." else "All your friends are already here.", color = c.secondary, fontSize = 17.sp, modifier = Modifier.padding(bottom = 14.dp)) }
        }
        item {
            Card(c) {
                for (f in friends) {
                    val on = f.id in picked
                    CardRow({ picked = if (on) picked - f.id else picked + f.id }, label = "${f.name}, ${if (on) "picked" else "not picked"}") {
                        Initial(f.id, f.name)
                        Text(f.name, color = c.text, fontSize = 18.sp, fontWeight = FontWeight.SemiBold, modifier = Modifier.weight(1f))
                        if (on) Icon("checkmark", 22.dp, c.text)
                    }
                }
                ActionLine("person-add-outline", "Invite a friend to Phylla", c) { Friends.sendInvite(context) }
            }
        }
        if (picked.isNotEmpty()) {
            item {
                WideButton(if (route.reading == null) "Start reading together" else "Invite", c, Modifier.padding(top = 16.dp)) {
                    if (route.reading == null) {
                        Friends.startReading(route.title, route.author, route.fp, picked) { if (Nav.top == route) Nav.replace(Route.Together(it)) }
                    } else {
                        Friends.inviteToReading(route.reading, picked) { if (Nav.top == route) Nav.back() }
                    }
                }
                Text(
                    "Everyone sees how far the others are in this book, and their highlights in it. Those and notes open when you reach them.",
                    color = c.secondary, fontSize = 15.sp, lineHeight = 20.sp, textAlign = TextAlign.Center, modifier = Modifier.fillMaxWidth().padding(top = 10.dp),
                )
            }
        }
    }
}

/** From a book: pick who to read it with, or sign in first. */
fun readWithFriends(b: BookEntry) {
    if (Friends.home?.me == null) return Nav.show(Tab.FRIENDS)
    val r = Friends.readingsOf(b.id).firstOrNull()
    Nav.pushOnce(if (r != null) Route.Together(r.id) else Route.PickFriends(b.title, b.author, b.fp, null))
}

/** Hide a book from friends, or show it again. */
fun setHidden(id: String, hidden: Boolean) {
    inBackground {
        PhyllaApp.get().lib.updateBook(id) { it.copy(unshared = if (hidden) true else null) }
        Friends.shelfChanged()
    }
}

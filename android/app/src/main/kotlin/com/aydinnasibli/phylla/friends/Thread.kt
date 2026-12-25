// A highlight in a book read together: what everyone says about it, and the
// card it has in lists.
package com.aydinnasibli.phylla.friends

import android.text.format.DateFormat
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.IntrinsicSize
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.offset
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.BasicTextField
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.alpha
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.SolidColor
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.semantics.clearAndSetSemantics
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.selected
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.KeyboardCapitalization
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.aydinnasibli.phylla.PhyllaApp
import com.aydinnasibli.phylla.core.engine.hasNonSpace
import com.aydinnasibli.phylla.core.library.Highlight
import com.aydinnasibli.phylla.core.library.HighlightColor
import com.aydinnasibli.phylla.core.library.hasNote
import com.aydinnasibli.phylla.core.social.Comment
import com.aydinnasibli.phylla.core.social.REACTION
import com.aydinnasibli.phylla.core.social.REACTIONS
import com.aydinnasibli.phylla.core.social.agoText
import com.aydinnasibli.phylla.core.social.commentCount
import com.aydinnasibli.phylla.library.inBackground
import com.aydinnasibli.phylla.notes.askNote
import com.aydinnasibli.phylla.notes.confirmDelete
import com.aydinnasibli.phylla.notes.shareQuote
import com.aydinnasibli.phylla.reader.sheets.BarredQuote
import com.aydinnasibli.phylla.ui.Action
import com.aydinnasibli.phylla.ui.AppColors
import com.aydinnasibli.phylla.ui.Dialogs
import com.aydinnasibli.phylla.ui.Feedback
import com.aydinnasibli.phylla.ui.Haptic
import com.aydinnasibli.phylla.ui.Icon
import com.aydinnasibli.phylla.ui.QuoteFont
import com.aydinnasibli.phylla.ui.Sheet
import com.aydinnasibli.phylla.ui.SheetColors
import com.aydinnasibli.phylla.ui.Tap
import com.aydinnasibli.phylla.ui.fieldStyle
import com.aydinnasibli.phylla.ui.highlightComposeColor
import com.aydinnasibli.phylla.ui.rememberStore
import com.aydinnasibli.phylla.ui.tap
import java.util.Date

/** `owner`'s highlight `ref` in a reading. */
data class Thread(val reading: String, val owner: String, val ref: String)

/** The highlight a thread is about, as it is now. `mine`: this person's own. */
private data class About(val quote: String, val color: HighlightColor, val mine: Highlight?)

@Composable
private fun rememberAbout(t: Thread?, book: String?): About? {
    val store = PhyllaApp.get().lib.annotations
    val ann = rememberStore(store, book) { book?.let { store.get(it) } }
    if (t == null) return null
    if (t.owner == Friends.meId) return ann?.highlights?.firstOrNull { it.id == t.ref }?.let { About(it.text, it.color, it) }
    return Friends.passagesOf(t.reading).firstOrNull { it.by == t.owner && it.ref == t.ref && !it.locked }?.let { About(it.quote, HighlightColor.of(it.body) ?: HighlightColor.YELLOW, null) }
}

private fun timeText(made: Long): String = agoText(made, System.currentTimeMillis()) ?: DateFormat.getDateFormat(PhyllaApp.get()).format(Date(made))

/** What's said on a highlight. `book`: this phone's copy. `onGo`: to its place in the book. */
@Composable
fun ThreadSheet(thread: Thread?, book: String?, c: AppColors, onClose: () -> Unit, onGo: ((Thread) -> Unit)?) {
    val now = rememberAbout(thread, book)
    // Deleted, or left the reading: nothing more to show.
    LaunchedEffect(thread, now == null) { if (thread != null && now == null) onClose() }
    // Kept while the sheet slides away.
    var last by remember { mutableStateOf<Pair<Thread, About>?>(null) }
    if (thread != null && now != null) last = thread to now
    Sheet(thread != null && now != null, onClose, SheetColors(c.card, c.text, c.border)) {
        val (t, about) = last ?: return@Sheet
        val said = Friends.commentsOn(t.reading, t.owner, t.ref)
        LaunchedEffect(said.map { it.id }) { Friends.seen(t.reading, said) }
        val notes = said.filter { it.kind != REACTION }
        val reactions = said.filter { it.kind == REACTION }
        val scroll = rememberScrollState()
        LaunchedEffect(t, notes.size) { scroll.animateScrollTo(scroll.maxValue) }
        val mine = about.mine
        Column(Modifier.padding(horizontal = 20.dp), verticalArrangement = Arrangement.spacedBy(12.dp)) {
            Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
                Text(if (mine != null) "Your highlight" else "${Friends.nameOf(t.owner)}’s highlight", color = c.text, fontSize = 20.sp, fontWeight = FontWeight.Bold, maxLines = 1, overflow = TextOverflow.Ellipsis, modifier = Modifier.weight(1f))
                Tap({ threadMenu(t, about, book, onGo?.let { go -> { go(t) } }) }, Modifier.size(44.dp), label = "More") { Icon("ellipsis-horizontal", 20.dp, c.text) }
                Tap(onClose, Modifier.offset(x = 10.dp).size(44.dp), label = "Close") { Icon("close", 22.dp, c.text) }
            }
            Column(Modifier.weight(1f, fill = false).verticalScroll(scroll), verticalArrangement = Arrangement.spacedBy(14.dp)) {
                BarredQuote(about.quote, about.color, c)
                if (mine != null && hasNote(mine) && book != null) {
                    Row(
                        Modifier.fillMaxWidth().tap({ askNote(book, mine) }, Feedback.CARD, label = "Only you see this: ${mine.note}. Edit").background(c.bg, RoundedCornerShape(14.dp)).padding(12.dp),
                        horizontalArrangement = Arrangement.spacedBy(10.dp),
                    ) {
                        Icon("lock-closed-outline", 16.dp, c.secondary, Modifier.padding(top = 3.dp))
                        Column {
                            Text("Only you see this", color = c.secondary, fontSize = 14.sp)
                            Text(mine.note!!, color = c.text, fontSize = 18.sp, lineHeight = 24.sp)
                        }
                    }
                }
                for (n in notes) CommentLine(t, n, c)
                if (reactions.isNotEmpty()) Text(reactions.joinToString("   ") { "${it.body} ${Friends.nameOf(it.by)}" }, color = c.secondary, fontSize = 15.sp)
            }
            val picked = reactions.firstOrNull { it.by == Friends.meId }?.body
            Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                for (r in REACTIONS) {
                    val on = r == picked
                    Tap(
                        { Friends.react(t.reading, t.owner, t.ref, r) },
                        Modifier.weight(1f).heightIn(min = 44.dp).background(if (on) c.text else c.bg, RoundedCornerShape(14.dp)).semantics { selected = on },
                        haptic = Haptic.LIGHT, label = "React with $r",
                    ) { Text(r, fontSize = 21.sp) }
                }
            }
            Write(t, mine, book, c)
        }
    }
}

@Composable
private fun CommentLine(t: Thread, n: Comment, c: AppColors) {
    val name = Friends.nameOf(n.by)
    Row(horizontalArrangement = Arrangement.spacedBy(10.dp)) {
        Initial(n.by, if (n.by == Friends.meId) Friends.home?.me?.name ?: name else name, 32.dp)
        Column(Modifier.weight(1f)) {
            Row(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                Text(name, color = c.text, fontSize = 14.sp, fontWeight = FontWeight.SemiBold, maxLines = 1, overflow = TextOverflow.Ellipsis, modifier = Modifier.weight(1f, fill = false))
                Text(if (Friends.saved.commentsWaiting.any { it.comment.id == n.id }) "not sent yet" else timeText(n.made), color = c.secondary, fontSize = 14.sp, maxLines = 1)
            }
            Text(n.body, color = c.text, fontSize = 18.sp, lineHeight = 24.sp)
        }
        Tap({ commentMenu(t.reading, n) }, Modifier.size(44.dp), label = "More") { Icon("ellipsis-horizontal", 16.dp, c.secondary) }
    }
}

/** The field to write in; on one's own highlight, also for oneself only. */
@Composable
private fun Write(t: Thread, mine: Highlight?, book: String?, c: AppColors) {
    val context = LocalContext.current
    var text by remember(t) { mutableStateOf("") }
    var onlyMe by remember(t) { mutableStateOf(false) }
    val ready = hasNonSpace(text)
    val send = {
        val said = text.trim().take(MAX_COMMENT)
        if (onlyMe && mine != null && book != null) {
            // Added to what's there: nothing written is lost.
            val note = if (hasNote(mine)) "${mine.note}\n$said" else said
            inBackground { (context.applicationContext as PhyllaApp).lib.annotations.updateHighlight(book, mine.id, note = note) }
        } else {
            Friends.addComment(t.reading, t.owner, t.ref, said)
        }
        text = ""
    }
    Column(Modifier.fillMaxWidth().background(c.bg, RoundedCornerShape(20.dp)).padding(start = 16.dp, end = 8.dp, top = 12.dp, bottom = 8.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
        val hint = if (onlyMe) "Add a note for yourself" else "Add a comment"
        BasicTextField(
            text, { text = it }, textStyle = fieldStyle(c.text, 18.sp), cursorBrush = SolidColor(c.text), maxLines = 4,
            keyboardOptions = KeyboardOptions(capitalization = KeyboardCapitalization.Sentences),
            modifier = Modifier.fillMaxWidth().heightIn(min = 28.dp).semantics { contentDescription = hint },
            decorationBox = { inner ->
                if (text.isEmpty()) Text(hint, color = c.secondary, fontSize = 18.sp, modifier = Modifier.clearAndSetSemantics {})
                inner()
            },
        )
        Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.SpaceBetween) {
            val others = Friends.reading(t.reading)?.members?.filter { it.id != Friends.meId } ?: emptyList()
            val seenBy = others.singleOrNull()?.let { "${it.name} sees it" } ?: "Friends see it"
            if (mine != null) {
                Row(Modifier.weight(1f, fill = false).offset(x = (-8).dp).background(c.border, CircleShape)) {
                    Side(seenBy, null, !onlyMe, c, Modifier.weight(1f, fill = false)) { onlyMe = false }
                    Side("Only me", "lock-closed-outline", onlyMe, c) { onlyMe = true }
                }
            } else {
                Text(seenBy, color = c.secondary, fontSize = 15.sp, maxLines = 1, overflow = TextOverflow.Ellipsis, modifier = Modifier.weight(1f))
            }
            Tap(send, Modifier.size(44.dp).alpha(if (ready) 1f else 0.4f).background(c.accent, CircleShape), enabled = ready, haptic = Haptic.LIGHT, label = if (onlyMe) "Save" else "Send") { Icon(if (onlyMe) "checkmark" else "arrow-up", 22.dp, c.accentText) }
        }
    }
}

@Composable
private fun Side(label: String, icon: String?, on: Boolean, c: AppColors, modifier: Modifier = Modifier, onClick: () -> Unit) {
    Tap(onClick, modifier.background(if (on) c.text else Color.Transparent, CircleShape).heightIn(min = 44.dp).padding(horizontal = 14.dp).semantics { selected = on }, haptic = Haptic.SELECT, label = label) {
        Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(5.dp)) {
            val ink = if (on) c.card else c.text
            if (icon != null) Icon(icon, 15.dp, ink)
            Text(label, color = ink, fontSize = 15.sp, fontWeight = FontWeight.SemiBold, maxLines = 1, overflow = TextOverflow.Ellipsis)
        }
    }
}

private const val MAX_COMMENT = 2000

private fun commentMenu(reading: String, n: Comment) = Dialogs.showActions(
    null,
    if (n.by == Friends.meId) {
        listOf(Action("Delete comment", "trash-outline", destructive = true) { Friends.deleteComment(reading, n.id) })
    } else {
        reportActions(n.by, "comment", n.id)
    },
)

private fun threadMenu(t: Thread, about: About, book: String?, go: (() -> Unit)?) {
    val h = about.mine
    val toPlace = go?.let { Action("Go to this page", "book-outline", onPress = it) }
    Dialogs.showActions(
        null,
        if (h != null && book != null) {
            listOfNotNull(
                toPlace,
                Action("Change colour", "brush-outline") {
                    Dialogs.showActions(
                        "Colour",
                        HighlightColor.entries.map { k ->
                            Action(k.code.replaceFirstChar(Char::uppercase), checked = k == h.color) { inBackground { PhyllaApp.get().lib.annotations.updateHighlight(book, h.id, color = k) } }
                        },
                    )
                },
                Action("Share", "share-outline") { shareQuote(book, h) },
                Action("Delete highlight", "trash-outline", destructive = true) { confirmDelete(book, h) },
            )
        } else {
            listOfNotNull(toPlace) + reportActions(t.owner, "highlight", null)
        },
    )
}

/** A highlight in a list: its words, the last thing said on it, and whose it is. */
@Composable
fun SharedHighlightCard(t: Thread?, by: String, quote: String, color: HighlightColor, at: String, c: AppColors, modifier: Modifier = Modifier, onOpen: () -> Unit) {
    val said = t?.let { Friends.commentsOn(it.reading, it.owner, it.ref) } ?: emptyList()
    val latest = said.lastOrNull { it.kind != REACTION }
    val news = t != null && Friends.newIn(t.reading).any { it.owner == t.owner && it.ref == t.ref }
    Row(modifier.fillMaxWidth().tap(onOpen, Feedback.CARD).clip(RoundedCornerShape(4.dp)).background(c.card).height(IntrinsicSize.Min).semantics(mergeDescendants = true) {}) {
        Box(Modifier.width(8.dp).fillMaxHeight().background(highlightComposeColor(color, c.dark)))
        Column(Modifier.weight(1f).padding(horizontal = 14.dp, vertical = 12.dp), verticalArrangement = Arrangement.spacedBy(6.dp)) {
            Text("“$quote”", color = c.text, fontFamily = QuoteFont, fontSize = 15.sp, lineHeight = 21.sp, maxLines = 4, overflow = TextOverflow.Ellipsis)
            if (latest != null) Text("${Friends.nameOf(latest.by)}: ${latest.body}", color = c.text, fontSize = 17.sp, lineHeight = 22.sp, fontWeight = FontWeight.SemiBold, maxLines = 3, overflow = TextOverflow.Ellipsis)
            Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                val count = commentCount(said)
                Text("${Friends.nameOf(by)}, $at" + if (count.isEmpty()) "" else " · $count", color = c.secondary, fontSize = 14.sp, maxLines = 1, overflow = TextOverflow.Ellipsis, modifier = Modifier.weight(1f, fill = false))
                if (news) Box(Modifier.size(8.dp).background(c.accent, CircleShape).semantics { contentDescription = "New" })
            }
        }
    }
}

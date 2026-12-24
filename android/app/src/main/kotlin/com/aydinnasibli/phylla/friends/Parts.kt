// Pieces the friends screens share: rows, a person's initial, and a note.
package com.aydinnasibli.phylla.friends

import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.RowScope
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.BasicTextField
import androidx.compose.foundation.text.KeyboardActions
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.autofill.ContentType
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.drawBehind
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.SolidColor
import androidx.compose.ui.semantics.clearAndSetSemantics
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.contentType
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.PasswordVisualTransformation
import androidx.compose.ui.text.input.VisualTransformation
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.aydinnasibli.phylla.core.engine.Block
import com.aydinnasibli.phylla.core.library.BookEntry
import com.aydinnasibli.phylla.core.library.HighlightColor
import com.aydinnasibli.phylla.core.social.HIGHLIGHT
import com.aydinnasibli.phylla.core.social.Member
import com.aydinnasibli.phylla.core.social.NOTE
import com.aydinnasibli.phylla.core.social.REACTION
import com.aydinnasibli.phylla.core.social.Reading
import com.aydinnasibli.phylla.core.social.ReadingNote
import com.aydinnasibli.phylla.core.social.SharedBook
import com.aydinnasibli.phylla.library.Cover
import com.aydinnasibli.phylla.library.CoverBox
import com.aydinnasibli.phylla.library.coverColor
import com.aydinnasibli.phylla.looking.AppSwitch
import com.aydinnasibli.phylla.ui.Action
import com.aydinnasibli.phylla.ui.AlertButton
import com.aydinnasibli.phylla.ui.Alerts
import com.aydinnasibli.phylla.ui.AppColors
import com.aydinnasibli.phylla.ui.ButtonStyle
import com.aydinnasibli.phylla.ui.Dialogs
import com.aydinnasibli.phylla.ui.Feedback
import com.aydinnasibli.phylla.ui.HeaderButton
import com.aydinnasibli.phylla.ui.Icon
import com.aydinnasibli.phylla.ui.ProgressBar
import com.aydinnasibli.phylla.ui.PromptOptions
import com.aydinnasibli.phylla.ui.QuoteFont
import com.aydinnasibli.phylla.ui.fieldStyle
import com.aydinnasibli.phylla.ui.hexColor
import com.aydinnasibli.phylla.ui.tap
import kotlin.math.min
import kotlin.math.roundToInt

fun percentText(p: Double) = "${(p * 100).roundToInt()}%"

/** "Ana", "Ana and Ben", "Ana, Ben and 2 others": everyone in it but this person. */
fun withWhom(r: Reading): String {
    val names = r.members.filter { it.id != Friends.meId }.map { it.name }
    return when (names.size) {
        0 -> "nobody yet"
        1 -> names[0]
        2 -> "${names[0]} and ${names[1]}"
        else -> "${names[0]}, ${names[1]} and ${names.size - 2} more"
    }
}

@Composable
fun Initial(id: String, name: String, size: Dp = 40.dp) {
    Box(Modifier.size(size).background(coverColor(id), CircleShape).clearAndSetSemantics {}, contentAlignment = Alignment.Center) {
        Text(name.take(name.offsetByCodePoints(0, minOf(1, name.length))).uppercase(), color = androidx.compose.ui.graphics.Color.White, fontSize = (size.value * 0.46f).sp, fontWeight = FontWeight.Bold)
    }
}

/** A shared book's cover: this phone's copy's, or a made one. */
@Composable
fun SharedCover(b: SharedBook, mine: BookEntry?, width: Dp) {
    if (mine != null) Cover(mine, width) else CoverBox(b.id, b.title, b.author, width) {}
}

@Composable
fun ReadingCover(r: Reading, mine: BookEntry?, width: Dp) {
    if (mine != null) Cover(mine, width) else CoverBox(r.id, r.title, r.author, width) {}
}

/** A card with rows in it. */
@Composable
fun Card(c: AppColors, modifier: Modifier = Modifier, content: @Composable () -> Unit) {
    Column(modifier.fillMaxWidth().clip(RoundedCornerShape(20.dp)).background(c.card)) { content() }
}

@Composable
fun CardRow(onClick: (() -> Unit)?, label: String? = null, content: @Composable RowScope.() -> Unit) {
    val m = Modifier.fillMaxWidth()
    Row(
        (if (onClick != null) m.tap(onClick, Feedback.DIM, label = label) else m).heightIn(min = 56.dp).padding(horizontal = 14.dp, vertical = 10.dp),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(12.dp),
        content = content,
    )
}

/** A row that does something: an icon and what it does. */
@Composable
fun ActionLine(icon: String, text: String, c: AppColors, danger: Boolean = false, onClick: () -> Unit) {
    val color = if (danger) c.danger else c.text
    CardRow(onClick) {
        Icon(icon, 20.dp, color)
        Text(text, color = color, fontSize = 18.sp, fontWeight = FontWeight.SemiBold, modifier = Modifier.weight(1f))
    }
}

@Composable
fun Field(
    value: String, onChange: (String) -> Unit, hint: String, c: AppColors, options: KeyboardOptions, onDone: () -> Unit,
    modifier: Modifier = Modifier, big: Boolean = false, fills: ContentType? = null, secret: Boolean = false,
) {
    var shown by rememberSaveable { mutableStateOf(false) }
    Row(modifier.fillMaxWidth().heightIn(min = 52.dp).background(c.card, RoundedCornerShape(20.dp)).padding(start = 14.dp, end = if (secret) 0.dp else 14.dp), verticalAlignment = Alignment.CenterVertically) {
        Box(Modifier.weight(1f).padding(vertical = 14.dp), contentAlignment = Alignment.CenterStart) {
            val style = fieldStyle(c.text, if (big) 24.sp else 17.sp).copy(letterSpacing = if (big) 4.sp else 0.sp)
            if (value.isEmpty()) Text(hint, color = c.secondary, fontSize = 17.sp, modifier = Modifier.clearAndSetSemantics {})
            BasicTextField(
                value, onChange, singleLine = true, textStyle = style, cursorBrush = SolidColor(c.text), keyboardOptions = options,
                keyboardActions = KeyboardActions(onDone = { onDone() }, onGo = { onDone() }, onSend = { onDone() }),
                visualTransformation = if (secret && !shown) PasswordVisualTransformation() else VisualTransformation.None,
                modifier = Modifier.fillMaxWidth().semantics {
                    contentDescription = hint
                    if (fills != null) contentType = fills
                },
            )
        }
        if (secret) HeaderButton(if (shown) "eye-off-outline" else "eye-outline", c.secondary, if (shown) "Hide password" else "Show password", { shown = !shown })
    }
}

@Composable
fun MemberRow(m: Member, c: AppColors) {
    CardRow(if (m.id == Friends.meId) null else ({ personMenu(m.id, m.name) }), label = "${m.name}, ${if (m.joined) percentText(m.percent) else "invited"}") {
        Initial(m.id, m.name)
        Column(Modifier.weight(1f)) {
            Row {
                Text(if (m.id == Friends.meId) "You" else m.name, color = c.text, fontSize = 18.sp, fontWeight = FontWeight.SemiBold, maxLines = 1, overflow = TextOverflow.Ellipsis, modifier = Modifier.weight(1f))
                Text(if (!m.joined) "Invited" else if (m.percent >= 1) "Finished" else percentText(m.percent), color = c.secondary, fontSize = 16.sp)
            }
            if (m.joined) ProgressBar(m.percent, c.text, c.border, Modifier.padding(top = 8.dp), height = 4.dp)
        }
    }
}

/** What several of them are called together. */
fun passageWord(notes: List<ReadingNote>): String {
    val highlights = notes.count { it.kind == HIGHLIGHT }
    return if (highlights == 0) "notes" else if (highlights == notes.size) "highlights" else "notes and highlights"
}

/** A passage highlighted, beside the highlighter's colour. */
@Composable
fun HighlightedText(n: ReadingNote, c: AppColors, modifier: Modifier = Modifier) {
    // Bright on dark too: a thin bar in the page's dark colours is hard to tell apart.
    val color = hexColor((HighlightColor.of(n.body) ?: HighlightColor.YELLOW).light)
    Text(
        n.quote, color = c.text, fontFamily = QuoteFont, fontSize = 16.sp, lineHeight = 23.sp, maxLines = 6, overflow = TextOverflow.Ellipsis,
        modifier = modifier.drawBehind { drawRect(color, size = Size(4.dp.toPx(), size.height)) }.padding(start = 14.dp),
    )
}

/** A switch with what it does under its name. */
@Composable
fun SwitchRow(title: String, text: String, on: Boolean, c: AppColors, onChange: (Boolean) -> Unit) {
    CardRow({ onChange(!on) }) {
        Column(Modifier.weight(1f)) {
            Text(title, color = c.text, fontSize = 18.sp, fontWeight = FontWeight.SemiBold)
            Text(text, color = c.secondary, fontSize = 15.sp, lineHeight = 20.sp, modifier = Modifier.padding(top = 2.dp))
        }
        AppSwitch(on, c, onChange)
    }
}

/** A note with the passage it's about. */
@Composable
fun NoteLine(reading: String, n: ReadingNote, c: AppColors, onOpen: (() -> Unit)?) {
    CardRow(onOpen) {
        Column(Modifier.weight(1f).padding(vertical = 4.dp)) {
            Row(verticalAlignment = Alignment.CenterVertically) {
                val waiting = Friends.saved.waiting.any { it.note.id == n.id }
                Text(
                    Friends.nameOf(n.by) + (if (n.kind == REACTION) "  ${n.body}" else if (n.kind == HIGHLIGHT) " highlighted" else ""),
                    color = c.text, fontSize = 15.sp, fontWeight = FontWeight.SemiBold, modifier = Modifier.weight(1f),
                )
                Text(if (waiting) "Not sent yet" else percentText(n.at), color = c.secondary, fontSize = 15.sp)
            }
            if (n.kind == NOTE) Text(n.body, color = c.text, fontSize = 19.sp, fontWeight = FontWeight.SemiBold, modifier = Modifier.padding(top = 4.dp))
            if (n.kind == HIGHLIGHT) HighlightedText(n, c, Modifier.padding(top = 6.dp)) else Text("“${n.quote}”", color = c.secondary, fontFamily = QuoteFont, fontSize = 15.sp, lineHeight = 22.sp, maxLines = 3, overflow = TextOverflow.Ellipsis, modifier = Modifier.padding(top = 6.dp))
        }
        Box(Modifier.tap({ noteMenu(reading, n) }, label = "More").size(44.dp), contentAlignment = Alignment.Center) { Icon("ellipsis-horizontal", 18.dp, c.secondary) }
    }
}

fun noteMenu(reading: String, n: ReadingNote) {
    val what = n.kind
    if (n.by == Friends.meId) {
        Dialogs.showActions(null, listOf(Action("Delete $what", "trash-outline", destructive = true) { Friends.deleteNote(reading, n.id) }))
    } else {
        Dialogs.showActions(
            null,
            listOf(
                Action("Report this $what", "alert-circle-outline") { report(n.by, Friends.nameOf(n.by), if (n.kind == HIGHLIGHT) null else n.id) },
                Action("Block ${Friends.nameOf(n.by)}", "eye-off-outline", destructive = true) { confirmBlock(n.by, Friends.nameOf(n.by)) },
            ),
        )
    }
}

fun personMenu(id: String, name: String, then: () -> Unit = {}) {
    val friend = Friends.home?.friends?.any { it.id == id } == true
    Dialogs.showActions(
        name,
        listOfNotNull(
            if (friend) {
                Action("Remove friend", "close-circle", destructive = true) {
                    Alerts.alert(
                        "Remove $name?",
                        "You’ll no longer see each other’s books, and you’ll leave the books either of you started reading together. $name isn’t told.",
                        listOf(AlertButton("Cancel", ButtonStyle.CANCEL), AlertButton("Remove", ButtonStyle.DESTRUCTIVE) { Friends.remove(id, false, then) }),
                    )
                }
            } else {
                null
            },
            Action("Block", "eye-off-outline", destructive = true) { confirmBlock(id, name, then) },
            Action("Report", "alert-circle-outline") { report(id, name, null) },
        ),
    )
}

private fun confirmBlock(id: String, name: String, then: () -> Unit = {}) = Alerts.alert(
    "Block $name?",
    "You’ll see nothing of each other on Phylla, even in books read with others. $name isn’t told.",
    listOf(AlertButton("Cancel", ButtonStyle.CANCEL), AlertButton("Block", ButtonStyle.DESTRUCTIVE) { Friends.remove(id, true, then) }),
)

private fun report(id: String, name: String, note: String?) =
    Dialogs.showPrompt("Report $name", PromptOptions(placeholder = "What’s wrong?", confirm = "Send", multiline = true) { Friends.report(id, note, it) })

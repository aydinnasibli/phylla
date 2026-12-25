// What was kept in a book, on screen: a card for each highlight and bookmark,
// and what can be done with them. Shared by the Notes screens and the reader.
package com.aydinnasibli.phylla.notes

import android.content.Context
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.offset
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.aydinnasibli.phylla.PhyllaApp
import com.aydinnasibli.phylla.cards.Quote
import com.aydinnasibli.phylla.cards.QuoteCards
import com.aydinnasibli.phylla.core.library.Bookmark
import com.aydinnasibli.phylla.core.library.Highlight
import com.aydinnasibli.phylla.core.library.Kept
import com.aydinnasibli.phylla.core.library.hasNote
import com.aydinnasibli.phylla.core.library.title
import com.aydinnasibli.phylla.friends.Friends
import com.aydinnasibli.phylla.library.inBackground
import com.aydinnasibli.phylla.platform.Clipboard
import com.aydinnasibli.phylla.ui.Action
import com.aydinnasibli.phylla.ui.AlertButton
import com.aydinnasibli.phylla.ui.Alerts
import com.aydinnasibli.phylla.ui.AppColors
import com.aydinnasibli.phylla.ui.ButtonStyle
import com.aydinnasibli.phylla.ui.Dialogs
import com.aydinnasibli.phylla.ui.PromptOptions
import com.aydinnasibli.phylla.ui.QuoteCard
import com.aydinnasibli.phylla.ui.QuoteFont
import com.aydinnasibli.phylla.ui.RIBBON_RED
import com.aydinnasibli.phylla.ui.RibbonShape
import com.aydinnasibli.phylla.ui.highlightComposeColor

private val annotations get() = PhyllaApp.get().lib.annotations

/** Write or change a highlight's note; emptied, it's gone. */
fun askNote(book: String, h: Highlight) {
    val had = hasNote(h)
    Dialogs.showPrompt(
        if (had) "Edit note" else "Add note",
        PromptOptions(initial = h.note ?: "", placeholder = "Your note", multiline = true, allowEmpty = had) { n -> inBackground { annotations.updateHighlight(book, h.id, note = n) } },
    )
}

fun askName(book: String, bm: Bookmark) {
    val had = bm.title != null
    Dialogs.showPrompt(
        if (had) "Rename bookmark" else "Name this bookmark",
        PromptOptions(initial = bm.title ?: "", placeholder = "What’s here?", allowEmpty = had) { n -> inBackground { annotations.nameBookmark(book, bm.id, n) } },
    )
}

/** Delete a highlight, saying what goes with it. */
fun confirmDelete(book: String, h: Highlight, then: () -> Unit = {}) {
    val commented = Friends.commentsOnMine(h.id).isNotEmpty()
    val noted = hasNote(h)
    Alerts.alert(
        when {
            noted && commented -> "Delete highlight, its note and the comments?"
            commented -> "Delete highlight and the comments on it?"
            noted -> "Delete highlight and its note?"
            else -> "Delete highlight?"
        },
        null,
        listOf(
            AlertButton("Cancel", ButtonStyle.CANCEL),
            AlertButton("Delete", ButtonStyle.DESTRUCTIVE) {
                inBackground { annotations.removeHighlight(book, h.id) }
                then()
            },
        ),
    )
}

fun shareQuote(book: String, h: Highlight) {
    val b = PhyllaApp.get().lib.getBook(book) ?: return
    QuoteCards.show(Quote(h.text, b.title, b.author, b.id, h.note))
}

fun keptMenu(context: Context, book: String, k: Kept, open: () -> Unit) = Dialogs.showActions(
    null,
    when (k) {
        is Kept.Passage -> listOf(
            Action("Open in book", "book-outline", onPress = open),
            Action(if (hasNote(k.h)) "Edit note" else "Add note", "create-outline") { askNote(book, k.h) },
            Action("Copy", "copy-outline") { Clipboard.copy(context, if (hasNote(k.h)) "${k.h.text}\n\n${k.h.note}" else k.h.text) },
            Action("Share", "share-outline") { shareQuote(book, k.h) },
            Action("Delete highlight", "trash-outline", destructive = true) { confirmDelete(book, k.h) },
        )
        is Kept.Page -> listOf(
            Action("Open in book", "book-outline", onPress = open),
            Action(if (k.bm.title != null) "Rename" else "Add a name", "create-outline") { askName(book, k.bm) },
            Action("Delete bookmark", "trash-outline", destructive = true) { inBackground { annotations.removeBookmark(book, k.bm.id) } },
        )
    },
)

/** What a screen reader says for it. */
fun keptLabel(k: Kept, where: String): String = when (k) {
    is Kept.Passage -> listOfNotNull(if (hasNote(k.h)) "Note: ${k.h.note}" else null, k.h.text, where)
    is Kept.Page -> listOfNotNull("Bookmark", k.bm.title, k.bm.snippet, where)
}.filter { it.isNotEmpty() }.joinToString(", ")

@Composable
fun KeptCard(k: Kept, where: String, c: AppColors, modifier: Modifier = Modifier) = when (k) {
    is Kept.Passage -> QuoteCard(highlightComposeColor(k.h.color, c.dark), k.h.text, k.h.note?.takeIf { hasNote(k.h) }, where, c, modifier, lines = 5)
    is Kept.Page -> Box(modifier.fillMaxWidth().background(c.card, RoundedCornerShape(4.dp))) {
        Box(Modifier.offset(x = 18.dp).size(19.dp, 44.dp).background(RIBBON_RED, RibbonShape))
        Column(Modifier.padding(start = 52.dp, end = 18.dp, top = 14.dp, bottom = 16.dp), verticalArrangement = Arrangement.spacedBy(6.dp)) {
            val name = k.bm.title
            if (name != null) Text(name, color = c.text, fontSize = 19.sp, lineHeight = 25.sp, fontWeight = FontWeight.SemiBold)
            Text(
                k.bm.snippet.ifEmpty { "…" }, color = if (name != null) c.secondary else c.text, fontFamily = QuoteFont, fontSize = if (name != null) 15.sp else 17.sp, lineHeight = if (name != null) 22.sp else 25.sp,
                maxLines = 2, overflow = TextOverflow.Ellipsis,
            )
            if (where.isNotEmpty()) Text(where, color = c.secondary, fontSize = 15.sp, maxLines = 1, overflow = TextOverflow.Ellipsis)
        }
    }
}

// A highlight tapped on the page: its note first, then the words, and what can
// be done with it.
package com.aydinnasibli.phylla.reader.sheets

import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.offset
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.drawBehind
import androidx.compose.ui.geometry.CornerRadius
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.semantics.selected
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.aydinnasibli.phylla.cards.WideButton
import com.aydinnasibli.phylla.core.library.Highlight
import com.aydinnasibli.phylla.core.library.HighlightColor
import com.aydinnasibli.phylla.core.library.hasNote
import com.aydinnasibli.phylla.notes.askNote
import com.aydinnasibli.phylla.notes.confirmDelete
import com.aydinnasibli.phylla.notes.shareQuote
import com.aydinnasibli.phylla.ui.AppColors
import com.aydinnasibli.phylla.ui.Haptic
import com.aydinnasibli.phylla.ui.Icon
import com.aydinnasibli.phylla.ui.QuoteFont
import com.aydinnasibli.phylla.ui.Sheet
import com.aydinnasibli.phylla.ui.SheetColors
import com.aydinnasibli.phylla.ui.Tap
import com.aydinnasibli.phylla.ui.highlightComposeColor

/** Highlighted words beside a bar in the highlight's colour. */
@Composable
fun BarredQuote(text: String, color: HighlightColor, c: AppColors, modifier: Modifier = Modifier, lines: Int = 6) {
    val bar = highlightComposeColor(color, c.dark)
    Text(
        text, color = c.secondary, fontFamily = QuoteFont, fontSize = 15.sp, lineHeight = 22.sp, maxLines = lines, overflow = TextOverflow.Ellipsis,
        modifier = modifier.drawBehind { drawRoundRect(bar, size = Size(5.dp.toPx(), size.height), cornerRadius = CornerRadius(3.dp.toPx())) }.padding(start = 17.dp),
    )
}

@Composable
fun HighlightCard(book: String, highlight: Highlight?, where: String, c: AppColors, onColor: (HighlightColor) -> Unit, onClose: () -> Unit) {
    // Kept while the sheet slides away.
    var last by remember { mutableStateOf(highlight) }
    if (highlight != null) last = highlight
    Sheet(highlight != null, onClose, SheetColors(c.card, c.text, c.border)) {
        val h = last ?: return@Sheet
        Column(Modifier.padding(horizontal = 20.dp), verticalArrangement = Arrangement.spacedBy(12.dp)) {
            Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
                Text(where, color = c.secondary, fontSize = 15.sp, maxLines = 1, overflow = TextOverflow.Ellipsis, modifier = Modifier.weight(1f))
                Tap(onClose, Modifier.offset(x = 10.dp).size(44.dp), label = "Close") { Icon("close", 22.dp, c.text) }
            }
            Column(Modifier.weight(1f, fill = false).verticalScroll(rememberScrollState()), verticalArrangement = Arrangement.spacedBy(12.dp)) {
                if (hasNote(h)) Text(h.note!!, color = c.text, fontSize = 21.sp, lineHeight = 28.sp, fontWeight = FontWeight.SemiBold)
                BarredQuote(h.text, h.color, c)
            }
            Box(Modifier.fillMaxWidth().size(1.dp).background(c.border))
            Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
                Row(Modifier.offset(x = (-10).dp).weight(1f)) {
                    for (k in HighlightColor.entries) {
                        val on = k == h.color
                        Tap({ onColor(k) }, Modifier.size(44.dp).semantics { selected = on }, haptic = Haptic.SELECT, label = "Highlight colour ${k.code}") {
                            Box(Modifier.size(32.dp).border(2.dp, if (on) c.text else Color.Transparent, CircleShape), contentAlignment = Alignment.Center) {
                                Box(Modifier.size(24.dp).background(highlightComposeColor(k, c.dark), CircleShape))
                            }
                        }
                    }
                }
                Tap({ shareQuote(book, h) }, Modifier.size(44.dp), label = "Share") { Icon("share-outline", 22.dp, c.text) }
                Tap({ confirmDelete(book, h, onClose) }, Modifier.size(44.dp), label = "Delete highlight") { Icon("trash-outline", 22.dp, c.text) }
            }
            WideButton(if (hasNote(h)) "Edit note" else "Add note", c) { askNote(book, h) }
        }
    }
}

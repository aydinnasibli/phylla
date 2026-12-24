// "Go to page": type a page number (or a percentage) and go there.
package com.aydinnasibli.phylla.reader.sheets

import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.RowScope
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.BasicTextField
import androidx.compose.foundation.text.KeyboardActions
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.SolidColor
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.aydinnasibli.phylla.core.library.Theme
import com.aydinnasibli.phylla.core.reader.parseGoTo
import com.aydinnasibli.phylla.ui.Haptic
import com.aydinnasibli.phylla.ui.Sheet
import com.aydinnasibli.phylla.ui.SheetPosition
import com.aydinnasibli.phylla.ui.Tap
import com.aydinnasibli.phylla.ui.fieldStyle
import com.aydinnasibli.phylla.ui.windowSizeDp
import kotlin.math.roundToInt

/** The page shown, for "Go to page". */
data class GoToPage(val page: Int, val total: Int, val approx: Boolean, val ready: Int)

private enum class GoUnit { PAGE, PERCENT }

private val DANGER = Color(0xFFDD3333)

/** Go to a page or a percentage. `preparing`: the book is still being converted (percent done), else null. */
@Composable
fun GoToSheet(visible: Boolean, theme: Theme, page: GoToPage?, preparing: Int?, fraction: Double, onClose: () -> Unit, onGo: (fraction: Double, page: Int?) -> Unit) {
    val t = remember(theme) { ThemeColors(theme) }
    var unit by remember { mutableStateOf(GoUnit.PAGE) }
    var text by remember { mutableStateOf("") }
    var problem by remember { mutableStateOf<String?>(null) }
    // Scroll mode has no page numbers: percentages only.
    val by = if (page != null) unit else GoUnit.PERCENT
    val pct = (fraction * 100).roundToInt()
    val reset = {
        text = ""
        problem = null
    }
    val close = {
        reset()
        onClose()
    }
    val go = go@{
        val f = parseGoTo(if (by == GoUnit.PERCENT) "$text%" else text, page?.total)
        if (f == null) {
            problem = if (by == GoUnit.PAGE && page != null) "Enter a page from 1 to ${page.total}." else "Enter a percentage from 0 to 100."
            return@go
        }
        // A part not converted yet: stay here (going to the last page converted would be somewhere else).
        val ready = if (by == GoUnit.PAGE) (text.toIntOrNull() ?: 0) <= (page?.ready ?: Int.MAX_VALUE) else preparing == null || f <= preparing / 100.0
        if (!ready) {
            problem = "That part is still being prepared (${preparing ?: 0}%)."
            return@go
        }
        val n = text.toIntOrNull()
        reset()
        onGo(f, if (by == GoUnit.PAGE && page != null) n else null)
    }
    // A phone on its side has little room above the keyboard: the page/percent
    // switch goes in the title row and the buttons beside the number box.
    val short = windowSizeDp().height.value < 500
    val segment: (@Composable () -> Unit)? = if (page == null) null else {
        {
            Row(Modifier.background(t.bg, RoundedCornerShape(9.dp)).padding(2.dp)) {
                for (u in GoUnit.entries) {
                    val on = by == u
                    Tap(
                        {
                            unit = u
                            reset()
                        },
                        Modifier
                            .background(if (on) t.accent else Color.Transparent, RoundedCornerShape(7.dp))
                            .padding(horizontal = 18.dp, vertical = 7.dp),
                        haptic = Haptic.SELECT,
                        label = if (u == GoUnit.PAGE) "By page number" else "By percentage",
                    ) {
                        Text(if (u == GoUnit.PAGE) "Page" else "Percent", color = if (on) t.accentText else t.text, fontSize = 14.sp, fontWeight = FontWeight.SemiBold)
                    }
                }
            }
        }
    }
    val focus = remember { FocusRequester() }
    LaunchedEffect(visible, by) { if (visible) runCatching { focus.requestFocus() } }
    val field = @Composable { m: Modifier ->
        Row(
            m.background(t.bg, RoundedCornerShape(12.dp)).border(if (problem != null) 1.dp else 2.dp, if (problem != null) DANGER else t.accent, RoundedCornerShape(12.dp)).padding(horizontal = 16.dp),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            val size = if (short) 22.sp else 28.sp
            BasicTextField(
                value = text,
                onValueChange = { v ->
                    text = v.filter(Char::isDigit).take(7)
                    problem = null
                },
                modifier = Modifier
                    .weight(1f)
                    .padding(vertical = if (short) 4.dp else 10.dp)
                    .focusRequester(focus)
                    .semantics { contentDescription = if (by == GoUnit.PAGE) "Page number" else "Percentage" },
                singleLine = true,
                textStyle = fieldStyle(t.text, size).copy(fontWeight = FontWeight.SemiBold, textAlign = TextAlign.Center),
                // No caret over the centred hint (it would cut through it); the accent border shows the field is the one typed in.
                cursorBrush = SolidColor(if (text.isEmpty()) Color.Transparent else t.accent),
                keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Number, imeAction = ImeAction.Go),
                keyboardActions = KeyboardActions(onGo = { go() }),
                decorationBox = { inner ->
                    Box(contentAlignment = Alignment.Center) {
                        if (text.isEmpty()) {
                            val hint = if (by == GoUnit.PAGE && page != null) "1–${if (page.approx) "~" else ""}${page.total}" else "0–100"
                            Text(hint, color = t.muted, fontSize = size, fontWeight = FontWeight.SemiBold, textAlign = TextAlign.Center, modifier = Modifier.fillMaxWidth())
                        }
                        inner()
                    }
                },
            )
            if (by == GoUnit.PERCENT) Text("%", color = t.muted, fontSize = 22.sp, fontWeight = FontWeight.SemiBold)
        }
    }
    val buttons = @Composable { scope: RowScope ->
        with(scope) {
            val m = if (short) Modifier else Modifier.weight(1f)
            Tap(close, m.background(t.bg, RoundedCornerShape(10.dp)).padding(horizontal = 18.dp, vertical = 12.dp)) {
                Text("Cancel", color = t.text, fontSize = 16.sp)
            }
            Tap(go, m.background(t.accent, RoundedCornerShape(10.dp)).padding(horizontal = 18.dp, vertical = 12.dp), label = "Go") {
                Text("Go", color = t.accentText, fontSize = 16.sp, fontWeight = FontWeight.Bold)
            }
        }
    }
    Sheet(
        visible = visible,
        onClose = close,
        colors = sheetColors(t),
        title = "Go to page",
        position = SheetPosition.TOP,
        scroll = true,
        right = if (short) segment else null,
    ) {
        Column(Modifier.padding(horizontal = 20.dp), verticalArrangement = Arrangement.spacedBy(if (short) 6.dp else 14.dp)) {
            Text(
                if (page != null) "You're on page ${page.page} of ${if (page.approx) "~" else ""}${page.total} · $pct%" else "You're at $pct%",
                color = t.muted,
                fontSize = 14.sp,
            )
            if (!short) segment?.invoke()
            if (short) {
                Row(horizontalArrangement = Arrangement.spacedBy(10.dp), verticalAlignment = Alignment.CenterVertically) {
                    field(Modifier.weight(1f))
                    buttons(this)
                }
            } else {
                field(Modifier.fillMaxWidth())
            }
            problem?.let { Text(it, color = DANGER, fontSize = 14.sp) }
            if (!short) Row(horizontalArrangement = Arrangement.spacedBy(10.dp)) { buttons(this) }
        }
    }
}

// The furniture of the app's screens: books standing on shelves, the ribbon
// that hangs from one, and the head of a screen.
package com.aydinnasibli.phylla.ui

import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxScope
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.RowScope
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.offset
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.statusBarsPadding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyListScope
import androidx.compose.foundation.lazy.LazyRow
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.GenericShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.BasicText
import androidx.compose.foundation.text.BasicTextField
import androidx.compose.foundation.text.TextAutoSize
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.remember
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.alpha
import androidx.compose.ui.draw.clip
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.SolidColor
import androidx.compose.ui.layout.layout
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.semantics.clearAndSetSemantics
import androidx.compose.ui.semantics.heading
import androidx.compose.ui.semantics.onLongClick
import androidx.compose.ui.semantics.selected
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.text.rememberTextMeasurer
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.Constraints
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.em
import androidx.compose.ui.unit.sp
import androidx.compose.ui.zIndex
import com.aydinnasibli.phylla.core.library.INK
import com.aydinnasibli.phylla.core.library.bandOn
import com.aydinnasibli.phylla.core.library.spineTextSize
import com.aydinnasibli.phylla.core.library.spineTwoLines
import com.aydinnasibli.phylla.core.library.textOn
import kotlin.math.min
import kotlin.math.roundToInt

/** A screen's side margin. */
val WALL = 24.dp
/** How tall a shelf of spines is, with a little air above the tallest. */
val SPINE_SHELF = 176.dp
/** The covers facing out: the book being read, and the others. */
val COVER_BIG = 132.dp
val COVER_SMALL = 84.dp
/** How far a ribbon hangs below its cover; a row that scrolls sideways cuts off what's 30 past it. */
val RIBBON_LENGTH = 30.dp

/** Sizes as drawn, not scaled by the phone's text size: lettering on a book is part of the picture. */
@Composable
private fun drawnSp(v: Double) = with(LocalDensity.current) { v.dp.toSp() }

private fun rgb(v: Int) = Color(0xFF000000 or v.toLong())

@Composable
fun Board(c: AppColors) {
    Column {
        Box(Modifier.fillMaxWidth().height(10.dp).background(c.board))
        Box(Modifier.fillMaxWidth().height(5.dp).background(c.edge))
    }
}

/** Books in a row on a board, to scroll sideways. */
@Composable
fun Shelf(c: AppColors, modifier: Modifier = Modifier, height: Dp = SPINE_SHELF, spacing: Dp = 3.dp, books: LazyListScope.() -> Unit) {
    Column(modifier) {
        LazyRow(
            // Over the board: ribbons hang past it.
            Modifier.zIndex(1f).fillMaxWidth().height(height),
            contentPadding = PaddingValues(horizontal = WALL),
            horizontalArrangement = Arrangement.spacedBy(spacing),
            verticalAlignment = Alignment.Bottom,
            content = books,
        )
        Board(c)
    }
}

/** The thin line around every book: it keeps pale ones off a pale wall. */
fun Modifier.bookEdge(radius: Dp = 3.dp): Modifier = border(1.dp, rgb(INK).copy(alpha = 0.16f), RoundedCornerShape(radius))

/** Laid out on its side, reading downwards. */
private fun Modifier.sideways(): Modifier = layout { measurable, constraints ->
    val p = measurable.measure(Constraints.fixed(constraints.maxHeight, constraints.maxWidth))
    layout(constraints.maxWidth, constraints.maxHeight) {
        p.placeWithLayer((constraints.maxWidth - p.width) / 2, (constraints.maxHeight - p.height) / 2) { rotationZ = 90f }
    }
}

/** A book seen from its side. */
@Composable
fun Spine(title: String, width: Dp, height: Dp, color: Int, modifier: Modifier = Modifier) {
    val shape = RoundedCornerShape(3.dp)
    val band = rgb(bandOn(color))
    val size = spineTextSize(width.value.toDouble(), title)
    Box(modifier.size(width, height).clip(shape).background(rgb(color)).bookEdge().clearAndSetSemantics {}) {
        Box(Modifier.align(Alignment.TopCenter).padding(top = 9.dp).fillMaxWidth().height(4.dp).background(band))
        Box(Modifier.align(Alignment.BottomCenter).padding(bottom = 9.dp).fillMaxWidth().height(4.dp).background(band))
        Box(Modifier.fillMaxSize().padding(horizontal = 2.dp, vertical = 19.dp).sideways(), contentAlignment = Alignment.Center) {
            val lines = if (spineTwoLines(title)) 2 else 1
            val style = TextStyle(color = rgb(textOn(color)), fontFamily = Gabarito, fontWeight = FontWeight.SemiBold, textAlign = TextAlign.Center, lineHeight = 1.1.em)
            val measurer = rememberTextMeasurer(0)
            val density = LocalDensity.current
            // Smaller, a little at a time, until the title fits (with room to spare: a pixel short would cut it off).
            val fits = remember(title, width, height, density) {
                val room = with(density) { Constraints(maxWidth = (height - 40.dp).roundToPx(), maxHeight = (width - 4.dp).roundToPx()) }
                generateSequence(size) { it - 0.5 }.takeWhile { it > size * 0.6 }.firstOrNull {
                    !measurer.measure(title, style.copy(fontSize = with(density) { it.dp.toSp() }), constraints = room, maxLines = lines).hasVisualOverflow
                } ?: (size * 0.6)
            }
            BasicText(title, style = style.copy(fontSize = drawnSp(fits)), maxLines = lines, overflow = TextOverflow.Ellipsis)
        }
    }
}

/** A bookmark's ribbon, on a page and in lists. */
val RIBBON_RED = Color(0xFFC4371F)

/** The ribbon of a book that's been started, other than the current one. */
private val RIBBON_YELLOW = Color(0xFFE9B44C)

val RibbonShape = GenericShape { size, _ ->
    lineTo(size.width, 0f)
    lineTo(size.width, size.height)
    lineTo(size.width / 2, size.height - size.width * 0.24f)
    lineTo(0f, size.height)
    close()
}

/** The ribbon hanging from a book over the board, with how far it's been read. The cover itself stays clear. */
@Composable
fun BoxScope.Ribbon(percent: Double, c: AppColors, first: Boolean) {
    Box(
        Modifier
            .align(Alignment.BottomEnd)
            .padding(end = 10.dp)
            .offset(y = RIBBON_LENGTH)
            .size(36.dp, RIBBON_LENGTH)
            .background(if (first) c.ribbon else RIBBON_YELLOW, RibbonShape)
            .padding(bottom = 5.dp)
            .clearAndSetSemantics {},
        contentAlignment = Alignment.Center,
    ) {
        // A book just begun is not at 0%.
        Text("${maxOf(1, (percent * 100).roundToInt())}%", color = if (first) c.ribbonText else rgb(INK), fontSize = drawnSp(13.0), fontWeight = FontWeight.Bold)
    }
}

/** The one thing a screen is there to do, filled in its head; the buttons beside it are plain icons. */
@Composable
fun MainButton(icon: String, label: String, c: AppColors, onClick: () -> Unit) {
    Tap(onClick, Modifier.padding(start = 6.dp).size(44.dp).background(c.text, CircleShape), label = label) { Icon(icon, 22.dp, c.bg) }
}

/** The air around a plain icon in its 44: a row ending in one runs this much past the wall, so that the icon itself stands at it. */
val ICON_AIR = 11.dp

/** The head of one of the four main screens: its name and buttons. `plainEnd`: the last one is a plain icon. */
@Composable
fun ScreenHead(title: String, c: AppColors, plainEnd: Boolean = false, buttons: @Composable RowScope.() -> Unit = {}) {
    Row(
        Modifier.fillMaxWidth().background(c.bg).statusBarsPadding().padding(start = WALL, end = if (plainEnd) WALL - ICON_AIR else WALL, top = 10.dp, bottom = 12.dp).heightIn(min = 46.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        BasicText(
            title,
            Modifier.weight(1f).semantics { heading() },
            style = TextStyle(color = c.text, fontFamily = Gabarito, fontWeight = FontWeight.Bold),
            maxLines = 1,
            autoSize = TextAutoSize.StepBased(minFontSize = 18.sp, maxFontSize = 30.sp, stepSize = 1.sp),
        )
        buttons()
    }
}

/** A place to type what to look for, white and round. */
@Composable
fun SearchPill(hint: String, text: String, onText: (String) -> Unit, c: AppColors, modifier: Modifier = Modifier, focus: FocusRequester? = null) {
    Row(
        modifier.heightIn(min = 46.dp).background(c.card, CircleShape).padding(start = 18.dp, end = if (text.isEmpty()) 18.dp else 4.dp),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(10.dp),
    ) {
        Icon("search", 18.dp, c.secondary)
        Box(Modifier.weight(1f), contentAlignment = Alignment.CenterStart) {
            if (text.isEmpty()) Text(hint, color = c.secondary, fontSize = 17.sp, maxLines = 1, overflow = TextOverflow.Ellipsis)
            BasicTextField(
                text,
                onText,
                singleLine = true,
                textStyle = fieldStyle(c.text, 17.sp),
                cursorBrush = SolidColor(c.text),
                keyboardOptions = KeyboardOptions(imeAction = ImeAction.Search),
                modifier = Modifier.fillMaxWidth().then(if (focus != null) Modifier.focusRequester(focus) else Modifier),
            )
        }
        if (text.isNotEmpty()) Tap({ onText("") }, Modifier.size(44.dp), label = "Clear") { Icon("close-circle", 18.dp, c.secondary) }
    }
}

/** The head while searching: the field and a way out. */
@Composable
fun SearchHead(hint: String, text: String, onText: (String) -> Unit, c: AppColors, onClose: () -> Unit) {
    val focus = remember { FocusRequester() }
    LaunchedEffect(Unit) { focus.requestFocus() }
    Row(
        Modifier.fillMaxWidth().background(c.bg).statusBarsPadding().padding(start = WALL, end = WALL - ICON_AIR, top = 10.dp, bottom = 12.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        SearchPill(hint, text, onText, c, Modifier.weight(1f), focus)
        HeaderButton("close", c.text, "Close search", onClose, 23.dp)
    }
}

/** One of a few to choose from: filled when chosen. 44 tall to the finger. */
@Composable
fun Chip(label: String, on: Boolean, c: AppColors, onLongClick: (() -> Unit)? = null, onClick: () -> Unit) {
    Box(Modifier.tap(onClick, haptic = Haptic.SELECT, onLongClick = onLongClick).semantics { selected = on }.padding(vertical = 2.dp)) {
        Box(
            Modifier.heightIn(min = 40.dp).background(if (on) c.text else Color.Transparent, CircleShape).border(1.dp, c.text, CircleShape).padding(horizontal = 16.dp),
            contentAlignment = Alignment.Center,
        ) { Text(label, color = if (on) c.bg else c.text, fontSize = 15.sp, fontWeight = FontWeight.SemiBold, maxLines = 1) }
    }
}

/** A shelf's name and what's on it. */
@Composable
fun ShelfTitle(title: String, c: AppColors, modifier: Modifier = Modifier, note: String = "") {
    Row(modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(10.dp)) {
        Text(
            title, color = c.text, fontSize = 20.sp, fontWeight = FontWeight.Bold, maxLines = 2, overflow = TextOverflow.Ellipsis,
            modifier = Modifier.weight(1f).alignByBaseline().semantics { heading() },
        )
        if (note.isNotEmpty()) Text(note, color = c.secondary, fontSize = 15.sp, maxLines = 1, modifier = Modifier.alignByBaseline())
    }
}

/** A row of a white page: an icon, what it is, and what it says now. */
@Composable
fun RuleRow(
    icon: String, label: String, c: AppColors, value: String = "", ink: Color = c.text, onClick: (() -> Unit)? = null, more: String? = if (onClick != null) "chevron-forward" else null,
    end: @Composable () -> Unit = {},
) {
    Row(
        (if (onClick != null) Modifier.tap(onClick, Feedback.CARD) else Modifier).fillMaxWidth().heightIn(min = 56.dp).semantics(mergeDescendants = true) {},
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Icon(icon, 22.dp, ink)
        Text(label, color = ink, fontSize = 17.sp, fontWeight = FontWeight.SemiBold, modifier = Modifier.padding(start = 16.dp, end = 12.dp))
        Text(value, color = c.secondary, fontSize = 15.sp, maxLines = 1, overflow = TextOverflow.Ellipsis, textAlign = TextAlign.End, modifier = Modifier.weight(1f))
        if (more != null) Icon(more, 18.dp, ink, Modifier.padding(start = 8.dp))
        end()
    }
}

/** The line between such rows. */
@Composable
fun Rule(c: AppColors, modifier: Modifier = Modifier) {
    Box(modifier.fillMaxWidth().height(1.dp).background(c.border))
}

/** A line kept from a book: a white card under a strip in the highlight's colour. */
@Composable
fun QuoteCard(color: Color, text: String, note: String?, under: String, c: AppColors, modifier: Modifier = Modifier, lines: Int = Int.MAX_VALUE) {
    // One's own words first: they're what's looked for.
    val noted = note != null
    Column(modifier.fillMaxWidth().clip(RoundedCornerShape(4.dp)).background(c.card)) {
        Box(Modifier.fillMaxWidth().height(8.dp).background(color))
        Column(Modifier.padding(start = 18.dp, end = 18.dp, top = 14.dp, bottom = 16.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
            if (note != null) Text(note, color = c.text, fontSize = 19.sp, lineHeight = 25.sp, fontWeight = FontWeight.SemiBold)
            Text(
                "“$text”", color = if (noted) c.secondary else c.text, fontFamily = QuoteFont, fontSize = if (noted) 15.sp else 18.sp, lineHeight = if (noted) 22.sp else 27.sp,
                maxLines = if (noted) minOf(lines, 3) else lines, overflow = TextOverflow.Ellipsis,
            )
            if (under.isNotEmpty()) Text(under, color = c.secondary, fontSize = 15.sp, maxLines = 1, overflow = TextOverflow.Ellipsis)
        }
    }
}

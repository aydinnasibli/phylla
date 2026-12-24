// The bars shown over the page when you tap the middle of the screen.
package com.aydinnasibli.phylla.reader

import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.core.tween
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.slideInVertically
import androidx.compose.animation.slideOutVertically
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.BoxScope
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.asPaddingValues
import androidx.compose.foundation.layout.defaultMinSize
import androidx.compose.foundation.layout.displayCutout
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.systemBars
import androidx.compose.foundation.layout.union
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.Slider
import androidx.compose.material3.SliderDefaults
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
import androidx.compose.ui.draw.drawBehind
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.LocalLayoutDirection
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.aydinnasibli.phylla.core.library.Theme
import com.aydinnasibli.phylla.core.reader.jsToFixed
import com.aydinnasibli.phylla.ui.HAIRLINE
import com.aydinnasibli.phylla.ui.Icon
import com.aydinnasibli.phylla.ui.Tap
import com.aydinnasibli.phylla.ui.hexColor

/** The tool labels share one row: they grow with the phone's text size only this far. */
private const val LABEL_SCALE = 1.3f
/** The least a button is to the finger, both ways. */
private val TARGET = 44.dp

/** A text size that grows with the phone's text size only up to `max` times. */
@Composable
fun cappedSp(size: Float, max: Float) = with(LocalDensity.current) { (size * minOf(max, fontScale) / fontScale).sp }

/** A hairline along the bottom (or top) edge. */
fun Modifier.edgeLine(color: Color, top: Boolean): Modifier = drawBehind {
    val y = if (top) 0f else size.height
    drawLine(color, Offset(0f, y), Offset(size.width, y), HAIRLINE.toPx())
}

class ChromeActions(
    val onBack: () -> Unit,
    val onAuto: () -> Unit,
    val onListen: () -> Unit,
    /** Who else is reading it; null: nobody. */
    val onFriends: (() -> Unit)?,
    val onSearch: () -> Unit,
    val onBookmark: () -> Unit,
    val onContents: () -> Unit,
    val onDisplay: () -> Unit,
    val onHighlight: () -> Unit,
    val onSeek: (Double) -> Unit,
    val onGoTo: () -> Unit,
    /** Previous / next chapter; null when there is none that way. */
    val onPrevChapter: (() -> Unit)?,
    val onNextChapter: (() -> Unit)?,
)

@OptIn(ExperimentalLayoutApi::class)
@Composable
fun BoxScope.Chrome(
    visible: Boolean,
    theme: Theme,
    title: String,
    chapter: String?,
    chapterAt: (Double) -> String?,
    fraction: Double,
    info: String,
    infoAt: (Double) -> String,
    pageLabel: ((Double) -> String)?,
    bookmarked: Boolean,
    autoLabel: String,
    a: ChromeActions,
) {
    var drag by remember { mutableStateOf<Double?>(null) }
    LaunchedEffect(fraction) { drag = null }
    val text = hexColor(theme.text)
    val muted = hexColor(theme.muted)
    val accent = hexColor(theme.accent)
    val border = hexColor(theme.border)
    val chrome = hexColor(theme.chrome)
    val pad = WindowInsets.systemBars.union(WindowInsets.displayCutout).asPaddingValues()
    val dir = LocalLayoutDirection.current
    val left = pad.calculateLeftPadding(dir)
    val right = pad.calculateRightPadding(dir)
    val shown = drag ?: fraction
    val labelSize = cappedSp(11f, LABEL_SCALE)
    val small = cappedSp(12f, LABEL_SCALE)

    AnimatedVisibility(
        visible,
        modifier = Modifier.align(Alignment.TopCenter),
        enter = fadeIn(tween(160)) + slideInVertically(tween(160)) { -it / 8 },
        exit = fadeOut(tween(120)) + slideOutVertically(tween(120)) { -it / 8 },
    ) {
        Row(
            Modifier
                .fillMaxWidth()
                .background(chrome)
                .edgeLine(border, top = false)
                .blockTouches()
                .padding(start = left + 8.dp, end = right + 8.dp, top = pad.calculateTopPadding() + 4.dp, bottom = 8.dp),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(4.dp),
        ) {
            Tap(a.onBack, Modifier.size(TARGET), label = "Back to library") { Icon("chevron-back", 24.dp, text) }
            Text(title, color = text, fontSize = 15.sp, fontWeight = FontWeight.SemiBold, textAlign = TextAlign.Center, maxLines = 1, overflow = TextOverflow.Ellipsis, modifier = Modifier.weight(1f).padding(start = TARGET))
            a.onFriends?.let { Tap(it, Modifier.size(TARGET), label = "Reading together") { Icon("people-outline", 24.dp, text) } }
            Tap(a.onListen, Modifier.size(TARGET), label = "Listen") { Icon("volume-high-outline", 24.dp, text) }
            Tap(a.onAuto, Modifier.size(TARGET), label = autoLabel) { Icon("play-circle-outline", 26.dp, text) }
        }
    }
    AnimatedVisibility(
        visible,
        modifier = Modifier.align(Alignment.BottomCenter),
        enter = fadeIn(tween(160)) + slideInVertically(tween(160)) { it / 8 },
        exit = fadeOut(tween(120)) + slideOutVertically(tween(120)) { it / 8 },
    ) {
        Column(
            Modifier
                .fillMaxWidth()
                .background(chrome)
                .edgeLine(border, top = true)
                .blockTouches()
                .padding(start = left + 18.dp, end = right + 18.dp, top = 4.dp, bottom = pad.calculateBottomPadding() + 8.dp),
        ) {
            Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                ChapterButton("play-skip-back-outline", "Previous chapter", text, a.onPrevChapter)
                Text(
                    (if (drag != null) chapterAt(shown) else chapter) ?: " ",
                    color = text,
                    fontSize = 14.sp,
                    fontWeight = FontWeight.SemiBold,
                    textAlign = TextAlign.Center,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                    modifier = Modifier.weight(1f),
                )
                ChapterButton("play-skip-forward-outline", "Next chapter", text, a.onNextChapter)
            }
            Slider(
                value = shown.toFloat(),
                onValueChange = { drag = it.toDouble() },
                onValueChangeFinished = { drag?.let(a.onSeek) },
                modifier = Modifier.fillMaxWidth().height(40.dp),
                colors = SliderDefaults.colors(thumbColor = accent, activeTrackColor = accent, inactiveTrackColor = border),
            )
            FlowRow(
                Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.spacedBy(12.dp, Alignment.End),
                verticalArrangement = Arrangement.Center,
            ) {
                // Where you are, as a button: tap to type a page to go to.
                Tap(a.onGoTo, Modifier.defaultMinSize(minHeight = TARGET).align(Alignment.CenterVertically), label = "Go to page") {
                    Row(
                        Modifier.background(accent.copy(alpha = 0.14f), RoundedCornerShape(50)).padding(start = 10.dp, end = 12.dp, top = 6.dp, bottom = 6.dp),
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(6.dp),
                    ) {
                        Icon("keypad-outline", 16.dp, accent)
                        Text(
                            (pageLabel?.let { "${it(shown)} · " } ?: "") + "${jsToFixed(shown * 100, 1)}%",
                            color = text,
                            fontSize = small,
                            fontWeight = FontWeight.SemiBold,
                            maxLines = 1,
                        )
                    }
                }
                // Beside it on two lines where it fits, else on a line of its own: never cut
                // short. Each part ("12 pages left in chapter", "3 h left") keeps to its own line.
                Text(
                    (if (drag != null) infoAt(shown) else info).replace(" · ", "\n"),
                    color = muted,
                    fontSize = small,
                    textAlign = TextAlign.End,
                    maxLines = 2,
                    modifier = Modifier.weight(1f).widthIn(min = 150.dp).align(Alignment.CenterVertically),
                )
            }
            Row(
                Modifier.fillMaxWidth().padding(top = 2.dp).edgeLine(border, top = true).padding(top = 10.dp),
                horizontalArrangement = Arrangement.SpaceAround,
            ) {
                Tool("list", "Contents", text, labelSize, a.onContents)
                Tool("search", "Search", text, labelSize, a.onSearch)
                Tool(if (bookmarked) "bookmark" else "bookmark-outline", "Bookmark", if (bookmarked) accent else text, labelSize, a.onBookmark)
                Tool("brush-outline", "Highlight", text, labelSize, a.onHighlight)
                Tool("text", "Display", text, labelSize, a.onDisplay)
            }
        }
    }
}

@Composable
private fun ChapterButton(icon: String, label: String, color: Color, onClick: (() -> Unit)?) {
    Tap(onClick ?: {}, Modifier.size(TARGET).alpha(if (onClick != null) 1f else 0.3f), enabled = onClick != null, label = label) {
        Icon(icon, 20.dp, color)
    }
}

@Composable
private fun Tool(icon: String, label: String, color: Color, size: androidx.compose.ui.unit.TextUnit, onClick: () -> Unit) {
    Tap(onClick, Modifier.widthIn(min = 58.dp).padding(vertical = 2.dp), label = label) {
        Column(horizontalAlignment = Alignment.CenterHorizontally) {
            Icon(icon, 24.dp, color)
            Text(label, color = color, fontSize = size, maxLines = 1, modifier = Modifier.padding(top = 3.dp))
        }
    }
}

/** A Dp from points in a Double. */
fun Double.pt(): Dp = this.toFloat().dp

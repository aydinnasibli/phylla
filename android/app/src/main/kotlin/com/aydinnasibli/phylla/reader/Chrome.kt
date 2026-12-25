// The bars shown over the page when you tap the middle of the screen.
package com.aydinnasibli.phylla.reader

import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.core.tween
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.slideInVertically
import androidx.compose.animation.slideOutVertically
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxScope
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.RowScope
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.asPaddingValues
import androidx.compose.foundation.layout.defaultMinSize
import androidx.compose.foundation.layout.displayCutout
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.offset
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.systemBars
import androidx.compose.foundation.layout.union
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.shape.CircleShape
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
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.LocalLayoutDirection
import androidx.compose.ui.platform.LocalView
import androidx.compose.ui.semantics.clearAndSetSemantics
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.aydinnasibli.phylla.core.library.Theme
import com.aydinnasibli.phylla.core.library.highlightLine
import com.aydinnasibli.phylla.core.reader.SliderStop
import com.aydinnasibli.phylla.core.reader.jsToFixed
import com.aydinnasibli.phylla.core.reader.stopAt
import com.aydinnasibli.phylla.platform.Haptics
import com.aydinnasibli.phylla.ui.HAIRLINE
import com.aydinnasibli.phylla.ui.Icon
import com.aydinnasibli.phylla.ui.RIBBON_RED
import com.aydinnasibli.phylla.ui.Tap
import com.aydinnasibli.phylla.ui.hexColor
import com.aydinnasibli.phylla.ui.highlightComposeColor

/** The tool labels share one row: they grow with the phone's text size only this far. */
private const val LABEL_SCALE = 1.3f
/** The least a button is to the finger, both ways. */
private val TARGET = 44.dp
private val SNAP = 10.dp
/** Where the slider's track starts: half its thumb in. */
private val SLIDER_INSET = 2.dp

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
    val onNotes: () -> Unit,
    val onDisplay: () -> Unit,
    val onHighlight: () -> Unit,
    val onSeek: (Double) -> Unit,
    /** The slider was let go at a note or bookmark. */
    val onStop: (SliderStop) -> Unit,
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
    /** Notes and bookmarks, on the slider. */
    stops: List<SliderStop>,
    /** How many highlights, notes and bookmarks there are. */
    kept: Int,
    /** Names the bookmark just added; null: none was. */
    onName: (() -> Unit)?,
    autoLabel: String,
    a: ChromeActions,
) {
    var drag by remember { mutableStateOf<Double?>(null) }
    var stopped by remember { mutableStateOf<SliderStop?>(null) }
    LaunchedEffect(fraction) { drag = null }
    val view = LocalView.current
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
        Column(horizontalAlignment = Alignment.CenterHorizontally) {
        if (onName != null) {
            Tap(onName, Modifier.padding(bottom = 12.dp).background(text, RoundedCornerShape(50)).heightIn(min = TARGET).padding(horizontal = 18.dp), label = "Bookmarked. Add a name") {
                Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    Icon("bookmark", 16.dp, chrome)
                    Text("Bookmarked · Add a name", color = chrome, fontSize = 15.sp, fontWeight = FontWeight.SemiBold, maxLines = 1)
                }
            }
        }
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
            BoxWithConstraints(Modifier.fillMaxWidth()) {
                // A drag stops at a note or bookmark this close to the finger.
                val within = (SNAP / maxWidth).toDouble()
                Column {
                    if (stops.isNotEmpty()) Stops(stops, theme.dark)
                    Slider(
                        value = shown.toFloat(),
                        onValueChange = {
                            val stop = stopAt(stops, it.toDouble(), within)
                            if (stop != null && stop != stopped) Haptics.select(view)
                            stopped = stop
                            drag = stop?.f ?: it.toDouble()
                        },
                        onValueChangeFinished = {
                            val stop = stopped
                            stopped = null
                            if (stop != null) a.onStop(stop) else drag?.let(a.onSeek)
                        },
                        modifier = Modifier.fillMaxWidth().height(40.dp),
                        colors = SliderDefaults.colors(thumbColor = accent, activeTrackColor = accent, inactiveTrackColor = border),
                    )
                }
            }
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
            ) {
                Tool("list", "Contents", text, labelSize, a.onContents)
                Tool("search", "Search", text, labelSize, a.onSearch)
                Tool("document-text-outline", "Notes", text, labelSize, a.onNotes, if (kept > 0) (if (kept > 99) "99+" else "$kept") else null, chrome)
                Tool(if (bookmarked) "bookmark" else "bookmark-outline", "Bookmark", if (bookmarked) accent else text, labelSize, a.onBookmark)
                Tool("brush-outline", "Highlight", text, labelSize, a.onHighlight)
                Tool("text", "Display", text, labelSize, a.onDisplay)
            }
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
private fun RowScope.Tool(icon: String, label: String, color: Color, size: androidx.compose.ui.unit.TextUnit, onClick: () -> Unit, badge: String? = null, badgeInk: Color = Color.Unspecified) {
    Tap(onClick, Modifier.weight(1f).heightIn(min = TARGET).padding(vertical = 2.dp), label = if (badge != null) "$label, $badge" else label) {
        Column(horizontalAlignment = Alignment.CenterHorizontally) {
            Box {
                Icon(icon, 24.dp, color)
                if (badge != null) {
                    Box(Modifier.offset(x = 15.dp, y = (-5).dp).defaultMinSize(16.dp, 16.dp).background(color, CircleShape).padding(horizontal = 4.dp), contentAlignment = Alignment.Center) {
                        Text(badge, color = badgeInk, fontSize = cappedSp(11f, 1f), lineHeight = cappedSp(16f, 1f), fontWeight = FontWeight.Bold, maxLines = 1, softWrap = false)
                    }
                }
            }
            Text(label, color = color, fontSize = size, maxLines = 1, softWrap = false, modifier = Modifier.padding(top = 3.dp))
        }
    }
}

/** Over the slider: a dot for each note, in its highlight's colour, and a ribbon for each bookmark. */
@Composable
private fun Stops(stops: List<SliderStop>, dark: Boolean) {
    Canvas(Modifier.fillMaxWidth().padding(top = 2.dp).height(13.dp).clearAndSetSemantics {}) {
        val inset = SLIDER_INSET.toPx()
        for (s in stops) {
            val x = inset + s.f.toFloat() * (size.width - 2 * inset)
            val color = s.color
            if (color == null) {
                val w = 8.dp.toPx()
                val ribbon = Path().apply {
                    moveTo(x - w / 2, 0f)
                    lineTo(x + w / 2, 0f)
                    lineTo(x + w / 2, size.height)
                    lineTo(x, size.height * 0.74f)
                    lineTo(x - w / 2, size.height)
                    close()
                }
                drawPath(ribbon, RIBBON_RED)
            } else {
                val at = Offset(x, size.height - 5.dp.toPx())
                drawCircle(highlightComposeColor(color, dark), 4.5.dp.toPx(), at)
                drawCircle(hexColor(highlightLine(color, dark)), 3.75.dp.toPx(), at, style = Stroke(1.5.dp.toPx()))
            }
        }
    }
}

/** A Dp from points in a Double. */
fun Double.pt(): Dp = this.toFloat().dp

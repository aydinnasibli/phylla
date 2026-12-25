// The reader: the book drawn as HTML in a WebView (page or scroll mode), with
// the page header and footer drawn natively around it. The browser lays out
// the text and turns the pages; the page selects text itself, with its own
// handles, so the phone never puts a menu of its own over a selection.
package com.aydinnasibli.phylla.reader

import com.aydinnasibli.phylla.ui.windowSizeDp
import android.os.SystemClock
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxScope
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ColumnScope
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.asPaddingValues
import androidx.compose.foundation.layout.displayCutout
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.offset
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.systemBars
import androidx.compose.foundation.layout.union
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.key
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.foundation.layout.size
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.toArgb
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.LocalLayoutDirection
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.compose.ui.viewinterop.AndroidView
import com.aydinnasibli.phylla.core.library.ReadMode
import com.aydinnasibli.phylla.core.library.ReaderSettings
import com.aydinnasibli.phylla.core.reader.BookData
import com.aydinnasibli.phylla.core.reader.jsToFixed
import com.aydinnasibli.phylla.core.reader.web.FOOTER
import com.aydinnasibli.phylla.core.reader.web.HEADER
import com.aydinnasibli.phylla.core.reader.web.META_SCALE
import com.aydinnasibli.phylla.core.reader.web.toolBar
import com.aydinnasibli.phylla.ui.RIBBON_RED
import com.aydinnasibli.phylla.ui.RibbonShape
import com.aydinnasibli.phylla.ui.Tap
import com.aydinnasibli.phylla.ui.hexColor
import kotlinx.coroutines.delay
import java.io.File
import kotlin.math.ceil
import kotlin.math.roundToInt

/** Height of scroll mode's strip with the place read (above the bottom inset). */
const val SCROLL_BADGE = 26.0
/** The strip fades in above, so a line going under it isn't cut off sharply. */
private val FADE = listOf(0.25f, 0.5f, 0.75f)
private const val FADE_STEP = 4
/** Laid out for another width (the phone turned): the page is covered until it's drawn for this one, or this long at most. */
private const val COVER_MS = 10_000L

/** How long a change in the window's height or the insets must hold before the book is laid out for it. */
private const val SETTLE_MS = 300L
/** After the system bars go, their insets take a while to go too, in steps: what they are in between isn't taken until this long after. */
private const val BARS_GONE_MS = 1000L

private class AreaState(now: Area) {
    var area by mutableStateOf(now)
    var settled by mutableStateOf(false)
    /** A rotation (or the like) was laid out for at once; what comes with it is still arriving. */
    var turning by mutableStateOf(false)
    var barsGone = 0L
    var barsWere: Boolean? = null
}

data class ReadingArea(val area: Area, val settled: Boolean, val steady: Boolean)

/** The reader's own size and the safe-area insets now (the system bars as they are, and any cutout; not the keyboard). */
@Composable
fun liveArea(width: Dp, height: Dp): Area {
    val pad = WindowInsets.systemBars.union(WindowInsets.displayCutout).asPaddingValues()
    val dir = LocalLayoutDirection.current
    return Area(
        width.value,
        height.value,
        pad.calculateTopPadding().value,
        pad.calculateBottomPadding().value,
        pad.calculateLeftPadding(dir).value,
        pad.calculateRightPadding(dir).value,
    )
}

/**
 * The size and safe-area insets the book is laid out for. The system bars
 * are hidden as the reader opens and shown with the menu, which changes the
 * insets; laying the book out again for that would move the text and change
 * the page numbers. So a change of width (rotation, split screen, a fold) is
 * taken at once, any other only once it has held for a moment with the bars
 * hidden (longer just after they went: their insets go in steps). A sheet
 * counts as the menu does: its keyboard brings the navigation bar with it.
 * `settled`: the area has held since the reader opened. `steady`: nothing is
 * still settling (the insets that come a moment after a rotation).
 */
@Composable
fun rememberReadingArea(barsMayShow: Boolean, now: Area): ReadingArea {
    val s = remember { AreaState(now) }
    val latest = remember { arrayOf(now) }
    latest[0] = now
    val across = now.width != s.area.width
    if (across) {
        // Taken at once (state written while drawing is read again in this same pass).
        s.area = now
        s.turning = true
    }
    val area = s.area
    val changed = !across && (now.height != area.height || now.top != area.top || now.bottom != area.bottom || now.left != area.left || now.right != area.right)
    LaunchedEffect(barsMayShow, changed, s.settled, s.turning, now.height, now.top, now.bottom, now.left, now.right) {
        val was = s.barsWere
        if (was == true && !barsMayShow) s.barsGone = SystemClock.uptimeMillis()
        s.barsWere = barsMayShow
        if (barsMayShow || (s.settled && !changed && !s.turning)) return@LaunchedEffect
        delay(maxOf(SETTLE_MS, s.barsGone + BARS_GONE_MS - SystemClock.uptimeMillis()))
        s.area = latest[0]
        s.settled = true
        s.turning = false
    }
    return ReadingArea(area, s.settled, s.settled && !s.turning && !(changed && !barsMayShow))
}

private fun isWide(w: Float, h: Float) = w > h

/** The page, with its header and footer, laid out for `props.area`. */
@Composable
fun WebReader(
    ctl: PageController,
    props: PageProps,
    book: BookData,
    bookDir: File,
    title: String,
    bookmarked: Boolean,
    footerRight: String,
) {
    val settings = props.settings
    val theme = props.theme
    val area = props.area
    val mode = settings.mode
    val page = mode == ReadMode.PAGE
    val frame = remember(props.area, settings) { frameOf(props) }
    val bg = hexColor(theme.bg)
    val muted = hexColor(theme.muted)

    // Covered while laid out for another width: until the page draws for this one (or COVER_MS at most).
    val geometry = "${mode.code}|${frame.width}"
    val win = windowSizeDp()
    val turningOver = isWide(win.width.value, win.height.value) != isWide(area.width, area.height)
    val waitingFor = if (ctl.drawnFor != geometry || turningOver) "$geometry|$turningOver" else null
    var gaveUp by remember { mutableStateOf<String?>(null) }
    LaunchedEffect(waitingFor) {
        if (waitingFor == null) return@LaunchedEffect
        delay(COVER_MS)
        gaveUp = waitingFor
    }
    val covered = waitingFor != null && gaveUp != waitingFor

    val shownAt = ctl.shownAt
    val info = ctl.pageInfo
    val chapter = book.chapterAt(shownAt.b)?.t
    val pct = jsToFixed(book.fraction(shownAt) * 100, 1)
    val pageText = info?.let { "${if (it.last > it.page) "${it.page}–${it.last}" else "${it.page}"} of ${if (it.approx) "~" else ""}${it.total} · " } ?: ""
    val preparing = "preparing ${(book.progress * 100).roundToInt()}%"
    val waitingForPlace = !book.complete && props.start.b >= book.totalBlocks
    val below = if (!page && props.marking) toolBar(area.top.toDouble(), ReadMode.SCROLL).height.toFloat() else 0f
    // Header and footer text grows with the phone's text size only so far.
    val density = LocalDensity.current
    val metaSize = (12 * minOf(META_SCALE.toFloat(), density.fontScale) / density.fontScale).sp
    val meta = TextStyle(color = muted, fontSize = metaSize)
    val side = ceil(64 * minOf(META_SCALE, maxOf(1.0, density.fontScale.toDouble()))).dp

    Box(Modifier.fillMaxSize().background(bg)) {
        Column(Modifier.fillMaxSize()) {
            Spacer(Modifier.height(if (page) area.top.dp else below.dp))
            PageHeader(page, frame.left.toFloat(), frame.right.toFloat(), settings, side, meta, chapter ?: title)
            Box(if (page) Modifier.fillMaxWidth().height(frame.height.toFloat().dp) else Modifier.fillMaxWidth().weight(1f)) {
                WebHost(ctl, bookDir, bg.toArgb(), page)
                val broken = ctl.broken
                if (broken != null) {
                    Overlay(bg) {
                        Text(broken, color = hexColor(theme.text), fontSize = 16.sp, textAlign = TextAlign.Center)
                        Tap(ctl::tryAgain, Modifier.padding(top = 16.dp).background(hexColor(theme.accent), RoundedCornerShape(10.dp)).padding(horizontal = 20.dp, vertical = 12.dp), label = "Try again") {
                            Text("Try again", color = androidx.compose.ui.graphics.Color.White, fontSize = 16.sp, fontWeight = FontWeight.SemiBold)
                        }
                    }
                } else if (waitingForPlace) {
                    Overlay(bg) {
                        Text("Preparing the book up to where you left off… ${(book.progress * 100).roundToInt()}%", color = muted, textAlign = TextAlign.Center)
                    }
                }
            }
            PageFooter(page, frame.left.toFloat(), frame.right.toFloat(), meta, if (book.complete) "$pageText$pct%" else "$pageText$pct% · $preparing", footerRight)
            Spacer(Modifier.height(if (page) area.bottom.dp else 0.dp))
        }
        if (!page) ScrollStrip(area, bg, muted, settings, "$pct%${if (book.complete) "" else " · $preparing"}${if (footerRight.isNotEmpty()) " · $footerRight" else ""}")
        // A ribbon hanging from the top of a bookmarked page. Scrolling, text goes under it: it stays in the margin then.
        if (bookmarked && !props.marking) {
            val wide = if (page) 18.0 else (settings.margin - 6).coerceIn(5.0, 14.0)
            Box(
                Modifier
                    .align(Alignment.TopEnd)
                    .padding(end = (area.right + if (page) 12 else 3).dp)
                    .size(wide.dp, (area.top + HEADER.toFloat() - 4).dp)
                    .background(RIBBON_RED, RibbonShape)
                    .semantics { contentDescription = "Bookmarked page" },
            )
        }
        // The page's colour until the text is drawn for this size (taps wait too). Not over a message.
        if (covered && ctl.broken == null && !waitingForPlace) {
            Box(Modifier.fillMaxSize().background(bg).then(Modifier.blockTouches()))
        }
    }
}

@Composable
private fun BoxScope.Overlay(bg: androidx.compose.ui.graphics.Color, content: @Composable ColumnScope.() -> Unit) {
    Column(
        Modifier.matchParentSize().background(bg).blockTouches().padding(horizontal = 24.dp),
        horizontalAlignment = Alignment.CenterHorizontally,
        verticalArrangement = Arrangement.Center,
        content = content,
    )
}

/** The WebView keeps its place while the mode changes: switching modes doesn't make a new one. */
@Composable
private fun WebHost(ctl: PageController, bookDir: File, background: Int, page: Boolean) {
    if (ctl.broken != null) return
    key(ctl.webKey) {
        AndroidView(
            factory = { context -> makePageWebView(context, bookDir, ctl, background) },
            modifier = Modifier.fillMaxSize(),
            update = {
                it.setBackgroundColor(background)
                it.scrollLocked = page
            },
            onRelease = ::releasePageWebView,
        )
    }
}

@Composable
private fun PageHeader(
    shown: Boolean,
    left: Float,
    right: Float,
    settings: ReaderSettings,
    side: Dp,
    meta: TextStyle,
    title: String,
) {
    if (!shown) return
    // Clock, chapter, battery; the right edge is kept clear for the bookmark ribbon.
    Box(Modifier.fillMaxWidth().height(HEADER.toFloat().dp)) {
        Row(
            Modifier.fillMaxSize().padding(start = (left + if (settings.showClock) 0f else 22f).dp, end = (right + 22f).dp),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            if (settings.showClock) {
                Box(Modifier.width(side)) { Text(rememberClock(), style = meta, maxLines = 1) }
            }
            Text(title, style = meta, maxLines = 1, overflow = TextOverflow.Ellipsis, textAlign = TextAlign.Center, modifier = Modifier.weight(1f))
            if (settings.showClock) {
                Box(Modifier.width(side), contentAlignment = Alignment.CenterEnd) {
                    Battery(meta.color, { Text(it, style = meta, maxLines = 1) })
                }
            }
        }
    }
}

@Composable
private fun PageFooter(shown: Boolean, left: Float, right: Float, meta: TextStyle, place: String, footerRight: String) {
    if (!shown) return
    Row(
        Modifier.fillMaxWidth().height(FOOTER.toFloat().dp).padding(start = left.dp, end = right.dp),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.SpaceBetween,
    ) {
        Text(place, style = meta, maxLines = 1)
        Text(footerRight, style = meta, maxLines = 1, overflow = TextOverflow.Ellipsis, textAlign = TextAlign.End, modifier = Modifier.padding(start = 12.dp).weight(1f, fill = false))
    }
}

/** Scroll mode: the place read, on a strip of the page's colour at the bottom that the text goes under. */
@Composable
private fun BoxScope.ScrollStrip(area: Area, bg: androidx.compose.ui.graphics.Color, muted: androidx.compose.ui.graphics.Color, settings: ReaderSettings, text: String) {
    val h = (area.bottom + SCROLL_BADGE.toFloat()).dp
    Box(Modifier.align(Alignment.BottomStart).fillMaxWidth().height(h)) {
        FADE.forEachIndexed { i, o ->
            Box(
                Modifier
                    .fillMaxWidth()
                    .height(FADE_STEP.dp)
                    .offset(y = (-FADE_STEP * (FADE.size - i)).dp)
                    .background(bg.copy(alpha = o)),
            )
        }
        Box(Modifier.matchParentSize().background(bg))
        Row(
            Modifier.align(Alignment.TopEnd).padding(top = 6.dp, end = (12 + area.right).dp).widthIn(max = (area.width - 24).coerceAtLeast(0f).dp),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            val style = TextStyle(color = muted, fontSize = 12.sp)
            if (settings.showClock) {
                Text("${rememberClock()} · ", style = style, maxLines = 1)
                Battery(muted, { Text("$it · ", style = style, maxLines = 1) }, glyphHeight = 9.dp)
            }
            Text(text, style = style, maxLines = 1, overflow = TextOverflow.Ellipsis)
        }
    }
}

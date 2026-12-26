// What's drawn over the page besides the menu: the tap-zone guide, the chip
// back to where you were, the auto reading bar, the highlight tool's bar and
// the menu over selected text.
package com.aydinnasibli.phylla.reader

import androidx.compose.animation.core.Animatable
import androidx.compose.animation.core.LinearEasing
import androidx.compose.animation.core.LinearOutSlowInEasing
import androidx.compose.animation.core.tween
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.interaction.collectIsPressedAsState
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxScope
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.asPaddingValues
import androidx.compose.foundation.layout.defaultMinSize
import androidx.compose.foundation.layout.displayCutout
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.offset
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.systemBars
import androidx.compose.foundation.layout.union
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.alpha
import androidx.compose.ui.draw.rotate
import androidx.compose.ui.draw.shadow
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.TransformOrigin
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.layout.onSizeChanged
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.LocalLayoutDirection
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.selected
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.aydinnasibli.phylla.core.library.HighlightColor
import com.aydinnasibli.phylla.core.library.Theme
import com.aydinnasibli.phylla.core.reader.PageTimer
import com.aydinnasibli.phylla.core.reader.TAP_EDGE
import com.aydinnasibli.phylla.core.reader.web.PageCaret
import com.aydinnasibli.phylla.ui.Action
import com.aydinnasibli.phylla.ui.AlertButton
import com.aydinnasibli.phylla.ui.Alerts
import com.aydinnasibli.phylla.ui.ButtonStyle
import com.aydinnasibli.phylla.ui.Dialogs
import com.aydinnasibli.phylla.ui.HAIRLINE
import com.aydinnasibli.phylla.ui.Icon
import com.aydinnasibli.phylla.ui.Tap
import com.aydinnasibli.phylla.ui.hexColor
import com.aydinnasibli.phylla.ui.highlightComposeColor
import com.aydinnasibli.phylla.ui.onAccent
import kotlinx.coroutines.delay
import kotlin.math.abs
import kotlin.math.ceil
import kotlin.math.sqrt

@Composable
private fun safePad() = WindowInsets.systemBars.union(WindowInsets.displayCutout).asPaddingValues()

// ---------- the tap-zone guide ----------

/** Shown once, the first time a book is read in page mode: where to tap. */
@Composable
fun TapZones(theme: Theme, tapForward: Boolean, onDismiss: () -> Unit) {
    val labelSize = cappedSp(15f, 1.3f)
    Box(
        Modifier
            .fillMaxSize()
            .clickable(remember { MutableInteractionSource() }, null, onClick = onDismiss)
            .semantics { contentDescription = "Got it" },
    ) {
        Row(Modifier.fillMaxSize()) {
            @Composable
            fun zone(weight: Float, icon: String, label: String, tint: Color) {
                Column(
                    Modifier.weight(weight).fillMaxHeight().background(tint).padding(horizontal = 6.dp),
                    horizontalAlignment = Alignment.CenterHorizontally,
                    verticalArrangement = Arrangement.spacedBy(8.dp, Alignment.CenterVertically),
                ) {
                    Icon(icon, 30.dp, Color.White)
                    Text(label, color = Color.White, fontSize = labelSize, fontWeight = FontWeight.SemiBold, textAlign = TextAlign.Center, maxLines = 2)
                }
            }
            val edge = TAP_EDGE.toFloat()
            zone(edge, if (tapForward) "arrow-forward" else "arrow-back", if (tapForward) "Next\npage" else "Previous\npage", Color(0x8C000000))
            Box(Modifier.width(HAIRLINE).fillMaxHeight().background(Color(0x80FFFFFF)))
            zone(1 - 2 * edge, "menu", "Menu", Color(0x61000000))
            Box(Modifier.width(HAIRLINE).fillMaxHeight().background(Color(0x80FFFFFF)))
            zone(edge, "arrow-forward", "Next\npage", Color(0x8C000000))
        }
        Box(
            Modifier
                .align(Alignment.BottomCenter)
                .padding(start = 24.dp, end = 24.dp, bottom = 60.dp)
                .fillMaxWidth()
                .background(hexColor(theme.chrome), RoundedCornerShape(14.dp))
                .padding(14.dp),
        ) {
            Text(
                "Tap a side to turn the page, or swipe. Tap anywhere to start reading.",
                color = hexColor(theme.text),
                fontSize = 15.sp,
                textAlign = TextAlign.Center,
                modifier = Modifier.fillMaxWidth(),
            )
        }
    }
}

// ---------- the chip back ----------

/** "Back to page 34": shown after a jump, to return to where you were reading. Also "Finished" at the end of a book. */
@Composable
fun BoxScope.BackChip(label: String, theme: Theme, onPress: () -> Unit, onDismiss: () -> Unit, icon: String = "arrow-undo", solid: Boolean = false) {
    // A friend's note stands out from the chips that lead back.
    val bg = hexColor(if (solid) theme.text else theme.chrome)
    val ink = hexColor(if (solid) theme.chrome else theme.text)
    val pad = safePad()
    val dir = LocalLayoutDirection.current
    val shape = RoundedCornerShape(20.dp)
    Row(
        Modifier
            .align(Alignment.BottomStart)
            .padding(start = pad.calculateLeftPadding(dir) + 16.dp, bottom = pad.calculateBottomPadding() + 40.dp)
            .shadow(4.dp, shape)
            .background(bg, shape)
            .border(HAIRLINE, if (solid) bg else hexColor(theme.border), shape)
            .blockTouches()
            .padding(start = 12.dp, end = 6.dp, top = 7.dp, bottom = 7.dp),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(8.dp),
    ) {
        Tap(onPress, label = label) {
            Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                Icon(icon, 16.dp, if (solid) ink else hexColor(theme.accent))
                Text(label, color = ink, fontSize = 14.sp, fontWeight = FontWeight.SemiBold)
            }
        }
        Tap(onDismiss, Modifier.padding(2.dp), label = "Dismiss") { Icon("close", 16.dp, if (solid) ink else hexColor(theme.muted)) }
    }
}

// ---------- auto reading ----------

/** Auto page turn / auto-scroll: speed, pause/resume, stop, and (page mode) a line filling up until the next page turns. */
@Composable
fun BoxScope.AutoBar(
    theme: Theme,
    bottom: Float,
    wpm: Int,
    running: Boolean,
    pageTimer: PageTimer?,
    onSlower: () -> Unit,
    onFaster: () -> Unit,
    onToggle: () -> Unit,
    onStop: () -> Unit,
) {
    val fill = remember { Animatable(0f) }
    LaunchedEffect(pageTimer?.n) {
        val t = pageTimer ?: return@LaunchedEffect
        fill.snapTo(0f)
        fill.animateTo(1f, tween(t.ms.toInt(), easing = LinearEasing))
    }
    val text = hexColor(theme.text)
    val shape = RoundedCornerShape(26.dp)

    @Composable
    fun btn(icon: String, label: String, onClick: () -> Unit, size: Int = 22) {
        Tap(onClick, Modifier.defaultMinSize(44.dp, 44.dp), label = label) { Icon(icon, size.dp, text) }
    }
    Box(
        Modifier
            .align(Alignment.BottomCenter)
            .padding(bottom = bottom.dp)
            .alpha(if (running) 0.75f else 1f)
            .shadow(4.dp, shape)
            .background(hexColor(theme.chrome), shape)
            .border(HAIRLINE, hexColor(theme.border), shape)
            .blockTouches(),
    ) {
        Row(Modifier.padding(horizontal = 10.dp, vertical = 0.dp), verticalAlignment = Alignment.CenterVertically) {
            btn("remove", "Slower", onSlower)
            Text(
                "$wpm wpm",
                color = text,
                fontSize = 14.sp,
                fontWeight = FontWeight.SemiBold,
                textAlign = TextAlign.Center,
                modifier = Modifier.widthIn(min = 70.dp).semantics { contentDescription = "$wpm words per minute" },
            )
            btn("add", "Faster", onFaster)
            btn(if (running) "pause" else "play", if (running) "Pause" else "Resume", onToggle, 24)
            btn("close", "Stop", onStop)
        }
        if (pageTimer != null) {
            Box(
                Modifier
                    .align(Alignment.BottomCenter)
                    .padding(start = 22.dp, end = 22.dp, bottom = 3.dp)
                    .fillMaxWidth()
                    .height(2.dp)
                    .background(hexColor(theme.border), RoundedCornerShape(1.dp)),
            ) {
                Box(
                    Modifier
                        .fillMaxSize()
                        .graphicsLayer {
                            scaleX = fill.value
                            transformOrigin = TransformOrigin(0f, 0.5f)
                        }
                        .background(hexColor(theme.accent)),
                )
            }
        }
    }
}

// ---------- listening ----------

/** Listen mode: a sentence back or on, pause, the speed, the voice, and stop. */
@Composable
fun BoxScope.ListenBar(theme: Theme, bottom: Float, listener: Listener) {
    val playing = listener.playing == true
    val text = hexColor(theme.text)
    val shape = RoundedCornerShape(26.dp)

    @Composable
    fun btn(icon: String, label: String, size: Int = 20, onClick: () -> Unit) {
        Tap(onClick, Modifier.defaultMinSize(44.dp, 44.dp), label = label) { Icon(icon, size.dp, text) }
    }
    // Only a wait long enough to wonder about is told.
    var slow by remember { mutableStateOf(false) }
    LaunchedEffect(listener.waiting, playing) {
        slow = false
        if (listener.waiting && playing) {
            delay(900)
            slow = true
        }
    }
    Column(
        Modifier
            .align(Alignment.BottomCenter)
            .padding(bottom = bottom.dp)
            .shadow(4.dp, shape)
            .background(hexColor(theme.chrome), shape)
            .border(HAIRLINE, hexColor(theme.border), shape)
            .blockTouches()
            .padding(horizontal = 10.dp),
        horizontalAlignment = Alignment.CenterHorizontally,
    ) {
        Row(verticalAlignment = Alignment.CenterVertically) {
            btn("play-skip-back-outline", "Previous sentence") { listener.skip(-1) }
            btn(if (playing) "pause" else "play", if (playing) "Pause" else "Resume", 24, listener::toggle)
            btn("play-skip-forward-outline", "Next sentence") { listener.skip(1) }
            Tap(
                { Dialogs.showActions("Speed", LISTEN_SPEEDS.map { s -> Action(speedLabel(s), checked = s == listener.speed) { listener.pickSpeed(s) } }) },
                Modifier.defaultMinSize(52.dp, 44.dp),
                label = "Speed, ${speedLabel(listener.speed)}",
            ) { Text(speedLabel(listener.speed), color = text, fontSize = 14.sp, fontWeight = FontWeight.SemiBold) }
            btn("options-outline", "Voice") { pickVoice(listener) }
            btn("close", "Stop listening", 22, listener::stop)
        }
        val getting = Voices.progress
        val note = when {
            getting != null -> "Getting a more natural voice, ${(getting * 100).toInt()}%"
            slow -> "One moment…"
            else -> null
        }
        if (note != null) Text(note, color = hexColor(theme.muted), fontSize = 13.sp, modifier = Modifier.padding(start = 8.dp, end = 8.dp, bottom = 9.dp))
    }
}

/** Phylla's own voice first, then the phone's. */
private fun pickVoice(listener: Listener) {
    val own = when {
        !listener.naturalOffered -> emptyList()
        Voices.progress != null -> listOf(Action("Stop getting $NATURAL_VOICE", "close") { Voices.stopFetching() })
        Voices.ready -> listOf(
            Action("$NATURAL_VOICE, natural", checked = listener.natural) { listener.pickNatural() },
            Action("Delete $NATURAL_VOICE (${Voices.size})", "trash-outline", destructive = true) {
                Alerts.alert(
                    "Delete $NATURAL_VOICE?",
                    "Listening goes on with the phone’s voice. You can get $NATURAL_VOICE again from this menu.",
                    listOf(AlertButton("Cancel", ButtonStyle.CANCEL), AlertButton("Delete", ButtonStyle.DESTRUCTIVE) { listener.deleteNatural() }),
                )
            },
        )
        else -> listOf(Action("Get $NATURAL_VOICE, a more natural voice (${Voices.size})", "cloud-download-outline") { listener.pickNatural() })
    }
    // Android's voices have no names people would know: numbered within their country.
    val seen = HashMap<String, Int>()
    val phone = listener.voices().map { v ->
        val country = v.locale.displayCountry.ifEmpty { v.locale.displayLanguage }
        val n = (seen[country] ?: 0) + 1
        seen[country] = n
        Action("$country $n", checked = !listener.natural && v.name == listener.voice) { listener.pickVoice(v) }
    }
    Dialogs.showActions("Voice", own + phone)
}

// ---------- the highlight tool's bar ----------

/**
 * The highlight tool's bar, across the top of the screen while it's on: over
 * the page's header (see toolBar), so no text is under it. Its buttons are
 * drawn in the row at its foot and touched from higher up (`reach`).
 */
@Composable
fun BoxScope.HighlightBar(
    theme: Theme,
    height: Float,
    row: Float,
    reach: Float,
    left: Float,
    right: Float,
    color: HighlightColor,
    made: Boolean,
    hasNote: Boolean,
    onColor: (HighlightColor) -> Unit,
    onNote: () -> Unit,
    onCopy: () -> Unit,
    onRemove: () -> Unit,
    onDone: () -> Unit,
) {
    val text = hexColor(theme.text)

    @Composable
    fun target(label: String, onClick: () -> Unit, isSelected: Boolean? = null, content: @Composable () -> Unit) {
        Box(
            Modifier
                .width(44.dp)
                .fillMaxHeight()
                .tapArea(onClick, label, isSelected),
            contentAlignment = Alignment.BottomCenter,
        ) {
            Box(Modifier.height(row.dp), contentAlignment = Alignment.Center) { content() }
        }
    }
    Box(
        Modifier
            .align(Alignment.TopCenter)
            .fillMaxWidth()
            .height(height.dp)
            .background(hexColor(theme.chrome))
            .edgeLine(hexColor(theme.border), top = false)
            .blockTouches()
            .padding(start = (left + 8).dp, end = (right + 8).dp),
        contentAlignment = Alignment.BottomCenter,
    ) {
        Row(Modifier.widthIn(max = 480.dp).fillMaxWidth().height(reach.dp), verticalAlignment = Alignment.Bottom) {
            for (c in HighlightColor.entries) {
                target("Highlight colour ${c.code}", { onColor(c) }, c == color) {
                    Box(
                        Modifier
                            .size(22.dp)
                            .background(highlightComposeColor(c, theme.dark), CircleShape)
                            .border(2.dp, if (c == color) text else Color.Transparent, CircleShape),
                    )
                }
            }
            Row(Modifier.weight(1f).fillMaxHeight(), horizontalArrangement = Arrangement.Center, verticalAlignment = Alignment.Bottom) {
                if (made) {
                    target(if (hasNote) "Edit note" else "Note", onNote) { Icon(if (hasNote) "create" else "create-outline", 20.dp, text) }
                    target("Copy", onCopy) { Icon("copy-outline", 20.dp, text) }
                    target("Remove", onRemove) { Icon("trash-outline", 20.dp, text) }
                } else {
                    Box(Modifier.weight(1f).height(row.dp).padding(horizontal = 4.dp), contentAlignment = Alignment.Center) {
                        Text(
                            "Tap or drag over text to highlight",
                            color = hexColor(theme.muted),
                            fontSize = cappedSp(11f, 1.1f),
                            lineHeight = 13.sp,
                            textAlign = TextAlign.Center,
                            maxLines = 2,
                        )
                    }
                }
            }
            Box(Modifier.fillMaxHeight().padding(start = 4.dp).tapArea(onDone, "Done highlighting"), contentAlignment = Alignment.BottomCenter) {
                Box(Modifier.height(row.dp), contentAlignment = Alignment.Center) {
                    Box(Modifier.height(26.dp).background(hexColor(theme.accent), RoundedCornerShape(13.dp)).padding(horizontal = 12.dp), contentAlignment = Alignment.Center) {
                        Text("Done", color = onAccent(theme), fontWeight = FontWeight.SemiBold, fontSize = cappedSp(13f, 1.2f))
                    }
                }
            }
        }
    }
}

/** A button's whole box as its target (taller than what's drawn: the reach). */
@Composable
private fun Modifier.tapArea(onClick: () -> Unit, label: String, isSelected: Boolean? = null): Modifier {
    val source = remember { MutableInteractionSource() }
    val pressed by source.collectIsPressedAsState()
    return this
        .alpha(if (pressed) 0.7f else 1f)
        .clickable(source, null, role = Role.Button, onClick = onClick)
        .semantics {
            contentDescription = label
            if (isSelected != null) selected = isSelected
        }
}

// ---------- the menu over selected text ----------

/** The bar's height: each item is a full-size target for the finger. */
private const val MENU_HEIGHT = 44f
/** The arrow is a square turned 45°, centred on the bar's edge; its tip sticks out this far. */
private const val SIDE = 12f
private val ARROW = ceil(SIDE * sqrt(0.5)).toFloat()
/** Room for a handle's knob between the text and the arrow. */
private const val KNOB_ROOM = 18f
private const val EDGE = 8f
private val MENU_BG = Color(0xFF1C1C1E)

/**
 * Copy, Look Up, Translate, Share in a dark rounded bar, with an arrow
 * pointing at the selection: above it, or below it near the top of the
 * screen. `width`/`height`: the reader's size; carets in its coordinates.
 */
@Composable
fun BoxScope.SelectionMenu(
    start: PageCaret?,
    end: PageCaret?,
    width: Float,
    height: Float,
    canLookUp: Boolean,
    onCopy: () -> Unit,
    onLookUp: () -> Unit,
    onTranslate: () -> Unit,
    onShare: () -> Unit,
) {
    val first = start ?: end ?: return
    val pad = safePad()
    val dir = LocalLayoutDirection.current
    val density = LocalDensity.current
    var menuWidth by remember { mutableIntStateOf(0) }
    // Out of its arrow, once its width is known and it is in its place.
    val grown = remember { Animatable(0f) }
    LaunchedEffect(menuWidth > 0) { if (menuWidth > 0) grown.animateTo(1f, tween(100, easing = LinearOutSlowInEasing)) }
    val mw = with(density) { menuWidth.toDp().value }

    // Over the middle of the selection when it's on one line; over the middle of the text otherwise.
    val oneLine = start != null && end != null && abs(start.y - end.y) < 1
    val anchorX = (if (oneLine) (start.x + end.x) / 2 else if (start != null && end != null) width / 2.0 else first.x).toFloat()
    val minLeft = pad.calculateLeftPadding(dir).value + EDGE
    val maxLeft = width - pad.calculateRightPadding(dir).value - EDGE - mw
    val left = maxOf(minLeft, minOf(maxLeft, anchorX - mw / 2))
    val arrowX = maxOf(14f, minOf(mw - 14f, anchorX - left))
    val aboveTop = (start ?: first).y.toFloat() - KNOB_ROOM - ARROW - MENU_HEIGHT
    val above = aboveTop >= pad.calculateTopPadding().value + EDGE
    val last = end ?: first
    val top = if (above) aboveTop else minOf((last.y + last.h).toFloat() + KNOB_ROOM + ARROW, height - pad.calculateBottomPadding().value - MENU_HEIGHT - EDGE)

    val items = buildList {
        add("Copy" to onCopy)
        if (canLookUp) add("Look Up" to onLookUp)
        add("Translate" to onTranslate)
        add("Share" to onShare)
    }
    Box(
        Modifier
            .offset(left.dp, top.dp)
            .graphicsLayer {
                alpha = grown.value
                scaleX = 0.92f + 0.08f * grown.value
                scaleY = scaleX
                transformOrigin = TransformOrigin(if (mw > 0) arrowX / mw else 0.5f, if (above) 1f else 0f)
            }
            .onSizeChanged { menuWidth = it.width },
    ) {
        // Half hidden behind the bar: the arrow.
        Box(
            Modifier
                .offset((arrowX - SIDE / 2).dp, (if (above) MENU_HEIGHT - SIDE / 2 else -SIDE / 2).dp)
                .size(SIDE.dp)
                .rotate(45f)
                .background(MENU_BG, RoundedCornerShape(2.dp)),
        )
        Row(
            Modifier
                .height(MENU_HEIGHT.dp)
                .shadow(8.dp, RoundedCornerShape(10.dp))
                .background(MENU_BG, RoundedCornerShape(10.dp)),
        ) {
            items.forEachIndexed { i, (label, onClick) ->
                if (i > 0) Box(Modifier.padding(vertical = 9.dp).width(HAIRLINE).fillMaxHeight().background(Color(0x47FFFFFF)))
                MenuItem(label, i == 0, i == items.size - 1, onClick)
            }
        }
    }
}

@Composable
private fun MenuItem(label: String, first: Boolean, last: Boolean, onClick: () -> Unit) {
    val source = remember { MutableInteractionSource() }
    val pressed by source.collectIsPressedAsState()
    val shape = RoundedCornerShape(topStart = if (first) 10.dp else 0.dp, bottomStart = if (first) 10.dp else 0.dp, topEnd = if (last) 10.dp else 0.dp, bottomEnd = if (last) 10.dp else 0.dp)
    Box(
        Modifier
            .fillMaxHeight()
            .background(if (pressed) Color(0xFF3A3A3C) else Color.Transparent, shape)
            .clickable(source, null, role = Role.Button, onClick = onClick)
            .padding(horizontal = 13.dp),
        contentAlignment = Alignment.Center,
    ) {
        Text(label, color = Color.White, fontSize = cappedSp(15f, 1.2f), fontWeight = FontWeight.Medium, letterSpacing = (-0.2).sp, maxLines = 1)
    }
}

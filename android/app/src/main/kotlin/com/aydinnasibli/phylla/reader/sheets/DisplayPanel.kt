// The "Display" panel: slides up over the bottom of the page and changes
// reading settings live. Settings are global and saved immediately. While a
// slider is dragged the reader shows the text redrawn with each value
// (onSlide); the value is saved, and pages laid out, when it is released.
package com.aydinnasibli.phylla.reader.sheets

import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.core.tween
import androidx.compose.animation.slideInVertically
import androidx.compose.animation.slideOutVertically
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.asPaddingValues
import androidx.compose.foundation.layout.defaultMinSize
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.safeDrawing
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.Slider
import androidx.compose.material3.SliderDefaults
import androidx.compose.material3.Switch
import androidx.compose.material3.SwitchDefaults
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.key
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.shadow
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalLayoutDirection
import androidx.compose.ui.platform.LocalView
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.selected
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.aydinnasibli.phylla.PhyllaApp
import com.aydinnasibli.phylla.core.library.BG_SWATCHES
import com.aydinnasibli.phylla.core.library.FONTS
import com.aydinnasibli.phylla.core.library.FONT_SIZE
import com.aydinnasibli.phylla.core.library.LETTER_SPACING
import com.aydinnasibli.phylla.core.library.LINE_SPACING
import com.aydinnasibli.phylla.core.library.MARGIN
import com.aydinnasibli.phylla.core.library.PARA_SPACING
import com.aydinnasibli.phylla.core.library.PageTurn
import com.aydinnasibli.phylla.core.library.Range
import com.aydinnasibli.phylla.core.library.ReadMode
import com.aydinnasibli.phylla.core.library.ReaderSettings
import com.aydinnasibli.phylla.core.library.Rotation
import com.aydinnasibli.phylla.core.library.ScreenAwake
import com.aydinnasibli.phylla.core.library.TEXT_SWATCHES
import com.aydinnasibli.phylla.core.library.THEMES
import com.aydinnasibli.phylla.core.library.TextAlign
import com.aydinnasibli.phylla.core.library.Theme
import com.aydinnasibli.phylla.core.library.ThemeName
import com.aydinnasibli.phylla.core.library.Weight
import com.aydinnasibli.phylla.core.library.customTheme
import com.aydinnasibli.phylla.platform.Haptics
import com.aydinnasibli.phylla.reader.SlideHandler
import com.aydinnasibli.phylla.ui.Gabarito
import com.aydinnasibli.phylla.ui.HAIRLINE
import com.aydinnasibli.phylla.ui.Haptic
import com.aydinnasibli.phylla.ui.Icon
import com.aydinnasibli.phylla.ui.SWITCH_GREEN
import com.aydinnasibli.phylla.ui.Tap
import com.aydinnasibli.phylla.ui.hexColor
import kotlin.math.roundToInt
import kotlin.math.roundToLong

private enum class DisplayTab(val label: String) { TEXT("Text"), SPACING("Spacing"), COLORS("Colours"), PAGE("Page") }

@Composable
fun DisplayPanel(visible: Boolean, onClose: () -> Unit, settings: ReaderSettings, theme: Theme, onSlide: SlideHandler) {
    val c = remember(theme) { ThemeColors(theme) }
    var tab by remember { mutableStateOf(DisplayTab.TEXT) }
    var sliding by remember { mutableStateOf(false) }
    val insets = WindowInsets.safeDrawing.asPaddingValues()
    val dir = LocalLayoutDirection.current
    BoxWithConstraints(Modifier.fillMaxSize()) {
        val height = minOf(460.dp, (maxHeight.value * 0.5f).roundToInt().dp) + insets.calculateBottomPadding()
        // Tapping the page above closes the panel.
        if (visible) {
            Box(
                Modifier
                    .fillMaxWidth()
                    .height(maxHeight - height)
                    .clickable(remember { MutableInteractionSource() }, null, onClick = onClose)
                    .semantics { contentDescription = "Close display settings" },
            )
        }
        AnimatedVisibility(
            visible,
            modifier = Modifier.align(Alignment.BottomCenter),
            enter = slideInVertically(tween(220)) { it },
            exit = slideOutVertically(tween(160)) { it },
        ) {
            val shape = RoundedCornerShape(topStart = 18.dp, topEnd = 18.dp)
            Column(
                Modifier
                    .fillMaxWidth()
                    .height(height)
                    .shadow(12.dp, shape)
                    .background(c.chrome, shape)
                    .border(HAIRLINE, c.border, shape)
                    .clickable(remember { MutableInteractionSource() }, null) {}
                    .padding(
                        start = insets.calculateLeftPadding(dir),
                        end = insets.calculateRightPadding(dir),
                        bottom = insets.calculateBottomPadding(),
                    ),
            ) {
                Row(
                    Modifier.padding(start = 16.dp, end = 16.dp, top = 12.dp, bottom = 6.dp),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(12.dp),
                ) {
                    Segmented(
                        value = tab,
                        options = DisplayTab.entries,
                        onPick = { tab = it },
                        track = c.bg,
                        thumb = c.chrome,
                        fill = true,
                        modifier = Modifier.weight(1f),
                    ) { k, on -> Text(k.label, color = c.text, fontSize = 14.sp, fontWeight = if (on) FontWeight.Bold else FontWeight.Medium, maxLines = 1) }
                    Tap(onClose, Modifier.size(34.dp).background(c.bg, CircleShape), label = "Close") {
                        Icon("chevron-down", 20.dp, c.text)
                    }
                }
                // One per tab: a tab opens at its top, not where the last one was scrolled to.
                key(tab) {
                    Column(
                        Modifier
                            .weight(1f)
                            .verticalScroll(rememberScrollState(), enabled = !sliding)
                            .padding(start = 18.dp, end = 18.dp, bottom = 18.dp),
                    ) {
                        val slide: SlideHandler = onSlide
                        val setSliding = { on: Boolean -> sliding = on }
                        when (tab) {
                            DisplayTab.TEXT -> TextTab(settings, c, slide, setSliding)
                            DisplayTab.SPACING -> SpacingTab(settings, c, slide, setSliding)
                            DisplayTab.COLORS -> ColorsTab(settings, c)
                            DisplayTab.PAGE -> PageTab(settings, c)
                        }
                    }
                }
            }
        }
    }
}

// ---------- tabs ----------

@Composable
private fun TextTab(s: ReaderSettings, c: ThemeColors, slide: SlideHandler, sliding: (Boolean) -> Unit) {
    val assets = LocalContext.current.assets
    Row(Modifier.horizontalScroll(rememberScrollState()).padding(vertical = 10.dp), horizontalArrangement = Arrangement.spacedBy(10.dp)) {
        for (f in FONTS) {
            val active = s.font == f.id
            val family = remember(f.id) { previewFontFamily(assets, f.id) }
            Tap(
                // The page loads the font itself: no waiting for the phone's own copy.
                { setSettings { it.copy(font = f.id) } },
                Modifier
                    .width(112.dp)
                    .defaultMinSize(minHeight = 82.dp)
                    .background(c.bg, RoundedCornerShape(12.dp))
                    .border(2.dp, if (active) c.accent else c.border, RoundedCornerShape(12.dp))
                    .padding(horizontal = 6.dp)
                    .semantics { selected = active },
                haptic = Haptic.SELECT,
            ) {
                Column(horizontalAlignment = Alignment.CenterHorizontally) {
                    Text("Aa", color = c.text, fontSize = 26.sp, fontFamily = family)
                    Text(f.label, color = c.text, fontSize = 13.sp, fontFamily = family, maxLines = 1, overflow = TextOverflow.Ellipsis)
                    f.note?.let { Text(it, color = c.muted, fontSize = 10.sp) }
                }
            }
        }
    }
    SliderRow(
        c, "Size", s.fontSize, FONT_SIZE, 1.0, { "${it.roundToInt()}" }, sliding,
        left = { Text("A", color = c.text, fontSize = 14.sp) },
        right = { Text("A", color = c.text, fontSize = 24.sp) },
    ) { v, done -> slide({ it.copy(fontSize = v) }, done) }
    SettingRow(c, "Weight") {
        Segment(c, s.weight, Weight.entries, { if (it == Weight.REGULAR) "Regular" else "Bolder" }) { w -> setSettings { it.copy(weight = w) } }
    }
    SettingRow(c, "Alignment") {
        Segmented(
            value = s.align,
            options = listOf(TextAlign.LEFT, TextAlign.JUSTIFY),
            onPick = { a -> setSettings { it.copy(align = a) } },
            track = c.bg,
            thumb = c.accent,
            itemPadding = PaddingValues(horizontal = 15.dp, vertical = 6.dp),
            label = { if (it == TextAlign.LEFT) "Left" else "Justified" },
        ) { v, on -> Icon(if (v == TextAlign.LEFT) "reorder-four-outline" else "menu-outline", 20.dp, if (on) c.accentText else c.text) }
    }
    SettingRow(c, "Indent paragraphs") { Toggle(c, s.indent) { v -> setSettings { it.copy(indent = v) } } }
    SettingRow(c, "Hyphenation") { Toggle(c, s.hyphenate) { v -> setSettings { it.copy(hyphenate = v) } } }
}

@Composable
private fun SpacingTab(s: ReaderSettings, c: ThemeColors, slide: SlideHandler, sliding: (Boolean) -> Unit) {
    SliderRow(c, "Line spacing", s.lineSpacing, LINE_SPACING, 0.05, { "%.2f".format(it) }, sliding) { v, done -> slide({ it.copy(lineSpacing = v) }, done) }
    SliderRow(c, "Letter spacing", s.letterSpacing, LETTER_SPACING, 0.1, { "%.1f".format(it) }, sliding) { v, done -> slide({ it.copy(letterSpacing = v) }, done) }
    SliderRow(c, "Paragraph spacing", s.paraSpacing, PARA_SPACING, 0.05, { "%.2f lines".format(it) }, sliding) { v, done -> slide({ it.copy(paraSpacing = v) }, done) }
    SliderRow(c, "Margins", s.margin, MARGIN, 2.0, { "${it.roundToInt()}" }, sliding) { v, done -> slide({ it.copy(margin = v) }, done) }
    Box(Modifier.fillMaxWidth().padding(top = 18.dp), contentAlignment = Alignment.Center) {
        Tap(
            { setSettingsReset() },
            Modifier
                .background(c.bg, RoundedCornerShape(10.dp))
                .border(HAIRLINE, c.border, RoundedCornerShape(10.dp))
                .padding(horizontal = 16.dp, vertical = 9.dp),
            haptic = Haptic.LIGHT,
        ) { Text("Reset text and spacing", color = c.text, fontSize = 15.sp, fontWeight = FontWeight.Medium) }
    }
}

private fun setSettingsReset() = settingsWork { PhyllaApp.get().lib.settings.reset() }

private fun themeLabel(n: ThemeName) = n.code.replaceFirstChar { it.uppercase() }

@OptIn(ExperimentalLayoutApi::class)
@Composable
private fun ColorsTab(s: ReaderSettings, c: ThemeColors) {
    @Composable
    fun swatch(name: ThemeName, t: Theme, label: String) {
        val on = s.theme == name
        Tap(
            { setSettings { it.copy(theme = name) } },
            Modifier
                .width(60.dp)
                .defaultMinSize(minHeight = 56.dp)
                .background(hexColor(t.bg), RoundedCornerShape(12.dp))
                .border(2.dp, if (on) c.accent else c.border, RoundedCornerShape(12.dp))
                .padding(vertical = 4.dp)
                .semantics { selected = on },
            haptic = Haptic.SELECT,
            label = "$label theme",
        ) {
            Column(horizontalAlignment = Alignment.CenterHorizontally) {
                Text("Aa", color = hexColor(t.text), fontSize = 16.sp, fontWeight = FontWeight.SemiBold)
                Text(label, color = hexColor(t.muted), fontSize = 10.sp, modifier = Modifier.padding(top = 2.dp))
            }
        }
    }
    FlowRow(Modifier.padding(vertical = 10.dp), horizontalArrangement = Arrangement.spacedBy(10.dp), verticalArrangement = Arrangement.spacedBy(10.dp)) {
        for ((n, t) in THEMES) swatch(n, t, themeLabel(n))
        swatch(ThemeName.CUSTOM, customTheme(s.customBg, s.customText), "Custom")
    }
    Section(c, "CUSTOM BACKGROUND")
    Swatches(c, BG_SWATCHES, if (s.theme == ThemeName.CUSTOM) s.customBg else "") { v -> setSettings { it.copy(customBg = v, theme = ThemeName.CUSTOM) } }
    Section(c, "CUSTOM TEXT")
    Swatches(c, TEXT_SWATCHES, if (s.theme == ThemeName.CUSTOM) s.customText else "") { v -> setSettings { it.copy(customText = v, theme = ThemeName.CUSTOM) } }
    SettingRow(c, "Dark theme when phone is in dark mode") { Toggle(c, s.autoNight) { v -> setSettings { it.copy(autoNight = v) } } }
    if (s.autoNight) {
        SettingRow(c, "Night theme") {
            Segment(c, s.nightTheme, listOf(ThemeName.NIGHT, ThemeName.GRAY, ThemeName.DARK, ThemeName.BLACK), ::themeLabel) { n ->
                setSettings { it.copy(nightTheme = n) }
            }
        }
    }
}

@Composable
private fun PageTab(s: ReaderSettings, c: ThemeColors) {
    SettingRow(c, "Reading mode") {
        Segment(c, s.mode, ReadMode.entries, { if (it == ReadMode.PAGE) "Pages" else "Scroll" }) { m -> setSettings { it.copy(mode = m) } }
    }
    SettingRow(c, "Page turn") {
        Segment(c, s.pageTurn, PageTurn.entries, {
            when (it) {
                PageTurn.SLIDE -> "Slide"
                PageTurn.FADE -> "Fade"
                PageTurn.NONE -> "Instant"
            }
        }) { p -> setSettings { it.copy(pageTurn = p) } }
    }
    SettingRow(c, "Rotation") {
        Segment(c, s.rotation, Rotation.entries, {
            when (it) {
                Rotation.AUTO -> "Auto"
                Rotation.PORTRAIT -> "Portrait"
                Rotation.LANDSCAPE -> "Landscape"
            }
        }) { r -> setSettings { it.copy(rotation = r) } }
    }
    Column(Modifier.padding(vertical = 8.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
        Text("Keep the screen on", color = c.text, fontSize = 16.sp, fontWeight = FontWeight.Medium)
        Segment(c, s.screenAwake, ScreenAwake.entries, {
            when (it) {
                ScreenAwake.SYSTEM -> "Phone"
                ScreenAwake.ALWAYS -> "Always"
                else -> "${it.code} min"
            }
        }) { v -> setSettings { it.copy(screenAwake = v) } }
        Hint(
            c,
            when (s.screenAwake) {
                ScreenAwake.SYSTEM -> "The screen turns off after the phone’s usual time."
                ScreenAwake.ALWAYS -> "The screen stays on while a book is open."
                else -> "The screen stays on while you read, and turns off ${s.screenAwake.code} minutes after the last page turn."
            },
        )
    }
    SettingRow(c, "Time and battery while reading") { Toggle(c, s.showClock) { v -> setSettings { it.copy(showClock = v) } } }
    SettingRow(c, "Tap left side to go forward") { Toggle(c, s.tapForward) { v -> setSettings { it.copy(tapForward = v) } } }
    Hint(c, "Tap the right side of a page (or swipe) to turn it. With the switch on, both sides go forward — handy for one-handed reading; swipe right to go back.")
}

// ---------- controls ----------

@Composable
private fun Hint(c: ThemeColors, text: String) {
    Text(text, color = c.muted, fontSize = 13.sp, lineHeight = 18.sp, modifier = Modifier.padding(top = 6.dp))
}

@Composable
private fun Section(c: ThemeColors, text: String) {
    Text(text, color = c.muted, fontSize = 12.sp, fontWeight = FontWeight.Bold, letterSpacing = 0.6.sp, modifier = Modifier.padding(top = 12.dp, bottom = 8.dp))
}

@Composable
private fun SettingRow(c: ThemeColors, label: String, content: @Composable () -> Unit) {
    Row(
        Modifier.fillMaxWidth().heightIn(min = 50.dp),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(12.dp),
    ) {
        Text(label, color = c.text, fontSize = 16.sp, fontWeight = FontWeight.Medium, modifier = Modifier.weight(1f))
        content()
    }
}

@Composable
private fun <T> Segment(c: ThemeColors, value: T, options: List<T>, render: (T) -> String, onPick: (T) -> Unit) {
    Segmented(
        value = value,
        options = options,
        onPick = onPick,
        track = c.bg,
        thumb = c.accent,
        itemPadding = PaddingValues(horizontal = 11.dp, vertical = 7.dp),
    ) { o, on -> Text(render(o), color = if (on) c.accentText else c.text, fontSize = 14.sp, fontWeight = if (on) FontWeight.SemiBold else FontWeight.Medium, maxLines = 1) }
}

@Composable
private fun Toggle(c: ThemeColors, value: Boolean, onChange: (Boolean) -> Unit) {
    val view = LocalView.current
    Switch(
        checked = value,
        onCheckedChange = {
            Haptics.select(view)
            onChange(it)
        },
        colors = SwitchDefaults.colors(
            checkedTrackColor = if (c.dark) SWITCH_GREEN else c.accent,
            checkedThumbColor = Color.White,
            checkedBorderColor = if (c.dark) SWITCH_GREEN else c.accent,
            uncheckedTrackColor = c.border,
            uncheckedThumbColor = Color(0xFFF4F4F4),
            uncheckedBorderColor = c.border,
        ),
    )
}

@OptIn(ExperimentalLayoutApi::class)
@Composable
private fun Swatches(c: ThemeColors, colors: List<String>, value: String, onPick: (String) -> Unit) {
    FlowRow(horizontalArrangement = Arrangement.spacedBy(10.dp), verticalArrangement = Arrangement.spacedBy(10.dp)) {
        for (col in colors) {
            val on = value.equals(col, ignoreCase = true)
            Tap(
                { onPick(col) },
                Modifier
                    .size(34.dp)
                    .background(hexColor(col), CircleShape)
                    // On a dark panel the dark colours' edge is drawn lighter: a black dot on a black panel still shows.
                    .border(if (on) 3.dp else 2.dp, if (on) c.accent else if (c.dark) c.muted else c.border, CircleShape)
                    .semantics { selected = on },
                haptic = Haptic.SELECT,
                label = col,
            ) {}
        }
    }
}

/** Slider that shows its value live and applies it when released (re-laying out a book on every pixel would be wasteful). */
@Composable
private fun SliderRow(
    c: ThemeColors,
    label: String,
    value: Double,
    range: Range,
    step: Double,
    format: (Double) -> String,
    sliding: (Boolean) -> Unit,
    left: (@Composable () -> Unit)? = null,
    right: (@Composable () -> Unit)? = null,
    onChange: (Double, Boolean) -> Unit,
) {
    var live by remember { mutableStateOf<Double?>(null) }
    val view = LocalView.current
    val shown = live ?: value
    fun snap(v: Double) = (Math.round(v / step) * step * 1000).roundToLong() / 1000.0
    Column(Modifier.padding(top = 10.dp)) {
        Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween, verticalAlignment = Alignment.Bottom) {
            Text(label, color = c.text, fontSize = 16.sp, fontWeight = FontWeight.Medium)
            Text(format(shown), color = if (live == null) c.muted else c.accent, fontSize = 15.sp, fontWeight = FontWeight.SemiBold, style = TextStyle(fontFamily = Gabarito, fontFeatureSettings = "tnum"))
        }
        Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(10.dp)) {
            left?.invoke()
            Slider(
                value = shown.toFloat(),
                onValueChange = { raw ->
                    val n = snap(raw.toDouble()).coerceIn(range.min, range.max)
                    if (live == null) sliding(true)
                    // Sliders report every pixel; only pass on real changes.
                    if (n == shown) return@Slider
                    Haptics.select(view)
                    live = n
                    onChange(n, false)
                },
                onValueChangeFinished = {
                    val n = live ?: value
                    sliding(false)
                    live = null
                    onChange(n, true)
                },
                valueRange = range.min.toFloat()..range.max.toFloat(),
                colors = SliderDefaults.colors(thumbColor = c.accent, activeTrackColor = c.accent, inactiveTrackColor = c.border),
                modifier = Modifier.weight(1f).height(48.dp).semantics { contentDescription = label },
            )
            right?.invoke()
        }
    }
}

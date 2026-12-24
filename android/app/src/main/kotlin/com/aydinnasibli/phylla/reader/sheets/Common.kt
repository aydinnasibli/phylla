// What the reader's sheets share: their colours from the reader theme, and
// saving a settings change off the main thread.
package com.aydinnasibli.phylla.reader.sheets

import androidx.compose.runtime.Composable
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.unit.TextUnit
import androidx.compose.ui.unit.dp
import com.aydinnasibli.phylla.PhyllaApp
import com.aydinnasibli.phylla.core.library.ReaderSettings
import com.aydinnasibli.phylla.core.library.Theme
import com.aydinnasibli.phylla.ui.SheetColors
import com.aydinnasibli.phylla.ui.hexColor
import com.aydinnasibli.phylla.ui.onAccent
import java.util.concurrent.Executors

/** The reader theme's colours, ready to draw with. */
class ThemeColors(t: Theme) {
    val bg: Color = hexColor(t.bg)
    val text: Color = hexColor(t.text)
    val muted: Color = hexColor(t.muted)
    val chrome: Color = hexColor(t.chrome)
    val border: Color = hexColor(t.border)
    val accent: Color = hexColor(t.accent)
    /** Text on the accent. */
    val accentText: Color = onAccent(t)
    val dark: Boolean = t.dark
}

internal fun sheetColors(t: ThemeColors) = SheetColors(t.chrome, t.text, t.border)

// One thread, so changes made in quick succession are saved in the order they were made.
private val settingsWriter = Executors.newSingleThreadExecutor { r -> Thread(r, "phylla-settings").apply { isDaemon = true } }

/** Change the reading settings (saved to disk, so not on the main thread). */
internal fun setSettings(patch: (ReaderSettings) -> ReaderSettings) = settingsWork { PhyllaApp.get().lib.settings.set(patch) }

/** Run a change to the settings store on the settings thread. */
internal fun settingsWork(task: () -> Unit) = settingsWriter.execute(task)

/** Points as text size that doesn't grow with the phone's text size setting (the page's own sizes). */
@Composable
internal fun fixedSp(points: Double): TextUnit = with(LocalDensity.current) { points.toFloat().dp.toSp() }

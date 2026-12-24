// Widths shared by the screens around the reader, so that on a tablet or a
// phone turned on its side text keeps a readable line length instead of rows
// stretching edge to edge.
package com.aydinnasibli.phylla.ui

import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.asPaddingValues
import androidx.compose.foundation.layout.safeDrawing
import androidx.compose.runtime.Composable
import androidx.compose.ui.platform.LocalConfiguration
import androidx.compose.ui.platform.LocalLayoutDirection
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp

/** The widest a screen of text and rows gets (book details, highlights & notes, sheets and menus). */
val COLUMN_WIDTH = 680.dp

data class SidePadding(val left: Dp, val right: Dp)

/** Side padding that centres content in a column at most COLUMN_WIDTH wide, at least `gutter` in from the safe edges. */
fun columnPadding(width: Dp, insetLeft: Dp, insetRight: Dp, gutter: Dp = 0.dp): SidePadding {
    val side = (width - COLUMN_WIDTH) / 2
    return SidePadding(maxOf(insetLeft + gutter, side), maxOf(insetRight + gutter, side))
}

/** columnPadding() for this screen. */
@Composable
fun columnPadding(gutter: Dp = 0.dp): SidePadding {
    val width = LocalConfiguration.current.screenWidthDp.dp
    val insets = WindowInsets.safeDrawing.asPaddingValues()
    val dir = LocalLayoutDirection.current
    return columnPadding(width, insets.calculateLeftPadding(dir), insets.calculateRightPadding(dir), gutter)
}

/** The safe-area insets as padding values. */
@Composable
fun safeInsets(): PaddingValues = WindowInsets.safeDrawing.asPaddingValues()

/** The widest a paragraph in `fontSize` text should be: about 70 characters a line. */
fun measure(fontSize: Float): Dp = (fontSize * 35).dp

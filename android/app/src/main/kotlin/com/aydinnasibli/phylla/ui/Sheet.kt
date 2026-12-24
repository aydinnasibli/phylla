// Bottom sheet used for menus, settings, contents and dialogs. On a tablet or
// a phone on its side it is a column in the middle (like an iPad form sheet)
// instead of stretching edge to edge. Drawn in the screen itself (put it last
// in the screen's root Box), over everything before it, the page included.
package com.aydinnasibli.phylla.ui

import androidx.activity.compose.BackHandler
import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.core.tween
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.slideInVertically
import androidx.compose.animation.slideOutVertically
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ColumnScope
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.asPaddingValues
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.ime
import androidx.compose.foundation.layout.imePadding
import androidx.compose.foundation.layout.navigationBars
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.safeDrawing
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.remember
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.LocalLayoutDirection
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import kotlin.math.max

data class SheetColors(val bg: Color, val text: Color, val border: Color)

enum class SheetPosition {
    BOTTOM,
    /** A card near the top, for sheets with a text field: it stays in the part the keyboard leaves free. */
    TOP,
}

val HAIRLINE = 0.5.dp

/** How long a sheet takes to leave: quicker than it comes, as what's next waits for it. */
const val SHEET_EXIT_MS = 160

@Composable
fun Sheet(
    visible: Boolean,
    onClose: () -> Unit,
    colors: SheetColors,
    title: String? = null,
    /** Fraction of screen height, for sheets with long lists. */
    height: Float? = null,
    right: (@Composable () -> Unit)? = null,
    position: SheetPosition = SheetPosition.BOTTOM,
    /** Scroll the content when it doesn't fit (not for content that scrolls itself). */
    scroll: Boolean = false,
    content: @Composable ColumnScope.() -> Unit,
) {
    val top = position == SheetPosition.TOP
    if (visible) BackHandler(onBack = onClose)
    Box(Modifier.fillMaxSize()) {
        AnimatedVisibility(visible, enter = fadeIn(tween(200)), exit = fadeOut(tween(SHEET_EXIT_MS))) {
            Box(
                Modifier
                    .fillMaxSize()
                    .background(Color(0x59000000))
                    .clickable(remember { MutableInteractionSource() }, null, onClick = onClose)
                    .semantics { contentDescription = "Close" },
            )
        }
        BoxWithConstraints(Modifier.fillMaxSize()) {
            val winH = maxHeight
            val insets = WindowInsets.safeDrawing.asPaddingValues()
            val dir = LocalLayoutDirection.current
            val column = columnPadding(maxWidth, insets.calculateLeftPadding(dir), insets.calculateRightPadding(dir), if (top) 12.dp else 0.dp)
            val short = winH < 500.dp
            val shape = if (top) RoundedCornerShape(24.dp) else RoundedCornerShape(topStart = 24.dp, topEnd = 24.dp)
            val enter = if (top) fadeIn(tween(200)) else slideInVertically(tween(280)) { it }
            val exit = if (top) fadeOut(tween(SHEET_EXIT_MS)) else slideOutVertically(tween(SHEET_EXIT_MS)) { it }
            AnimatedVisibility(
                visible,
                modifier = Modifier
                    .align(if (top) Alignment.TopCenter else Alignment.BottomCenter)
                    .padding(start = column.left, end = column.right)
                    .padding(top = insets.calculateTopPadding() + if (top) 16.dp else 8.dp)
                    .then(if (top) Modifier.imePadding().padding(bottom = 12.dp) else Modifier.imePadding()),
                enter = enter,
                exit = exit,
            ) {
                val imeBottom = WindowInsets.ime.asPaddingValues().calculateBottomPadding()
                val navBottom = WindowInsets.navigationBars.asPaddingValues().calculateBottomPadding()
                Column(
                    Modifier
                        .fillMaxWidth()
                        .then(
                            when {
                                height != null -> Modifier.height(winH * height)
                                top -> Modifier
                                else -> Modifier.heightIn(max = winH * 0.85f)
                            },
                        )
                        .background(colors.bg, shape)
                        .border(HAIRLINE, colors.border, shape)
                        // Taps inside the sheet don't reach the backdrop.
                        .clickable(remember { MutableInteractionSource() }, null) {}
                        .padding(top = 8.dp, bottom = if (top) 12.dp else maxOf(0.dp, navBottom - imeBottom) + 12.dp),
                ) {
                    if (!top) {
                        Box(
                            Modifier
                                .align(Alignment.CenterHorizontally)
                                .padding(bottom = 6.dp)
                                .size(38.dp, 5.dp)
                                .background(colors.border, RoundedCornerShape(3.dp)),
                        )
                    }
                    if (title != null) {
                        Row(
                            Modifier.fillMaxWidth().padding(horizontal = 20.dp, vertical = if (top && short) 4.dp else 8.dp),
                            verticalAlignment = Alignment.CenterVertically,
                            horizontalArrangement = Arrangement.SpaceBetween,
                        ) {
                            Text(title, color = colors.text, fontSize = 20.sp, fontWeight = FontWeight.Bold, modifier = Modifier.weight(1f, fill = false))
                            if (right != null) {
                                Spacer(Modifier.width(8.dp))
                                right()
                            }
                        }
                    }
                    if (scroll) {
                        Column(Modifier.weight(1f, fill = false).verticalScroll(rememberScrollState())) { content() }
                    } else {
                        content()
                    }
                }
            }
        }
    }
}

/** Pixels to dp in the current density. */
@Composable
fun pxToDp(px: Float) = with(LocalDensity.current) { px.toDp() }

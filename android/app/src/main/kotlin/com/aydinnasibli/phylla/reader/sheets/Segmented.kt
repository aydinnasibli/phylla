// A segmented control, like the iPhone's: the chosen option sits on a thumb
// that slides over to the one tapped.
package com.aydinnasibli.phylla.reader.sheets

import androidx.compose.ui.unit.IntOffset
import androidx.compose.animation.core.Spring
import androidx.compose.animation.core.Animatable
import androidx.compose.animation.core.VectorConverter
import androidx.compose.animation.core.spring
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.interaction.collectIsPressedAsState
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.offset
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.runtime.mutableStateMapOf
import androidx.compose.runtime.remember
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.alpha
import androidx.compose.ui.draw.shadow
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.layout.onGloballyPositioned
import androidx.compose.ui.layout.positionInParent
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.LocalView
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.selected
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.DpOffset
import androidx.compose.ui.unit.DpSize
import androidx.compose.ui.unit.dp
import com.aydinnasibli.phylla.platform.Haptics
import kotlinx.coroutines.launch

private data class Slot(val offset: DpOffset, val size: DpSize)

@Composable
fun <T> Segmented(
    value: T,
    options: List<T>,
    onPick: (T) -> Unit,
    track: Color,
    thumb: Color,
    modifier: Modifier = Modifier,
    /** Options share the width equally (tabs) instead of each taking its own. */
    fill: Boolean = false,
    itemPadding: PaddingValues = if (fill) PaddingValues(horizontal = 4.dp, vertical = 8.dp) else PaddingValues(horizontal = 12.dp, vertical = 8.dp),
    label: ((T) -> String)? = null,
    render: @Composable (T, Boolean) -> Unit,
) {
    val slots = remember { mutableStateMapOf<Int, Slot>() }
    val density = LocalDensity.current
    val view = LocalView.current
    val chosen = slots[options.indexOf(value)]
    val x = remember { Animatable(0.dp, Dp.VectorConverter) }
    val w = remember { Animatable(0.dp, Dp.VectorConverter) }
    var placed by remember { mutableStateOf(false) }
    LaunchedEffect(chosen) {
        val c = chosen ?: return@LaunchedEffect
        if (!placed) {
            // First time: straight there.
            x.snapTo(c.offset.x)
            w.snapTo(c.size.width)
            placed = true
            return@LaunchedEffect
        }
        val spec = spring<Dp>(dampingRatio = 0.8f, stiffness = Spring.StiffnessMediumLow)
        launch { x.animateTo(c.offset.x, spec) }
        w.animateTo(c.size.width, spec)
    }
    Box(modifier.background(track, RoundedCornerShape(50)).padding(3.dp)) {
        if (chosen != null && placed) {
            Box(
                Modifier
                    .offset { IntOffset(x.value.roundToPx(), chosen.offset.y.roundToPx()) }
                    .size(w.value, chosen.size.height)
                    .shadow(1.dp, RoundedCornerShape(50))
                    .background(thumb, RoundedCornerShape(50)),
            )
        }
        Row(if (fill) Modifier.fillMaxWidth() else Modifier, verticalAlignment = Alignment.CenterVertically) {
            options.forEachIndexed { i, o ->
                val on = o == value
                val source = remember { MutableInteractionSource() }
                val pressed by source.collectIsPressedAsState()
                Box(
                    (if (fill) Modifier.weight(1f) else Modifier)
                        .onGloballyPositioned { c ->
                            val p = c.positionInParent()
                            slots[i] = with(density) { Slot(DpOffset(p.x.toDp(), p.y.toDp()), DpSize(c.size.width.toDp(), c.size.height.toDp())) }
                        }
                        .alpha(if (pressed && !on) 0.55f else 1f)
                        .clickable(source, null, role = Role.Button) {
                            if (on) return@clickable
                            Haptics.select(view)
                            onPick(o)
                        }
                        .semantics {
                            selected = on
                            label?.let { contentDescription = it(o) }
                        }
                        .padding(itemPadding),
                    contentAlignment = Alignment.Center,
                ) { render(o, on) }
            }
        }
    }
}

package com.aydinnasibli.phylla.ui

import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import kotlin.math.roundToInt

/** A thin bar filled to `value` (0–1): reading progress, a download. */
@Composable
fun ProgressBar(value: Double, color: Color, track: Color, modifier: Modifier = Modifier, height: Dp = 3.dp) {
    val f = ((value * 100).roundToInt().coerceIn(0, 100)) / 100f
    Box(modifier.fillMaxWidth().height(height).clip(RoundedCornerShape(2.dp)).background(track)) {
        Box(Modifier.fillMaxHeight().fillMaxWidth(f).background(color))
    }
}

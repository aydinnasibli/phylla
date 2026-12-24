package com.aydinnasibli.phylla.ui

import androidx.compose.foundation.layout.size
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp

/** An icon button in a screen's top bar: a 44-point square, a finger-sized target. */
@Composable
fun HeaderButton(icon: String, color: Color, label: String, onClick: () -> Unit, size: Dp = 22.dp, modifier: Modifier = Modifier) {
    Tap(onClick = onClick, modifier = modifier.size(44.dp), label = label) {
        Icon(icon, size, color)
    }
}

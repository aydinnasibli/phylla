// Controls the app's screens share: a switch, and one choice out of a few
// side by side.
package com.aydinnasibli.phylla.ui

import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.selection.selectableGroup
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.material3.Switch
import androidx.compose.material3.SwitchDefaults
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.selected
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp

@Composable
fun AppSwitch(on: Boolean, c: AppColors, onChange: (Boolean) -> Unit) {
    Switch(
        on, onChange,
        colors = SwitchDefaults.colors(
            checkedTrackColor = c.switchOn, checkedThumbColor = Color.White, uncheckedTrackColor = c.chip, uncheckedThumbColor = c.secondary, uncheckedBorderColor = c.secondary,
        ),
    )
}

/** One of a few, side by side in a track. */
@Composable
fun <T> Segments(options: List<Pair<T, String>>, picked: T, c: AppColors, modifier: Modifier = Modifier, onPick: (T) -> Unit) {
    Row(modifier.fillMaxWidth().background(c.chip, CircleShape).padding(3.dp).selectableGroup()) {
        for ((value, name) in options) {
            val on = value == picked
            Row(
                Modifier
                    .weight(1f)
                    .tap({ onPick(value) }, haptic = if (on) null else Haptic.SELECT, role = Role.RadioButton)
                    .semantics { selected = on }
                    .background(if (!on) Color.Transparent else if (c.dark) c.board else c.card, CircleShape)
                    .heightIn(min = 44.dp).padding(horizontal = 6.dp),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                Text(
                    name, color = if (on) c.text else c.secondary, fontSize = 15.sp, fontWeight = FontWeight.SemiBold, textAlign = TextAlign.Center,
                    maxLines = 1, overflow = TextOverflow.Ellipsis, modifier = Modifier.weight(1f),
                )
            }
        }
    }
}

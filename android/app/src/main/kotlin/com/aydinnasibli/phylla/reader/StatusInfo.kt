// The time and battery level shown while reading (the phone's status bar is
// hidden then).
package com.aydinnasibli.phylla.reader

import android.content.Context
import android.content.Intent
import android.content.IntentFilter
import android.os.BatteryManager
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.mutableLongStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.compose.LocalLifecycleOwner
import androidx.lifecycle.repeatOnLifecycle
import kotlinx.coroutines.delay
import java.util.Calendar
import java.util.Date
import kotlin.math.roundToInt

/** At or below this the battery's fill turns red, as on the phone's own. */
const val BATTERY_LOW = 0.2f
private val LOW_COLOR = Color(0xFFE5484D)

fun formatClock(context: Context, ms: Long): String = android.text.format.DateFormat.getTimeFormat(context).format(Date(ms))

/** "82%", or null when the phone doesn't report its battery. */
fun formatBattery(level: Float): String? = if (level >= 0) "${(level * 100).roundToInt()}%" else null

private fun batteryLevel(context: Context): Float {
    val i: Intent = context.registerReceiver(null, IntentFilter(Intent.ACTION_BATTERY_CHANGED)) ?: return -1f
    val level = i.getIntExtra(BatteryManager.EXTRA_LEVEL, -1)
    val scale = i.getIntExtra(BatteryManager.EXTRA_SCALE, -1)
    return if (level >= 0 && scale > 0) level.toFloat() / scale else -1f
}

/** Runs `tick` now, just after every minute starts, and when the app comes back to the screen. */
@Composable
private fun MinuteTick(tick: () -> Unit) {
    val owner = LocalLifecycleOwner.current
    LaunchedEffect(owner) {
        owner.repeatOnLifecycle(Lifecycle.State.STARTED) {
            while (true) {
                tick()
                val c = Calendar.getInstance()
                delay(60_050L - (c.get(Calendar.SECOND) * 1000 + c.get(Calendar.MILLISECOND)))
            }
        }
    }
}

/** The time now, a minute at a time. */
@Composable
fun rememberClock(): String {
    val context = LocalContext.current
    var now by remember { mutableLongStateOf(System.currentTimeMillis()) }
    MinuteTick { now = System.currentTimeMillis() }
    return formatClock(context, now)
}

/** The battery level (0..1, or -1 if unknown), read every minute. */
@Composable
fun rememberBatteryLevel(): Float {
    val context = LocalContext.current
    var level by remember { mutableFloatStateOf(-1f) }
    MinuteTick { level = batteryLevel(context) }
    return level
}

/** A battery drawn filled to its level (so its percentage isn't taken for the reading progress), red when low. */
@Composable
fun BatteryGlyph(level: Float, color: Color, height: Dp = 11.dp) {
    val width = height * 2
    val fill = level.coerceIn(0f, 1f)
    Row(verticalAlignment = Alignment.CenterVertically) {
        Box(
            Modifier
                .size(width, height)
                .border(1.dp, color.copy(alpha = color.alpha * 0.9f), RoundedCornerShape(height * 0.25f))
                .padding(2.dp),
        ) {
            Box(
                Modifier
                    .fillMaxHeight()
                    .fillMaxWidth(fill)
                    .background(if (fill <= BATTERY_LOW) LOW_COLOR else color, RoundedCornerShape(height * 0.12f)),
            )
        }
        Box(Modifier.padding(start = 1.dp).size(1.5.dp, height * 0.4f).background(color, RoundedCornerShape(topEnd = 1.dp, bottomEnd = 1.dp)))
    }
}

/** Battery symbol and percentage; nothing when the phone doesn't say. */
@Composable
fun Battery(color: Color, text: @Composable (String) -> Unit, glyphHeight: Dp = 11.dp) {
    val level = rememberBatteryLevel()
    val t = formatBattery(level) ?: return
    Row(
        Modifier.semantics(mergeDescendants = true) { contentDescription = "Battery $t" },
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(4.dp),
    ) {
        BatteryGlyph(level, color, glyphHeight)
        text(t)
    }
}

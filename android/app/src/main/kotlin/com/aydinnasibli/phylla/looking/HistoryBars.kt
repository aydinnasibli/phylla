// Reading time drawn: days or months as books on a shelf, and numbers in
// tiles.
package com.aydinnasibli.phylla.looking

import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.wrapContentWidth
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.semantics.clearAndSetSemantics
import androidx.compose.ui.semantics.heading
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.aydinnasibli.phylla.core.library.textOn
import com.aydinnasibli.phylla.ui.AppColors
import com.aydinnasibli.phylla.ui.Board
import com.aydinnasibli.phylla.ui.WALL
import com.aydinnasibli.phylla.ui.bookEdge
import java.util.Locale
import kotlin.math.min
import kotlin.math.roundToInt

/** `label` goes under the board (empty: none). `now`: today, or this month. */
data class Bar(val label: String, val ms: Double, val now: Boolean = false)

private val COLORS = listOf(0xF2C4A8, 0x3F6B43, 0xB4502E, 0xEBC35A, 0x2C7468, 0x3A5A78, 0xE08A4A)

/** Minutes, or hours once there are many: "48", "2.5 h". */
private fun short(ms: Double): String {
    val m = ms / 60_000
    return if (m < 100) "${maxOf(1, m.roundToInt())}" else "${String.format(Locale.US, "%.1f", m / 60)} h"
}

/** Every day's (or month's) reading as a book on a shelf: the taller, the longer. The total is written elsewhere. */
@Composable
fun Bars(bars: List<Bar>, c: AppColors, modifier: Modifier = Modifier, height: Dp = 154.dp, side: Dp = WALL) {
    val most = maxOf(bars.maxOf { it.ms }, 1.0)
    val many = bars.size > 12
    val week = bars.size <= 7
    val gap = Arrangement.spacedBy(if (many) 2.dp else if (week) 12.dp else 5.dp)
    val radius = if (many) 1.5.dp else 3.dp
    Column(modifier.fillMaxWidth().clearAndSetSemantics {}) {
        Row(Modifier.fillMaxWidth().height(height).padding(horizontal = side), horizontalArrangement = gap, verticalAlignment = Alignment.Bottom) {
            bars.forEachIndexed { i, b ->
                val color = COLORS[i % COLORS.size]
                val tall = if (b.ms > 0) maxOf(if (week) 28.dp else 6.dp, height * (b.ms / most).toFloat()) else 0.dp
                Box(Modifier.weight(1f).height(tall).background(Color(0xFF000000 or color.toLong()), RoundedCornerShape(radius)).bookEdge(radius), contentAlignment = Alignment.TopCenter) {
                    if (week && b.ms > 0) {
                        Text(short(b.ms), color = Color(0xFF000000 or textOn(color).toLong()), fontSize = 15.sp, fontWeight = FontWeight.Bold, maxLines = 1, softWrap = false, modifier = Modifier.padding(top = 5.dp).wrapContentWidth(unbounded = true))
                    }
                }
            }
        }
        Board(c)
        Row(Modifier.fillMaxWidth().padding(start = side, end = side, top = 8.dp), horizontalArrangement = gap) {
            for (b in bars) {
                Box(Modifier.weight(1f), contentAlignment = Alignment.Center) {
                    Text(b.label, color = if (b.now) c.text else c.secondary, fontSize = 15.sp, fontWeight = if (b.now) FontWeight.Bold else FontWeight.Medium, maxLines = 1, softWrap = false, modifier = Modifier.wrapContentWidth(unbounded = true))
                }
            }
        }
    }
}

@OptIn(ExperimentalLayoutApi::class)
@Composable
fun Tiles(tiles: List<Pair<String, String>>, c: AppColors, modifier: Modifier = Modifier) {
    FlowRow(modifier, horizontalArrangement = Arrangement.spacedBy(10.dp), verticalArrangement = Arrangement.spacedBy(10.dp), maxItemsInEachRow = 3) {
        for ((label, value) in tiles) {
            Column(Modifier.weight(1f).heightIn(min = 92.dp).background(c.card, RoundedCornerShape(16.dp)).padding(14.dp).semantics(mergeDescendants = true) {}) {
                Text(value, color = c.text, fontSize = 22.sp, fontWeight = FontWeight.Bold)
                Text(label, color = c.secondary, fontSize = 13.sp, modifier = Modifier.padding(top = 4.dp))
            }
        }
    }
}

@Composable
fun SmallHeading(text: String, c: AppColors) {
    Text(text, color = c.text, fontSize = 20.sp, fontWeight = FontWeight.Bold, modifier = Modifier.padding(top = 26.dp, bottom = 10.dp).semantics { heading() })
}

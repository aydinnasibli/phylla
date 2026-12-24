// A quote as a picture to share: pick a colour, send it, or send the plain
// text. Mount QuoteHost() once (the app root); call QuoteCards.show() from anywhere.
package com.aydinnasibli.phylla.cards

import android.content.Context
import android.graphics.Bitmap
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.aspectRatio
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.produceState
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.platform.LocalConfiguration
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.semantics.selected
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.aydinnasibli.phylla.PhyllaApp
import com.aydinnasibli.phylla.platform.Share
import com.aydinnasibli.phylla.ui.Alerts
import com.aydinnasibli.phylla.ui.AppColors
import com.aydinnasibli.phylla.ui.HAIRLINE
import com.aydinnasibli.phylla.ui.Haptic
import com.aydinnasibli.phylla.ui.Sheet
import com.aydinnasibli.phylla.ui.SheetColors
import com.aydinnasibli.phylla.ui.Tap
import com.aydinnasibli.phylla.ui.appColors
import kotlin.math.max
import kotlin.math.min
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

object QuoteCards {
    var current by mutableStateOf<Quote?>(null)
        private set

    /** What the sheet shows: kept while it slides away. */
    var shown by mutableStateOf<Quote?>(null)
        private set

    fun show(q: Quote) {
        if (q.text.isBlank()) return
        shown = q
        current = q
    }

    fun close() {
        current = null
    }
}

private const val PREFS = "cards"
private const val STYLE = "quoteStyle"

/** The share sheet for a card, as a PNG file with a name. */
fun shareCard(context: Context, name: String, draw: () -> Bitmap) {
    PhyllaApp.get().scope.launch {
        try {
            val uri = withContext(Dispatchers.IO) { Share.writePicture(context, name, draw()) }
            Share.sendFile(context, uri, name, "image/png")
        } catch (_: Exception) {
            Alerts.alert("Couldn’t make the picture", "If the phone is nearly full, free some space first.")
        }
    }
}

@Composable
fun QuoteHost() {
    val c = appColors()
    val context = LocalContext.current
    val prefs = remember { context.getSharedPreferences(PREFS, Context.MODE_PRIVATE) }
    var style by remember { mutableStateOf(CardStyle.entries.firstOrNull { it.name == prefs.getString(STYLE, null) } ?: CardStyle.PAPER) }
    val q = QuoteCards.shown
    // Room for the colours and buttons below the picture on a short screen.
    val tallest = (LocalConfiguration.current.screenHeightDp * 0.5f).dp
    Sheet(QuoteCards.current != null, QuoteCards::close, SheetColors(c.elevated, c.text, c.border), title = "Share quote", scroll = true) {
        if (q == null) return@Sheet
        val image by produceState<Bitmap?>(null, q, style) { value = withContext(Dispatchers.Default) { CardImages.quote(context, q, style) } }
        Box(Modifier.fillMaxWidth().padding(horizontal = 20.dp, vertical = 4.dp), contentAlignment = Alignment.Center) {
            Box(
                Modifier
                    .heightIn(max = tallest)
                    .aspectRatio(CardImages.WIDTH / CardImages.HEIGHT.toFloat(), matchHeightConstraintsFirst = true)
                    .clip(RoundedCornerShape(14.dp))
                    .background(Color(style.background(q.bookId)))
                    .border(HAIRLINE, c.border, RoundedCornerShape(14.dp)),
            ) {
                image?.let { Image(it.asImageBitmap(), "“${q.text}”, ${q.title}", Modifier.fillMaxWidth()) }
            }
        }
        Row(Modifier.fillMaxWidth().padding(top = 12.dp), horizontalArrangement = Arrangement.spacedBy(10.dp, Alignment.CenterHorizontally)) {
            for (s in CardStyle.entries) {
                Tap(
                    {
                        style = s
                        prefs.edit().putString(STYLE, s.name).apply()
                    },
                    Modifier.size(48.dp).semantics { selected = s == style },
                    haptic = Haptic.SELECT,
                    label = "${s.label} colour",
                ) {
                    Box(Modifier.size(42.dp).border(2.5.dp, if (s == style) c.text else Color.Transparent, CircleShape), contentAlignment = Alignment.Center) {
                        Box(Modifier.size(32.dp).background(Color(s.background(q.bookId)), CircleShape).border(1.dp, c.border, CircleShape))
                    }
                }
            }
        }
        WideButton("Share picture", c, Modifier.padding(start = 20.dp, end = 20.dp, top = 14.dp)) {
            shareCard(context, "Quote.png") { CardImages.quote(context, q, style) }
        }
        LineButton("Share as text", c, Modifier.padding(horizontal = 20.dp)) { Share.text(context, q.plain) }
    }
}

/** The main button of a screen: as wide as its column, in the accent colour. */
@Composable
fun WideButton(label: String, c: AppColors, modifier: Modifier = Modifier, onClick: () -> Unit) {
    Tap(onClick, modifier.fillMaxWidth().background(c.accent, CircleShape).heightIn(min = 54.dp).padding(horizontal = 20.dp)) {
        Text(label, color = c.accentText, fontSize = 19.sp, fontWeight = FontWeight.Bold, textAlign = TextAlign.Center)
    }
}

/** A line to tap under a button. */
@Composable
fun LineButton(label: String, c: AppColors, modifier: Modifier = Modifier, onClick: () -> Unit) {
    Tap(onClick, modifier.fillMaxWidth().heightIn(min = 44.dp)) { Text(label, color = c.text, fontSize = 17.sp, fontWeight = FontWeight.SemiBold, textAlign = TextAlign.Center) }
}

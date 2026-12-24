// The app's own lettering, Gabarito (assets/fonts), for everything around the
// page. Letters it doesn't have come from the phone's font.
package com.aydinnasibli.phylla.ui

import androidx.compose.foundation.layout.size
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.font.Font
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.TextUnit
import androidx.compose.ui.unit.em
import androidx.compose.ui.unit.sp
import com.aydinnasibli.phylla.PhyllaApp

val Gabarito: FontFamily by lazy {
    val assets = PhyllaApp.get().assets
    FontFamily(
        Font("fonts/Gabarito_400Regular.ttf", assets, FontWeight.Normal),
        Font("fonts/Gabarito_500Medium.ttf", assets, FontWeight.Medium),
        Font("fonts/Gabarito_600SemiBold.ttf", assets, FontWeight.SemiBold),
        Font("fonts/Gabarito_700Bold.ttf", assets, FontWeight.Bold),
    )
}

/** Words from a book. */
val QuoteFont: FontFamily by lazy { FontFamily(Font("fonts/Literata_400Regular.ttf", PhyllaApp.get().assets, FontWeight.Normal)) }

/** What a Text is drawn in unless it says otherwise. */
val AppText = TextStyle(fontSize = 17.sp, lineHeight = 1.25.em)

/** The style of a field typed in. */
fun fieldStyle(color: Color, size: TextUnit) = TextStyle(color = color, fontSize = size, fontFamily = Gabarito)

// The reading fonts as Compose font families: the phone's own serif and sans,
// and the bundled ones read from the APK's shared assets (fonts/*.ttf).
package com.aydinnasibli.phylla.reader.sheets

import android.content.res.AssetManager
import androidx.compose.ui.text.font.Font
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontStyle
import androidx.compose.ui.text.font.FontWeight
import com.aydinnasibli.phylla.core.library.fontDef
import java.util.concurrent.ConcurrentHashMap

private val families = ConcurrentHashMap<String, FontFamily>()
private val previews = ConcurrentHashMap<String, FontFamily>()

/** Every face of a reading font: regular, italic, medium and bold (no synthetic bold or italic for bundled fonts). */
fun readingFontFamily(assets: AssetManager, id: String): FontFamily = families.getOrPut(id) {
    val def = fontDef(id)
    val f = def.files ?: return@getOrPut if (def.serif) FontFamily.Serif else FontFamily.SansSerif
    val faces = mutableListOf(
        Font(f.regular, assets, FontWeight.Normal, FontStyle.Normal),
        Font(f.italic, assets, FontWeight.Normal, FontStyle.Italic),
        Font(f.bold, assets, FontWeight.Bold, FontStyle.Normal),
        Font(f.boldItalic, assets, FontWeight.Bold, FontStyle.Italic),
    )
    f.medium?.let { faces.add(Font(it, assets, FontWeight.Medium, FontStyle.Normal)) }
    f.mediumItalic?.let { faces.add(Font(it, assets, FontWeight.Medium, FontStyle.Italic)) }
    FontFamily(faces)
}

/** Only the regular face: enough for the "Aa" of each font in the Display panel. */
fun previewFontFamily(assets: AssetManager, id: String): FontFamily = families[id] ?: previews.getOrPut(id) {
    val def = fontDef(id)
    val f = def.files ?: return@getOrPut if (def.serif) FontFamily.Serif else FontFamily.SansSerif
    FontFamily(Font(f.regular, assets, FontWeight.Normal, FontStyle.Normal))
}

// A block drawn as native text, outside the reader page: the Display panel's
// live preview and the footnote sheet.
package com.aydinnasibli.phylla.reader.sheets

import androidx.core.net.toUri
import android.graphics.BitmapFactory
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.alpha
import androidx.compose.ui.graphics.ImageBitmap
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.text.AnnotatedString
import androidx.compose.ui.text.SpanStyle
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.buildAnnotatedString
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontStyle
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.Hyphens
import androidx.compose.ui.text.style.LineBreak
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.withStyle
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import com.aydinnasibli.phylla.core.engine.Block
import com.aydinnasibli.phylla.core.engine.BlockKind
import com.aydinnasibli.phylla.core.engine.LINK
import com.aydinnasibli.phylla.core.engine.Run
import com.aydinnasibli.phylla.core.engine.makeRun
import com.aydinnasibli.phylla.core.engine.sliceRuns
import com.aydinnasibli.phylla.core.library.ReaderSettings
import com.aydinnasibli.phylla.core.library.Weight
import com.aydinnasibli.phylla.core.reader.BookData
import com.aydinnasibli.phylla.core.reader.ImageInfo
import com.aydinnasibli.phylla.core.reader.Look
import com.aydinnasibli.phylla.core.reader.MONO_FONT
import com.aydinnasibli.phylla.core.reader.drawn
import com.aydinnasibli.phylla.core.reader.lineHeightOf
import com.aydinnasibli.phylla.core.reader.runTextStyle
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import java.io.File
import kotlin.math.roundToInt

private fun baseWeight(look: Look): FontWeight = when {
    look.bold -> FontWeight.Bold
    look.weight == Weight.MEDIUM -> FontWeight.Medium
    else -> FontWeight.Normal
}

private fun textAlignOf(css: String): TextAlign = when (css) {
    "justify" -> TextAlign.Justify
    "center" -> TextAlign.Center
    "right" -> TextAlign.Right
    else -> TextAlign.Left
}

/**
 * Draw `block` as `look` lays it out (indent, soft hyphens, run styles).
 * `range`: only this [start, end) of the drawn text (the preview starting
 * mid-paragraph). `noTopMargin`: the first thing shown.
 */
@Composable
fun BlockText(block: Block, look: Look, theme: ThemeColors, range: Pair<Int, Int>? = null, noTopMargin: Boolean = false) {
    val assets = LocalContext.current.assets
    val density = LocalDensity.current
    val family = remember(look.font) { readingFontFamily(assets, look.font) }
    val pre = block.k == BlockKind.PRE
    val text: AnnotatedString = remember(block, look, range, theme.accent) {
        val d = drawn(block, look)
        var runs: List<Run> = d.runs
        if (range != null) {
            runs = sliceRuns(runs, range.first, range.second)
            // The page ends at a hyphenation point: draw the hyphen (a soft hyphen at
            // the very end of the text would stay invisible). Same width, same layout.
            if (range.second < d.text.length && range.second > 0 && d.text[range.second - 1] == '­' && runs.isNotEmpty()) {
                val last = runs.last()
                runs = runs.dropLast(1) + makeRun(last.text.dropLast(1) + '‐', last.style, last.link)
            }
        }
        buildAnnotatedString {
            for (r in runs) {
                val rs = runTextStyle(r.style and LINK.inv(), look)
                var span = SpanStyle()
                if (rs != null) {
                    span = span.merge(
                        SpanStyle(
                            fontFamily = if (rs.fontFamily == MONO_FONT) FontFamily.Monospace else null,
                            fontWeight = if (rs.fontFamily == null && (rs.bold || rs.italic)) (if (rs.bold) FontWeight.Bold else baseWeight(look)) else null,
                            fontStyle = if (rs.italic) FontStyle.Italic else null,
                            fontSize = rs.fontSize?.let { with(density) { it.toFloat().dp.toSp() } } ?: androidx.compose.ui.unit.TextUnit.Unspecified,
                            fontFeatureSettings = if (rs.smallCaps) "smcp" else null,
                        ),
                    )
                }
                if (r.link != null) span = span.merge(SpanStyle(color = theme.accent))
                withStyle(span) { append(r.text) }
            }
        }
    }
    Text(
        text,
        modifier = Modifier.padding(
            top = if (noTopMargin) 0.dp else look.marginTop.dp,
            bottom = look.marginBottom.dp,
            start = look.paddingLeft.dp,
        ),
        style = TextStyle(
            color = theme.text,
            fontFamily = if (pre) FontFamily.Monospace else family,
            fontWeight = if (pre) FontWeight.Normal else baseWeight(look),
            fontSize = fixedSp(look.fontSize),
            lineHeight = fixedSp(look.lineHeight.toDouble()),
            letterSpacing = fixedSp(look.letterSpacing),
            textAlign = textAlignOf(look.textAlign),
            // Greedy line breaking, as the reader page's browser breaks lines.
            lineBreak = LineBreak.Simple,
            hyphens = if (look.hyph != null) Hyphens.Auto else Hyphens.None,
        ),
    )
}

/** Separator and empty-line blocks. */
@Composable
fun BlockSpacer(block: Block, settings: ReaderSettings, theme: ThemeColors) {
    val h = lineHeightOf(settings).dp
    if (block.k == BlockKind.HR) {
        Box(Modifier.fillMaxWidth().height(h), contentAlignment = Alignment.Center) {
            Box(Modifier.fillMaxWidth(0.3f).height(1.dp).alpha(0.6f).background(theme.muted))
        }
    } else {
        Box(Modifier.height(h))
    }
}

/** Height an image takes: never wider than the column, never upscaled past 2x, never taller than maxHeight. */
fun imageBoxHeight(info: ImageInfo?, width: Float, maxHeight: Float): Float {
    if (info == null || info.width == 0 || info.height == 0) return 0f
    val w = minOf(width, info.width * 2f)
    return minOf(maxHeight, (w * info.height / info.width).roundToInt().toFloat())
}

private fun imageFile(info: ImageInfo): File? =
    info.file ?: info.uri.takeIf { it.startsWith("file://") }?.let { File(it.toUri().path ?: return null) }

/** Image block, sized to the column. */
@Composable
fun BlockImage(book: BookData, imageKey: String, width: Dp) {
    var info by remember(book, imageKey) { mutableStateOf(book.knownImage(imageKey)) }
    var resolved by remember(book, imageKey) { mutableStateOf(info != null) }
    var bitmap by remember(book, imageKey) { mutableStateOf<ImageBitmap?>(null) }
    val px = with(LocalDensity.current) { width.roundToPx() }
    LaunchedEffect(book, imageKey) {
        val i = info ?: withContext(Dispatchers.IO) { runCatching { book.imageInfo(imageKey) }.getOrNull() }
        info = i
        resolved = true
        val f = i?.let(::imageFile) ?: return@LaunchedEffect
        bitmap = withContext(Dispatchers.IO) {
            runCatching {
                val opts = BitmapFactory.Options().apply { inSampleSize = sampleSize(i.width, px) }
                BitmapFactory.decodeFile(f.path, opts)?.asImageBitmap()
            }.getOrNull()
        }
    }
    val i = info
    if (i == null) {
        Box(Modifier.height(if (resolved) 0.dp else 160.dp))
        return
    }
    val box = imageBoxHeight(i, width.value, Float.POSITIVE_INFINITY).dp
    Box(Modifier.fillMaxWidth().height(box), contentAlignment = Alignment.Center) {
        bitmap?.let { Image(it, contentDescription = null, modifier = Modifier.fillMaxSize(), contentScale = ContentScale.Fit) }
    }
}

private fun sampleSize(imageWidth: Int, targetPx: Int): Int {
    var s = 1
    while (targetPx > 0 && imageWidth / (s * 2) >= targetPx) s *= 2
    return s
}

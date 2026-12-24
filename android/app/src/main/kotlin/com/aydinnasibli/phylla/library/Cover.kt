// Book cover, or a generated one with the title when the book has none.
package com.aydinnasibli.phylla.library

import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.util.LruCache
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.key
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.ImageBitmap
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.layout.layout
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.semantics.clearAndSetSemantics
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.aydinnasibli.phylla.PhyllaApp
import com.aydinnasibli.phylla.core.library.BookEntry
import com.aydinnasibli.phylla.core.library.stableHash
import com.aydinnasibli.phylla.ui.Gabarito
import com.aydinnasibli.phylla.ui.bookEdge
import java.io.File
import kotlin.math.floor
import kotlin.math.max
import kotlin.math.min
import kotlin.math.roundToInt
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext

private const val AUTHOR_LINE = 15f
private val PALETTE = listOf(0xFF1B4F8F, 0xFFC4371F, 0xFF0E7C86, 0xFF2F6B4F, 0xFF6A2F74, 0xFFA92C50, 0xFFB4581A, 0xFF3A3644).map { Color(it) }

/** How far a generated cover's text sits in from its padding, clear of the spine. */
private const val TEXT_INSET = 4f
/** About how wide a bold letter is, in ems. */
private const val LETTER_EM = 0.6f

/** A word's length in usual letters: m and w take the room of one and a half. */
private fun letterWidths(word: String): Float = word.length + 0.5f * word.count { it in "mwMW" }

/** A generated cover's colour for a book. */
fun coverColor(key: String): Color = PALETTE[(stableHash(key) % PALETTE.size).toInt()]

private val BREAK_AFTER = Regex("([-._])(?=\\S)")
private val WORDS = Regex("[\\s​]+")

/**
 * A title as a generated cover draws it. Titles made from file names are
 * long words joined by "-", "." or "_": lines may break after those marks,
 * and the size comes down until the longest word fits on a line (not below `min`).
 */
fun coverTitle(title: String, boxWidth: Float, size: Float, minSize: Float): Pair<String, Float> {
    val text = BREAK_AFTER.replace(title, "$1​")
    val longest = max(1f, text.split(WORDS).maxOf(::letterWidths))
    return text to max(minSize, min(size, floor(boxWidth / (longest * LETTER_EM))))
}

/** Decoded covers, by file and width, so lists don't decode them again while scrolling. */
private val covers = object : LruCache<String, Bitmap>(16 * 1024 * 1024) {
    override fun sizeOf(key: String, value: Bitmap) = value.byteCount
}

internal fun decodeCover(file: File, widthPx: Int): Bitmap? {
    val bounds = BitmapFactory.Options().apply { inJustDecodeBounds = true }
    BitmapFactory.decodeFile(file.path, bounds)
    if (bounds.outWidth <= 0) return null
    var sample = 1
    while (bounds.outWidth / (sample * 2) >= widthPx) sample *= 2
    return BitmapFactory.decodeFile(file.path, BitmapFactory.Options().apply { inSampleSize = sample })
}

@Composable
fun Cover(book: BookEntry, width: Dp, radius: Dp = 3.dp) {
    val file = remember(book.id, book.coverFile) { PhyllaApp.get().lib.library.coverFile(book) }
    val px = with(LocalDensity.current) { width.roundToPx() }
    val key = file?.let { "${it.path}@$px" }
    var image by remember(key) { mutableStateOf<ImageBitmap?>(key?.let { covers.get(it)?.asImageBitmap() }) }
    LaunchedEffect(key) {
        if (key == null || image != null) return@LaunchedEffect
        val bmp = withContext(Dispatchers.IO) { runCatching { decodeCover(file, px) }.getOrNull() }
        if (bmp != null) {
            covers.put(key, bmp)
            image = bmp.asImageBitmap()
        }
    }
    CoverBox(book.id, book.title, book.author, width, radius, generated = file == null) {
        image?.let { Image(it, null, Modifier.fillMaxSize(), contentScale = ContentScale.Crop) }
    }
}

/** A cover's shape and colour (`key` decides which), the generated cover, and the picture over it once there is one. */
@Composable
fun CoverBox(key: String, title: String, author: String, width: Dp, radius: Dp = 3.dp, generated: Boolean = true, picture: @Composable () -> Unit) {
    val height = (width.value * 1.5f).roundToInt().dp
    val shape = RoundedCornerShape(radius)
    Box(
        Modifier
            .size(width, height)
            .clip(shape)
            .background(coverColor(key)),
    ) {
        if (generated) Generated(title, author, width.value, height.value)
        picture()
        Box(Modifier.fillMaxSize().bookEdge(radius))
    }
}

/** A picture of the title, not text to read out: the title is beside it. */
@Composable
private fun Generated(title: String, by: String, width: Float, height: Float) {
    val small = width < 70
    val pad = if (small) 5f else 10f
    val (text, titleSize) = coverTitle(title, width - 2 * pad - TEXT_INSET, if (small) 9f else 14f, if (small) 6f else 8f)
    val titleLine = (titleSize * 1.25f).roundToInt().toFloat()
    val author = !small && by.isNotEmpty()
    val authorLines = if (author) 2 else 0
    val titleLines = max(1, min(if (small) 4 else 6, floor((height - 2 * pad - authorLines * AUTHOR_LINE - 4) / titleLine).toInt()))
    val density = LocalDensity.current
    // Sizes as drawn, not scaled by the phone's text size: the cover is a picture.
    fun sp(v: Float) = with(density) { v.dp.toSp() }
    Box(Modifier.fillMaxSize().clearAndSetSemantics {}) {
        Box(Modifier.width(4.dp).fillMaxHeight().background(Color(0x26000000)))
        Column(Modifier.fillMaxSize().padding(pad.dp), verticalArrangement = androidx.compose.foundation.layout.Arrangement.SpaceBetween) {
            Text(
                text,
                modifier = Modifier.padding(start = TEXT_INSET.dp),
                style = TextStyle(color = Color.White, fontFamily = Gabarito, fontWeight = FontWeight.Bold, fontSize = sp(titleSize), lineHeight = sp(titleLine)),
                maxLines = titleLines,
                overflow = TextOverflow.Ellipsis,
            )
            if (author) {
                Text(
                    by,
                    modifier = Modifier.padding(start = TEXT_INSET.dp).align(Alignment.Start),
                    style = TextStyle(color = Color(0xCCFFFFFF), fontFamily = Gabarito, fontSize = sp(12f), lineHeight = sp(AUTHOR_LINE)),
                    maxLines = authorLines,
                    overflow = TextOverflow.Ellipsis,
                )
            }
        }
    }
}

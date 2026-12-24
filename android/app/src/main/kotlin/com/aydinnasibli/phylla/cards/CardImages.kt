// Pictures to share: a quote from a book, and a year of reading. Drawn at a
// fixed size (4:5), so they look the same whatever the phone's text size.
// The iPhone app draws the same cards.
package com.aydinnasibli.phylla.cards

import android.content.Context
import android.graphics.Bitmap
import android.graphics.Canvas
import android.graphics.Paint
import android.graphics.Typeface
import android.text.Layout
import android.text.StaticLayout
import android.text.TextPaint
import android.text.TextUtils
import androidx.compose.ui.graphics.toArgb
import androidx.core.graphics.ColorUtils
import androidx.core.graphics.createBitmap
import com.aydinnasibli.phylla.core.library.YearReview
import com.aydinnasibli.phylla.core.library.fontDef
import com.aydinnasibli.phylla.core.reader.formatMinutes
import com.aydinnasibli.phylla.core.reader.shareText
import com.aydinnasibli.phylla.library.coverColor
import java.util.concurrent.ConcurrentHashMap
import kotlin.math.max
import kotlin.math.min
import kotlin.math.roundToInt

/** `bookId` decides the "Book" colour, as on its generated cover. */
data class Quote(val text: String, val title: String, val author: String, val bookId: String, val note: String? = null) {
    val plain: String get() = shareText(text, title) + if (note.isNullOrBlank()) "" else "\n\n${note.trim()}"
}

enum class CardStyle(val label: String) {
    PAPER("Paper"), BLUE("Blue"), NIGHT("Night"), BOOK("Book");

    fun background(bookId: String): Int = when (this) {
        PAPER -> 0xFFF6F5F2.toInt()
        BLUE -> 0xFF2568EA.toInt()
        NIGHT -> 0xFF111113.toInt()
        BOOK -> coverColor(bookId).toArgb()
    }

    val ink: Int get() = if (this == PAPER) 0xFF1C1C1E.toInt() else 0xFFFFFFFF.toInt()
}

/** "1 day", "3 days". */
fun count(n: Int, one: String, many: String) = "$n ${if (n == 1) one else many}"

/** A year's reading time: whole hours once there are any. */
fun yearTime(ms: Double): String {
    val h = (ms / 3_600_000).roundToInt()
    return if (h >= 1) count(h, "hour", "hours") else formatMinutes(ms / 60_000)
}

object CardImages {
    const val WIDTH = 1080
    const val HEIGHT = 1350
    private const val MARGIN = 108

    private val faces = ConcurrentHashMap<String, Typeface>()

    private fun literata(context: Context, medium: Boolean): Typeface {
        val f = fontDef("literata").files!!
        val path = if (medium) f.medium ?: f.regular else f.regular
        return faces.getOrPut(path) { Typeface.createFromAsset(context.assets, path) }
    }

    private val semibold: Typeface = Typeface.create("sans-serif-medium", Typeface.NORMAL)
    private val bold: Typeface = Typeface.create("sans-serif", Typeface.BOLD)
    private val plain: Typeface = Typeface.create("sans-serif", Typeface.NORMAL)

    private fun paint(face: Typeface, size: Float, color: Int) = TextPaint(Paint.ANTI_ALIAS_FLAG or Paint.SUBPIXEL_TEXT_FLAG).apply {
        typeface = face
        textSize = size
        this.color = color
    }

    private fun Canvas.line(s: String, p: TextPaint, x: Float, top: Float, width: Float) {
        val fit = TextUtils.ellipsize(s, p, width, TextUtils.TruncateAt.END).toString()
        drawText(fit, x, top - p.fontMetrics.ascent, p)
    }

    private fun card(style: CardStyle, bookId: String, draw: Canvas.() -> Unit): Bitmap {
        val b = createBitmap(WIDTH, HEIGHT)
        Canvas(b).apply {
            drawColor(style.background(bookId))
            draw()
        }
        return b
    }

    private fun Canvas.phylla(ink: Int) {
        val p = paint(semibold, 30f, ColorUtils.setAlphaComponent(ink, 184))
        drawText("Phylla", WIDTH - MARGIN - p.measureText("Phylla"), HEIGHT - MARGIN - 10f, p)
    }

    fun quote(context: Context, q: Quote, style: CardStyle): Bitmap {
        val ink = style.ink
        val width = WIDTH - 2 * MARGIN
        val foot = HEIGHT - MARGIN
        // The title and author at the foot, then the quote in the middle of what's left.
        val titleTop = foot - if (q.author.isEmpty()) 44 else 88
        val room = titleTop - 60 - MARGIN
        val text = "“${q.text.trim()}”"
        var size = 76
        fun layout(maxLines: Int = Int.MAX_VALUE): StaticLayout {
            val p = paint(literata(context, medium = true), size.toFloat(), ink)
            return StaticLayout.Builder.obtain(text, 0, text.length, p, width)
                .setAlignment(Layout.Alignment.ALIGN_NORMAL)
                .setLineSpacing(0f, 1.1f)
                .setIncludePad(false)
                .setMaxLines(maxLines)
                .setEllipsize(TextUtils.TruncateAt.END)
                .build()
        }
        var l = layout()
        while (l.height > room && size > 34) {
            size -= 2
            l = layout()
        }
        if (l.height > room) l = layout((0 until l.lineCount).last { l.getLineBottom(it) <= room } + 1)
        return card(style, q.bookId) {
            save()
            translate(MARGIN.toFloat(), MARGIN + (room - l.height) / 2f)
            l.draw(this)
            restore()
            val faint = ColorUtils.setAlphaComponent(ink, 184)
            drawRect(MARGIN.toFloat(), titleTop - 32f, MARGIN + 72f, titleTop - 29f, Paint().apply { color = ColorUtils.setAlphaComponent(ink, 64) })
            line(q.title, paint(semibold, 36f, ink), MARGIN.toFloat(), titleTop.toFloat(), width - 150f)
            if (q.author.isNotEmpty()) line(q.author, paint(plain, 32f, faint), MARGIN.toFloat(), titleTop + 48f, width - 150f)
            phylla(ink)
        }
    }

    fun year(context: Context, r: YearReview, titles: List<String>, style: CardStyle): Bitmap {
        val ink = style.ink
        val faint = ColorUtils.setAlphaComponent(ink, 184)
        val left = MARGIN.toFloat()
        val width = (WIDTH - 2 * MARGIN).toFloat()
        return card(style, "") {
            line("My ${r.year} in books", paint(semibold, 44f, faint), left, left, width)
            line(yearTime(r.ms), paint(bold, 132f, ink), left, left + 70, width)
            line("of reading on ${count(r.daysRead, "day", "days")}", paint(plain, 40f, faint), left, left + 236, width)
            // The months, as on the screen.
            val top = left + 350
            val barH = 190f
            val step = width / 12
            val most = max(r.months.max(), 1.0)
            r.months.forEachIndexed { i, ms ->
                val x = left + i * step + (step - 34) / 2
                val h = max(6f, (barH * ms / most).toFloat())
                val p = Paint(Paint.ANTI_ALIAS_FLAG).apply { color = if (ms > 0) ink else ColorUtils.setAlphaComponent(ink, 64) }
                val round = min(17f, h / 2)
                drawRoundRect(x, top + barH - h, x + 34, top + barH, round, round, p)
            }
            var y = top + barH + 70
            if (titles.isNotEmpty()) {
                line("${count(titles.size, "book", "books")} finished", paint(semibold, 40f, ink), left, y, width)
                y += 68
                val fit = ((HEIGHT - left - 70 - y) / 56).toInt()
                val list = if (titles.size > fit) titles.take(fit - 1) + "and ${titles.size - fit + 1} more" else titles
                for (t in list) {
                    line(t, paint(literata(context, medium = false), 36f, faint), left, y, width)
                    y += 56
                }
            }
            phylla(ink)
        }
    }
}

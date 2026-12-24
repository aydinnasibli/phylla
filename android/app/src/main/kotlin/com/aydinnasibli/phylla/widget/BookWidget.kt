// The home screen widget: the book being read, how far it is, and a tap to go
// on reading.
package com.aydinnasibli.phylla.widget

import android.app.PendingIntent
import android.appwidget.AppWidgetManager
import android.appwidget.AppWidgetProvider
import android.content.ComponentName
import android.content.Context
import android.content.Intent
import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.Paint
import android.graphics.PorterDuff
import android.graphics.PorterDuffXfermode
import android.graphics.Rect
import android.graphics.Typeface
import android.net.Uri
import android.text.StaticLayout
import android.text.TextPaint
import android.text.TextUtils
import android.view.View
import android.widget.RemoteViews
import androidx.compose.ui.graphics.toArgb
import androidx.core.graphics.createBitmap
import com.aydinnasibli.phylla.PhyllaApp
import com.aydinnasibli.phylla.MainActivity
import com.aydinnasibli.phylla.R
import com.aydinnasibli.phylla.core.library.BookEntry
import com.aydinnasibli.phylla.core.library.currentBook
import com.aydinnasibli.phylla.library.coverColor
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import java.io.File
import kotlin.math.max
import kotlin.math.roundToInt

private const val COVER_W = 240
private const val COVER_H = 360

class BookWidget : AppWidgetProvider() {
    override fun onUpdate(context: Context, manager: AppWidgetManager, ids: IntArray) {
        val pending = goAsync()
        PhyllaApp.get().scope.launch(Dispatchers.IO) {
            try {
                PhyllaApp.get().lib.load()
                update(context)
            } finally {
                pending.finish()
            }
        }
    }

    companion object {
        /** The book asked for by a tap on the widget, or null. */
        fun bookOf(intent: Intent?): String? = intent?.data?.takeIf { it.scheme == "phylla" && it.host == "book" }?.lastPathSegment

        /** Draw every widget on the home screen again (blocking: reads the cover). */
        fun update(context: Context) {
            val manager = AppWidgetManager.getInstance(context) ?: return
            val me = ComponentName(context, BookWidget::class.java)
            if (manager.getAppWidgetIds(me).isEmpty()) return
            manager.updateAppWidget(me, views(context))
        }

        private fun views(context: Context): RemoteViews {
            val lib = PhyllaApp.get().lib
            val book = currentBook(lib.books())
            val v = RemoteViews(context.packageName, R.layout.book_widget)
            val open = Intent(context, MainActivity::class.java)
            if (book == null) {
                v.setViewVisibility(R.id.widget_book, View.GONE)
                v.setViewVisibility(R.id.widget_empty, View.VISIBLE)
            } else {
                val percent = ((book.percent ?: 0.0) * 100).roundToInt()
                v.setViewVisibility(R.id.widget_book, View.VISIBLE)
                v.setViewVisibility(R.id.widget_empty, View.GONE)
                v.setTextViewText(R.id.widget_title, book.title)
                v.setTextViewText(R.id.widget_author, book.author)
                v.setViewVisibility(R.id.widget_author, if (book.author.isEmpty()) View.GONE else View.VISIBLE)
                v.setTextViewText(R.id.widget_percent, "$percent%")
                v.setProgressBar(R.id.widget_progress, 100, percent, false)
                v.setImageViewBitmap(R.id.widget_cover, cover(book, lib.library.coverFile(book)))
                open.data = Uri.parse("phylla://book/${book.id}")
            }
            open.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
            v.setOnClickPendingIntent(R.id.widget_root, PendingIntent.getActivity(context, 0, open, PendingIntent.FLAG_IMMUTABLE or PendingIntent.FLAG_UPDATE_CURRENT))
            return v
        }

        /** The cover with round corners (small: a widget's pictures share little memory), or a generated one. */
        private fun cover(book: BookEntry, file: File?): Bitmap {
            val out = createBitmap(COVER_W, COVER_H)
            val canvas = Canvas(out)
            val paint = Paint(Paint.ANTI_ALIAS_FLAG or Paint.FILTER_BITMAP_FLAG).apply { color = coverColor(book.id).toArgb() }
            canvas.drawRoundRect(0f, 0f, COVER_W.toFloat(), COVER_H.toFloat(), 16f, 16f, paint)
            val picture = file?.let { f ->
                val bounds = BitmapFactory.Options().apply { inJustDecodeBounds = true }
                BitmapFactory.decodeFile(f.path, bounds)
                var sample = 1
                while (bounds.outWidth / (sample * 2) >= COVER_W) sample *= 2
                BitmapFactory.decodeFile(f.path, BitmapFactory.Options().apply { inSampleSize = sample })
            }
            if (picture != null) {
                val scale = max(COVER_W / picture.width.toFloat(), COVER_H / picture.height.toFloat())
                val w = (picture.width * scale).roundToInt()
                val h = (picture.height * scale).roundToInt()
                val left = (COVER_W - w) / 2
                val top = (COVER_H - h) / 2
                paint.xfermode = PorterDuffXfermode(PorterDuff.Mode.SRC_ATOP)
                canvas.drawBitmap(picture, null, Rect(left, top, left + w, top + h), paint)
            } else {
                val text = TextPaint(Paint.ANTI_ALIAS_FLAG).apply {
                    color = Color.WHITE
                    textSize = 34f
                    typeface = Typeface.DEFAULT_BOLD
                }
                val layout = StaticLayout.Builder.obtain(book.title, 0, book.title.length, text, COVER_W - 48).setMaxLines(6).setEllipsize(TextUtils.TruncateAt.END).build()
                canvas.translate(24f, 24f)
                layout.draw(canvas)
            }
            return out
        }
    }
}

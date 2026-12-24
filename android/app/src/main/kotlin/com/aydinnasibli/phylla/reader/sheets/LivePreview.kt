// What the page looks like with the values of a slider being dragged.
// Laying the book out into pages takes a moment, so that happens once, when
// the slider is released; meanwhile this redraws the text from the reading
// position with every value, right where the page is, and stays until the new
// pages are ready.
package com.aydinnasibli.phylla.reader.sheets

import com.aydinnasibli.phylla.ui.windowSizeDp
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.asPaddingValues
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.offset
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.safeDrawing
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.wrapContentHeight
import androidx.compose.runtime.Composable
import androidx.compose.runtime.remember
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clipToBounds
import androidx.compose.ui.platform.LocalLayoutDirection
import androidx.compose.ui.unit.dp
import com.aydinnasibli.phylla.core.engine.Block
import com.aydinnasibli.phylla.core.engine.BlockKind
import com.aydinnasibli.phylla.core.engine.Position
import com.aydinnasibli.phylla.core.engine.blockLength
import com.aydinnasibli.phylla.core.library.ReadMode
import com.aydinnasibli.phylla.core.library.ReaderSettings
import com.aydinnasibli.phylla.core.library.Theme
import com.aydinnasibli.phylla.core.reader.BookData
import com.aydinnasibli.phylla.core.reader.drawn
import com.aydinnasibli.phylla.core.reader.lineHeightOf
import com.aydinnasibli.phylla.core.reader.lookOf
import com.aydinnasibli.phylla.core.reader.toDrawn
import com.aydinnasibli.phylla.core.reader.web.HEADER
import com.aydinnasibli.phylla.core.reader.web.Insets
import com.aydinnasibli.phylla.core.reader.web.Type
import com.aydinnasibli.phylla.core.reader.web.WindowSize
import com.aydinnasibli.phylla.core.reader.web.webFrame
import com.aydinnasibli.phylla.reader.Area
import kotlin.math.ceil

private sealed interface PreviewItem {
    val b: Int

    data class Image(override val b: Int, val key: String) : PreviewItem
    data class Gap(override val b: Int, val block: Block) : PreviewItem
    data class Text(override val b: Int, val block: Block, val from: Int, val first: Boolean) : PreviewItem
}

/** The text as it will look while a Display slider is dragged, drawn natively over the page. */
@Composable
fun LivePreview(book: BookData, lang: String?, area: Area?, settings: ReaderSettings, theme: Theme, pos: Position) {
    val t = remember(theme) { ThemeColors(theme) }
    val win = windowSizeDp()
    val safe = WindowInsets.safeDrawing.asPaddingValues()
    val dir = LocalLayoutDirection.current
    val a = area ?: Area(
        win.width.value,
        win.height.value,
        safe.calculateTopPadding().value,
        safe.calculateBottomPadding().value,
        safe.calculateLeftPadding(dir).value,
        safe.calculateRightPadding(dir).value,
    )
    val frame = webFrame(
        WindowSize(a.width.toDouble(), a.height.toDouble()),
        Insets(a.top.toDouble(), a.bottom.toDouble(), a.left.toDouble(), a.right.toDouble()),
        settings.margin,
        ReadMode.PAGE,
        Type(settings.fontSize, settings.font, settings.letterSpacing),
    )
    val width = frame.column

    // Enough text to fill the screen at any size, and no more.
    val lines = frame.height / lineHeightOf(settings) + 2
    val perLine = width / maxOf(4.0, settings.fontSize * 0.4)
    val budget = minOf(12000, ceil(lines * perLine).toInt())

    val items = ArrayList<PreviewItem>()
    var chars = 0
    var c = book.chunkOf(pos.b)
    var b = pos.b
    while (chars < budget && c < book.chunkCount) {
        // Only chunks the reader already has in memory; nothing is read from disk here.
        val blocks = book.cached(c) ?: break
        val blk = blocks.getOrNull(b - book.chunkStart(c))
        if (blk == null) {
            c++
            b = book.chunkStart(c)
            continue
        }
        val first = b == pos.b
        when (blk.k) {
            BlockKind.IMG -> blk.s?.let { items.add(PreviewItem.Image(b, it)) }
            BlockKind.SP, BlockKind.HR -> items.add(PreviewItem.Gap(b, blk))
            else -> {
                val look = lookOf(blk, settings, lang)
                val from = if (first && pos.o > 0) toDrawn(drawn(blk, look), pos.o) else 0
                items.add(PreviewItem.Text(b, blk, from, first))
            }
        }
        chars += blockLength(blk)
        b++
    }

    // Nothing in memory to draw: leave the page visible rather than cover it.
    if (items.isEmpty()) return

    val page = settings.mode == ReadMode.PAGE
    val box = if (page) {
        Modifier.offset(y = (a.top + HEADER).dp).fillMaxWidth().height(frame.height.dp).background(t.bg)
    } else {
        Modifier.fillMaxSize().background(t.bg).padding(top = (a.top + 12).dp)
    }
    Box(Modifier.fillMaxSize()) {
        Box(
            Modifier
                .align(Alignment.TopStart)
                .then(box)
                .clipToBounds()
                .padding(start = frame.left.dp, end = frame.right.dp),
        ) {
            Column(Modifier.width(width.dp).wrapContentHeight(Alignment.Top, unbounded = true)) {
                for (item in items) {
                    when (item) {
                        is PreviewItem.Image -> BlockImage(book, item.key, width.dp)
                        is PreviewItem.Gap -> BlockSpacer(item.block, settings, t)
                        is PreviewItem.Text -> {
                            val look = lookOf(item.block, settings, lang)
                            val len = drawn(item.block, look).text.length
                            BlockText(item.block, look, t, if (item.from > 0) item.from to len else null, noTopMargin = item.first)
                        }
                    }
                }
            }
        }
    }
}

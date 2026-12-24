// Footnote popup: shows the note a reference points to, without leaving the page.
package com.aydinnasibli.phylla.reader.sheets

import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.aydinnasibli.phylla.core.engine.Block
import com.aydinnasibli.phylla.core.engine.BlockKind
import com.aydinnasibli.phylla.core.engine.Position
import com.aydinnasibli.phylla.core.engine.Run
import com.aydinnasibli.phylla.core.engine.jsTrim
import com.aydinnasibli.phylla.core.engine.makeRun
import com.aydinnasibli.phylla.core.library.ReaderSettings
import com.aydinnasibli.phylla.core.library.Theme
import com.aydinnasibli.phylla.core.reader.BookData
import com.aydinnasibli.phylla.core.reader.lookOf
import com.aydinnasibli.phylla.ui.HAIRLINE
import com.aydinnasibli.phylla.ui.Sheet
import com.aydinnasibli.phylla.ui.Tap
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import kotlin.math.roundToInt

/** Most notes are a paragraph or two; never pull in more than this. */
private const val MAX_BLOCKS = 12

private sealed interface NoteState {
    data object Loading : NoteState
    data class Missing(val reason: String) : NoteState
    data class Ready(val start: Int, val blocks: List<Block>) : NoteState
}

/** Words a note's link back to its reference is often written with. */
private val BACK_LABEL = Regex("(?u)^[\\s\\[(]*(?:back|return|geri|dön|назад|↩︎?|↑|⇑|⤴|\\^)[\\s.)\\]]*$", setOf(RegexOption.IGNORE_CASE))
private val LEADING_PUNCT = Regex("^[\\s.):\\]]+")

/**
 * A note without its link back to the reference (the popup is over the
 * reference already): a link written like one ("Back", "↩"), or a short one
 * ("1", "[1]") to a place that isn't a note (`anchors`). Null if nothing is left.
 */
fun withoutBackLinks(b: Block, anchors: Map<String, Int>?): Block? {
    val all = b.r ?: return b
    val runs: MutableList<Run> = all.filter { r ->
        val link = r.link
        link.isNullOrEmpty() || !(BACK_LABEL.matches(r.text) || (anchors?.get(link) != null && jsTrim(r.text).length <= 4))
    }.toMutableList()
    if (runs.size == all.size) return b
    // What the link leaves behind at the start ("1. " of a numbered note whose number was the link).
    if (runs.isNotEmpty()) runs[0] = makeRun(LEADING_PUNCT.replace(runs[0].text, ""), runs[0].style, runs[0].link)
    val text = runs.joinToString("") { it.text }
    return if (jsTrim(text).isNotEmpty()) b.copy(r = runs) else null
}

private fun loadNote(book: BookData, target: String): NoteState {
    val range = book.manifest?.notes?.get(target)
        ?: return NoteState.Missing(if (book.complete) "This note couldn't be found in the book." else "Notes become available once the book has finished preparing.")
    val start = range.first
    val end = minOf(maxOf(range.end, start + 1), start + MAX_BLOCKS, book.totalBlocks)
    val out = ArrayList<Block>()
    var b = start
    while (b < end) {
        val c = book.chunkOf(b)
        val blocks = book.loadChunk(c) ?: emptyList()
        val first = book.chunkStart(c)
        while (b < end && b - first < blocks.size) {
            out.add(blocks[b - first])
            b++
        }
        if (b - first >= blocks.size && b < end && c + 1 >= book.chunkCount) break
        if (blocks.isEmpty()) break
    }
    // A note's own number heading ("1") adds nothing in a popup, nor does its link back to the reference.
    val anchors = book.manifest?.anchors
    val shown = (if (out.size > 1 && out[0].k == BlockKind.H) out.drop(1) else out).mapNotNull { withoutBackLinks(it, anchors) }
    return NoteState.Ready(start, shown)
}

/** A footnote (`target`: its id; null: closed) over the page. */
@Composable
fun NoteSheet(book: BookData, lang: String?, target: String?, settings: ReaderSettings, theme: Theme, onClose: () -> Unit, onGo: (Position) -> Unit) {
    val t = remember(theme) { ThemeColors(theme) }
    var state by remember { mutableStateOf<NoteState>(NoteState.Loading) }
    LaunchedEffect(target, book) {
        val id = target ?: return@LaunchedEffect
        state = NoteState.Loading
        state = withContext(Dispatchers.IO) { loadNote(book, id) }
    }
    val small = settings.copy(fontSize = maxOf(14, (settings.fontSize * 0.9).roundToInt()).toDouble(), indent = false, paraSpacing = 0.4)
    Sheet(visible = target != null, onClose = onClose, colors = sheetColors(t), title = "Note") {
        when (val s = state) {
            NoteState.Loading -> Box(Modifier.fillMaxWidth().padding(24.dp), contentAlignment = Alignment.Center) {
                CircularProgressIndicator(color = t.muted, strokeWidth = 2.5.dp, modifier = Modifier.size(24.dp))
            }
            is NoteState.Missing -> Text(s.reason, color = t.muted, fontSize = 15.sp, modifier = Modifier.padding(24.dp))
            is NoteState.Ready -> {
                Column(
                    Modifier
                        .heightIn(max = 340.dp)
                        .verticalScroll(rememberScrollState())
                        .padding(start = 20.dp, end = 20.dp, bottom = 12.dp),
                ) {
                    s.blocks.forEachIndexed { i, b ->
                        when {
                            b.r != null -> BlockText(b, lookOf(b, small, lang), t, noTopMargin = i == 0)
                            b.k == BlockKind.SP || b.k == BlockKind.HR -> BlockSpacer(b, small, t)
                        }
                    }
                }
                Box(Modifier.fillMaxWidth().height(HAIRLINE).background(t.border))
                Box(Modifier.fillMaxWidth().padding(start = 20.dp, end = 20.dp, top = 12.dp), contentAlignment = Alignment.CenterEnd) {
                    Tap({ onGo(Position(s.start, 0)) }, Modifier.padding(4.dp)) {
                        Text("Go to note", color = t.accent, fontSize = 15.sp, fontWeight = FontWeight.SemiBold)
                    }
                }
            }
        }
    }
}

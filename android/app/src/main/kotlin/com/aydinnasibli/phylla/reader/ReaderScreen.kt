// The reader screen: the book's page (WebReader) and what's drawn over it, the
// menu, sheets, panels and chips. What it keeps track of outside Compose is in
// ReaderSession: the book, the place read, auto reading, the Display panel's
// draft and the highlight tool.
package com.aydinnasibli.phylla.reader

import android.content.Context
import androidx.activity.compose.BackHandler
import androidx.compose.foundation.background
import androidx.compose.foundation.isSystemInDarkTheme
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.SideEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.produceState
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalView
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.LifecycleEventObserver
import androidx.lifecycle.compose.LocalLifecycleOwner
import com.aydinnasibli.phylla.PhyllaApp
import com.aydinnasibli.phylla.cards.Quote
import com.aydinnasibli.phylla.cards.QuoteCards
import com.aydinnasibli.phylla.core.engine.Position
import com.aydinnasibli.phylla.core.engine.blockText
import com.aydinnasibli.phylla.core.engine.jsTrim
import com.aydinnasibli.phylla.core.library.BookStatus
import com.aydinnasibli.phylla.core.library.ReadMode
import com.aydinnasibli.phylla.core.library.ReaderSettings
import com.aydinnasibli.phylla.core.library.highlightColor
import com.aydinnasibli.phylla.core.library.readerTheme
import com.aydinnasibli.phylla.core.library.snippetAt
import com.aydinnasibli.phylla.core.reader.AutoReader
import com.aydinnasibli.phylla.core.reader.BackLayer
import com.aydinnasibli.phylla.core.reader.Layers
import com.aydinnasibli.phylla.core.reader.Mark
import com.aydinnasibli.phylla.core.reader.TextSel
import com.aydinnasibli.phylla.core.reader.autoWpm
import com.aydinnasibli.phylla.core.reader.backLayer
import com.aydinnasibli.phylla.core.reader.bookContinues
import com.aydinnasibli.phylla.core.reader.bookTextOf
import com.aydinnasibli.phylla.core.reader.hasNote
import com.aydinnasibli.phylla.core.reader.ownLanguage
import com.aydinnasibli.phylla.core.reader.pageSizesFile
import com.aydinnasibli.phylla.core.reader.readerInfo
import com.aydinnasibli.phylla.core.reader.selectionTexts
import com.aydinnasibli.phylla.core.reader.stepWpm
import com.aydinnasibli.phylla.core.reader.web.FOOTER
import com.aydinnasibli.phylla.core.reader.web.PageCaret
import com.aydinnasibli.phylla.core.reader.web.PageInfo
import com.aydinnasibli.phylla.core.reader.web.PageSelection
import com.aydinnasibli.phylla.core.reader.web.toolBar
import com.aydinnasibli.phylla.core.social.Passage
import com.aydinnasibli.phylla.core.social.passageOf
import com.aydinnasibli.phylla.friends.Friends
import com.aydinnasibli.phylla.friends.PassageSheet
import com.aydinnasibli.phylla.friends.TellProgress
import com.aydinnasibli.phylla.friends.TogetherSheet
import com.aydinnasibli.phylla.friends.chipLabel
import com.aydinnasibli.phylla.friends.marksOf
import com.aydinnasibli.phylla.friends.notesHere
import com.aydinnasibli.phylla.friends.rememberPlacedNotes
import com.aydinnasibli.phylla.nav.Nav
import com.aydinnasibli.phylla.nav.Route
import com.aydinnasibli.phylla.platform.Clipboard
import com.aydinnasibli.phylla.platform.Haptics
import com.aydinnasibli.phylla.reader.sheets.DisplayPanel
import com.aydinnasibli.phylla.reader.sheets.GoToPage
import com.aydinnasibli.phylla.reader.sheets.GoToSheet
import com.aydinnasibli.phylla.reader.sheets.LivePreview
import com.aydinnasibli.phylla.reader.sheets.LookupSheet
import com.aydinnasibli.phylla.reader.sheets.NavigatorSheet
import com.aydinnasibli.phylla.reader.sheets.NoteSheet
import com.aydinnasibli.phylla.reader.sheets.SearchSheet
import com.aydinnasibli.phylla.ui.Dialogs
import com.aydinnasibli.phylla.ui.ErrorAction
import com.aydinnasibli.phylla.ui.ErrorScreen
import com.aydinnasibli.phylla.ui.PromptOptions
import com.aydinnasibli.phylla.ui.Tap
import com.aydinnasibli.phylla.ui.hexColor
import com.aydinnasibli.phylla.ui.rememberStore
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import java.security.MessageDigest
import kotlin.math.roundToInt

private enum class SheetKind { NAV, SEARCH, DISPLAY, GOTO }

private fun before(a: Position, b: Position) = a.b < b.b || (a.b == b.b && a.o <= b.o)

private fun strictlyBefore(a: Position, b: Position) = a.b < b.b || (a.b == b.b && a.o < b.o)

/** The build of the page (page.html), which a layout's page sizes are kept for. Read once. */
@Volatile private var pageHashCache: String? = null

private fun pageHash(context: Context): String = pageHashCache ?: run {
    val bytes = context.assets.open("reader/page.html").use { it.readBytes() }
    val d = MessageDigest.getInstance("SHA-256").digest(bytes)
    d.take(8).joinToString("") { "%02x".format(it) }.also { pageHashCache = it }
}

@Composable
fun ReaderScreen(route: Route.Reader) {
    val lib = PhyllaApp.get().lib
    val entry = remember(route.id) { lib.getBook(route.id) }
    val settings = rememberStore(lib.settings) { lib.settings.get() }
    RotationLock(settings.rotation)
    if (entry == null) {
        ErrorScreen("Book not found", actions = listOf(ErrorAction("Back to library", primary = true) { Nav.back() }))
        return
    }
    val session = remember(route) { ReaderSession(route.id, lib, entry, route.b, route.o) }
    DisposableEffect(session) {
        onDispose {
            session.close()
            Friends.closed(route.id)
        }
    }
    Reader(session, settings)
}

@Composable
private fun Reader(session: ReaderSession, settings: ReaderSettings) {
    val lib = PhyllaApp.get().lib
    val id = session.id
    val book = session.book
    val place = session.place
    val context = LocalContext.current
    val view = LocalView.current
    val scope = rememberCoroutineScope()
    // The page is in the reader's theme; what comes over it, in the app's colours to go with it.
    val theme = readerTheme(settings, isSystemInDarkTheme())
    val bars = theme.bars
    // Read so that any change in the core's state draws this again.
    session.tick

    // ---- the book, kept in step while it's still converting ----
    val status = rememberStore(lib.library, id) { lib.getBook(id)?.status }
    val live = rememberStore(lib.library.liveStore, id) { lib.library.live(id) }
    if (status == BookStatus.READY) session.takeManifest()
    LaunchedEffect(live) { if (live != null) session.liveChanged() }
    LaunchedEffect(status) { session.statusChanged(status) }
    val version = session.version

    // The book's language: set by hand in Book details, or the book's own. A
    // book converted before languages were worked out has neither: it's told
    // from the text before anything is drawn (hyphenation depends on it).
    val ownLang = ownLanguage(lib.getBook(id)?.lang, book.manifest?.lang)
    var guessed by remember { mutableStateOf<String?>(null) }
    var guessedYet by remember { mutableStateOf(false) }
    val needGuess = ownLang == null && !guessedYet
    val canGuess = book.chunkCount > 0
    LaunchedEffect(needGuess, canGuess) {
        if (!needGuess || !canGuess) return@LaunchedEffect
        guessed = withContext(Dispatchers.IO) { runCatching { book.guessLanguage(session.startPos) }.getOrNull() }
        guessedYet = true
    }
    val lang = ownLang ?: guessed
    val hash by produceState<String?>(pageHashCache) {
        if (value == null) value = withContext(Dispatchers.IO) { pageHash(context) }
    }

    // ---- what's shown over the page ----
    var chrome by remember { mutableStateOf(false) }
    var sheet by remember { mutableStateOf<SheetKind?>(null) }
    var note by remember { mutableStateOf<String?>(null) }
    var highlighting by remember { mutableStateOf(false) }
    var sel by remember { mutableStateOf<TextSel?>(null) }
    var selEnds by remember { mutableStateOf<Pair<PageCaret, PageCaret>?>(null) }
    var lookup by remember { mutableStateOf<LookupRequest?>(null) }
    // ---- read together with friends ----
    val readings = remember(id, Friends.home?.readings, Friends.saved.copies) { Friends.readingsOf(id) }
    var together by remember { mutableStateOf(false) }
    // The notes of the page only, or all of them.
    var pageNotes by remember { mutableStateOf<Set<String>?>(null) }
    var passage by remember { mutableStateOf<Passage?>(null) }
    var passageQuote by remember { mutableStateOf("") }
    var seenNotes by remember { mutableStateOf(emptySet<String>()) }
    val placed = rememberPlacedNotes(id, book, place, session.bookDir, readings)
    TellProgress(id, book, place, readings)
    val tickedFor = remember { arrayOf("") }
    session.onJump = {
        sheet = null
        together = false
        chrome = false
    }
    session.feedback = { Haptics.light(view) }

    // A jump (contents, search, a note...) leaves the selection behind.
    LaunchedEffect(place.jump.key) { sel = null }
    LaunchedEffect(sel) {
        if (sel != null) return@LaunchedEffect
        selEnds = null
        tickedFor[0] = ""
    }

    val ann = rememberStore(lib.annotations, id) { lib.annotations.get(id) }
    val tool = session.tool
    tool.color = settings.highlightColor

    // Highlights and the current search hit, as drawable marks per block.
    val searchMark = place.searchMark
    val listener = session.listener
    val listening = listener.playing != null
    listener.lang = lang
    listener.pageMode = settings.mode == ReadMode.PAGE
    val said = listener.current
    val marks = remember(ann, searchMark, said, placed, theme.dark, theme.accent) {
        val m = HashMap(marksOf(placed, theme))
        for ((b, list) in lib.annotations.highlightsByBlock(id)) m[b] = (m[b] ?: emptyList()) + list.map { Mark(it.s, it.e, highlightColor(it.color, theme.dark)) }
        if (said != null) m[said.b] = (m[said.b] ?: emptyList()) + Mark(said.s, said.e, theme.accent + "33")
        if (searchMark != null) m[searchMark.b] = (m[searchMark.b] ?: emptyList()) + Mark(searchMark.s, searchMark.e, theme.accent + "55")
        m as Map<Int, List<Mark>>
    }
    val stroke = tool.stroke
    val strokeMarks = remember(stroke, theme, settings.highlightColor) { tool.strokeMarks(theme) }

    // ---- the page ----
    val ctl = hash?.let { h ->
        remember(session, h) {
            PageController(book, lib.crashLog, h, pageSizesFile(session.bookDir), ::assetUrl)
        }
    }
    if (ctl != null) DisposableEffect(ctl) { onDispose { ctl.close() } }
    val pageInfo: PageInfo? = ctl?.pageInfo
    place.pageInfo = { ctl?.pageInfo }

    // ---- auto reading ----
    val auto = session.auto
    val running = auto.running
    // The voice's pace isn't the reader's speed either.
    place.autoRunning = { auto.running == true || listener.playing == true }
    val pos = place.pos
    LaunchedEffect(pos) { listener.pageMoved() }
    val end = place.end
    val covered = chrome || sheet != null || together || passage != null || note != null || sel != null || highlighting

    // Turning past the last page: the book is read; say so (instead of nothing happening).
    val pastEnd = {
        auto.stop()
        if (place.readingStory()) place.markFinished()
    }
    // A tap in the middle of the page pauses auto reading rather than opening the menu.
    val toggleChrome = {
        if (auto.running == true) auto.pause() else chrome = !chrome
    }
    // The screen stays on while reading, counted from the last page turn or tap.
    ScreenAwake(settings.screenAwake, listOf(pos, chrome, sheet, sel != null, note != null, highlighting), auto.active)
    // First time in page mode: the tap zones are shown.
    val showGuide = settings.mode == ReadMode.PAGE && !settings.seenTapZones && !highlighting && sheet == null

    val stopHighlighting = {
        highlighting = false
        tool.endMarking()
    }
    // Android back closes what's drawn over the page first, then leaves the book.
    val layer = backLayer(Layers(sel != null, sheet == SheetKind.DISPLAY, highlighting, chrome, running != null, showGuide))
    BackHandler(enabled = layer != null) {
        when (layer) {
            BackLayer.SELECTION -> sel = null
            BackLayer.DISPLAY -> {
                sheet = null
                chrome = false
            }
            BackLayer.HIGHLIGHT -> stopHighlighting()
            BackLayer.MENU -> chrome = false
            BackLayer.AUTO -> auto.stop()
            BackLayer.GUIDE -> lib.settings.set { it.copy(seenTapZones = true) }
            null -> {}
        }
    }

    // Bookmarks on the visible page. `end` is where the next page starts, so it isn't part of this page.
    val pageBookmarks = ann.bookmarks.filter { before(pos, Position(it.b, it.o)) && (end?.let { e -> strictlyBefore(Position(it.b, it.o), e) } ?: (it.b == pos.b)) }
    val toggleBookmark: () -> Unit = {
        Haptics.light(view)
        if (pageBookmarks.isNotEmpty()) {
            for (bm in pageBookmarks) lib.annotations.removeBookmark(id, bm.id)
        } else {
            val blk = book.block(pos.b)
            // The label the library also makes for a bookmark moved to a book converted again.
            lib.annotations.addBookmark(id, pos.b, pos.o, snippetAt(blk?.let(::blockText) ?: "", pos.o), book.chapterAt(pos.b)?.t)
        }
    }

    // The menu shows unless the display panel has taken its place; the system bars show with it.
    val menu = chrome && sheet != SheetKind.DISPLAY

    // Opened at a highlight: the place the chip goes back to may be in a chunk not in memory.
    val backChunk = place.backNeedsChunk
    LaunchedEffect(backChunk) {
        val c = backChunk ?: return@LaunchedEffect
        val ok = withContext(Dispatchers.IO) { runCatching { book.tryLoadChunk(c) }.isSuccess }
        if (ok) place.backChunkLoaded()
    }

    // The app went to the background or came back: the place is saved, and time away isn't reading.
    val owner = LocalLifecycleOwner.current
    DisposableEffect(owner, place) {
        val obs = LifecycleEventObserver { _, e ->
            when (e) {
                Lifecycle.Event.ON_STOP -> {
                    place.setActive(false)
                    listener.setActive(false)
                }
                Lifecycle.Event.ON_START -> {
                    place.setActive(true)
                    listener.setActive(true)
                }
                else -> {}
            }
        }
        owner.lifecycle.addObserver(obs)
        onDispose { owner.lifecycle.removeObserver(obs) }
    }

    val bg = hexColor(theme.bg)
    val failed = session.failed
    // Converted data missing or damaged: offer to convert again from the original file.
    if (status == BookStatus.ERROR || failed != null || (status == BookStatus.READY && !book.complete)) {
        ErrorScreen(
            "This book couldn't be opened",
            failed ?: lib.getBook(id)?.error ?: "Its prepared data is missing or damaged.",
            listOf(
                ErrorAction("Try again", primary = true) {
                    lib.reprocessBook(id)
                    Nav.back()
                },
                ErrorAction("Back to library") { Nav.back() },
            ),
        )
        return
    }
    if (book.chunkCount == 0 || needGuess || ctl == null) {
        Column(Modifier.fillMaxSize().background(bg).padding(24.dp), horizontalAlignment = Alignment.CenterHorizontally, verticalArrangement = Arrangement.Center) {
            CircularProgressIndicator(Modifier.size(28.dp), color = hexColor(theme.muted), strokeWidth = 2.5.dp)
            if (book.chunkCount == 0) {
                Text("Preparing book… ${((live?.progress ?: 0.0) * 100).roundToInt()}%", color = hexColor(theme.muted), modifier = Modifier.padding(top = 12.dp))
            }
            Tap({ Nav.back() }, Modifier.padding(top = 24.dp), label = "Back to library") {
                Text("Back to library", color = hexColor(theme.text), fontSize = 16.sp, fontWeight = FontWeight.SemiBold)
            }
        }
        return
    }

    SystemBars(menu, theme.dark)
    val info = readerInfo(book, pos, pageInfo, place.back, lib.stats.charsPerMinute(id))
    /** Go to page `n` by its number, or to a fraction of the book. */
    val goToPlace = { f: Double, n: Int? ->
        scope.launch {
            val p = withContext(Dispatchers.IO) { book.positionAt(f) } ?: return@launch
            place.goTo(p, null, true, n)
        }
        Unit
    }
    // A link on the page: a note opens over the page; any other place in the book (a note's link back to its reference) is jumped to.
    val onLink = { target: String ->
        chrome = false
        val m = book.manifest
        val anchor = m?.anchors?.get(target)
        // To the page with the reference itself, where the converter says where in its paragraph it is.
        if (anchor != null && m.notes?.get(target) == null) place.goTo(Position(anchor, m.anchorOffsets?.get(target) ?: 0)) else note = target
    }
    val textOf = remember(book) { bookTextOf(book) }
    val continues = remember(book) { bookContinues(book) }
    val texts = sel?.let { selectionTexts(it, textOf, continues) }
    val title = lib.getBook(id)?.title ?: ""

    BoxWithConstraints(Modifier.fillMaxSize().background(bg)) {
        val now = liveArea(maxWidth, maxHeight)
        val (area, settled, steady) = rememberReadingArea(menu, now)
        val autoInputs = AutoReader.Inputs(book, settings, lib.stats.charsPerMinute(id), pos, end, covered, area.width.toDouble())
        SideEffect { auto.update(autoInputs) }

        ctl.events = PageEvents(
            onPosition = { p, e, turned, toLast ->
                // Scroll mode: the text scrolled under the selection, so its menu no longer points at it.
                if (turned && settings.mode == ReadMode.SCROLL) selEnds = null
                place.onPosition(p, e, turned, toLast)
            },
            onTap = toggleChrome,
            onLink = onLink,
            onLayoutReady = { session.draft.onLayoutReady() },
            onEnd = pastEnd,
            onAutoInterrupt = { auto.pause() },
            onAutoEnd = { auto.stop() },
            onReachEnd = { place.onScrolledToEnd() },
            onMarkTap = { p -> if (p != null) tool.markTap(p) },
            onMarkDrag = { a, z, done -> tool.markDrag(a, z, done) },
            onSelection = { s: PageSelection? ->
                val range = s?.let { "${it.a.b}:${it.a.o}-${it.z.b}:${it.z.o}" } ?: ""
                if (s != null && range != tickedFor[0]) Haptics.select(view)
                tickedFor[0] = range
                chrome = false
                sel = s?.let { TextSel(it.a, it.z) }
                selEnds = s?.let { it.start to it.end }
            },
        )
        val props = PageProps(
            settings = settings,
            theme = theme,
            lang = lang,
            area = area,
            settled = settled,
            steady = steady,
            start = place.latest,
            startKey = place.jump.key,
            startPage = place.jump.page,
            version = version,
            marks = marks,
            stroke = strokeMarks,
            turn = session.turn,
            autoScroll = auto.scrollSpeed,
            marking = highlighting,
            selected = sel != null,
        )
        SideEffect { ctl.update(props) }

        WebReader(ctl, props, book, session.bookDir, title, pageBookmarks.isNotEmpty(), info.footerRight)

        if (place.endChip && !chrome && !highlighting && sel == null && sheet == null) {
            BackChip("Finished. Look back", bars, { Nav.replace(Route.Finished(id)) }, { place.hideEndChip() }, icon = "checkmark-done")
        } else {
            val back = place.back
            if (back != null && !chrome && !highlighting && sel == null && sheet == null && running == null && !listening) {
                BackChip(info.backLabel, bars, {
                    place.setBack(null)
                    place.goTo(back.pos, null, false)
                }, { place.setBack(null) })
            } else {
                val here = notesHere(placed, pos, end).filter { it.note.id !in seenNotes }
                if (here.isNotEmpty() && !chrome && !highlighting && sel == null && sheet == null && !together && running == null && !listening) {
                    val ids = here.map { it.note.id }.toSet()
                    BackChip(chipLabel(here), bars, {
                        pageNotes = ids
                        together = true
                        seenNotes = seenNotes + ids
                    }, { seenNotes = seenNotes + ids }, icon = "chatbubble-ellipses-outline", solid = true)
                }
            }
        }
        session.draft.draft?.let { LivePreview(book, lang, area, it, theme, pos) }
        Chrome(
            visible = menu,
            theme = bars,
            title = title,
            chapter = book.chapterAt(pos.b)?.t,
            chapterAt = info.dragChapter,
            fraction = info.fraction,
            info = info.chromeInfo,
            infoAt = info.dragInfo,
            pageLabel = info.pageLabel,
            bookmarked = pageBookmarks.isNotEmpty(),
            autoLabel = if (settings.mode == ReadMode.PAGE) "Auto page turn" else "Auto-scroll",
            a = ChromeActions(
                onBack = { Nav.back() },
                onFriends = if (readings.isEmpty()) null else ({
                    chrome = false
                    pageNotes = null
                    together = true
                }),
                onListen = {
                    chrome = false
                    auto.stop()
                    listener.start()
                },
                onAuto = {
                    chrome = false
                    listener.stop()
                    auto.start()
                },
                onSearch = { sheet = SheetKind.SEARCH },
                onBookmark = toggleBookmark,
                onContents = { sheet = SheetKind.NAV },
                onDisplay = { sheet = SheetKind.DISPLAY },
                onHighlight = {
                    chrome = false
                    highlighting = true
                },
                // With page numbers the slider goes to the page its label says.
                onSeek = { f -> goToPlace(f, info.sliderPage?.invoke(f)) },
                onGoTo = { sheet = SheetKind.GOTO },
                onPrevChapter = info.prevChapter?.let { b -> { place.goTo(Position(b, 0)) } },
                onNextChapter = info.nextChapter?.let { b -> { place.goTo(Position(b, 0)) } },
            ),
        )
        if (showGuide) TapZones(bars, settings.tapForward) { lib.settings.set { it.copy(seenTapZones = true) } }
        if (running != null && !chrome && !highlighting && sel == null) {
            val wpm = autoWpm(settings, lib.stats.charsPerMinute(id))
            AutoBar(
                theme = bars,
                bottom = area.bottom + (if (settings.mode == ReadMode.PAGE) FOOTER else SCROLL_BADGE).toFloat() + 6,
                wpm = wpm,
                running = running,
                pageTimer = auto.pageTimer,
                onSlower = { lib.settings.set { it.copy(autoWpm = stepWpm(wpm, -1).toDouble()) } },
                onFaster = { lib.settings.set { it.copy(autoWpm = stepWpm(wpm, 1).toDouble()) } },
                onToggle = { if (running) auto.pause() else auto.start() },
                onStop = { auto.stop() },
            )
        }
        if (listening && !chrome && !highlighting && sel == null) {
            ListenBar(bars, area.bottom + (if (settings.mode == ReadMode.PAGE) FOOTER else SCROLL_BADGE).toFloat() + 6, listener)
        }
        if (highlighting) {
            val bar = toolBar(area.top.toDouble(), settings.mode)
            val made = tool.made
            HighlightBar(
                theme = bars,
                height = bar.height.toFloat(),
                row = bar.row.toFloat(),
                reach = bar.reach.toFloat(),
                left = area.left,
                right = area.right,
                color = settings.highlightColor,
                made = made.isNotEmpty(),
                hasNote = made.firstOrNull()?.let(::hasNote) == true,
                onColor = { c -> lib.settings.set { it.copy(highlightColor = c) } },
                onNote = {
                    made.firstOrNull()?.let { h ->
                        val had = !h.note.isNullOrEmpty()
                        Dialogs.showPrompt(
                            if (had) "Edit note" else "Add note",
                            // Emptying an existing note removes it.
                            PromptOptions(initial = h.note ?: "", placeholder = "Your note", multiline = true, allowEmpty = had) { n ->
                                lib.annotations.updateHighlight(id, h.id, note = n)
                            },
                        )
                    }
                },
                onCopy = {
                    if (made.isNotEmpty()) {
                        Clipboard.copy(context, tool.madeText())
                        Haptics.light(view)
                    }
                },
                onRemove = { tool.removeMade() },
                onDone = stopHighlighting,
            )
        }
        val ends = selEnds
        if (sel != null && ends != null && !highlighting && texts != null) {
            SelectionMenu(
                start = ends.first,
                end = ends.second,
                width = area.width,
                height = area.height,
                canLookUp = texts.oneWord,
                onCopy = {
                    Clipboard.copy(context, texts.exact)
                    Haptics.light(view)
                    sel = null
                },
                onLookUp = {
                    lookup = LookupRequest(LookupKind.DEFINE, jsTrim(texts.words))
                    sel = null
                },
                onTranslate = {
                    lookup = LookupRequest(LookupKind.TRANSLATE, jsTrim(texts.words))
                    sel = null
                },
                onShare = {
                    val s = sel
                    if (readings.isEmpty() || s == null || jsTrim(texts.exact).isEmpty()) {
                        QuoteCards.show(Quote(texts.exact, title, lib.getBook(id)?.author ?: "", id))
                    } else {
                        passageQuote = texts.exact
                        passage = passageOf(texts.exact, Position(s.a.b, s.a.o), Position(s.z.b, s.z.o), book.fraction(Position(s.z.b, s.z.o))) { textOf(it) ?: "" }
                    }
                    sel = null
                },
            )
        }
        NavigatorSheet(sheet == SheetKind.NAV, { sheet = null }, bars, book, pos.b) { p, mark -> place.goTo(p, mark) }
        SearchSheet(sheet == SheetKind.SEARCH, { sheet = null }, bars, book) { p, mark -> place.goTo(p, mark) }
        GoToSheet(
            visible = sheet == SheetKind.GOTO,
            theme = bars,
            page = pageInfo?.let { GoToPage(it.page, it.total, it.approx, it.numbers.ready) },
            preparing = if (book.complete) null else (book.progress * 100).roundToInt(),
            fraction = info.fraction,
            onClose = { sheet = null },
            onGo = { f, page -> goToPlace(f, page) },
        )
        DisplayPanel(
            visible = sheet == SheetKind.DISPLAY,
            onClose = {
                sheet = null
                chrome = false
            },
            settings = settings,
            theme = bars,
            onSlide = { patch, done -> session.draft.onSlide(settings, patch, done) },
        )
        NoteSheet(book, lang, note, settings, bars, { note = null }) { p ->
            note = null
            place.goTo(p)
        }
        LookupSheet(lookup, lang, bars) { lookup = it }
        TogetherSheet(together, bars, readings, placed, pageNotes, { together = false }) { at ->
            place.goTo(Position(at.b, at.o), if (at.b == at.endB) at.o to at.endO else null)
        }
        PassageSheet(passage, bars, readings, { passage = null }) { QuoteCards.show(Quote(passageQuote, title, lib.getBook(id)?.author ?: "", id)) }
    }
}

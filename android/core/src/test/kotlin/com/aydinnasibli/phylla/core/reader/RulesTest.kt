// Ports of test/autoRead, gestures, navigate, finish and svgSize.
package com.aydinnasibli.phylla.core.reader

import com.aydinnasibli.phylla.core.engine.Position
import com.aydinnasibli.phylla.core.engine.TocEntry
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertNull
import kotlin.test.assertTrue

class AutoReadTest {
    @Test
    fun `a page stays as long as reading it takes`() {
        // 1500 characters at 250 wpm (1500 chars/min): one minute.
        assertEquals(60_000.0, pageDelay(1500.0, 250.0))
        // A short last page of a chapter turns sooner, but never in under 2 s.
        assertEquals(12_000.0, pageDelay(300.0, 250.0))
        assertEquals(2000.0, pageDelay(5.0, 250.0))
    }

    @Test
    fun `speed buttons move about 10 percent and stay in range`() {
        assertEquals(220, stepWpm(200, 1))
        assertEquals(180, stepWpm(200, -1))
        assertEquals(MAX_WPM, stepWpm(MAX_WPM, 1))
        assertEquals(MIN_WPM, stepWpm(MIN_WPM, -1))
        assertEquals(70, stepWpm(60, 1)) // small numbers still move
    }

    @Test
    fun `scrolls faster for faster reading and bigger text`() {
        val base = scrollSpeed(250.0, 350.0, 19.0, 28.0)
        assertEquals(base * 2, scrollSpeed(500.0, 350.0, 19.0, 28.0), 1e-9)
        assertTrue(scrollSpeed(250.0, 350.0, 19.0, 40.0) > base)
        // 1500 chars/min, ~37 chars per line at 28 pt lines: about 19 pt a second.
        assertTrue(base > 15)
        assertTrue(base < 25)
    }
}

class GesturesTest {
    private val w = 390.0 // an iPhone's width in points

    @Test
    fun `left 25 percent back, middle 50 percent menu, right 25 percent forward`() {
        assertEquals(TapZone.PREV, tapZone(20.0, w))
        assertEquals(TapZone.PREV, tapZone(w * 0.24, w))
        assertEquals(TapZone.MENU, tapZone(w * 0.26, w))
        assertEquals(TapZone.MENU, tapZone(w * 0.5, w))
        // "A bit right of the middle", and well beyond, is still the menu.
        assertEquals(TapZone.MENU, tapZone(w * 0.6, w))
        assertEquals(TapZone.MENU, tapZone(w * 0.74, w))
        assertEquals(TapZone.NEXT, tapZone(w * 0.76, w))
    }

    @Test
    fun `a tapping finger that wobbles quickly is a tap, not a page turn`() {
        // 9–20 pt in a few ms used to turn the page (velocity alone was enough).
        assertEquals(SwipeOutcome.TAP, swipeOutcome(-9.0, -0.9, w))
        assertEquals(SwipeOutcome.TAP, swipeOutcome(-20.0, -1.2, w))
        assertEquals(SwipeOutcome.TAP, swipeOutcome(15.0, 0.8, w))
    }

    @Test
    fun `a real swipe turns the page`() {
        assertEquals(SwipeOutcome.NEXT, swipeOutcome(-120.0, -0.2, w)) // slow but long
        assertEquals(SwipeOutcome.PREV, swipeOutcome(90.0, 0.1, w))
        assertEquals(SwipeOutcome.NEXT, swipeOutcome(-40.0, -0.9, w)) // short but a deliberate flick
    }

    @Test
    fun `a hesitant drag that comes back does nothing`() {
        assertEquals(SwipeOutcome.NONE, swipeOutcome(-30.0, 0.3, w))
        assertEquals(SwipeOutcome.NONE, swipeOutcome(-40.0, 0.9, w)) // flicked back the other way
    }
}

class NavigateTest {
    // Chapters start at blocks 0, 10, 20; a part heading shares block 10 with its first chapter.
    private val toc = listOf(TocEntry("One", 0, 0), TocEntry("Part II", 0, 10), TocEntry("Two", 1, 10), TocEntry("Three", 1, 20))

    @Test
    fun `next chapter`() {
        assertEquals(10, chapterTarget(toc, Position(3, 0), 1))
        assertEquals(20, chapterTarget(toc, Position(10, 0), 1))
        assertNull(chapterTarget(toc, Position(25, 0), 1))
    }

    @Test
    fun `previous chapter - the start of this one first, then the one before`() {
        assertEquals(10, chapterTarget(toc, Position(15, 0), -1))
        assertEquals(0, chapterTarget(toc, Position(10, 0), -1))
        // Further into the chapter's first paragraph: back to its start, not the chapter before.
        assertEquals(10, chapterTarget(toc, Position(10, 500), -1))
        assertNull(chapterTarget(toc, Position(0, 0), -1))
        assertNull(chapterTarget(emptyList(), Position(5, 0), -1))
    }

    @Test
    fun `a page number or a percentage`() {
        assertEquals(0.0025, parseGoTo("1", 200)) // the middle of page 1
        assertEquals(0.5025, parseGoTo(" 101 ", 200))
        assertEquals(0.45, parseGoTo("45%", 200))
        assertEquals(0.125, parseGoTo("12,5%", 200))
        // No page numbers (scroll mode): a plain number is a percentage.
        assertEquals(0.45, parseGoTo("45", null))
        for (bad in listOf("", "abc", "0", "201", "2.5", "150%", "-3")) assertNull(parseGoTo(bad, 200), bad)
    }
}

class FinishTest {
    private fun toc(vararg titles: String) = titles.mapIndexed { i, t -> TocEntry(t, 0, i * 100) }

    @Test
    fun `recognises back matter titles`() {
        for (t in listOf("Notes", "NOTES.", "Acknowledgments", "About the Author", "Also by Haruki Murakami", "Примечания", "Об авторе", "Qeydlər", "Yazar Hakkında", "A Preview of The Next Book")) {
            assertTrue(isBackMatter(t), t)
        }
        for (t in listOf("Chapter 12", "Epilogue", "The Notes of a Madman", "Глава 3", "Index Cards and Other Stories")) assertFalse(isBackMatter(t), t)
    }

    @Test
    fun `Turkish titles in capitals, with the dotted and dotless i`() {
        for (t in listOf("YAZAR HAKKINDA", "İçindekiler", "İÇİNDEKİLER", "DİZİN", "KAYNAKÇA", "TEŞEKKÜRLER", "Yazar hakkında")) assertTrue(isBackMatter(t), t)
        assertFalse(isBackMatter("BİRİNCİ BÖLÜM"))
    }

    // Blocks are 100 characters each here.
    private val at = { b: Int -> b * 100 }

    @Test
    fun `the story ends where the trailing back matter starts`() {
        assertEquals(300, storyEnd(toc("One", "Two", "Three", "Acknowledgements", "Notes"), at, 50_000))
        // Back matter in the middle doesn't count; only what ends the book.
        assertNull(storyEnd(toc("One", "Notes", "Two", "Three"), at, 40_000))
        // A book with no back matter ends on its last page.
        assertNull(storyEnd(toc("One", "Two"), at, 20_000))
        // Too early in the book to be trusted.
        assertNull(storyEnd(toc("Preface", "Notes"), at, 100_000))
    }

    @Test
    fun `notes split by chapter, and a long index, still end the story`() {
        val nested = listOf(
            TocEntry("One", 0, 0),
            TocEntry("Two", 0, 100),
            TocEntry("Notes", 0, 200),
            TocEntry("Chapter 1", 1, 210),
            TocEntry("Chapter 2", 1, 220),
            TocEntry("Index", 0, 300),
        )
        assertEquals(200, storyEnd(nested, at, 25_000))
        // The index has far more (tiny) blocks than the story, but fewer characters.
        assertEquals(100, storyEnd(toc("One", "Index"), { b -> if (b == 0) 0 else 90_000 }, 100_000))
    }

    // The story is blocks 0–899, the notes start at 900, the last page shows block 990.
    private fun step(runStart: Int? = 100, prev: Int = 880, now: Int = 890, turnedToLast: Boolean = false, storyEnd: Int? = 900) =
        finishesBook(Step(runStart, prev, now, turnedToLast, storyEnd))

    @Test
    fun `turning pages from the story into the notes, or onto the last page`() {
        assertTrue(step(prev = 895, now = 905))
        assertTrue(step(prev = 980, now = 990, turnedToLast = true))
        assertFalse(step(prev = 880, now = 890)) // still in the story
    }

    @Test
    fun `not by jumping, or reading notes that were jumped to`() {
        assertFalse(step(runStart = null, prev = 300, now = 905)) // the jump itself
        assertFalse(step(runStart = 905, prev = 905, now = 910)) // turning a page in the notes
        assertFalse(step(runStart = 905, prev = 980, now = 990, turnedToLast = true)) // ...to the end of them
    }

    @Test
    fun `not by laying pages out again - the reader says it was no page turn`() {
        assertFalse(step(prev = 980, now = 990, turnedToLast = false))
        assertFalse(step(prev = 905, now = 905))
    }

    @Test
    fun `books without back matter - the last page`() {
        assertTrue(step(storyEnd = null, prev = 980, now = 990, turnedToLast = true))
        assertFalse(step(storyEnd = null, prev = 980, now = 985))
    }
}

class SvgSizeTest {
    @Test
    fun `its width and height`() {
        assertEquals(PixelSize(600, 400), svgSize("<?xml version=\"1.0\"?>\n<svg xmlns=\"http://www.w3.org/2000/svg\" width=\"600\" height=\"400\">"))
        assertEquals(PixelSize(40, 20), svgSize("<svg width='30pt' height='15pt'>"))
    }

    @Test
    fun `the viewBox, or the viewBox with one of them`() {
        assertEquals(PixelSize(1200, 800), svgSize("<svg viewBox=\"0 0 1200 800\" xmlns=\"http://www.w3.org/2000/svg\">"))
        assertEquals(PixelSize(300, 200), svgSize("<svg width=\"300\" viewBox=\"0,0,1200,800\">"))
        // A percentage says nothing about the picture: the viewBox does.
        assertEquals(PixelSize(640, 480), svgSize("<svg width=\"100%\" height=\"100%\" viewBox=\"0 0 640 480\">"))
    }

    @Test
    fun `nothing to go by`() {
        assertNull(svgSize("<svg xmlns=\"http://www.w3.org/2000/svg\">"))
        assertNull(svgSize("not a picture"))
    }
}

class FormatTest {
    @Test
    fun `sizes, minutes and plurals as the screens say them`() {
        assertEquals("1 KB", formatBytes(10))
        assertEquals("2 KB", formatBytes(1536))
        assertEquals("1.5 MB", formatBytes(1024L * 1024 * 3 / 2))
        assertEquals("150 MB", formatBytes(150L * 1024 * 1024))
        assertEquals("< 1 min", formatMinutes(0.4))
        assertEquals("3 min", formatMinutes(2.5))
        assertEquals("1 h 20 min", formatMinutes(80.0))
        assertEquals("2 h", formatMinutes(120.0))
        assertEquals("1 highlight", plural(1, "highlight", "highlights"))
        assertEquals("3 highlights", plural(3, "highlight", "highlights"))
        assertEquals("1.00", jsToFixed(1.005, 2))
        assertEquals("-0.0", jsToFixed(-0.04, 1))
        assertEquals(
            "27 October 2026",
            formatLongDate(java.time.LocalDate.of(2026, 10, 27).atStartOfDay(java.time.ZoneOffset.UTC).toInstant().toEpochMilli(), java.util.Locale.UK, java.time.ZoneOffset.UTC),
        )
    }
}

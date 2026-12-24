// How a TXT file's lines become paragraphs: hard-wrapped text (Project
// Gutenberg wraps at about 70 characters) is joined back into paragraphs,
// verse keeps its line breaks, and chapter headings are found, Turkish ones
// too, but not in a list of contents.
package com.aydinnasibli.phylla.core.engine

import org.junit.jupiter.api.Nested
import org.junit.jupiter.api.Test
import kotlin.math.floor
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertTrue

class TxtLayoutTest {
    private val words =
        "the morning was cold and grey when he left the house and walked along the river towards the town where his sister lived with her husband and their children who had not seen him for many years".split(' ')
    private var seed = 1L

    private fun rnd(): Double {
        seed = (seed * 16807) % 2147483647
        return seed / 2147483647.0
    }

    /** A paragraph of a few sentences. */
    private fun paragraph(sentences: Int): String {
        val out = ArrayList<String>()
        for (s in 0 until sentences) {
            val n = 6 + floor(rnd() * 14).toInt()
            val w = MutableList(n) { words[floor(rnd() * words.size).toInt()] }
            w[0] = w[0][0].uppercase() + w[0].substring(1)
            out.add(w.joinToString(" ") + if (rnd() < 0.2) "?" else ".")
        }
        return out.joinToString(" ")
    }

    /** Greedy wrapping at `width`, as tools that hard-wrap text do; `indent` starts the first line. */
    private fun wrap(p: String, width: Int, indent: String = ""): List<String> {
        val lines = ArrayList<String>()
        var line = indent
        for (w in p.split(' ')) {
            if (jsTrim(line).isNotEmpty() && line.length + 1 + w.length > width) {
                lines.add(line)
                line = w
            } else {
                line = if (jsTrim(line).isNotEmpty()) "$line $w" else line + w
            }
        }
        if (line.isNotEmpty()) lines.add(line)
        return lines
    }

    private fun book(paras: Int = 60): List<String> {
        seed = 1
        return List(paras) { paragraph(3 + floor(rnd() * 6).toInt()) }
    }

    private fun texts(r: Ingested) = r.blocks.map(::blockText)

    @Nested
    inner class `hard-wrapped text is joined into paragraphs` {
        private val paras = book()

        @Test
        fun `blank lines between long paragraphs (Gutenberg)`() {
            val txt = paras.joinToString("\r\n\r\n") { wrap(it, 70).joinToString("\r\n") }
            val layout = detectLayout(listOf(txt.split("\r\n")))
            assertEquals(70, layout.wrap)
            assertEquals(true, layout.blank)
            val r = ingestBytes(enc(txt), "b.txt")
            assertEquals(paras, texts(r))
        }

        @Test
        fun `no blank lines, each paragraph starting with an indent`() {
            val txt = paras.joinToString("\n") { wrap(it, 72, "    ").joinToString("\n") }
            val r = ingestBytes(enc(txt), "b.txt")
            assertEquals(paras, texts(r))
        }

        @Test
        fun `no blank lines and no indent - a paragraph ends with a short line ending a sentence`() {
            val txt = paras.joinToString("\n") { wrap(it, 72).joinToString("\n") }
            val r = ingestBytes(enc(txt), "b.txt")
            // Only a paragraph whose last line happens to be full can't be told from the next one.
            val full = paras.indices.count { i -> i + 1 < paras.size && wrap(paras[i], 72).last().length + 1 + paras[i + 1].indexOf(' ') > 72 }
            assertTrue(r.blocks.size >= paras.size - full)
            assertTrue(texts(r)[0].startsWith(paras[0]))
        }

        @Test
        fun `chapter headings in wrapped text, with or without blank lines around them`() {
            fun chapter(n: Int) = "CHAPTER ${listOf("I", "II", "III")[n]}."
            val blank = (0..2).joinToString("\n\n\n") { n ->
                "${chapter(n)}\n\n" + paras.subList(n * 5, n * 5 + 5).joinToString("\n\n") { wrap(it, 70).joinToString("\n") }
            }
            val tight = (0..2).joinToString("\n") { n ->
                "${chapter(n)}\n" + paras.subList(n * 5, n * 5 + 5).joinToString("\n") { wrap(it, 70).joinToString("\n") }
            }
            for (txt in listOf(blank, tight)) {
                val r = ingestBytes(enc(txt), "b.txt")
                assertEquals(listOf("CHAPTER I.", "CHAPTER II.", "CHAPTER III."), r.manifest.toc.map { it.t })
            }
        }

        @Test
        fun `short lines inside wrapped text (a letter’s heading, a poem) keep their line breaks`() {
            fun prose(ps: List<String>) = ps.joinToString("\n\n") { wrap(it, 70).joinToString("\n") }
            val txt =
                prose(paras.subList(0, 8)) +
                    "\n\nTitle: Metamorphosis\nAuthor: Franz Kafka\nTranslator: David Wyllie\n\n" +
                    "    The woods are lovely, dark and deep,\n    But I have promises to keep,\n    And miles to go before I sleep.\n\n" +
                    prose(paras.subList(8, 16))
            val r = ingestBytes(enc(txt), "b.txt")
            assertEquals(
                paras.subList(0, 8) +
                    "Title: Metamorphosis\nAuthor: Franz Kafka\nTranslator: David Wyllie" +
                    "The woods are lovely, dark and deep,\nBut I have promises to keep,\nAnd miles to go before I sleep." +
                    paras.subList(8, 16),
                texts(r),
            )
        }
    }

    @Nested
    inner class verse {
        private val stanza1 = listOf("Two roads diverged in a yellow wood,", "And sorry I could not travel both", "And be one traveler, long I stood")
        private val stanza2 = listOf("Then took the other, as just as fair,", "And having perhaps the better claim,", "Because it was grassy and wanted wear;")

        @Test
        fun `stanzas keep their lines, with a gap between them`() {
            val txt = "${stanza1.joinToString("\n")}\n\n${stanza2.joinToString("\n")}\n\n".repeat(12)
            val r = ingestBytes(enc(txt), "p.txt")
            assertEquals(BlockKind.V, r.blocks[0].k)
            assertEquals(listOf(stanza1.joinToString("\n"), "", stanza2.joinToString("\n")), texts(r).subList(0, 3))
            assertEquals(BlockKind.SP, r.blocks[1].k)
        }

        @Test
        fun `short prose lines broken anywhere are still joined (they run on in lower case)`() {
            val r = ingestBytes(enc("It was a dark\nand stormy night.\n\nThe end\ncame.\n"), "b.txt")
            assertEquals(listOf("It was a dark and stormy night.", "The end came."), texts(r))
        }
    }

    @Nested
    inner class `chapter headings` {
        @Test
        fun `Turkish headings, matched whatever their capitals and dotted or dotless i`() {
            for (h in listOf(
                "Birinci Bölüm", "BİRİNCİ BÖLÜM…", "On İkinci Bölüm", "Son Bölüm", "1. Bölüm", "6. BÖLÜM", "IV. KISIM", "Bölüm 3", "BÖLÜM III", "KISIM 2",
                "Kısım 2", "ÖNSÖZ", "Önsöz", "GİRİŞ", "SONSÖZ", "İÇİNDEKİLER", "Bölüm: Yeni Başlangıç",
            )) {
                assertTrue(isHeadingLine(h), h)
            }
            for (s in listOf("Giriş kapısı açıktı.", "Birinci bölüm bitti, ikincisi başladı ve herkes sustu.", "1. bölümde anlatıldığı gibi", "Bölümün sonunda herkes ağladı.")) {
                assertFalse(isHeadingLine(s), s)
            }
        }

        @Test
        fun `English ones as before, and not a caption’s end`() {
            for (h in listOf("Chapter 12", "CHAPTER I.", "Part II: The Return", "Letter 4", "Prologue", "Глава первая", "XIV")) assertTrue(isHeadingLine(h), h)
            for (s in listOf("Part of me wanted to stay.", "Book me a flight, she said.", "Chapter I.]", "chapter and verse")) assertFalse(isHeadingLine(s), s)
        }

        @Test
        fun `a Turkish TXT gets its contents`() {
            val body = book(6).joinToString("\n\n")
            val txt = listOf("ÖNSÖZ", body, "BİRİNCİ BÖLÜM", body, "2. Bölüm", body, "SONSÖZ", body).joinToString("\n\n")
            val r = ingestBytes(enc(txt), "kitap.txt")
            assertEquals(listOf("ÖNSÖZ", "BİRİNCİ BÖLÜM", "2. Bölüm", "SONSÖZ"), r.manifest.toc.map { it.t })
        }

        @Test
        fun `a list of contents is a list, not a run of chapters each on its own page`() {
            val chapters = listOf("Chapter I.", "Chapter II.", "Chapter III.", "Chapter IV.")
            val body = book(3).joinToString("\n\n") { wrap(it, 70).joinToString("\n") }
            for (list in listOf(chapters.joinToString("\n"), chapters.joinToString("\n\n"))) {
                val txt = "Contents\n\n$list\n\n\n${chapters.joinToString("\n\n\n") { "$it\n\n$body" }}"
                val r = ingestBytes(enc(txt), "b.txt")
                val toc = r.manifest.toc.map { it.t }
                assertEquals(chapters, toc.takeLast(4))
                assertTrue(toc.size <= 5)
                // The listed entries are plain text before the first chapter.
                val first = r.manifest.toc.first { it.t == "Chapter I." }.b
                assertTrue(texts(r).subList(0, first).joinToString("\n").contains("Chapter IV."))
            }
        }
    }

    @Nested
    inner class `headings in a row, and lines that only look like headings` {
        private val body =
            "Alexey Fyodorovitch Karamazov was the third son of Fyodor Pavlovitch\nKaramazov, a land owner well known in our district in his own day, and\nstill remembered among us owing to his gloomy and tragic death, which\nhappened thirteen years ago, and which I shall describe in its proper\nplace."

        @Test
        fun `PART, Book, Chapter in a row (Gutenberg 28054, The Brothers Karamazov) are headings, not a list of contents`() {
            fun part(p: String, b: String) = "$p\n\n\n\n$b\n\n\n\nChapter I.\n\n\n$body\n\n$body\n\n\nChapter II.\n\n\n$body\n\n$body\n\n\n"
            val r = ingestBytes(enc(part("PART I", "Book I. The History Of A Family") + part("PART II", "Book IV. Lacerations")), "b.txt")
            assertEquals(
                listOf("PART I", "Book I. The History Of A Family", "Chapter I.", "Chapter II.", "PART II", "Book IV. Lacerations", "Chapter I.", "Chapter II."),
                r.manifest.toc.map { it.t },
            )
        }

        @Test
        fun `a list of contents ending with the text’s own “BOOK ONE”, “CHAPTER I” (War and Peace)`() {
            val list = listOf("BOOK ONE: 1805", "CHAPTER I", "CHAPTER II", "BOOK TWO: 1805", "CHAPTER I", "CHAPTER II")
            val txt = "CONTENTS\n\n${list.joinToString("\n\n") { "    $it" }}\n\n\n\nBOOK ONE: 1805\n\n\nCHAPTER I\n\n$body\n\n\nCHAPTER II\n\n$body\n"
            val r = ingestBytes(enc(txt), "b.txt")
            assertEquals(listOf("CONTENTS", "BOOK ONE: 1805", "CHAPTER I", "CHAPTER II"), r.manifest.toc.map { it.t })
        }

        @Test
        fun `“BOOK FOURTH—SUCCOR FROM BELOW…” is a heading, a heading wrapped onto a second line reads as one line`() {
            val prose = List(12) { body }.joinToString("\n\n")
            val txt = "BOOK FOURTH—SUCCOR FROM BELOW MAY TURN OUT TO BE SUCCOR FROM ON HIGH\n\n$prose\n\nCHAPTER II—MOTHER PLUTARQUE FINDS NO DIFFICULTY IN EXPLAINING A\nPHENOMENON\n\n$prose"
            val r = ingestBytes(enc(txt), "b.txt")
            assertEquals(
                listOf("BOOK FOURTH—SUCCOR FROM BELOW MAY TURN OUT TO BE SUCCOR FROM ON HIGH", "CHAPTER II—MOTHER PLUTARQUE FINDS NO DIFFICULTY IN EXPLAINING A PHENOMENON"),
                r.manifest.toc.map { it.t },
            )
            assertFalse(r.blocks.filter { it.k == BlockKind.H }.map(::blockText)[1].contains('\n'))
        }

        @Test
        fun `a two-line paragraph starting “Part 2 of …” in wrapped text is not a heading`() {
            // /(.{1,68})(\s|$)/g with JS's \s and $ (end of input, no /m).
            val wrap68 = Regex("(.{1,68})($JS_SPACE_CLASS|\\z)")
            fun p(s: String) = jsTrim(s.replace(wrap68, "$1\n"))
            val prose = MutableList(30) { p(body.replace('\n', ' ')) }
            prose[10] = "Part 2 of the agreement says that the farmers keep the land along the\nriver and the mill."
            val r = ingestBytes(enc(prose.joinToString("\n\n")), "b.txt")
            assertEquals(emptyList<TocEntry>(), r.manifest.toc)
            assertEquals(BlockKind.P, r.blocks[10].k)
        }

        @Test
        fun `indented paragraphs, one a line - a heading doesn’t swallow the unindented first paragraph after it`() {
            val words = (0 until 40).joinToString(" ") { "word$it" }
            val s = StringBuilder()
            for (c in 1..3) {
                s.append("CHAPTER $c\nThe first paragraph of chapter $c is not indented, as in printed books. $words.\n")
                for (k in 0 until 6) s.append("\tAnother paragraph $k of chapter $c. $words.\n")
            }
            val r = ingestBytes(enc(s.toString()), "b.txt")
            assertEquals(listOf("CHAPTER 1", "CHAPTER 2", "CHAPTER 3"), r.manifest.toc.map { it.t })
            assertTrue(blockText(r.blocks[1]).startsWith("The first paragraph of chapter 1"))
        }

        @Test
        fun `a title taken from the first line is stored like the text (composed)`() {
            val r = ingestBytes(enc("Bölüm Bir\n\nMetin.\n"), "Untitled")
            assertEquals("Bölüm Bir", r.manifest.title)
        }
    }
}

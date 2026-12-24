package com.aydinnasibli.phylla.core.engine

import org.junit.jupiter.api.Nested
import org.junit.jupiter.api.Test
import kotlin.test.assertEquals
import kotlin.test.assertNull

class LanguageTest {
    private val turkish =
        "Ağaçların gölgesinde oturan yaşlı adam, İstanbul’un eski sokaklarını düşünüyordu. Işık yavaş yavaş kayboluyor, " +
            "deniz kıyısındaki evlerin pencerelerinde lambalar yanıyordu. Çocukluğunda bu sokaklarda koşar, arkadaşlarıyla " +
            "saklambaç oynardı. Şimdi her şey değişmişti ama denizin kokusu hâlâ aynıydı. Bir süre daha oturdu, sonra " +
            "kalkıp ağır adımlarla evine doğru yürüdü. Kapının önünde durdu ve gökyüzüne baktı; yıldızlar birer birer çıkıyordu."
    private val english =
        "It is a truth universally acknowledged, that a single man in possession of a good fortune, must be in want of a wife. " +
            "However little known the feelings or views of such a man may be on his first entering a neighbourhood, this truth is " +
            "so well fixed in the minds of the surrounding families, that he is considered the rightful property of some one or " +
            "other of their daughters. \"My dear Mr. Bennet,\" said his lady to him one day, \"have you heard that Netherfield Park is let at last?\""
    private val russian =
        "Все счастливые семьи похожи друг на друга, каждая несчастливая семья несчастлива по-своему. Все смешалось в доме " +
            "Облонских. Жена узнала, что муж был в связи с бывшею в их доме француженкою-гувернанткой, и объявила мужу, что не " +
            "может жить с ним в одном доме. Положение это продолжалось уже третий день и мучительно чувствовалось и самими супругами."

    @Nested
    inner class `language tags` {
        @Test
        fun `two-letter codes from tags, three-letter codes and names`() {
            assertEquals("tr", normaliseLanguage("tr-TR"))
            assertEquals("tr", normaliseLanguage("TR"))
            assertEquals("tr", normaliseLanguage("tur"))
            assertEquals("tr", normaliseLanguage("Turkish"))
            assertEquals("tr", normaliseLanguage("Türkçe"))
            assertEquals("en", normaliseLanguage("en_US"))
            assertEquals("en", normaliseLanguage("eng"))
            assertEquals("ru", normaliseLanguage("rus"))
        }

        @Test
        fun `nothing for empty or unknown tags`() {
            assertNull(normaliseLanguage(null))
            assertNull(normaliseLanguage(""))
            assertNull(normaliseLanguage("  "))
            assertNull(normaliseLanguage("klingon"))
            // (Not something every object has.)
            assertNull(normaliseLanguage("constructor"))
        }
    }

    @Nested
    inner class `guessing a book’s language from its text` {
        @Test
        fun `Turkish, from the letters only Turkish uses`() {
            assertEquals("tr", guessLanguage(turkish))
        }

        @Test
        fun `English and Russian, from their common words`() {
            assertEquals("en", guessLanguage(english))
            assertEquals("ru", guessLanguage(russian))
        }

        @Test
        fun `an English book with a few Turkish names is still English`() {
            assertEquals("en", guessLanguage("$english They met in İstanbul, near Beşiktaş. $english"))
        }

        @Test
        fun `no guess from too little text`() {
            assertNull(guessLanguage("Merhaba dünya"))
        }
    }

    @Nested
    inner class `a book’s language` {
        private fun paras(text: String, n: Int = 8) = List(n) { "<p>$text</p>" }.joinToString("")

        @Test
        fun `the metadata’s, normalised, unless the text clearly says otherwise`() {
            assertEquals("tr", bookLanguage("tur", turkish))
            assertEquals("en", bookLanguage("en-US", english))
            // Tools stamp books "en" whatever they are.
            assertEquals("tr", bookLanguage("en", "$turkish $turkish"))
            assertEquals("en", bookLanguage("tr", "$english They met in İstanbul. $english"))
            // Not enough text to overrule it.
            assertEquals("de", bookLanguage("de", "Merhaba dünya"))
            assertEquals("ru", bookLanguage(null, russian))
            assertNull(bookLanguage("", "Hi"))
        }

        @Test
        fun `is in the manifest - guessed for TXT, from the metadata (checked) for EPUB and FB2`() {
            assertEquals("tr", ingestBytes(enc("$turkish\n\n".repeat(5)), "k.txt").manifest.lang)
            assertEquals(
                "en",
                ingestBytes(
                    makeEpub(EpubParts(chapters = mapOf("a.xhtml" to xhtml(paras(english))), metadata = "<dc:title>T</dc:title><dc:language>eng</dc:language>")),
                    "x.epub",
                ).manifest.lang,
            )
            assertEquals(
                "tr",
                ingestBytes(
                    makeEpub(EpubParts(chapters = mapOf("a.xhtml" to xhtml(paras(turkish))), metadata = "<dc:title>T</dc:title><dc:language>en</dc:language>")),
                    "x.epub",
                ).manifest.lang,
            )
            val fb2 =
                "<?xml version=\"1.0\" encoding=\"utf-8\"?><FictionBook><description><title-info><lang>tur</lang></title-info></description><body><section>${paras(turkish, 3)}</section></body></FictionBook>"
            assertEquals("tr", ingestBytes(enc(fb2), "k.fb2").manifest.lang)
        }
    }
}

// Port of test/hyphenation.test.ts, plus the points the TypeScript reader got
// for a text in every language (HyphenFixture.kt).
package com.aydinnasibli.phylla.core.reader

import com.aydinnasibli.phylla.core.engine.BlockKind
import com.aydinnasibli.phylla.core.engine.Run
import com.aydinnasibli.phylla.core.library.Weight
import java.util.Locale
import kotlin.test.BeforeTest
import kotlin.test.Test
import kotlin.test.assertContentEquals
import kotlin.test.assertEquals
import kotlin.test.assertNull
import kotlin.test.assertTrue

class HyphenationTest {
    @BeforeTest
    fun assets() = useSharedAssets()

    private fun look(hyph: String?, prefix: String = "") =
        Look(10.0, 10, "serif", Weight.REGULAR, false, 0.0, "left", 0, 0, 0, prefix, hyph)

    @Test
    fun `picks patterns from the book language or the script`() {
        assertEquals("ru", pickLanguage("ru-RU", "Привет мир"))
        assertEquals("ru", pickLanguage("en", "Привет мир"))
        assertEquals("en", pickLanguage(null, "Hello world"))
        assertEquals("tr", pickLanguage("az", "Salam dünya"))
        assertNull(pickLanguage(null, "12345"))
    }

    @Test
    fun `takes the language however the book names it, or tells it from the text`() {
        assertEquals("tr", pickLanguage("tur", "Kitaplarımızdan geldik"))
        assertEquals("tr", pickLanguage("Turkish", "Kitaplarımızdan geldik"))
        assertEquals("tr", pickLanguage("tr-TR", "Kitaplarımızdan geldik"))
        // A book that doesn't say (TXT): a paragraph long enough to tell.
        val tr = "Bu kitap, uzun bir yolculuğun ve o yolculukta karşılaşılan insanların hikâyesidir. ".repeat(4)
        assertEquals("tr", pickLanguage(null, tr))
        // Too short to tell: by the script.
        assertEquals("en", pickLanguage(null, "kitaplarımızdan geldik"))
    }

    private fun show(w: String): String {
        val pts = hyphenPoints(w, "tr").toSet()
        val out = StringBuilder()
        for (i in w.indices) {
            if (i in pts) out.append('-')
            out.append(w[i])
        }
        return out.toString()
    }

    @Test
    fun `Turkish - a word with a capital I breaks where it does in lower case`() {
        assertEquals("is-tan-bul", show("istanbul"))
        assertEquals("İs-tan-bul", show("İstanbul"))
        assertEquals("İn-san-lı-ğın", show("İnsanlığın"))
        assertEquals("Öğ-ret-me-ni-miz", show("Öğretmenimiz"))
        assertEquals(show("ıslaklığı").uppercase(Locale.forLanguageTag("tr")), show("ISLAKLIĞI"))
    }

    @Test
    fun `finds syllable break points`() {
        val text = "international"
        val pts = hyphenPoints(text, "en")
        assertTrue(pts.size > 2)
        assertTrue(pts.map { text.substring(0, it) }.contains("inter"))
    }

    @Test
    fun `maps book offsets to drawn offsets and back`() {
        val block = p("An ", listOf("international", 2), " responsibility.")
        val d = drawn(block, look("en", "  "))
        val plain = "An international responsibility."
        assertEquals("  $plain", d.text.replace("­", ""))
        assertTrue(d.hyphens.size > 3)
        for (o in 0..plain.length) {
            val i = toDrawn(d, o)
            // The drawn character at i is the book character at o.
            if (o < plain.length) assertEquals(plain[o], d.text[i])
            assertEquals(o, toBlock(d, i))
        }
        // Styles survive the inserted hyphens.
        assertTrue(d.runs.any { it.style == 2 && it.text.replace("­", "") == "international" })
    }

    @Test
    fun `leaves text untouched when off`() {
        val d = drawn(block(BlockKind.P, "international"), look(null))
        assertEquals("international", d.text)
        assertEquals(5, toDrawn(d, 5))
    }

    @Test
    fun `a less-than in a paragraph does not stop the rest of it being hyphenated`() {
        val text = "If x<y then everything afterwards needs hyphenation too"
        val at = text.indexOf("hyphenation")
        assertTrue(hyphenPoints(text, "en").count { it > at && it < at + "hyphenation".length } > 0)
        // The break points still line up with the text.
        assertTrue(hyphenPoints("<<international>>", "en").all { it in 3..14 })
    }

    @Test
    fun `the same points as the TypeScript reader, in every language`() {
        assertEquals(PATTERN_LANGUAGES, HYPHEN_FIXTURE.map { it.first }.toSet())
        for ((lang, text, want) in HYPHEN_FIXTURE) assertContentEquals(want, hyphenPoints(text, lang), "$lang: $text")
    }

    @Test
    fun `runs keep their links when hyphens go in`() {
        val d = drawn(p(Run("international", 0, "#n1")), look("en"))
        assertTrue(d.runs.all { it.link == "#n1" })
    }

    private companion object {
        val PATTERN_LANGUAGES = setOf("en", "ru", "uk", "be", "bg", "de", "fr", "es", "it", "pt", "pl", "nl", "sv", "cs", "tr")
    }
}

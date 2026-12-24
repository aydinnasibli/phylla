package com.aydinnasibli.phylla.core.engine

import kotlin.test.Test
import kotlin.test.assertEquals

class FoldTest {
    @Test
    fun `ignores capitals and the Turkish dotted and dotless i`() {
        for (w in listOf("IŞIK", "Işık", "ışık", "işik")) assertEquals("isik", fold(w))
        assertEquals(fold("istanbul"), fold("İstanbul"))
        assertEquals(fold("kapı"), fold("KAPI"))
        assertEquals("ilik ruzgar", fold("ILIK RÜZGÂR"))
    }

    @Test
    fun `ignores accents`() {
        assertEquals("kirmizi gunes", fold("Kırmızı güneş"))
        assertEquals("col agaci", fold("Çöl ağacı"))
        assertEquals("cafe creme", fold("café crème"))
        assertEquals("елка", fold("Ёлка"))
    }

    @Test
    fun `keeps the length, so offsets in the folded text are offsets in the original`() {
        for (s in listOf("İİİ", "Straße ẞ", "Ǆemal", "emoji 📚 here", "Iıİi", "ﬁne")) assertEquals(s.length, fold(s).length, s)
        val text = "Eski İstanbul ışıkları"
        val at = fold(text).indexOf(fold("ISIKLARI"))
        assertEquals("ışıkları", text.substring(at, at + "ISIKLARI".length))
    }

    @Test
    fun `leaves plain lower-case text as it is`() {
        assertEquals("call me ishmael, 1851.", fold("call me ishmael, 1851."))
    }
}

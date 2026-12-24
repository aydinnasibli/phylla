// Images extracted from a book are saved under names of safe characters only;
// two different names inside the book never share a file.
package com.aydinnasibli.phylla.core.library

import org.junit.jupiter.api.Test
import kotlin.test.assertEquals
import kotlin.test.assertNotEquals
import kotlin.test.assertTrue

class ImageNamesTest {
    private val safe = Regex("^[A-Za-z0-9._-]+$")

    @Test
    fun `plain names stay as they are`() {
        assertEquals("cover.jpg", safeImageName("cover.jpg"))
        assertEquals("img_01-a.png", safeImageName("img_01-a.png"))
    }

    @Test
    fun `names that had to change never collide with each other or with a plain name`() {
        val names = listOf("OEBPS/images/a_b.png", "OEBPS/images/a/b.png", "OEBPS_images_a_b.png", "OEBPS/images/a b.png", "OEBPS/images/ä_b.png")
        val files = names.map(::safeImageName)
        assertEquals(names.size, files.toSet().size)
        for (f in files) assertTrue(safe.matches(f), f)
    }

    @Test
    fun `hostile or endless names become short, safe file names`() {
        for (n in listOf("../../../library.json", "/etc/passwd", "x".repeat(5000) + ".png")) {
            val f = safeImageName(n)
            assertTrue(safe.matches(f), f)
            assertTrue(f.length <= 120)
            assertTrue(!f.contains('/'))
        }
        assertNotEquals(safeImageName("x".repeat(5000) + ".png"), safeImageName("x".repeat(5001) + ".png"))
    }
}

// Every reading font bundled with the app draws all the Turkish letters
// itself: a missing one (the first Atkinson Hyperlegible has no capital İ) is
// drawn by another font, mid-word. Reads each font file FONTS names and looks
// the letters up in its character map.
package com.aydinnasibli.phylla.core.library

import org.junit.jupiter.api.Test
import java.io.File
import java.nio.ByteBuffer
import kotlin.test.assertEquals
import kotlin.test.assertTrue

private const val TURKISH = "çÇğĞıİöÖşŞüÜâÂîÎûÛ"

class FontsTest {
    private val assets = File(System.getProperty("phylla.sharedAssets") ?: error("phylla.sharedAssets is not set"))

    private fun files(): List<String> = FONTS.mapNotNull { it.files }.flatMap { v -> listOfNotNull(v.regular, v.italic, v.bold, v.boldItalic, v.medium, v.mediumItalic) }.distinct()

    /** The characters a TrueType/OpenType font has glyphs for (cmap formats 4 and 12). */
    private fun characters(file: File): Set<Int> {
        val d = ByteBuffer.wrap(file.readBytes())
        fun u16(at: Int) = d.getShort(at).toInt() and 0xffff
        fun u32(at: Int) = d.getInt(at).toLong() and 0xffffffffL
        val tables = u16(4)
        var cmap = -1
        for (i in 0 until tables) {
            val tag = String(ByteArray(4) { d.get(12 + 16 * i + it) }, Charsets.ISO_8859_1)
            if (tag == "cmap") cmap = u32(20 + 16 * i).toInt()
        }
        val chars = HashSet<Int>()
        for (i in 0 until u16(cmap + 2)) {
            val at = cmap + u32(cmap + 8 + 8 * i).toInt()
            when (u16(at)) {
                4 -> {
                    val segs = u16(at + 6) / 2
                    val ends = at + 14
                    val starts = ends + 2 * segs + 2
                    val deltas = starts + 2 * segs
                    val ranges = deltas + 2 * segs
                    for (s in 0 until segs) {
                        val start = u16(starts + 2 * s)
                        val end = u16(ends + 2 * s)
                        val delta = d.getShort(deltas + 2 * s).toInt()
                        val range = u16(ranges + 2 * s)
                        var c = start
                        while (c <= end && c != 0xffff) {
                            val glyph = if (range != 0) u16(ranges + 2 * s + range + 2 * (c - start)) else c
                            if (glyph != 0 && ((glyph + delta) and 0xffff) != 0) chars.add(c)
                            c++
                        }
                    }
                }
                12 -> {
                    val groups = u32(at + 12).toInt()
                    for (g in 0 until groups) {
                        for (c in u32(at + 16 + 12 * g)..u32(at + 20 + 12 * g)) chars.add(c.toInt())
                    }
                }
            }
        }
        return chars
    }

    @Test
    fun `every bundled font file is there`() {
        val files = files()
        assertTrue(files.size > 20, "${files.size}")
        for (f in files) assertTrue(File(assets, f).isFile, f)
    }

    @Test
    fun `every bundled font has every Turkish letter`() {
        for (f in files()) {
            val chars = characters(File(assets, f))
            assertEquals(f to "", f to TURKISH.filter { it.code !in chars })
        }
    }

    @Test
    fun `Atkinson is the Next edition (the first one has no İ), with a medium weight`() {
        val atkinson = files().filter { it.contains("Atkinson") }
        assertEquals(6, atkinson.size)
        assertTrue(atkinson.all { it.startsWith("fonts/AtkinsonHyperlegibleNext_") })
    }
}

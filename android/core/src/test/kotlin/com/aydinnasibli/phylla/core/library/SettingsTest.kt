// Settings read from disk can't crash the reader: every field is checked.
package com.aydinnasibli.phylla.core.library

import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.jsonObject
import org.junit.jupiter.api.Test
import org.junit.jupiter.api.io.TempDir
import java.io.File
import kotlin.math.pow
import kotlin.test.assertEquals
import kotlin.test.assertTrue

class SettingsTest {
    private fun obj(json: String): JsonObject = Json.parseToJsonElement(json).jsonObject

    @Test
    fun `keeps good values, drops bad ones, clamps numbers`() {
        val s = sanitizeSettings(
            obj(
                """{"theme":"neon","nightTheme":"black","fontSize":400,"lineSpacing":"NaN","margin":"20","customBg":"url(javascript:alert(1))",
                "customText":"#ABC","mode":"scroll","hyphenate":"yes","highlightColor":"purple"}""",
            ),
        )
        assertEquals(ThemeName.LIGHT, s.theme)
        assertEquals(ThemeName.BLACK, s.nightTheme)
        assertEquals(FONT_SIZE.max, s.fontSize)
        assertEquals(1.5, s.lineSpacing)
        assertEquals(20.0, s.margin)
        assertEquals("#FAF7F0", s.customBg)
        assertEquals("#ABC", s.customText)
        assertEquals(ReadMode.SCROLL, s.mode)
        assertEquals(true, s.hyphenate)
        assertEquals(HighlightColor.YELLOW, s.highlightColor)
        // What used to crash: drawing with a theme that doesn't exist.
        assertTrue(themeOf(s.theme, s).bg.isNotEmpty())
    }

    @Test
    fun `first run - book text follows the phone text size, within the slider range`() {
        assertEquals(19.0, firstRunFontSize(1.0))
        assertEquals(19.0, firstRunFontSize(0.85)) // never smaller than the default
        assertEquals(26.0, firstRunFontSize(1.35))
        assertEquals(FONT_SIZE.max, firstRunFontSize(3.1))
        assertEquals(19.0, firstRunFontSize(Double.NaN))
    }

    @Test
    fun `translation targets by book language - only language codes are kept`() {
        val s = sanitizeSettings(obj("""{"translateTargets":{"en":"tr","tr":"en","":"az","xx":"<script>","../x":"en"}}"""))
        assertEquals(mapOf("en" to "tr", "tr" to "en", "" to "az"), s.translateTargets)
        assertEquals(emptyMap(), sanitizeSettings(obj("""{"translateTargets":"tr"}""")).translateTargets)
        assertEquals(emptyMap(), sanitizeSettings(obj("""{"translateTargets":["tr"]}""")).translateTargets)
    }

    @Test
    fun `muted text reads at 4,5 to 1 or more on every theme's page and its menus`() {
        // WCAG 2.1 relative luminance and contrast ratio.
        fun luminance(hex: String): Double {
            val n = hex.substring(1).toInt(16)
            val (r, g, b) = listOf((n shr 16) and 255, (n shr 8) and 255, n and 255).map { v ->
                val c = v / 255.0
                if (c <= 0.03928) c / 12.92 else ((c + 0.055) / 1.055).pow(2.4)
            }
            return 0.2126 * r + 0.7152 * g + 0.0722 * b
        }
        fun contrast(a: String, b: String): Double {
            val (x, y) = listOf(luminance(a), luminance(b)).sortedDescending()
            return (x + 0.05) / (y + 0.05)
        }
        for ((name, t) in THEMES) {
            assertEquals(listOf(name, "page", true), listOf(name, "page", contrast(t.muted, t.bg) >= 4.5))
            assertEquals(listOf(name, "menus", true), listOf(name, "menus", contrast(t.muted, t.chrome) >= 4.5))
        }
    }

    @TempDir
    lateinit var root: File

    @Test
    fun `older settings files are brought up to date, and the first run follows the phone`() {
        val f = File(root, "settings.json")
        val first = SettingsStore(f, systemDark = { true }, fontScale = { 1.35 }).get()
        assertEquals(ThemeName.DARK, first.theme)
        assertEquals(26.0, first.fontSize)
        f.writeText("""{"justify":false,"indent":false,"volumeKeys":true,"fontSize":22}""")
        val s = SettingsStore(f, systemDark = { true }).get()
        assertEquals(TextAlign.LEFT, s.align)
        assertEquals(0.5, s.paraSpacing)
        assertEquals(22.0, s.fontSize)
        assertEquals(ThemeName.LIGHT, s.theme)
    }
}

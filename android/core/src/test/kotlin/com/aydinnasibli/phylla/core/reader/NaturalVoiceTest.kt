package com.aydinnasibli.phylla.core.reader

import org.junit.jupiter.api.assertThrows
import org.junit.jupiter.api.io.TempDir
import java.io.File
import java.io.IOException
import java.security.MessageDigest
import kotlin.test.Test
import kotlin.test.assertContentEquals
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertNull
import kotlin.test.assertTrue

class NaturalVoiceTest {
    @Test
    fun `knows the languages it speaks`() {
        assertEquals("en", voiceLang("en-GB"))
        assertEquals("pt", voiceLang("PT_br"))
        assertNull(voiceLang("zh"))
        assertNull(voiceLang(""))
    }

    @Test
    fun `text as the model takes it`() {
        assertEquals("<en>\"It's here\"-he said, 'now'</en>", voiceText("“It’s  here”—he said , ‘now’", "en"))
        assertEquals("<en>Wait...</en>", voiceText("Wait…", "en"))
        assertEquals("<en>The end.</en>", voiceText("The end", "en"))
        assertEquals("<fr>e\u0301te\u0301 a b.</fr>", voiceText("été [a]*b*", "fr"))
    }

    @Test
    fun `characters the model doesn't know are left out`() {
        val index = IntArray(128) { -1 }.also { it['a'.code] = 5; it['b'.code] = 6 }
        assertContentEquals(longArrayOf(5, 6), voiceIds("a☃?b", index))
    }

    @Test
    fun `long pieces are cut where a reader would breathe`() {
        assertEquals(listOf(0..4), voiceSegments("Short"))
        val clause = "word ".repeat(45).trim() + ", "
        val text = clause.repeat(3).trim()
        val cut = voiceSegments(text)
        assertEquals(text, cut.joinToString("") { text.substring(it) })
        assertTrue(cut.size == 3 && cut.all { it.count() <= 300 })
        assertTrue(text.substring(cut[0]).endsWith(","))
        // No marks and no spaces at all.
        assertTrue(voiceSegments("x".repeat(700)).map { it.count() } == listOf(300, 300, 100))
    }

    @Test
    fun `silence around the sound goes, but for a breath`() {
        val sound = FloatArray(1000) + FloatArray(500) { 0.5f } + FloatArray(1000)
        val out = trimSilence(sound, 1000)
        assertEquals(40 + 500 + 100, out.size)
        assertEquals(0.5f, out[40])
        assertEquals(0, trimSilence(FloatArray(100)).size)
    }

    @Test
    fun `the word being said, by length`() {
        assertEquals(0, wordAt("one two three", 0.0))
        assertEquals(4, wordAt("one two three", 0.4))
        assertEquals(8, wordAt("one two three", 1.0))
        assertEquals(0, wordAt("", 0.5))
    }

    @Test
    fun `a phone that can't keep up`() {
        assertEquals(VoicePace.FINE, voicePace(5.0, 10.0, 1.0))
        assertEquals(VoicePace.FINE, voicePace(30.0, 10.0, 2.0))
        assertEquals(VoicePace.TOO_SLOW_AT_THIS_SPEED, voicePace(30.0, 16.0, 2.0))
        assertEquals(VoicePace.TOO_SLOW, voicePace(20.0, 19.0, 1.0))
    }

    // ---------- its files ----------

    @TempDir
    lateinit var root: File

    private val whole = mapOf("m/a.onnx" to ByteArray(25) { it.toByte() }, "b.json" to "{}".toByteArray())
    private fun sha(b: ByteArray) = MessageDigest.getInstance("SHA-256").digest(b).joinToString("") { "%02x".format(it) }
    private val config = VoiceConfig("man1", "https://x/", whole.map { (n, b) -> VoiceFile(n, b.size.toLong(), sha(b)) })
    private fun serve(url: String, from: Long, to: Long) = whole.getValue(url.removePrefix("https://x/")).copyOfRange(from.toInt(), to.toInt() + 1)

    @Test
    fun `no address, no voice`() {
        assertFalse(VoiceConfig("man1", "", config.files).on)
        assertFalse(VoiceConfig("man1", "http://x/", config.files).on)
        assertTrue(config.on)
        assertEquals("200 MB", voiceSize(200_300_000))
    }

    @Test
    fun `comes in parts and goes on from where it stopped`() {
        File(root, "voices/old").mkdirs()
        val pack = VoicePack(root, config, part = 10)
        assertFalse(pack.ready())
        val asked = ArrayList<Long>()
        // The connection goes after the first part, for good.
        val gone = assertThrows<VoiceError> {
            pack.fetch({ u, a, z -> asked += a; if (a >= 10) throw IOException("gone") else serve(u, a, z) }, wait = {})
        }
        assertEquals(VoiceProblem.OFFLINE, gone.problem)
        assertEquals(listOf(0L, 10L, 10L, 10L), asked)
        assertEquals(10, pack.have())
        assertFalse(File(root, "voices/old").exists())

        asked.clear()
        val shown = ArrayList<Double>()
        pack.fetch({ u, a, z -> asked += a; serve(u, a, z) }) { shown += it }
        assertEquals(listOf(10L, 20L, 0L), asked)
        assertEquals(1.0, shown.last())
        assertTrue(pack.ready())
        assertContentEquals(whole["m/a.onnx"], File(pack.dir, "a.onnx").readBytes())
        pack.delete()
        assertFalse(pack.ready())
    }

    @Test
    fun `a damaged file is not used, and starts over`() {
        val pack = VoicePack(root, config)
        val e = assertThrows<VoiceError> { pack.fetch({ _, a, z -> ByteArray((z - a + 1).toInt()) }) }
        assertEquals(VoiceProblem.DAMAGED, e.problem)
        assertEquals(0, pack.have())
        assertEquals(VoiceProblem.OFFLINE, assertThrows<VoiceError> { pack.fetch({ _, _, _ -> ByteArray(3) }, wait = {}) }.problem)
        assertEquals(VoiceProblem.CANCELLED, assertThrows<VoiceError> { pack.fetch(::serve, cancelled = { true }) }.problem)
        assertFalse(pack.ready())
    }
}

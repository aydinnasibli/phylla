// Translation falls back to MyMemory when Google Translate turns the app away
// (it answers "unusual traffic" pages or 429 to busy addresses), and MyMemory's
// own errors are never shown as a translation.
package com.aydinnasibli.phylla.core.library

import kotlinx.serialization.builtins.serializer
import kotlinx.serialization.json.Json
import org.junit.jupiter.api.Test
import org.junit.jupiter.api.assertThrows
import java.io.IOException
import kotlin.test.assertEquals
import kotlin.test.assertNull
import kotlin.test.assertTrue

private sealed interface Reply {
    data class Body(val status: Int = 200, val body: String) : Reply
    data object Offline : Reply
}

private fun memory(text: String, from: String = "en") =
    Reply.Body(body = """{"responseStatus":200,"quotaFinished":false,"responseData":{"translatedText":${Json.encodeToString(String.serializer(), text)},"detectedLanguage":"$from"}}""")

private val googleOk = Reply.Body(body = """[[["Привет мир.","Hello world.",null,null,10]],null,"en"]""")
private val blocked = Reply.Body(429, "<html><title>Sorry...</title>unusual traffic</html>")

class TranslateTest {
    private val calls = ArrayList<String>()

    private fun serve(google: Reply, mymemory: (String) -> Reply = { memory("[ru] $it") }) = Lookup(
        Http { url, _, _, _ ->
            calls.add(url)
            val r = if (hostOf(url) == "translate.googleapis.com") google else mymemory(queryOf(url)["q"] ?: "")
            when (r) {
                Reply.Offline -> throw IOException("Network request failed")
                is Reply.Body -> HttpResponse(r.status, r.body)
            }
        },
    )

    private fun viaMyMemory() = calls.filter { it.contains("mymemory") }

    @Test
    fun `uses Google Translate when it answers`() {
        assertEquals(Translation("Привет мир.", "en", false, TranslationSource.GOOGLE), serve(googleOk).translateText("Hello world.", "ru"))
        assertEquals(0, viaMyMemory().size)
    }

    @Test
    fun `falls back to MyMemory when Google blocks the app, answers a web page, or is unreachable`() {
        for (google in listOf(blocked, Reply.Body(body = "<html>sign in</html>"), Reply.Offline)) {
            calls.clear()
            assertEquals(Translation("[ru] Hello world.", "en", false, TranslationSource.MYMEMORY), serve(google).translateText("Hello world.", "ru"))
            assertEquals("autodetect|ru", queryOf(viaMyMemory()[0])["langpair"])
        }
    }

    @Test
    fun `sends a long selection to MyMemory in pieces it accepts, and says when only the beginning was translated`() {
        val sentence = "The sea was calm that night and nobody spoke. "
        val long = sentence.repeat(60).trim()
        val t = serve(blocked).translateText(long, "ru")
        val pieces = viaMyMemory().map { queryOf(it).getValue("q") }
        assertTrue(pieces.size > 1)
        for (p in pieces) {
            assertTrue(p.length <= MYMEMORY_PIECE)
            assertTrue(p.endsWith("spoke."))
        }
        assertTrue(pieces.joinToString(" ").length <= MYMEMORY_TOTAL)
        assertTrue(long.startsWith(pieces.joinToString(" ")))
        assertTrue(t.partial)
        assertEquals(pieces.joinToString(" ") { "[ru] $it" }, t.text)
    }

    @Test
    fun `never shows MyMemory's error messages as a translation`() {
        val quota = """{"responseStatus":429,"quotaFinished":true,"responseData":{"translatedText":"MYMEMORY WARNING: YOU USED ALL AVAILABLE FREE TRANSLATIONS FOR TODAY."}}"""
        val tooLong = """{"responseStatus":"403","responseData":{"translatedText":"QUERY LENGTH LIMIT EXCEEDED. MAX ALLOWED QUERY : 500 CHARS"}}"""
        for (reply in listOf(quota, tooLong)) {
            assertThrows<LookupError> { serve(blocked) { Reply.Body(body = reply) }.translateText("Hello world.", "ru") }
            assertNull(parseMyMemory(Json.parseToJsonElement(reply)))
        }
    }

    @Test
    fun `reports no connection when neither service can be reached`() {
        assertTrue(assertThrows<LookupError> { serve(Reply.Offline) { Reply.Offline }.translateText("Hello world.", "ru") }.offline)
    }

    @Test
    fun `does not try MyMemory after the card was closed`() {
        val card = Cancel().apply { cancel() }
        assertThrows<LookupError> { serve(Reply.Offline).translateText("Hello world.", "ru", card) }
        assertEquals(0, viaMyMemory().size)
    }

    @Test
    fun `remembered per book language - English books into Turkish, Turkish books into English`() {
        val chosen = mapOf("en" to "tr", "tr" to "en")
        assertEquals("tr", translateTarget("en-GB", chosen, "", "tr"))
        assertEquals("en", translateTarget("tur", chosen, "", "tr"))
    }

    @Test
    fun `nothing chosen yet - never the book's own language`() {
        // A Turkish phone: Turkish books into English, English ones into Turkish.
        assertEquals("en", translateTarget("tr", emptyMap(), "", "tr"))
        assertEquals("tr", translateTarget("en", emptyMap(), "", "tr"))
        // An English phone, an English book: Turkish rather than English.
        assertEquals("tr", translateTarget("en", emptyMap(), "", "en"))
        // A book whose language isn't known: the phone's.
        assertEquals("en", translateTarget(null, emptyMap(), "", "en"))
    }

    @Test
    fun `the one choice older versions kept for all books still counts, except for books in that language`() {
        assertEquals("tr", translateTarget("en", emptyMap(), "tr", "en"))
        assertEquals("en", translateTarget("tr", emptyMap(), "tr", "tr"))
        assertEquals("zh-CN", translateTarget("ru", emptyMap(), "zh-CN", "en"))
    }
}

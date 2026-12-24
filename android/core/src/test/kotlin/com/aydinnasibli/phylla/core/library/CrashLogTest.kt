// Errors nothing else caught are kept on the phone (crashes.json): recorded
// before Android's own handling runs, saved before the app closes, kept
// across restarts and pointed out once afterwards.
package com.aydinnasibli.phylla.core.library

import org.junit.jupiter.api.Test
import org.junit.jupiter.api.io.TempDir
import java.io.File
import kotlin.test.assertEquals
import kotlin.test.assertNull
import kotlin.test.assertSame
import kotlin.test.assertTrue

class CrashLogTest {
    @TempDir
    lateinit var root: File

    private val file get() = File(root, "crashes.json")
    private fun load() = CrashLog(file, 42, "android 36")
    private fun saved() = load().all()

    @Test
    fun `a fatal error is saved, pending work is saved first, and Android still handles it`() {
        val previous = Thread.getDefaultUncaughtExceptionHandler()
        val order = ArrayList<String>()
        var handled: Throwable? = null
        try {
            Thread.setDefaultUncaughtExceptionHandler { _, e ->
                order.add("android")
                handled = e
            }
            val log = load()
            log.installCrashHandlers { order.add("saved pending, log has ${saved().size}") }
            log.setCrashScreen("/reader/abc")
            val error = IllegalStateException("page.blocks was null")
            Thread.getDefaultUncaughtExceptionHandler()!!.uncaughtException(Thread.currentThread(), error)

            assertEquals(listOf("saved pending, log has 1", "android"), order)
            assertSame(error, handled)
            val c = saved().single()
            assertEquals(CrashKind.FATAL, c.kind)
            assertEquals("IllegalStateException: page.blocks was null", c.message)
            assertEquals("/reader/abc", c.screen)
            assertEquals(42, c.build)
        } finally {
            Thread.setDefaultUncaughtExceptionHandler(previous)
        }

        // "Restart": the next launch reads it back and points it out once.
        val again = load()
        assertTrue(again.takeUnseenFatal()!!.message.contains("page.blocks"))
        assertNull(again.takeUnseenFatal())
        assertTrue(Regex("^Phylla 1\\.0\\.42 · android 36\\n\\n--- .* · closed the app · /reader/abc\\nIllegalStateException").containsMatchIn(again.crashReport()), again.crashReport())
    }

    @Test
    fun `the same error again soon after is counted, and the log keeps only the latest 30`() {
        val log = load()
        repeat(5) { log.recordCrash(CrashKind.ERROR, Exception("same")) }
        assertEquals(1, saved().size)
        assertEquals(5, saved()[0].count)

        repeat(40) { log.recordCrash(CrashKind.SCREEN, Exception("error $it")) }
        assertEquals(30, saved().size)
        assertEquals("Exception: error 39", saved()[29].message)
    }

    @Test
    fun `anything thrown is recorded, and recording never throws`() {
        val log = load()
        log.recordCrash(CrashKind.ERROR, "plain string")
        log.recordCrash(CrashKind.ERROR, mapOf("code" to 7))
        log.recordCrash(CrashKind.ERROR, object {
            override fun toString(): String = throw IllegalStateException("can't be shown")
        })
        log.recordCrash(CrashKind.ERROR, null)
        assertEquals(listOf("plain string", "{code=7}", "Unknown error", "null"), saved().map { it.message })
        log.clearCrashes()
        assertEquals(emptyList(), saved())
    }

    @Test
    fun `a damaged log file is an empty log`() {
        file.writeText("""[{"at":1,"kind":"fatal","message":"ok","build":1},{"kind":"nonsense"},5]""")
        assertEquals(listOf("ok"), saved().map { it.message })
    }
}

package com.aydinnasibli.phylla.core.library

import kotlinx.serialization.json.Json
import org.junit.jupiter.api.Test
import org.junit.jupiter.api.assertThrows
import org.junit.jupiter.api.io.TempDir
import java.io.File
import java.io.IOException
import java.security.MessageDigest
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertNull
import kotlin.test.assertTrue

private const val SHA = "0123456789abcdef0123456789abcdef0123456789abcdef0123456789abcdef"

/** GitHub's answer for the latest release, trimmed to what is read. */
private fun release(tag: String = "build-58", assets: String = """[{"name":"notes.txt","browser_download_url":"https://x/notes.txt","size":3},""" +
    """{"name":"phylla.apk","browser_download_url":"https://github.com/aydinnasibli/phylla/releases/download/build-58/phylla.apk","size":31457280,"digest":"sha256:$SHA"}]""") =
    """{"tag_name":"$tag","body":"Faster import.","assets":$assets}"""

class AppUpdateTest {
    @Test
    fun `reads the latest release - its build number, its APK and what GitHub says the APK is`() {
        val u = parseLatestRelease(Json.parseToJsonElement(release()))!!
        assertEquals(AvailableUpdate(58, "https://github.com/aydinnasibli/phylla/releases/download/build-58/phylla.apk", 31457280, "Faster import.", SHA), u)
        assertTrue(isNewer(u, 57))
        assertFalse(isNewer(u, 58))
        assertFalse(isNewer(null, 1))
    }

    @Test
    fun `a release that isn't a build, or has no APK, is no update`() {
        assertNull(parseLatestRelease(Json.parseToJsonElement(release(tag = "v1.0"))))
        assertNull(parseLatestRelease(Json.parseToJsonElement(release(assets = "[]"))))
        assertNull(parseLatestRelease(Json.parseToJsonElement("[]")))
        val noDigest = parseLatestRelease(Json.parseToJsonElement(release(assets = """[{"name":"a.apk","browser_download_url":"u","size":1,"digest":"md5:x"}]""")))
        assertNull(noDigest?.sha256)
    }

    @Test
    fun `asking GitHub - a busy answer and a refused one say different things`() {
        assertEquals(58, fetchLatestRelease({ _, _, _, _ -> HttpResponse(200, release()) })?.build)
        assertEquals(UpdateProblem.BUSY, assertThrows<UpdateError> { fetchLatestRelease({ _, _, _, _ -> HttpResponse(403, "{}") }) }.problem)
        assertEquals(UpdateProblem.SERVER, assertThrows<UpdateError> { fetchLatestRelease({ _, _, _, _ -> HttpResponse(502, "") }) }.problem)
        assertThrows<IOException> { fetchLatestRelease({ _, _, _, _ -> HttpResponse(200, "<html>") }) }
        val offline = assertThrows<IOException> { fetchLatestRelease({ _, _, _, _ -> throw IOException("no route") }) }
        assertEquals(UpdateProblem.OFFLINE.message, updateErrorMessage(offline, UpdateStep.CHECK))
        assertEquals(UpdateProblem.SPACE.message, updateErrorMessage(IOException("ENOSPC: no space left on device"), UpdateStep.DOWNLOAD))
        assertEquals(UpdateProblem.INSTALLER.message, updateErrorMessage(IllegalStateException("x"), UpdateStep.INSTALL))
    }

    @Test
    fun `old downloads are told by their build number`() {
        assertEquals("phylla-58.apk", apkName(58))
        assertTrue(isOldDownload("phylla-57.apk", 58))
        assertTrue(isOldDownload("phylla-58.apk", 58))
        assertFalse(isOldDownload("phylla-59.apk", 58))
        assertFalse(isOldDownload("other.apk", 58))
    }

    @Test
    fun `automatic checks - every six hours, sooner again after a failure`() {
        assertFalse(checkDue(CHECK_EVERY_MS - 1, 0))
        assertTrue(checkDue(CHECK_EVERY_MS, 0))
        val now = 10 * CHECK_EVERY_MS
        assertTrue(checkDue(now + RETRY_AFTER_MS, lastCheckAfterFailure(now)))
        assertFalse(checkDue(now + RETRY_AFTER_MS - 1, lastCheckAfterFailure(now)))
    }

    @TempDir
    lateinit var root: File

    @Test
    fun `a download is used only if it is the APK GitHub published`() {
        val bytes = "apk bytes".toByteArray()
        val sha = MessageDigest.getInstance("SHA-256").digest(bytes).joinToString("") { "%02x".format(it) }
        val f = File(root, apkName(58)).apply { writeBytes(bytes) }
        val u = AvailableUpdate(58, "u", bytes.size.toLong(), "", sha)
        assertTrue(verifiedDownload(f, u))
        assertTrue(verifiedDownload(f, u.copy(sha256 = null)))
        assertFalse(verifiedDownload(f, u.copy(size = 3)))
        assertFalse(verifiedDownload(f, u.copy(sha256 = SHA)))
        assertFalse(verifiedDownload(File(root, "missing.apk"), u))
    }
}

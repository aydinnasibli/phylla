// Self-update for the Android APK: the parts that aren't Android's. CI
// publishes each build as a GitHub release tagged build-<n>; the app compares
// <n> with its own build number, downloads the newer APK (checked here
// against what GitHub says it is) and hands it to Android's installer.
package com.aydinnasibli.phylla.core.library

import kotlinx.serialization.json.JsonElement
import kotlinx.serialization.json.JsonObject
import java.io.File
import java.io.IOException
import java.security.MessageDigest

const val DEFAULT_UPDATE_REPO = "aydinnasibli/phylla"
const val CHECK_EVERY_MS = 6L * 60 * 60 * 1000
/** After a failed automatic check (no connection, say), the next one comes this much sooner. */
const val RETRY_AFTER_MS = 15L * 60 * 1000
/** A check that takes longer than this has failed. */
const val CHECK_TIMEOUT_MS = 20_000
/** Room left on the phone besides the download itself (installing unpacks it). */
const val UPDATE_SPARE_BYTES = 30L * 1024 * 1024

data class AvailableUpdate(
    val build: Int,
    val url: String,
    val size: Long,
    val notes: String,
    /** SHA-256 of the APK as GitHub reports it (hex), to check the download against. */
    val sha256: String? = null,
)

/** Where the update offer stands, for the update bar. */
sealed interface UpdateState {
    data object Idle : UpdateState
    data object Checking : UpdateState
    /** `tried`: the installer was opened and the app is still the old version. */
    data class Available(val update: AvailableUpdate, val tried: Boolean = false) : UpdateState
    data class Downloading(val update: AvailableUpdate, val progress: Double) : UpdateState
    data class Installing(val update: AvailableUpdate) : UpdateState
    data class Error(val message: String, val update: AvailableUpdate? = null) : UpdateState
}

enum class UpdateProblem(val message: String) {
    OFFLINE("Couldn’t connect. Check the internet connection and try again."),
    BUSY("The update server is busy right now. Try again in a while."),
    SERVER("Couldn’t check for updates right now. Try again later."),
    INCOMPLETE("The download didn’t finish. Please try again."),
    INSTALLER("Couldn’t open Android’s installer. Please try again."),
    SPACE("There isn’t enough free space on the phone for the update. Free some up and try again."),
    DAMAGED("The download came out damaged. Please try again."),
}

/** A problem with a message written for people. */
class UpdateError(val problem: UpdateProblem) : Exception(problem.name.lowercase())

enum class UpdateStep { CHECK, DOWNLOAD, INSTALL }

/** What to tell the person about a failed check or download. */
fun updateErrorMessage(e: Throwable, during: UpdateStep): String = when {
    e is UpdateError -> e.problem.message
    isNoSpace(e) -> UpdateProblem.SPACE.message
    during == UpdateStep.INSTALL -> UpdateProblem.INSTALLER.message
    // Downloads fail with an IOException of some kind when there's no connection.
    else -> UpdateProblem.OFFLINE.message
}

fun latestReleaseUrl(repo: String = DEFAULT_UPDATE_REPO) = "https://api.github.com/repos/$repo/releases/latest"

/** The problem a refused check is (GitHub answers 403 or 429 when it limits requests). */
fun problemForStatus(status: Int): UpdateProblem = if (status == 403 || status == 429) UpdateProblem.BUSY else UpdateProblem.SERVER

private val BUILD_TAG = Regex("^build-(\\d+)$")
private val SHA256 = Regex("^sha256:([0-9a-f]{64})$", RegexOption.IGNORE_CASE)

/** The release GitHub calls latest, as an update: null if it isn't one (no build tag, no APK). */
fun parseLatestRelease(json: JsonElement?): AvailableUpdate? {
    val rel = json.obj() ?: return null
    val build = rel["tag_name"].str()?.let { BUILD_TAG.find(it)?.groupValues?.get(1)?.toIntOrNull() } ?: 0
    val apk = rel["assets"].list().mapNotNull { it.obj() }.firstOrNull { it["name"].str()?.endsWith(".apk") == true }
    if (build == 0 || apk == null) return null
    val sha256 = apk["digest"].str()?.let { SHA256.find(it)?.groupValues?.get(1)?.lowercase() }
    return AvailableUpdate(
        build = build,
        url = apk["browser_download_url"].str() ?: return null,
        size = apk["size"].num()?.toLong() ?: 0,
        notes = rel["body"].str() ?: "",
        sha256 = sha256,
    )
}

/** Whether `latest` is a newer build than this one. */
fun isNewer(latest: AvailableUpdate?, currentBuild: Int): Boolean = latest != null && latest.build > currentBuild

/** Whether an automatic check is due (manual checks always run). */
fun checkDue(now: Long, lastCheck: Long): Boolean = now - lastCheck >= CHECK_EVERY_MS

/** The last-check time to keep after an automatic check failed: the next one comes in RETRY_AFTER_MS. */
fun lastCheckAfterFailure(now: Long): Long = now - CHECK_EVERY_MS + RETRY_AFTER_MS

/** Ask GitHub for the latest release (blocking). Throws UpdateError, or IOException when there's no connection (or no proper answer). */
fun fetchLatestRelease(http: Http, repo: String = DEFAULT_UPDATE_REPO): AvailableUpdate? {
    val res = http.get(latestReleaseUrl(repo), mapOf("Accept" to "application/vnd.github+json"), CHECK_TIMEOUT_MS, null)
    if (res.status !in 200..299) throw UpdateError(problemForStatus(res.status))
    // Not JSON: usually a Wi-Fi sign-in page standing in for the answer, so it counts as no connection.
    val json = parseJsonOrNull(res.body) as? JsonObject ?: throw IOException("Not JSON")
    return parseLatestRelease(json)
}

/** The downloaded installer's file name. */
fun apkName(build: Int) = "phylla-$build.apk"

private val APK = Regex("^phylla-(\\d+)\\.apk$")

/** A downloaded installer of this build or older (it's been installed): to delete. */
fun isOldDownload(name: String, currentBuild: Int): Boolean = APK.find(name)?.groupValues?.get(1)?.toIntOrNull()?.let { it <= currentBuild } == true

/** The downloaded APK is the one GitHub published: its size, and its SHA-256 when GitHub gives one. */
fun verifiedDownload(file: File, update: AvailableUpdate): Boolean {
    if (!file.isFile || (update.size > 0 && file.length() != update.size)) return false
    val want = update.sha256 ?: return true
    return try {
        val md = MessageDigest.getInstance("SHA-256")
        file.inputStream().use { input ->
            val buf = ByteArray(256 * 1024)
            while (true) {
                val n = input.read(buf)
                if (n < 0) break
                md.update(buf, 0, n)
            }
        }
        md.digest().joinToString("") { "%02x".format(it) } == want
    } catch (_: IOException) {
        false
    }
}

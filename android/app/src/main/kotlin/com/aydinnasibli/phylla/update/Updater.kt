// Self-update for the APK: CI publishes each build as a GitHub release tagged
// build-<n>; the app compares <n> with its own build number, downloads the
// newer APK into cache/updates/ and hands it to Android's installer.
package com.aydinnasibli.phylla.update

import androidx.core.net.toUri
import android.content.Context
import android.content.Intent
import android.net.Uri
import android.os.Build
import android.provider.Settings
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.core.content.FileProvider
import com.aydinnasibli.phylla.BuildConfig
import com.aydinnasibli.phylla.core.library.AvailableUpdate
import com.aydinnasibli.phylla.core.library.CHECK_TIMEOUT_MS
import com.aydinnasibli.phylla.core.library.Http
import com.aydinnasibli.phylla.core.library.UPDATE_SPARE_BYTES
import com.aydinnasibli.phylla.core.library.UpdateError
import com.aydinnasibli.phylla.core.library.UpdateProblem
import com.aydinnasibli.phylla.core.library.UpdateState
import com.aydinnasibli.phylla.core.library.UpdateStep
import com.aydinnasibli.phylla.core.library.apkName
import com.aydinnasibli.phylla.core.library.checkDue
import com.aydinnasibli.phylla.core.library.fetchLatestRelease
import com.aydinnasibli.phylla.core.library.freeSpaceOf
import com.aydinnasibli.phylla.core.library.isNewer
import com.aydinnasibli.phylla.core.library.isOldDownload
import com.aydinnasibli.phylla.core.library.lastCheckAfterFailure
import com.aydinnasibli.phylla.core.library.updateErrorMessage
import com.aydinnasibli.phylla.core.library.verifiedDownload
import com.aydinnasibli.phylla.platform.Share
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import java.io.File
import java.io.IOException
import java.net.HttpURLConnection
import java.net.URL

enum class CheckResult { AVAILABLE, NONE, ERROR, BUSY }

class Updater(
    private val context: Context,
    private val http: Http,
    private val scope: CoroutineScope,
    private val currentBuild: Int = BuildConfig.BUILD_NUMBER,
    private val repo: String = BuildConfig.UPDATE_REPO,
) {
    var state: UpdateState by mutableStateOf(UpdateState.Idle)
        private set

    private var lastCheck = Long.MIN_VALUE / 2

    /** "Not now" on this build: not offered again by the automatic checks until the app restarts or a newer one comes. */
    private var snoozed = 0

    /** An install waiting for the person to allow installs from this app in Settings. */
    private var waitingForPermission: File? = null

    /** Only builds made by CI (with a build number) can update themselves. */
    val canSelfUpdate: Boolean get() = currentBuild > 0

    val build: Int get() = currentBuild

    private val busy get() = state is UpdateState.Downloading || state is UpdateState.Installing

    private val dir get() = File(context.cacheDir, "updates")

    /**
     * Look for a newer build. Quiet by default (no error shown); `manual`
     * checks always run and report problems in the update bar.
     */
    suspend fun check(manual: Boolean = false): CheckResult {
        if (!canSelfUpdate) return CheckResult.NONE
        if (busy) return CheckResult.BUSY
        val now = System.currentTimeMillis()
        if (!manual && !checkDue(now, lastCheck)) return if (state is UpdateState.Available) CheckResult.AVAILABLE else CheckResult.NONE
        lastCheck = now
        if (manual) state = UpdateState.Checking
        return try {
            val latest = withContext(Dispatchers.IO) { fetchLatestRelease(http, repo) }
            // An update may have started meanwhile; don't replace its progress.
            if (busy) return CheckResult.BUSY
            if (latest != null && isNewer(latest, currentBuild)) {
                if (!manual && latest.build == snoozed) {
                    state = UpdateState.Idle
                    return CheckResult.NONE
                }
                state = UpdateState.Available(latest)
                CheckResult.AVAILABLE
            } else {
                state = UpdateState.Idle
                CheckResult.NONE
            }
        } catch (e: Exception) {
            // No connection now says nothing about later: checked again soon, not in six hours.
            if (!manual) lastCheck = lastCheckAfterFailure(System.currentTimeMillis())
            if (busy) return CheckResult.BUSY
            state = if (manual) UpdateState.Error(updateErrorMessage(e, UpdateStep.CHECK)) else UpdateState.Idle
            CheckResult.ERROR
        }
    }

    fun checkInBackground(manual: Boolean = false) {
        scope.launch { check(manual) }
    }

    /** Delete downloaded installers of this build or older (they've been installed). */
    fun cleanOldDownloads() {
        if (!canSelfUpdate) return
        scope.launch(Dispatchers.IO) {
            try {
                dir.listFiles()?.forEach { if (isOldDownload(it.name, currentBuild)) it.delete() }
            } catch (_: Exception) {
                // the cache is the system's to clear anyway
            }
        }
    }

    /** Download the APK (unless a complete copy is already here) and open Android's installer for it. */
    fun install(update: AvailableUpdate) {
        if (busy) return
        state = UpdateState.Downloading(update, 0.0)
        scope.launch {
            var step = UpdateStep.DOWNLOAD
            val dest = File(dir, apkName(update.build))
            try {
                withContext(Dispatchers.IO) {
                    dir.mkdirs()
                    // Downloaded before (the installer was closed, or it failed to open): used as it is.
                    if (!verifiedDownload(dest, update)) {
                        dest.delete()
                        if (update.size > 0 && freeSpaceOf(context.cacheDir) < update.size + UPDATE_SPARE_BYTES) throw UpdateError(UpdateProblem.SPACE)
                        download(update, dest)
                        if (update.size > 0 && dest.length() != update.size) throw UpdateError(UpdateProblem.INCOMPLETE)
                        if (!verifiedDownload(dest, update)) throw UpdateError(UpdateProblem.DAMAGED)
                    }
                }
                step = UpdateStep.INSTALL
                state = UpdateState.Installing(update)
                openInstaller(dest)
                // Still here afterwards: the person backed out, or Android asked
                // to allow installs from this app first. Offered again, with what to do.
                state = UpdateState.Available(update, tried = true)
            } catch (e: Exception) {
                // A download that failed part way isn't kept.
                if (step == UpdateStep.DOWNLOAD) withContext(Dispatchers.IO) { dest.delete() }
                state = UpdateState.Error(updateErrorMessage(e, step), update)
            }
        }
    }

    private suspend fun download(update: AvailableUpdate, dest: File) {
        val c = URL(update.url).openConnection() as HttpURLConnection
        try {
            c.connectTimeout = CHECK_TIMEOUT_MS
            c.readTimeout = CHECK_TIMEOUT_MS
            c.instanceFollowRedirects = true
            if (c.responseCode !in 200..299) throw IOException("HTTP ${c.responseCode}")
            val total = c.contentLengthLong.takeIf { it > 0 } ?: update.size
            var written = 0L
            var shown = -1
            c.inputStream.use { input ->
                dest.outputStream().use { out ->
                    val buf = ByteArray(64 * 1024)
                    while (true) {
                        currentCoroutineContext().ensureActive()
                        val n = input.read(buf)
                        if (n < 0) break
                        out.write(buf, 0, n)
                        written += n
                        val pct = if (total > 0) (written * 100 / total).toInt() else 0
                        if (pct != shown) {
                            shown = pct
                            val p = if (total > 0) written.toDouble() / total else 0.0
                            withContext(Dispatchers.Main) { state = UpdateState.Downloading(update, p) }
                        }
                    }
                }
            }
        } finally {
            c.disconnect()
        }
    }

    private fun openInstaller(apk: File) {
        // Android 8+ asks for "install unknown apps" per app: send the person to
        // that switch first, and open the installer once they come back with it on.
        if (!context.packageManager.canRequestPackageInstalls()) {
            waitingForPermission = apk
            val settings = Intent(Settings.ACTION_MANAGE_UNKNOWN_APP_SOURCES, "package:${context.packageName}".toUri())
                .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
            context.startActivity(settings)
            return
        }
        val uri = FileProvider.getUriForFile(context, Share.authority(context), apk)
        val view = Intent(Intent.ACTION_VIEW)
            .setDataAndType(uri, "application/vnd.android.package-archive")
            .addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION or Intent.FLAG_ACTIVITY_NEW_TASK)
        context.startActivity(view)
    }

    /** The app came back to the front: check again, and finish an install that waited for the permission. */
    fun onForeground() {
        val apk = waitingForPermission
        val s = state
        if (apk != null && s is UpdateState.Available) {
            waitingForPermission = null
            if (context.packageManager.canRequestPackageInstalls()) {
                if (apk.isFile) {
                    try {
                        state = UpdateState.Installing(s.update)
                        openInstaller(apk)
                        state = UpdateState.Available(s.update, tried = true)
                    } catch (e: Exception) {
                        state = UpdateState.Error(updateErrorMessage(e, UpdateStep.INSTALL), s.update)
                    }
                    return
                }
            }
        }
        checkInBackground()
    }

    /** "Not now": hide the offer of this build. */
    fun snooze() {
        val s = state as? UpdateState.Available ?: return
        snoozed = s.update.build
        state = UpdateState.Idle
    }

    fun dismissError() {
        val s = state
        val u = (s as? UpdateState.Error)?.update
        state = if (u != null) UpdateState.Available(u) else UpdateState.Idle
    }
}

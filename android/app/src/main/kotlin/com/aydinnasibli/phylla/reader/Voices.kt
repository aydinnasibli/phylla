// Listen mode's own voice on this phone: whether it can be offered, its
// download (by itself on Wi-Fi, the first time someone listens) and whether
// it's wanted.
package com.aydinnasibli.phylla.reader

import android.app.ActivityManager
import android.content.Context
import android.net.ConnectivityManager
import android.os.Build
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import com.aydinnasibli.phylla.PhyllaApp
import com.aydinnasibli.phylla.core.library.AppJson
import com.aydinnasibli.phylla.core.reader.UrlConnectionRange
import com.aydinnasibli.phylla.core.reader.VoiceConfig
import com.aydinnasibli.phylla.core.reader.VoiceError
import com.aydinnasibli.phylla.core.reader.VoicePack
import com.aydinnasibli.phylla.core.reader.VoiceProblem
import com.aydinnasibli.phylla.core.reader.voiceLang
import com.aydinnasibli.phylla.core.reader.voiceSize
import com.aydinnasibli.phylla.ui.AlertButton
import com.aydinnasibli.phylla.ui.Alerts
import com.aydinnasibli.phylla.ui.ButtonStyle
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

const val NATURAL_VOICE = "Man 1"

object Voices {
    private val context: Context get() = PhyllaApp.get()
    private val prefs by lazy { context.getSharedPreferences("listen", Context.MODE_PRIVATE) }
    private val pack by lazy {
        val config = runCatching {
            context.assets.open("voice.json").use { AppJson.decodeFromString(VoiceConfig.serializer(), String(it.readBytes(), Charsets.UTF_8)) }
        }.getOrDefault(VoiceConfig())
        VoicePack(context.filesDir, config)
    }

    /** It runs on this phone: 64-bit ARM (what the app carries it for), and memory for it beside a book. */
    private val fits by lazy {
        val memory = ActivityManager.MemoryInfo().also { context.getSystemService(ActivityManager::class.java).getMemoryInfo(it) }
        Build.SUPPORTED_ABIS.firstOrNull() == "arm64-v8a" && memory.totalMem > 3_400_000_000L
    }

    /** This build has it. */
    val on get() = pack.config.on
    val dir get() = pack.dir
    val size get() = voiceSize(pack.config.size)

    /** How far the download is (0 to 1); null: none going on. */
    var progress by mutableStateOf<Double?>(null)
        private set
    private var job: Job? = null
    @Volatile private var stopped = false

    /** Told when it's here (the reader that's listening takes it up). */
    var onReady: (() -> Unit)? = null

    val ready get() = pack.ready()

    /** The voice speaks this language and could be used here. */
    fun offered(lang: String) = pack.config.on && fits && voiceLang(lang) != null && !prefs.getBoolean(SLOW, false)

    /** It's used unless one of the phone's voices was picked instead. */
    fun wanted(lang: String) = prefs.getBoolean("natural.$lang", true)

    fun setWanted(lang: String, on: Boolean) = prefs.edit().putBoolean("natural.$lang", on).apply()

    /** The phone can't make speech as fast as it's played: not offered again. */
    fun tooSlow() = prefs.edit().putBoolean(SLOW, true).apply()

    /** Someone listens without it: fetched by itself on Wi-Fi, asked about once on mobile data. */
    fun fetchIfFree() {
        if (ready || job?.isActive == true || !prefs.getBoolean(AUTO, true)) return
        if (!context.getSystemService(ConnectivityManager::class.java).isActiveNetworkMetered) return fetch(byHand = false)
        if (prefs.getBoolean(ASKED, false)) return
        prefs.edit().putBoolean(ASKED, true).apply()
        Alerts.alert(
            "A more natural voice",
            "Phylla has its own voice for listening, $NATURAL_VOICE. It’s $size, once, and works offline after that. You’re on mobile data now.",
            listOf(AlertButton("Wait for Wi-Fi", ButtonStyle.CANCEL), AlertButton("Download now") { fetch(byHand = true) }),
        )
    }

    fun fetch(byHand: Boolean) {
        if (ready || job?.isActive == true) return
        stopped = false
        progress = 0.0
        if (byHand) prefs.edit().putBoolean(AUTO, true).apply()
        job = PhyllaApp.get().scope.launch {
            val problem = withContext(Dispatchers.IO) {
                try {
                    pack.fetch(UrlConnectionRange(), cancelled = { stopped }) { p -> launch(Dispatchers.Main) { if (progress != null) progress = p } }
                    null
                } catch (e: VoiceError) {
                    e.problem
                }
            }
            progress = null
            if (problem == null) onReady?.invoke()
            // One that started by itself goes on the next time someone listens.
            else if (byHand && problem != VoiceProblem.CANCELLED) Alerts.alert("Couldn’t get $NATURAL_VOICE", problem.message)
        }
    }

    /** Stopped by the person: it doesn't start by itself again. */
    fun stopFetching() {
        stopped = true
        prefs.edit().putBoolean(AUTO, false).apply()
    }

    fun delete() {
        prefs.edit().putBoolean(AUTO, false).apply()
        PhyllaApp.get().scope.launch(Dispatchers.IO) { pack.delete() }
    }

    fun showLicense() = Alerts.alert(
        "Voice license", context.assets.open("voice-licenses.txt").use { String(it.readBytes(), Charsets.UTF_8) },
        listOf(AlertButton("Close", ButtonStyle.CANCEL)),
    )

    private const val AUTO = "natural.auto"
    private const val ASKED = "natural.asked"
    private const val SLOW = "natural.slow"
}

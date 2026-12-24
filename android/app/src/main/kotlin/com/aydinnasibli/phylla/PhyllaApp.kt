// The app's one PhyllaLibrary (the shelf and the stores beside it), the
// updater, and the crash handler, made when the process starts.
package com.aydinnasibli.phylla

import android.app.Application
import com.aydinnasibli.phylla.friends.Friends
import android.content.res.Configuration
import android.os.Build
import android.os.Handler
import android.os.Looper
import com.aydinnasibli.phylla.core.library.PhyllaLibrary
import com.aydinnasibli.phylla.core.library.UrlConnectionHttp
import com.aydinnasibli.phylla.core.reader.Hyphenation
import com.aydinnasibli.phylla.ui.Alerts
import com.aydinnasibli.phylla.update.Updater
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.MainScope
import kotlinx.coroutines.launch

class PhyllaApp : Application() {
    lateinit var lib: PhyllaLibrary
        private set
    lateinit var updater: Updater
        private set

    /** For work that outlives a screen (saving, importing): main thread, with IO inside. */
    val scope = MainScope()

    /** The library being read at start; done once it's there. */
    lateinit var loading: Job
        private set

    private val main = Handler(Looper.getMainLooper())

    override fun onCreate() {
        super.onCreate()
        instance = this
        val http = UrlConnectionHttp()
        lib = PhyllaLibrary(
            root = filesDir,
            cacheDir = cacheDir,
            build = BuildConfig.BUILD_NUMBER,
            device = "android ${Build.VERSION.SDK_INT}",
            systemDark = { systemDark() },
            fontScale = { resources.configuration.fontScale.toDouble() },
            http = http,
        )
        // First, so that an error while starting is recorded too; an error
        // about to close the app saves what's pending first.
        lib.crashLog.installCrashHandlers { lib.flushAll() }
        Hyphenation.assets = com.aydinnasibli.phylla.core.reader.AssetSource { path -> assets.open(path) }
        updater = Updater(this, http, scope)
        lib.notices.setHandler { n -> main.post { Alerts.alert(n.title, n.message) } }
        loading = scope.launch(Dispatchers.IO) { lib.load() }
        Friends.start(this)
    }

    fun systemDark(): Boolean =
        (resources.configuration.uiMode and Configuration.UI_MODE_NIGHT_MASK) == Configuration.UI_MODE_NIGHT_YES

    companion object {
        private lateinit var instance: PhyllaApp

        fun get(): PhyllaApp = instance
    }
}

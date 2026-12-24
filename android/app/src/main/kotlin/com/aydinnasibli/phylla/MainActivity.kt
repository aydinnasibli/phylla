package com.aydinnasibli.phylla

import android.content.Intent
import android.os.Bundle
import androidx.activity.ComponentActivity
import androidx.activity.compose.setContent
import androidx.activity.enableEdgeToEdge
import com.aydinnasibli.phylla.friends.Friends
import com.aydinnasibli.phylla.nav.Nav
import com.aydinnasibli.phylla.nav.Route
import com.aydinnasibli.phylla.platform.OpenWith
import com.aydinnasibli.phylla.ui.PhyllaTheme
import com.aydinnasibli.phylla.ui.noteLastCrash
import com.aydinnasibli.phylla.widget.BookWidget
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

class MainActivity : ComponentActivity() {
    private var firstStart = true

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        enableEdgeToEdge()
        setContent { PhyllaTheme { App() } }
        // A restored activity already handled its intent (and Android hands it over again).
        if (savedInstanceState == null) handle(intent, initial = true)
    }

    override fun onNewIntent(intent: Intent) {
        super.onNewIntent(intent)
        setIntent(intent)
        handle(intent, initial = false)
    }

    private fun handle(intent: Intent?, initial: Boolean) {
        val asked = BookWidget.bookOf(intent)
        if (asked != null) {
            val app = PhyllaApp.get()
            app.scope.launch {
                app.loading.join()
                // Already open: it stays as it is.
                if (app.lib.getBook(asked) != null && (Nav.top as? Route.Reader)?.id != asked) Nav.openReader(asked)
            }
            return
        }
        if (intent?.action != Intent.ACTION_VIEW) return
        val uri = intent.data ?: return
        if (uri.scheme == "phylla") {
            if (uri.host == "invite") Friends.openInvite(uri.toString())
            return
        }
        if (OpenWith.isSharedFile(uri)) OpenWith.open(applicationContext, uri, initial)
    }

    override fun onStart() {
        super.onStart()
        val app = PhyllaApp.get()
        app.lib.setAppForeground(true)
        app.updater.onForeground()
        Friends.refresh()
        if (firstStart) {
            firstStart = false
            app.updater.cleanOldDownloads()
            noteLastCrash(this)
        }
    }

    override fun onStop() {
        super.onStop()
        val app = PhyllaApp.get()
        // The app may be killed any time it's in the background: what's
        // pending is saved, after the screens have saved theirs (the reader's place).
        app.scope.launch {
            withContext(Dispatchers.IO) {
                app.lib.setAppForeground(false)
                BookWidget.update(applicationContext)
            }
        }
    }
}

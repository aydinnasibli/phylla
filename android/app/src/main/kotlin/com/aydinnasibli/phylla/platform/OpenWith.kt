// "Open with": a book file tapped in WhatsApp, Telegram, Files, Gmail...
// arrives as a VIEW intent with a content:// (or file://) URI. The book is
// added (or found already on the shelf) and opened in the reader.
package com.aydinnasibli.phylla.platform

import android.content.Context
import android.net.Uri
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.setValue
import com.aydinnasibli.phylla.PhyllaApp
import com.aydinnasibli.phylla.core.library.FailReason
import com.aydinnasibli.phylla.core.library.SharedFileResult
import com.aydinnasibli.phylla.core.library.isSharedFileUrl
import com.aydinnasibli.phylla.core.library.sharedFileProblem
import com.aydinnasibli.phylla.nav.Nav
import com.aydinnasibli.phylla.ui.Alerts
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

object OpenWith {
    private val inFlight = HashSet<String>()

    /** Shared files being added, for the library to say so. */
    var adding by mutableIntStateOf(0)
        private set

    fun isSharedFile(uri: Uri?): Boolean = uri != null && isSharedFileUrl(uri.toString())

    /** Add and open a shared file, telling the person if it isn't a book. `initial`: the file started the app. */
    fun open(context: Context, uri: Uri, initial: Boolean) {
        val url = uri.toString()
        if (url in inFlight) return
        val app = PhyllaApp.get()
        val lib = app.lib
        app.scope.launch {
            val known = if (initial) {
                withContext(Dispatchers.IO) {
                    lib.load()
                    lib.launches.launchedBefore(url) { lib.getBook(it) != null }
                }
            } else {
                null
            }
            if (known != null) {
                Nav.openReader(known)
                return@launch
            }
            inFlight.add(url)
            adding = inFlight.size
            try {
                val res = withContext(Dispatchers.IO) {
                    try {
                        val r = lib.importSharedFile(ContentFiles.incoming(context, uri))
                        if (initial && r is SharedFileResult.Book) lib.launches.remember(url, r.book.id)
                        r
                    } catch (_: Exception) {
                        SharedFileResult.Failed(FailReason.UNREADABLE)
                    }
                }
                // A book that failed to prepare before opens too: the reader explains and offers to try again.
                if (res is SharedFileResult.Book) {
                    Nav.openReader(res.book.id)
                } else {
                    sharedFileProblem(res)?.let { Alerts.alert(it.title, it.message) }
                }
            } finally {
                inFlight.remove(url)
                adding = inFlight.size
            }
        }
    }
}

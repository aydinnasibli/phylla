// The crash log as people see it: a note after the app was closed by an
// error, and the log itself (You → Settings → Crash log). Native alerts.
package com.aydinnasibli.phylla.ui

import android.content.Context
import com.aydinnasibli.phylla.PhyllaApp
import com.aydinnasibli.phylla.core.library.Crash
import java.text.DateFormat
import java.util.Date

private fun share(context: Context) {
    val log = PhyllaApp.get().lib.crashLog
    runCatching { com.aydinnasibli.phylla.platform.Share.textFile(context, "phylla-crash-log.txt", log.crashReport(), "text/plain") }
}

private fun whenText(ms: Long): String = DateFormat.getDateTimeInstance(DateFormat.MEDIUM, DateFormat.SHORT).format(Date(ms))

/** After a restart: say once that the app was closed by an error. */
fun noteLastCrash(context: Context) {
    val c = PhyllaApp.get().lib.crashLog.takeUnseenFatal() ?: return
    Alerts.alert(
        "The app closed because of an error",
        "${c.message}\n\nIt’s kept in the crash log (in the You tab, under Settings).",
        listOf(AlertButton("Share report") { share(context) }, AlertButton("OK", ButtonStyle.CANCEL)),
    )
}

fun showCrashLog(context: Context, crashes: List<Crash>) {
    val latest = crashes.lastOrNull() ?: return
    val n = crashes.size
    Alerts.alert(
        "Crash log",
        "${if (n == 1) "1 error" else "$n errors"} recorded. Latest, ${whenText(latest.at)}:\n\n${latest.message}",
        listOf(
            AlertButton("Clear", ButtonStyle.DESTRUCTIVE) { PhyllaApp.get().lib.crashLog.clearCrashes() },
            AlertButton("Share") { share(context) },
            AlertButton("Close", ButtonStyle.CANCEL),
        ),
    )
}

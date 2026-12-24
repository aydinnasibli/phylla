// Backing up and restoring, as people see it (You → Back up and restore). Native
// alerts; the file is saved or sent with the phone's share sheet.
package com.aydinnasibli.phylla.library

import android.content.Context
import android.net.Uri
import androidx.compose.foundation.layout.size
import com.aydinnasibli.phylla.PhyllaApp
import com.aydinnasibli.phylla.core.library.Backup
import com.aydinnasibli.phylla.core.library.BackupTooBig
import com.aydinnasibli.phylla.core.library.RestoreResult
import com.aydinnasibli.phylla.core.library.backupJson
import com.aydinnasibli.phylla.core.library.readBackupStream
import com.aydinnasibli.phylla.core.reader.formatLongDate
import com.aydinnasibli.phylla.core.reader.plural
import com.aydinnasibli.phylla.platform.Share
import com.aydinnasibli.phylla.ui.AlertButton
import com.aydinnasibli.phylla.ui.Alerts
import com.aydinnasibli.phylla.ui.ButtonStyle
import java.io.FileNotFoundException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

private const val LIST_MAX = 12

private fun listOf(titles: List<String>): String =
    titles.take(LIST_MAX).joinToString("\n") + if (titles.size > LIST_MAX) "\n…and ${titles.size - LIST_MAX} more" else ""

/** Make a backup and hand it to the share sheet; never throws (it runs from a menu). */
fun backUp(context: Context) {
    val app = PhyllaApp.get()
    app.scope.launch {
        val skipped = try {
            val (made, name) = withContext(Dispatchers.IO) {
                val r = app.lib.backups.createBackupReport()
                r to "phylla-backup-${app.lib.stats.dayKey()}.json"
            }
            val json = withContext(Dispatchers.Default) { backupJson(made.backup) }
            // Only as a file: sent as message text, it couldn't be picked to be restored.
            withContext(Dispatchers.IO) { Share.textFile(context, name, json, "application/json", textFallback = false) }
            made.skipped
        } catch (_: Exception) {
            Alerts.alert("Couldn’t make the backup", "Try again in a moment. If the phone is nearly full, free some space first.")
            return@launch
        }
        if (skipped.isNotEmpty()) {
            val one = skipped.size == 1
            Alerts.alert(
                plural(skipped.size, "book isn’t", "books aren’t") + " in the backup",
                "${if (one) "Its file is" else "Their files are"} missing from this phone, so another phone couldn’t tell which book ${if (one) "it is" else "they are"}. " +
                    "Add ${if (one) "its file" else "their files"} again, then back up again to include ${if (one) "its" else "their"} highlights and notes:\n\n${listOf(skipped)}",
            )
        }
    }
}

/** A file picked to restore from. */
fun restoreFromFile(context: Context, uri: Uri) {
    val app = PhyllaApp.get()
    app.scope.launch {
        val backup: Backup? = try {
            withContext(Dispatchers.IO) {
                val input = context.contentResolver.openInputStream(uri) ?: throw FileNotFoundException(uri.toString())
                readBackupStream(input)
            }
        } catch (_: BackupTooBig) {
            Alerts.alert("Not a backup", "That file is far too big to be a backup made by this app.")
            return@launch
        } catch (_: Exception) {
            Alerts.alert("Couldn’t read that file", "Try saving it to the phone first, then pick it again.")
            return@launch
        }
        if (backup == null) {
            Alerts.alert("Not a backup", "That file isn’t a backup made by this app.")
            return@launch
        }
        val made = if (backup.createdAt > 0) " made ${formatLongDate(backup.createdAt)}" else ""
        Alerts.alert(
            "Restore this backup?",
            "A backup$made, with ${plural(backup.books.size, "book", "books")}. Highlights, notes and bookmarks are added to what’s here; reading places, shelves and settings come back as they were.",
            listOf(
                AlertButton("Cancel", ButtonStyle.CANCEL),
                AlertButton("Restore") {
                    app.scope.launch {
                        try {
                            showResult(withContext(Dispatchers.IO) { app.lib.backups.restoreBackup(backup) })
                        } catch (_: Exception) {
                            Alerts.alert(
                                "Couldn’t restore the backup",
                                "There may not be enough free space on this phone. Free some up, then restore it again: nothing is added twice.",
                            )
                        }
                    }
                },
            ),
        )
    }
}

private fun showResult(r: RestoreResult) {
    if (r.failed.isNotEmpty()) {
        Alerts.alert(
            "Not everything was restored",
            "There isn’t enough free space on this phone to keep the highlights and places of:\n\n${listOf(r.failed)}\n\nFree some up, then restore the backup again: nothing is added twice.",
        )
        return
    }
    val done = if (r.applied > 0) "${plural(r.applied, "book", "books")} on this phone got ${if (r.applied == 1) "its" else "their"} highlights, notes and places back." else ""
    if (r.waiting.isEmpty()) {
        Alerts.alert("Backup restored", done.ifEmpty { "Settings and shelves are back." })
        return
    }
    val one = r.waiting.size == 1
    Alerts.alert(
        "Backup restored",
        "${if (done.isNotEmpty()) "$done\n\n" else ""}${plural(r.waiting.size, "book isn’t", "books aren’t")} on this phone yet. " +
            "Add ${if (one) "its file" else "their files"} and ${if (one) "its" else "their"} highlights and places come back:\n\n${listOf(r.waiting)}",
    )
}

// The account, backups and the app itself: what isn't about reading.
package com.aydinnasibli.phylla.settings

import android.net.Uri
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.asPaddingValues
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.navigationBars
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.semantics.heading
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.aydinnasibli.phylla.BuildConfig
import com.aydinnasibli.phylla.PhyllaApp
import com.aydinnasibli.phylla.friends.Friends
import com.aydinnasibli.phylla.friends.account
import com.aydinnasibli.phylla.library.backUp
import com.aydinnasibli.phylla.library.checkForUpdates
import com.aydinnasibli.phylla.library.restoreFromFile
import com.aydinnasibli.phylla.nav.Nav
import com.aydinnasibli.phylla.nav.Tab
import com.aydinnasibli.phylla.ui.Alerts
import com.aydinnasibli.phylla.ui.AppColors
import com.aydinnasibli.phylla.ui.AppSwitch
import com.aydinnasibli.phylla.ui.Rule
import com.aydinnasibli.phylla.ui.RuleRow
import com.aydinnasibli.phylla.ui.ScreenBar
import com.aydinnasibli.phylla.ui.WALL
import com.aydinnasibli.phylla.ui.appColors
import com.aydinnasibli.phylla.ui.columnPadding
import com.aydinnasibli.phylla.ui.rememberStore
import com.aydinnasibli.phylla.reader.Voices
import com.aydinnasibli.phylla.ui.showCrashLog

@Composable
fun SettingsScreen() {
    val c = appColors()
    val context = LocalContext.current
    val app = PhyllaApp.get()
    val crashes = rememberStore(app.lib.crashLog) { app.lib.crashLog.all() }
    val restorePick = rememberLauncherForActivityResult(ActivityResultContracts.OpenDocument()) { uri: Uri? ->
        if (uri != null) restoreFromFile(context, uri)
    }
    val restore = {
        try {
            restorePick.launch(arrayOf("*/*"))
        } catch (_: Exception) {
            Alerts.alert("Couldn’t open the file picker", "Please try again in a moment.")
        }
    }
    val home = Friends.home
    val me = home?.me
    val column = columnPadding(WALL)
    val bottom = WindowInsets.navigationBars.asPaddingValues().calculateBottomPadding()
    Column(Modifier.fillMaxSize().background(c.bg)) {
        ScreenBar("Settings")
        Column(Modifier.fillMaxSize().verticalScroll(rememberScrollState()).padding(bottom = bottom + 32.dp)) {
            if (Friends.on) {
                Group("Friends", c) {
                    RuleRow("person-outline", "Account", c, me?.name ?: "Sign in", onClick = { if (me != null) account(home) else Nav.show(Tab.FRIENDS) })
                    if (me != null) {
                        val set = { on: Boolean -> Friends.setProfile(me.name, on) }
                        Rule(c)
                        RuleRow("people-outline", "Share my shelf", c, onClick = { set(!me.sharing) }, more = null) { AppSwitch(me.sharing, c, set) }
                    }
                }
            }
            Group("Your highlights and notes", c) {
                RuleRow("folder-open-outline", "Back up", c, onClick = { backUp(context) })
                Rule(c)
                RuleRow("arrow-undo-outline", "Restore a backup", c, onClick = restore)
            }
            Group("App", c) {
                if (app.updater.canSelfUpdate) {
                    RuleRow("cloud-download-outline", "Check for updates", c, "1.0.${app.updater.build}", onClick = ::checkForUpdates)
                    Rule(c)
                }
                if (crashes.isNotEmpty()) {
                    RuleRow("bug-outline", "Crash log", c, "${crashes.size}", onClick = { showCrashLog(context, crashes) })
                    Rule(c)
                }
                if (Voices.on) {
                    RuleRow("volume-high-outline", "Voice license", c, onClick = Voices::showLicense)
                    Rule(c)
                }
                RuleRow("time-outline", "How reading time is counted", c, onClick = {
                    Alerts.alert(
                        "How reading time is counted",
                        "Time counts while a book is open in front of you: breaks, other apps and flipping quickly through pages don’t count.\n\nYour speed comes from pages read at a normal pace, and makes the “time left” estimates fit you.",
                    )
                })
            }
            Text("Version ${BuildConfig.VERSION_NAME}", color = c.secondary, fontSize = 13.sp, modifier = Modifier.padding(start = column.left, end = column.right, top = 20.dp))
        }
    }
}

/** Rows on white from edge to edge, under their name. */
@Composable
private fun Group(title: String, c: AppColors, rows: @Composable () -> Unit) {
    val column = columnPadding(WALL)
    Text(
        title, color = c.text, fontSize = 17.sp, fontWeight = FontWeight.Bold,
        modifier = Modifier.padding(start = column.left, end = column.right, top = 24.dp, bottom = 8.dp).semantics { heading() },
    )
    Column(Modifier.fillMaxWidth().background(c.card).padding(start = column.left, end = column.right)) { rows() }
}
